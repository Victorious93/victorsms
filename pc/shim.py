"""VictorSMS PC shim: Ollama /api/chat proxy + Chatterbox TTS behind a bearer token.

Matches app/src/main/java/com/victorious/sms/assist/PcEndpoints.kt:
  POST /api/chat  {model, messages, stream:false} -> Ollama JSON (message.content)
  POST /tts       {"text","voice"}                -> audio/wav bytes
  GET  /status    auth'd status for the app / voice-clone status proxy
  GET  /healthz   unauthenticated liveness ({"ok":true} only)
Never logs request bodies, text, or the token.
"""
from __future__ import annotations

import hmac
import io
import json
import os
import re
import threading
from pathlib import Path

import httpx
from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse, Response

CONFIG_DIR = Path(os.environ.get("VSMS_CONFIG_DIR", Path.home() / ".config" / "victorsms-pc"))
DATA_DIR = Path(os.environ.get("VSMS_DATA_DIR", Path.home() / ".local" / "share" / "victorsms-pc"))
VOICES_DIR = DATA_DIR / "voices"
OLLAMA_URL = os.environ.get("VSMS_OLLAMA_URL", "http://127.0.0.1:11434").rstrip("/")
DEFAULT_MODEL = os.environ.get("VSMS_MODEL", "qwen2.5:14b")
# The app's default model field is "llama3.1"; we serve the configured model unless overrides are allowed.
ALLOW_MODEL_OVERRIDE = os.environ.get("VSMS_ALLOW_MODEL_OVERRIDE", "0") == "1"
MAX_TEXT = int(os.environ.get("VSMS_MAX_TTS_CHARS", "1000"))
VOICE_ID = re.compile(r"^[A-Za-z0-9_-]{1,64}$")


def load_token() -> str:
    t = os.environ.get("VSMS_TOKEN") or (CONFIG_DIR / "token").read_text().strip()
    if len(t) < 32:
        raise RuntimeError("token too short")
    return t


TOKEN = load_token()


def require_auth(request: Request) -> None:
    h = request.headers.get("authorization", "")
    ok = h.startswith("Bearer ") and hmac.compare_digest(h[7:].strip().encode(), TOKEN.encode())
    if not ok:
        raise HTTPException(status_code=401, detail="unauthorized", headers={"WWW-Authenticate": "Bearer"})


def consented_voice(voice_id: str) -> Path:
    """Consent gate: voices/<id>/consent.json must have consent:true plus who/how/when; reference.wav must exist."""
    if not VOICE_ID.match(voice_id or ""):
        raise HTTPException(status_code=400, detail="invalid voice id")
    d = VOICES_DIR / voice_id
    try:
        c = json.loads((d / "consent.json").read_text())
    except (OSError, ValueError):
        raise HTTPException(status_code=403, detail="voice has no recorded consent")
    if not isinstance(c, dict):  # valid JSON that is not an object (a list, null, a string) is no consent, not a 500
        raise HTTPException(status_code=403, detail="voice has no recorded consent")
    def has_text(field: str) -> bool:
        value = c.get(field)
        return isinstance(value, str) and bool(value.strip())

    own = c.get("ownership")
    valid = c.get("consent") is True and own in ("own", "consented") and has_text("recorded_at")
    if own == "consented":
        valid = valid and has_text("consent_from") and has_text("consent_note")
    if not valid:
        raise HTTPException(status_code=403, detail="voice has no recorded consent")
    ref = d / "reference.wav"
    if not ref.is_file():
        raise HTTPException(status_code=404, detail="voice reference audio missing")
    return ref


def list_consented() -> list[str]:
    out = []
    if VOICES_DIR.is_dir():
        for d in sorted(VOICES_DIR.iterdir()):
            try:
                consented_voice(d.name)
                out.append(d.name)
            except HTTPException:
                pass
    return out


class Tts:
    """Lazy Chatterbox loader (first request pays the load cost)."""
    def __init__(self) -> None:
        self.model = None
        self.device = None
        self.error: str | None = None
        self.lock = threading.Lock()

    def get(self):
        with self.lock:
            if self.model is None:
                import torch  # ROCm builds of PyTorch expose the GPU as "cuda"
                from chatterbox.tts import ChatterboxTTS
                self.device = "cuda" if torch.cuda.is_available() else "cpu"
                self.model = ChatterboxTTS.from_pretrained(device=self.device)
            return self.model

    def synth(self, text: str, ref: Path) -> bytes:
        import torchaudio
        m = self.get()
        with self.lock:
            wav = m.generate(text, audio_prompt_path=str(ref))
        buf = io.BytesIO()
        torchaudio.save(buf, wav.cpu(), m.sr, format="wav")
        return buf.getvalue()


tts = Tts()
app = FastAPI(title="VictorSMS PC shim", docs_url=None, redoc_url=None, openapi_url=None)


@app.get("/healthz")
def healthz():
    return {"ok": True}


@app.get("/status", dependencies=[Depends(require_auth)])
async def status():
    llm = {"reachable": False, "model": DEFAULT_MODEL, "model_present": False}
    try:
        async with httpx.AsyncClient(timeout=3) as c:
            r = await c.get(OLLAMA_URL + "/api/tags")
            names = [m.get("name", "") for m in r.json().get("models", [])]
            llm.update(reachable=r.status_code == 200, model_present=any(n.split(":latest")[0] == DEFAULT_MODEL or n == DEFAULT_MODEL for n in names))
    except Exception:
        pass
    return {"ok": llm["reachable"], "llm": llm,
            "tts": {"loaded": tts.model is not None, "device": tts.device, "error": tts.error},
            "voices": list_consented(),
            "embeddings": {"enabled": embed_configured(), "model": EMBED_MODEL if embed_configured() else None}}


@app.post("/api/chat", dependencies=[Depends(require_auth)])
async def chat(request: Request):
    try:
        body = await request.json()
    except ValueError:
        raise HTTPException(status_code=400, detail="invalid json")
    if not isinstance(body, dict) or not isinstance(body.get("messages"), list):
        raise HTTPException(status_code=400, detail="messages required")
    if not (ALLOW_MODEL_OVERRIDE and body.get("model")):
        body["model"] = DEFAULT_MODEL
    body["stream"] = False
    try:
        async with httpx.AsyncClient(timeout=180) as c:
            r = await c.post(OLLAMA_URL + "/api/chat", json=body)
    except httpx.HTTPError:
        raise HTTPException(status_code=502, detail="llm unreachable")
    return Response(content=r.content, status_code=r.status_code, media_type="application/json")


@app.post("/tts", dependencies=[Depends(require_auth)])
async def synth(request: Request):
    try:
        body = await request.json()
    except ValueError:
        raise HTTPException(status_code=400, detail="invalid json")
    text = str(body.get("text", "")).strip() if isinstance(body, dict) else ""
    if not text or len(text) > MAX_TEXT:
        raise HTTPException(status_code=400, detail=f"text required, max {MAX_TEXT} chars")
    ref = consented_voice(str(body.get("voice", "")))
    import anyio
    try:
        audio = await anyio.to_thread.run_sync(tts.synth, text, ref)
    except Exception as e:  # don't echo text; type only
        tts.error = type(e).__name__
        return JSONResponse({"detail": "tts failed: " + type(e).__name__}, status_code=500)
    tts.error = None
    return Response(content=audio, media_type="audio/wav")


# Separate from the legacy override flag. Only PC-owner approved exact tags.
DRAFT_MODELS = frozenset(
    name.strip() for name in os.environ.get("VSMS_DRAFT_MODELS", DEFAULT_MODEL).split(",")
    if name.strip() and len(name.strip()) <= 200
)


# Size and shape of a draft request. The phone sends only {"role","content"} text pairs.
MAX_DRAFT_BODY = 512 * 1024
MAX_DRAFT_MESSAGES = 64
DRAFT_ROLES = frozenset({"system", "user", "assistant"})


def draft_messages_ok(messages) -> bool:
    if len(messages) > MAX_DRAFT_MESSAGES:
        return False
    return all(
        isinstance(m, dict) and set(m) == {"role", "content"} and isinstance(m["role"], str) and m["role"] in DRAFT_ROLES and isinstance(m["content"], str)
        for m in messages
    )


async def installed_draft_models() -> list[str]:
    try:
        async with httpx.AsyncClient(timeout=5, trust_env=False) as client:
            response = await client.get(OLLAMA_URL + "/api/tags")
            if response.status_code != 200:
                raise ValueError
            rows = response.json()["models"]
            if not isinstance(rows, list):
                raise ValueError
            return sorted({row["name"] for row in rows if row["name"] in DRAFT_MODELS})
    except (httpx.HTTPError, ValueError, TypeError, KeyError):
        raise HTTPException(502, "Cannot read installed models")


@app.get("/v1/draft-models", dependencies=[Depends(require_auth)])
async def draft_models():
    return {"models": await installed_draft_models()}


@app.post("/v1/draft-chat", dependencies=[Depends(require_auth)])
async def draft_chat(request: Request):
    raw = await request.body()
    if len(raw) > MAX_DRAFT_BODY:
        raise HTTPException(413, "Request too large")
    try:
        body = json.loads(raw)
    except ValueError:
        raise HTTPException(400, "Invalid JSON")
    if not isinstance(body, dict) or not isinstance(body.get("messages"), list):
        raise HTTPException(400, "Messages required")
    if not draft_messages_ok(body["messages"]):
        raise HTTPException(400, "Messages required")
    name = body.get("model")
    if not isinstance(name, str) or name not in DRAFT_MODELS:
        raise HTTPException(403, "Model not approved")
    if name not in await installed_draft_models():
        raise HTTPException(409, "Model no longer installed")
    try:
        async with httpx.AsyncClient(timeout=110, trust_env=False) as client:
            response = await client.post(OLLAMA_URL + "/api/chat", json={
                "model": name, "messages": body["messages"], "stream": False,
            })
            if response.status_code != 200:
                raise ValueError
            data = response.json()
            content = data["message"]["content"]
            if data["model"] != name or not isinstance(content, str) or not content.strip():
                raise ValueError
            return {"model": name, "message": {"content": content}}
    except (httpx.HTTPError, ValueError, KeyError, TypeError):
        raise HTTPException(502, "Selected model did not return a verified draft")


# ---- Search by meaning (embeddings). Off unless the PC owner sets VSMS_EMBED_MODEL to a model that is already installed.
# Never pulls a model and never calls a cloud API. Never logs the texts or the token.
EMBED_MODEL = os.environ.get("VSMS_EMBED_MODEL", "").strip()
EMBED_MODEL_OK = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:/\-]{0,199}$")
MAX_EMBED_TEXTS = 32
MAX_EMBED_CHARS = 2000
MAX_EMBED_TOTAL_CHARS = 40000
MAX_EMBED_DIM = 4096
MAX_EMBED_BODY = 256 * 1024


def embed_configured() -> bool:
    return bool(EMBED_MODEL) and bool(EMBED_MODEL_OK.match(EMBED_MODEL))


async def embed_model_installed() -> bool:
    try:
        async with httpx.AsyncClient(timeout=5, trust_env=False) as client:
            r = await client.get(OLLAMA_URL + "/api/tags")
            if r.status_code != 200:
                return False
            names = [m.get("name", "") for m in r.json().get("models", [])]
            return any(n == EMBED_MODEL or n.split(":latest")[0] == EMBED_MODEL for n in names)
    except Exception:
        return False


def _finite_vector(v) -> bool:
    if not isinstance(v, list) or not (8 <= len(v) <= MAX_EMBED_DIM):
        return False
    for x in v:
        if isinstance(x, bool) or not isinstance(x, (int, float)) or x != x or x in (float("inf"), float("-inf")):
            return False
    return any(x != 0 for x in v)


@app.get("/embed/status", dependencies=[Depends(require_auth)])
async def embed_status():
    configured = embed_configured()
    return {"enabled": configured, "model": EMBED_MODEL if configured else None,
            "model_installed": (await embed_model_installed()) if configured else False}


@app.post("/embed", dependencies=[Depends(require_auth)])
async def embed(request: Request):
    if not embed_configured():
        raise HTTPException(503, "embeddings are not configured on the PC")
    raw = await request.body()
    if len(raw) > MAX_EMBED_BODY:
        raise HTTPException(413, "request too large")
    try:
        body = json.loads(raw)
    except ValueError:
        raise HTTPException(400, "invalid json")
    texts = body.get("texts") if isinstance(body, dict) else None
    if not isinstance(texts, list) or not texts or len(texts) > MAX_EMBED_TEXTS:
        raise HTTPException(400, f"texts must be a list of 1 to {MAX_EMBED_TEXTS} strings")
    total = 0
    for t in texts:
        if not isinstance(t, str) or not t.strip() or len(t) > MAX_EMBED_CHARS:
            raise HTTPException(400, f"each text must be a non-empty string of at most {MAX_EMBED_CHARS} characters")
        total += len(t)
    if total > MAX_EMBED_TOTAL_CHARS:
        raise HTTPException(400, "texts too large in total")
    if not await embed_model_installed():
        raise HTTPException(409, "embedding model is not installed on the PC")
    try:
        async with httpx.AsyncClient(timeout=120, trust_env=False) as client:
            r = await client.post(OLLAMA_URL + "/api/embed", json={"model": EMBED_MODEL, "input": texts, "truncate": True})
    except httpx.HTTPError:
        raise HTTPException(502, "embedding service unreachable")
    if r.status_code != 200:
        raise HTTPException(502, "embedding service returned an error")
    try:
        vectors = r.json()["embeddings"]
    except (ValueError, KeyError, TypeError):
        raise HTTPException(502, "embedding service returned an unreadable answer")
    if not isinstance(vectors, list) or len(vectors) != len(texts) or not all(_finite_vector(v) for v in vectors):
        raise HTTPException(502, "embedding service returned unusable vectors")
    if len({len(v) for v in vectors}) != 1:
        raise HTTPException(502, "embedding service returned vectors of different sizes")
    return {"model": EMBED_MODEL, "embeddings": vectors}


# ---------------------------------------------------------------------------
# VictorLinux PC node status (contract victorlinux_node_v1). Read-only, bearer-gated like /status.
# Additive: /status keeps every existing field. Counts, booleans and model names only:
# never voice ids/labels, consent notes, tokens, paths or message text.
# ---------------------------------------------------------------------------
NODE_CONTRACT = "victorlinux_node_v1"
NODE_NAME = re.sub(r"[^A-Za-z0-9._-]", "", os.environ.get("VSMS_NODE_NAME", "victorlinux-pc"))[:64] or "victorlinux-pc"
NODE_ROLE = "victorlinux-pc"


async def _ollama_installed_names() -> list[str] | None:
    """Installed Ollama model names, or None when Ollama is unreachable."""
    try:
        async with httpx.AsyncClient(timeout=3, trust_env=False) as client:
            r = await client.get(OLLAMA_URL + "/api/tags")
            if r.status_code != 200:
                return None
            rows = r.json().get("models", [])
            if not isinstance(rows, list):
                return None
            return [m.get("name", "") for m in rows if isinstance(m, dict) and isinstance(m.get("name", ""), str)]
    except Exception:
        return None


def _installed(names: list[str], model: str) -> bool:
    return any(n == model or n.split(":latest")[0] == model for n in names)


def _tts_installed() -> bool:
    import importlib.util
    try:
        return importlib.util.find_spec("chatterbox") is not None
    except Exception:
        return False


def _gpu_summary() -> dict:
    """Only looks at torch if it is already loaded (TTS used this session); never loads it, never runs tools."""
    import sys
    torch = sys.modules.get("torch")
    if torch is None:
        return {"checked": False, "available": None, "backend": None}
    try:
        available = bool(torch.cuda.is_available())
        backend = "rocm" if getattr(getattr(torch, "version", None), "hip", None) else ("cuda" if available else "cpu")
        return {"checked": True, "available": available, "backend": backend}
    except Exception:
        return {"checked": False, "available": None, "backend": None}


async def node_snapshot() -> dict:
    names = await _ollama_installed_names()
    reachable = names is not None
    names = names or []
    approved = sorted({m for m in DRAFT_MODELS if _installed(names, m)})
    default_present = _installed(names, DEFAULT_MODEL)
    embed_on = embed_configured()
    embed_installed = embed_on and _installed(names, EMBED_MODEL)
    tts_pkg = _tts_installed()
    return {
        "contract": NODE_CONTRACT,
        "protocol": {"major": 1, "minor": 0},
        "node": {"role": NODE_ROLE, "name": NODE_NAME},
        "services": {
            "llm": {"reachable": reachable, "ready": reachable and (bool(approved) or default_present),
                    "default_model": DEFAULT_MODEL, "default_model_present": default_present,
                    "approved_models": approved, "approved_count": len(approved)},
            "tts": {"installed": tts_pkg, "loaded": tts.model is not None,
                    "device": tts.device if tts.device in ("cuda", "cpu") else None,
                    "ready": tts_pkg and tts.error is None, "consented_voices": len(list_consented())},
            "embeddings": {"enabled": embed_on, "model": EMBED_MODEL if embed_on else None,
                           "model_installed": embed_installed, "ready": embed_installed and reachable},
        },
        "gpu": _gpu_summary(),
    }


@app.get("/node", dependencies=[Depends(require_auth)])
async def node():
    return await node_snapshot()

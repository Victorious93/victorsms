"""GPU-free smoke tests for shim.py (no Ollama, no Chatterbox needed). Run: python3 -m pytest pc/test_shim.py"""
import json
import os
import sys
import tempfile
from pathlib import Path

import httpx

TMP = Path(tempfile.mkdtemp())
os.environ.update(VSMS_TOKEN="t" * 43, VSMS_DATA_DIR=str(TMP), VSMS_OLLAMA_URL="http://ollama.test")
sys.path.insert(0, str(Path(__file__).parent))
import shim  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

c = TestClient(shim.app)
AUTH = {"Authorization": "Bearer " + "t" * 43}


def voice(vid, consent):
    d = TMP / "voices" / vid
    d.mkdir(parents=True, exist_ok=True)
    (d / "reference.wav").write_bytes(b"RIFF")
    if consent is not None:
        (d / "consent.json").write_text(json.dumps(consent))


def test_healthz_open():
    assert c.get("/healthz").json() == {"ok": True}


def test_auth_required():
    for path in ("/status",):
        assert c.get(path).status_code == 401
        assert c.get(path, headers={"Authorization": "Bearer wrong"}).status_code == 401
    assert c.post("/tts", json={"text": "hi", "voice": "x"}).status_code == 401
    assert c.post("/api/chat", json={"messages": []}).status_code == 401


def test_consent_gate(monkeypatch):
    monkeypatch.setattr(shim.tts, "synth", lambda text, ref: b"RIFFwav")
    voice("none", None)
    voice("bad", {"consent": True, "ownership": "consented", "recorded_at": "x"})  # no who/how
    voice("me", {"consent": True, "ownership": "own", "recorded_at": "2026-10-31"})
    assert c.post("/tts", headers=AUTH, json={"text": "hi", "voice": "none"}).status_code == 403
    assert c.post("/tts", headers=AUTH, json={"text": "hi", "voice": "bad"}).status_code == 403
    assert c.post("/tts", headers=AUTH, json={"text": "hi", "voice": "../etc"}).status_code == 400
    r = c.post("/tts", headers=AUTH, json={"text": "hi", "voice": "me"})
    assert r.status_code == 200 and r.headers["content-type"] == "audio/wav" and r.content == b"RIFFwav"
    assert c.get("/status", headers=AUTH).json()["voices"] == ["me"]


def test_chat_proxy_forces_model(monkeypatch):
    seen = {}

    async def fake_post(self, url, json=None, **kw):
        seen.update(url=url, body=json)
        return httpx.Response(200, json={"message": {"role": "assistant", "content": "yo"}})
    monkeypatch.setattr(httpx.AsyncClient, "post", fake_post)
    r = c.post("/api/chat", headers=AUTH, json={"model": "llama3.1", "stream": True, "messages": [{"role": "user", "content": "x"}]})
    assert r.json()["message"]["content"] == "yo"
    assert seen["url"] == "http://ollama.test/api/chat"
    assert seen["body"]["model"] == shim.DEFAULT_MODEL and seen["body"]["stream"] is False


def test_chat_rejects_bad_bodies():
    assert c.post("/api/chat", headers=AUTH, content=b"not json").status_code == 400
    assert c.post("/api/chat", headers=AUTH, json=["x"]).status_code == 400
    assert c.post("/api/chat", headers=AUTH, json={"model": "m"}).status_code == 400
    assert c.post("/api/chat", headers=AUTH, json={"messages": "hi"}).status_code == 400


def test_chat_llm_unreachable_is_502_without_echoing_the_prompt(monkeypatch):
    async def boom(self, url, json=None, **kw):
        raise httpx.ConnectError("secret-prompt-text")
    monkeypatch.setattr(httpx.AsyncClient, "post", boom)
    r = c.post("/api/chat", headers=AUTH, json={"messages": [{"role": "user", "content": "secret-prompt-text"}]})
    assert r.status_code == 502
    assert "secret-prompt-text" not in r.text


def test_chat_passes_upstream_status_through(monkeypatch):
    async def fake_post(self, url, json=None, **kw):
        return httpx.Response(404, json={"error": "model not found"})
    monkeypatch.setattr(httpx.AsyncClient, "post", fake_post)
    r = c.post("/api/chat", headers=AUTH, json={"messages": []})
    assert r.status_code == 404 and r.json() == {"error": "model not found"}


def test_chat_model_override_only_when_enabled(monkeypatch):
    seen = []

    async def fake_post(self, url, json=None, **kw):
        seen.append(json["model"])
        return httpx.Response(200, json={})
    monkeypatch.setattr(httpx.AsyncClient, "post", fake_post)
    body = {"model": "other:7b", "messages": []}
    monkeypatch.setattr(shim, "ALLOW_MODEL_OVERRIDE", True)
    c.post("/api/chat", headers=AUTH, json=body)
    c.post("/api/chat", headers=AUTH, json={"messages": []})  # no model asked: default is used even when overrides are on
    monkeypatch.setattr(shim, "ALLOW_MODEL_OVERRIDE", False)
    c.post("/api/chat", headers=AUTH, json=body)
    assert seen == ["other:7b", shim.DEFAULT_MODEL, shim.DEFAULT_MODEL]


def test_status_reports_llm_state(monkeypatch):
    async def down(self, url, **kw):
        raise httpx.ConnectError("down")
    monkeypatch.setattr(httpx.AsyncClient, "get", down)
    s = c.get("/status", headers=AUTH).json()
    assert s["ok"] is False and s["llm"]["reachable"] is False and s["llm"]["model_present"] is False

    async def up(self, url, **kw):
        return httpx.Response(200, json={"models": [{"name": shim.DEFAULT_MODEL + ":latest"}]})
    monkeypatch.setattr(httpx.AsyncClient, "get", up)
    s = c.get("/status", headers=AUTH).json()
    assert s["ok"] is True and s["llm"]["model_present"] is True

    async def other(self, url, **kw):
        return httpx.Response(200, json={"models": [{"name": "something-else:1b"}]})
    monkeypatch.setattr(httpx.AsyncClient, "get", other)
    s = c.get("/status", headers=AUTH).json()
    assert s["ok"] is True and s["llm"]["model_present"] is False


def test_tts_input_limits(monkeypatch):
    monkeypatch.setattr(shim.tts, "synth", lambda text, ref: b"RIFFwav")
    voice("lim", {"consent": True, "ownership": "own", "recorded_at": "2026-10-31"})
    assert c.post("/tts", headers=AUTH, content=b"nope").status_code == 400
    assert c.post("/tts", headers=AUTH, json={"text": "   ", "voice": "lim"}).status_code == 400
    assert c.post("/tts", headers=AUTH, json={"voice": "lim"}).status_code == 400
    assert c.post("/tts", headers=AUTH, json={"text": "x" * (shim.MAX_TEXT + 1), "voice": "lim"}).status_code == 400
    assert c.post("/tts", headers=AUTH, json={"text": "x" * shim.MAX_TEXT, "voice": "lim"}).status_code == 200


def test_tts_failure_names_the_type_only(monkeypatch):
    def boom(text, ref):
        raise RuntimeError("private words " + text)
    monkeypatch.setattr(shim.tts, "synth", boom)
    voice("fail", {"consent": True, "ownership": "own", "recorded_at": "2026-10-31"})
    r = c.post("/tts", headers=AUTH, json={"text": "private words", "voice": "fail"})
    assert r.status_code == 500 and "RuntimeError" in r.text and "private words" not in r.text
    assert shim.tts.error == "RuntimeError"
    monkeypatch.setattr(shim.tts, "synth", lambda text, ref: b"RIFFwav")
    assert c.post("/tts", headers=AUTH, json={"text": "ok", "voice": "fail"}).status_code == 200
    assert shim.tts.error is None


def test_malformed_consent_files_refuse_the_voice_and_do_not_break_status(monkeypatch):
    """A consent.json that is valid JSON but not an object must read as "no consent" (403), never a 500, and one such
    file must not take /status down for the other voices."""
    monkeypatch.setattr(shim.tts, "synth", lambda text, ref: b"RIFFwav")
    voice("ok-voice", {"consent": True, "ownership": "own", "recorded_at": "2026-10-31"})
    for vid, raw in (("m-list", "[]"), ("m-null", "null"), ("m-str", '"yes"'), ("m-num", "1"), ("m-true", "true")):
        d = TMP / "voices" / vid
        d.mkdir(parents=True, exist_ok=True)
        (d / "reference.wav").write_bytes(b"RIFF")
        (d / "consent.json").write_text(raw)
        r = c.post("/tts", headers=AUTH, json={"text": "hi", "voice": vid})
        assert r.status_code == 403, (vid, r.status_code)
    r = c.get("/status", headers=AUTH)
    assert r.status_code == 200
    assert "ok-voice" in r.json()["voices"]
    assert not any(v.startswith("m-") for v in r.json()["voices"])


def test_consent_values_must_have_the_right_types(monkeypatch):
    """consent must be the JSON boolean true, not a truthy string or number; recorded_at must be present."""
    monkeypatch.setattr(shim.tts, "synth", lambda text, ref: b"RIFFwav")
    cases = {
        "t-str": {"consent": "true", "ownership": "own", "recorded_at": "x"},
        "t-one": {"consent": 1, "ownership": "own", "recorded_at": "x"},
        "t-norec": {"consent": True, "ownership": "own"},
        "t-badown": {"consent": True, "ownership": "someone-else", "recorded_at": "x"},
        "t-listown": {"consent": True, "ownership": ["own"], "recorded_at": "x"},
        "t-emptyfrom": {"consent": True, "ownership": "consented", "recorded_at": "x", "consent_from": "", "consent_note": "n"},
    }
    for vid, consent in cases.items():
        voice(vid, consent)
        r = c.post("/tts", headers=AUTH, json={"text": "hi", "voice": vid})
        assert r.status_code == 403, (vid, r.status_code)
    assert not any(v.startswith("t-") for v in c.get("/status", headers=AUTH).json()["voices"])

def test_consent_metadata_rejects_truthy_nontext_and_blanks(monkeypatch):
    synth_calls = []
    monkeypatch.setattr(shim.tts, "synth", lambda *args: synth_calls.append(args) or b"RIFF")
    own = {"consent": True, "ownership": "own", "recorded_at": "2026-10-31"}
    given = {
        "consent": True, "ownership": "consented", "recorded_at": "2026-10-31T12:30:00+0000",
        "consent_from": "Test owner", "consent_note": "Synthetic test consent.",
    }
    voice("meta-own", own)
    voice("meta-given", given)
    for field in ("recorded_at", "consent_from", "consent_note"):
        for case, value in enumerate((True, 9, ["text"], {"label": "text"}, " \t ")):
            vid = f"meta-{field.replace('_', '-')}-{case}"
            voice(vid, {**(own if field == "recorded_at" else given), field: value})
            response = c.post("/tts", headers=AUTH, json={"text": "fixture", "voice": vid})
            assert response.status_code == 403, (field, case, response.status_code)
    response = c.get("/status", headers=AUTH)
    assert response.status_code == 200
    assert {v for v in response.json()["voices"] if v.startswith("meta-")} == {"meta-own", "meta-given"}
    assert not synth_calls


def test_draft_models_require_token():
    assert c.get("/v1/draft-models").status_code == 401
    assert c.post("/v1/draft-chat", json={}).status_code == 401


def test_switch_preserves_persona_and_rejects_removed_models(monkeypatch):
    monkeypatch.setattr(shim, "DRAFT_MODELS", {"small:1", "big:2", "gone:1"})
    installed = ["small:1", "private:1", "big:2", "small:1"]
    calls = []

    async def tags(self, url):
        assert url.endswith("/api/tags")
        return httpx.Response(200, json={"models": [{"name": x} for x in installed]})

    async def reply(self, url, json):
        calls.append(json)
        return httpx.Response(200, json={"model": json["model"], "message": {"content": "ok"}})

    monkeypatch.setattr(httpx.AsyncClient, "get", tags)
    monkeypatch.setattr(httpx.AsyncClient, "post", reply)
    assert c.get("/v1/draft-models", headers=AUTH).json() == {"models": ["big:2", "small:1"]}
    messages = [{"role": "system", "content": "test persona"}, {"role": "user", "content": "hi"}]

    def draft(name):
        return c.post("/v1/draft-chat", headers=AUTH,
                      json={"model": name, "messages": messages, "stream": True})

    for name in ("big:2", "small:1"):
        assert draft(name).json()["model"] == name
        assert calls[-1] == {"model": name, "messages": messages, "stream": False}
    installed.remove("big:2")
    assert draft("big:2").status_code == 409
    assert draft("private:1").status_code == 403
    assert draft([]).status_code == 403
    assert len(calls) == 2


def test_wrong_model_or_broken_catalog_fails_closed(monkeypatch):
    monkeypatch.setattr(shim, "DRAFT_MODELS", {"chosen"})
    async def tags(self, url):
        return httpx.Response(200, json={"models": [{"name": "chosen"}]})

    async def reply(self, url, json):
        return httpx.Response(200, json={"model": "other", "message": {"content": "secret"}})

    monkeypatch.setattr(httpx.AsyncClient, "get", tags)
    monkeypatch.setattr(httpx.AsyncClient, "post", reply)
    result = c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": []})
    assert result.status_code == 502 and "secret" not in result.text
    monkeypatch.setattr(httpx.AsyncClient, "get", lambda *args: tags_broken())

    async def tags_broken():
        return httpx.Response(200, json={"models": None})

    assert c.get("/v1/draft-models", headers=AUTH).status_code == 502

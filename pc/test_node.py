"""Tests for GET /node (victorlinux_node_v1) of shim.py. Run: python3 -m pytest pc/test_node.py"""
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


def tags(*names, code=200):
    async def get(self, url, **kw):
        return httpx.Response(code, json={"models": [{"name": n} for n in names]})
    return get


def down(self, url, **kw):
    raise httpx.ConnectError("refused")


def voice(vid, consent=True):
    d = TMP / "voices" / vid
    d.mkdir(parents=True, exist_ok=True)
    (d / "consent.json").write_text(json.dumps({"consent": consent, "ownership": "own", "recorded_at": "2026-12-01"}))
    (d / "reference.wav").write_bytes(b"RIFF")


def test_node_needs_the_token():
    assert c.get("/node").status_code == 401
    assert c.get("/node", headers={"Authorization": "Bearer wrong"}).status_code == 401


def test_node_reports_contract_and_capabilities(monkeypatch):
    monkeypatch.setattr(httpx.AsyncClient, "get", tags(shim.DEFAULT_MODEL))
    j = c.get("/node", headers=AUTH).json()
    assert j["contract"] == "victorlinux_node_v1"
    assert j["protocol"] == {"major": 1, "minor": 0}
    assert j["node"]["role"] == "victorlinux-pc" and j["node"]["name"]
    assert set(j["services"]) == {"llm", "tts", "embeddings"}
    assert j["services"]["llm"]["reachable"] is True
    assert j["services"]["llm"]["ready"] is True
    assert shim.DEFAULT_MODEL in j["services"]["llm"]["approved_models"]


def test_node_when_ollama_is_down(monkeypatch):
    monkeypatch.setattr(httpx.AsyncClient, "get", down)
    j = c.get("/node", headers=AUTH).json()
    llm = j["services"]["llm"]
    assert llm["reachable"] is False and llm["ready"] is False and llm["approved_models"] == []
    assert j["services"]["embeddings"]["ready"] is False


def test_node_counts_only_consented_voices_and_never_names_them(monkeypatch):
    monkeypatch.setattr(httpx.AsyncClient, "get", tags(shim.DEFAULT_MODEL))
    voice("secret-voice-label-a")
    voice("secret-voice-label-b", consent=False)
    r = c.get("/node", headers=AUTH)
    assert r.json()["services"]["tts"]["consented_voices"] == 1
    assert "secret-voice-label" not in r.text
    assert str(TMP) not in r.text and "t" * 43 not in r.text


def test_node_embeddings_follow_the_configured_installed_model(monkeypatch):
    monkeypatch.setattr(shim, "EMBED_MODEL", "nomic-embed-text")
    monkeypatch.setattr(httpx.AsyncClient, "get", tags(shim.DEFAULT_MODEL))
    e = c.get("/node", headers=AUTH).json()["services"]["embeddings"]
    assert e["enabled"] is True and e["model_installed"] is False and e["ready"] is False
    monkeypatch.setattr(httpx.AsyncClient, "get", tags(shim.DEFAULT_MODEL, "nomic-embed-text:latest"))
    e = c.get("/node", headers=AUTH).json()["services"]["embeddings"]
    assert e["ready"] is True and e["model"] == "nomic-embed-text"


def test_node_approved_models_are_only_the_allowlisted_installed_ones(monkeypatch):
    monkeypatch.setattr(shim, "DRAFT_MODELS", frozenset({"good:1", "missing:1"}))
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("good:1", "unapproved:9"))
    llm = c.get("/node", headers=AUTH).json()["services"]["llm"]
    assert llm["approved_models"] == ["good:1"] and llm["approved_count"] == 1


def test_gpu_is_not_checked_when_torch_is_not_loaded():
    sys.modules.pop("torch", None)
    assert shim._gpu_summary() == {"checked": False, "available": None, "backend": None}


def test_gpu_summary_detects_rocm_from_loaded_torch():
    import types
    fake = types.SimpleNamespace(cuda=types.SimpleNamespace(is_available=lambda: True),
                                 version=types.SimpleNamespace(hip="6.2"))
    old = sys.modules.get("torch")
    sys.modules["torch"] = fake
    try:
        assert shim._gpu_summary() == {"checked": True, "available": True, "backend": "rocm"}
    finally:
        if old is None:
            sys.modules.pop("torch", None)
        else:
            sys.modules["torch"] = old


def test_status_is_unchanged_and_still_works(monkeypatch):
    monkeypatch.setattr(httpx.AsyncClient, "get", tags(shim.DEFAULT_MODEL))
    j = c.get("/status", headers=AUTH).json()
    assert {"ok", "llm", "tts", "voices", "embeddings"} <= set(j)

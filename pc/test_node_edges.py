"""Edge cases of GET /node (victorlinux_node_v1) of shim.py. Tests only, no behaviour change.
Fake Ollama and fake torch; no real Ollama, GPU or phone. Run: python3 -m pytest pc/test_node_edges.py"""
import os
import subprocess
import sys
import tempfile
import types
from pathlib import Path

import httpx

TMP = Path(tempfile.mkdtemp())
os.environ.update(VSMS_TOKEN="t" * 43, VSMS_DATA_DIR=str(TMP), VSMS_OLLAMA_URL="http://ollama.test")
sys.path.insert(0, str(Path(__file__).parent))
import shim  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

c = TestClient(shim.app)
AUTH = {"Authorization": "Bearer " + "t" * 43}


def reply(code=200, body=None, raw=None):
    async def get(self, url, **kw):
        if raw is not None:
            return httpx.Response(code, content=raw)
        return httpx.Response(code, json=body)
    return get


def llm():
    return c.get("/node", headers=AUTH).json()["services"]["llm"]


def test_unreadable_ollama_answers_count_as_unreachable(monkeypatch):
    for get in (
        reply(500, {"models": []}),
        reply(200, {"models": "nope"}),
        reply(200, raw=b"not json"),
        reply(200, ["a", "list"]),
    ):
        monkeypatch.setattr(httpx.AsyncClient, "get", get)
        r = c.get("/node", headers=AUTH)
        assert r.status_code == 200
        s = r.json()["services"]["llm"]
        assert s["reachable"] is False and s["ready"] is False and s["approved_models"] == []


def test_model_rows_without_a_text_name_are_ignored(monkeypatch):
    monkeypatch.setattr(httpx.AsyncClient, "get", reply(200, {"models": [{"name": 5}, "x", None, {}, {"name": shim.DEFAULT_MODEL}]}))
    s = llm()
    assert s["reachable"] is True and s["default_model_present"] is True


def test_reachable_but_empty_is_not_ready(monkeypatch):
    monkeypatch.setattr(httpx.AsyncClient, "get", reply(200, {"models": []}))
    s = llm()
    assert s["reachable"] is True and s["ready"] is False and s["default_model_present"] is False


def test_ready_with_an_approved_model_even_when_default_is_missing(monkeypatch):
    monkeypatch.setattr(shim, "DRAFT_MODELS", frozenset({"other:1"}))
    monkeypatch.setattr(httpx.AsyncClient, "get", reply(200, {"models": [{"name": "other:1"}]}))
    s = llm()
    assert s["ready"] is True and s["default_model_present"] is False and s["approved_models"] == ["other:1"]


def test_latest_suffix_matches_only_a_bare_name():
    assert shim._installed(["m:latest"], "m") is True
    assert shim._installed(["m"], "m") is True
    assert shim._installed(["m:7b"], "m") is False
    assert shim._installed(["mm:latest"], "m") is False
    assert shim._installed([], "m") is False


def test_embeddings_disabled_or_invalid_name_is_off(monkeypatch):
    monkeypatch.setattr(httpx.AsyncClient, "get", reply(200, {"models": [{"name": "bad name"}, {"name": ""}]}))
    for name in ("", "bad name", "-lead"):
        monkeypatch.setattr(shim, "EMBED_MODEL", name)
        e = c.get("/node", headers=AUTH).json()["services"]["embeddings"]
        assert e == {"enabled": False, "model": None, "model_installed": False, "ready": False}


def test_embeddings_not_ready_when_ollama_is_down(monkeypatch):
    def down(self, url, **kw):
        raise httpx.ConnectError("refused")
    monkeypatch.setattr(shim, "EMBED_MODEL", "nomic-embed-text")
    monkeypatch.setattr(httpx.AsyncClient, "get", down)
    e = c.get("/node", headers=AUTH).json()["services"]["embeddings"]
    assert e["enabled"] is True and e["model_installed"] is False and e["ready"] is False


def _with_torch(fake):
    old = sys.modules.get("torch")
    sys.modules["torch"] = fake
    return old


def _restore(old):
    if old is None:
        sys.modules.pop("torch", None)
    else:
        sys.modules["torch"] = old


def test_gpu_summary_cuda_cpu_and_broken_torch():
    cuda = types.SimpleNamespace(cuda=types.SimpleNamespace(is_available=lambda: True), version=types.SimpleNamespace(hip=None))
    cpu = types.SimpleNamespace(cuda=types.SimpleNamespace(is_available=lambda: False), version=types.SimpleNamespace(hip=None))

    def boom():
        raise RuntimeError("driver at /secret/path")
    broken = types.SimpleNamespace(cuda=types.SimpleNamespace(is_available=boom))
    old = sys.modules.get("torch")
    try:
        sys.modules["torch"] = cuda
        assert shim._gpu_summary() == {"checked": True, "available": True, "backend": "cuda"}
        sys.modules["torch"] = cpu
        assert shim._gpu_summary() == {"checked": True, "available": False, "backend": "cpu"}
        sys.modules["torch"] = broken
        assert shim._gpu_summary() == {"checked": False, "available": None, "backend": None}
    finally:
        _restore(old)


def test_node_name_is_cleaned_and_capped():
    code = ("import shim;print(shim.NODE_NAME)")
    def name(value):
        env = dict(os.environ, VSMS_NODE_NAME=value)
        out = subprocess.run([sys.executable, "-c", code], cwd=Path(__file__).parent, env=env, capture_output=True, text=True, check=True)
        return out.stdout.strip()
    assert name("my pc/../x!") == "mypc..x"
    assert name("!!! ???") == "victorlinux-pc"
    assert name("a" * 100) == "a" * 64

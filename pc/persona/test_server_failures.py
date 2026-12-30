"""Failure and limit cases of the standalone draft endpoint, with a fake model loader (no torch, no llama_cpp).
Test only; no behaviour change. Pins: the exact 131072-byte body limit, a model that crashes or returns nothing
never leaks text or request content, the cache is dropped after a bad run, an unreadable library is a 503 that
hides the cause, adapter-style imports are not listed, and the activity marker is only written when VPE_ROOT is set."""
from collections import namedtuple
from types import SimpleNamespace

Item = namedtuple("Item", "tag kind allowed adapter")  # hashable, like the real registry item

import pytest

TOKEN = "t" * 40
DATA = {"model": "local:fake", "messages": [{"role": "system", "content": "SECRET-SYSTEM"},
                                             {"role": "user", "content": "SECRET-USER"}]}


@pytest.fixture
def env(tmp_path, monkeypatch):
    from fastapi.testclient import TestClient
    import shim
    from . import models, server
    monkeypatch.setenv("VSMS_TOKEN", TOKEN)
    monkeypatch.setattr(shim, "TOKEN", TOKEN)
    monkeypatch.setattr(server, "cache", {})
    monkeypatch.delenv("VPE_ROOT", raising=False)
    monkeypatch.delenv("VPE_LIBRARY", raising=False)
    item = Item("local:fake", "gguf", True, None)
    other = Item("local:adapter", "safetensors", True, "/x")
    monkeypatch.setattr(models, "registry", lambda _library: {"a": item, "b": other})
    monkeypatch.setenv("VPE_LIBRARY", str(tmp_path))
    client = TestClient(server.app, raise_server_exceptions=False)
    client.headers["Authorization"] = "Bearer " + TOKEN
    return SimpleNamespace(client=client, server=server, models=models, item=item, root=tmp_path, mp=monkeypatch)


def test_body_limit_is_exact(env):
    # exactly 131072 bytes passes the size check (then fails the shape check); one more byte is 413
    assert env.client.post("/v1/draft-chat", content=b"x" * 131072).status_code == 400
    assert env.client.post("/v1/draft-chat", content=b"x" * 131073).status_code == 413


def test_adapter_style_imports_are_not_listed_or_served(env):
    assert env.client.get("/v1/draft-models").json() == {"models": ["local:fake"]}
    bad = dict(DATA, model="local:adapter")
    result = env.client.post("/v1/draft-chat", json=bad)
    assert result.status_code == 409 and "SECRET" not in result.text


def test_crashing_model_is_503_without_leaking(env):
    def load(_item, _device):
        def chat(messages):
            raise RuntimeError("boom " + messages[1]["content"])
        return chat
    env.mp.setattr(env.models, "load_chat", load)
    result = env.client.post("/v1/draft-chat", json=DATA)
    assert result.status_code == 503 and result.json() == {"detail": "Draft model unavailable"}
    assert "SECRET" not in result.text and "boom" not in result.text


def test_loader_failure_is_503_and_nothing_is_cached(env):
    def load(_item, _device):
        raise OSError("/private/path/model.gguf missing")
    env.mp.setattr(env.models, "load_chat", load)
    result = env.client.post("/v1/draft-chat", json=DATA)
    assert result.status_code == 503 and "/private" not in result.text
    assert env.server.cache == {}


@pytest.mark.parametrize("answer", ["", None])
def test_empty_answer_is_409_and_cache_is_dropped(env, answer):
    env.mp.setattr(env.models, "load_chat", lambda _i, _d: (lambda _m: answer))
    result = env.client.post("/v1/draft-chat", json=DATA)
    assert result.status_code == 409 and result.json() == {"detail": "Model no longer available"}
    assert env.server.cache == {}


def test_good_answer_returns_only_model_and_text_and_is_cached(env):
    calls = []
    env.mp.setattr(env.models, "load_chat", lambda i, d: calls.append(d) or (lambda m: "ok"))
    first = env.client.post("/v1/draft-chat", json=DATA)
    second = env.client.post("/v1/draft-chat", json=DATA)
    assert first.json() == {"model": "local:fake", "message": {"content": "ok"}} == second.json()
    assert calls == ["cpu"]  # GGUF always runs on cpu, loaded once


def test_gguf_ignores_the_device_setting(env):
    env.mp.setenv("VPE_DEVICE", "cuda")
    seen = []
    env.mp.setattr(env.models, "load_chat", lambda i, d: seen.append(d) or (lambda m: "ok"))
    assert env.client.post("/v1/draft-chat", json=DATA).status_code == 200
    assert seen == ["cpu"]


def test_unreadable_library_is_503_that_hides_the_cause(env):
    def broken(_library):
        raise PermissionError("/home/owner/library denied")
    env.mp.setattr(env.models, "registry", broken)
    for result in (env.client.get("/v1/draft-models"), env.client.post("/v1/draft-chat", json=DATA)):
        assert result.status_code == 503 and "/home" not in result.text


def test_no_library_means_no_imports(env):
    env.mp.delenv("VPE_LIBRARY")
    assert env.client.get("/v1/draft-models").json() == {"models": []}
    assert env.client.post("/v1/draft-chat", json=DATA).status_code == 409


def test_activity_marker_only_with_root(env):
    env.mp.setattr(env.models, "load_chat", lambda i, d: (lambda m: "ok"))
    assert env.client.post("/v1/draft-chat", json=DATA).status_code == 200
    assert not (env.root / ".draft-activity").exists()
    env.mp.setenv("VPE_ROOT", str(env.root))
    assert env.client.post("/v1/draft-chat", json=DATA).status_code == 200
    assert (env.root / ".draft-activity").exists()
    assert "SECRET" not in (env.root / ".draft-activity").read_text()

"""Persona-switch leak checks for the optional draft endpoint (ROADMAP: persona-switch leak test).

Uses fake model loaders only: no torch, no weights, no network. It pins what `server.imported_draft`
guarantees when the owner switches between two approved models (two personas): each model call sees only
its own messages, the cache keeps one loaded model at a time, a switch back starts fresh, a revoked model is
never called, and error bodies never echo the request.
"""
from dataclasses import dataclass

import pytest

TOKEN = "t" * 40


@dataclass(frozen=True)
class Item:
    tag: str
    kind: str = "safetensors"


@pytest.fixture
def env(monkeypatch):
    from fastapi.testclient import TestClient
    monkeypatch.setenv("VSMS_TOKEN", TOKEN)
    monkeypatch.delenv("VPE_ROOT", raising=False)
    import shim
    from . import models, server
    monkeypatch.setattr(shim, "TOKEN", TOKEN)
    monkeypatch.setattr(server, "cache", {})
    approved = {"local:a": Item("local:a"), "local:b": Item("local:b")}
    monkeypatch.setattr(server, "approved_imports", lambda: dict(approved))
    seen = {}      # tag -> every message list that model was called with
    loads = []     # tags in the order models were loaded

    def load_chat(item, device):
        loads.append(item.tag)
        calls = seen.setdefault(item.tag, [])

        def chat(messages):
            calls.append(messages)
            return "reply from " + item.tag
        return chat

    monkeypatch.setattr(models, "load_chat", load_chat)
    client = TestClient(server.app)
    client.headers["Authorization"] = "Bearer " + TOKEN
    return client, server, approved, seen, loads


def ask(client, tag, secret):
    body = {"model": tag, "messages": [{"role": "system", "content": "persona " + secret},
                                       {"role": "user", "content": "text " + secret}]}
    return client.post("/v1/draft-chat", json=body)


def test_each_persona_sees_only_its_own_messages(env):
    client, _, _, seen, _ = env
    assert ask(client, "local:a", "SECRET-A").json()["message"]["content"] == "reply from local:a"
    assert ask(client, "local:b", "SECRET-B").json()["message"]["content"] == "reply from local:b"
    assert ask(client, "local:a", "SECRET-A2").status_code == 200
    assert "SECRET-A" not in repr(seen["local:b"]) and "SECRET-A2" not in repr(seen["local:b"])
    assert "SECRET-B" not in repr(seen["local:a"])


def test_cache_holds_one_model_and_a_switch_back_loads_fresh(env):
    client, server, _, seen, loads = env
    ask(client, "local:a", "one")
    ask(client, "local:a", "two")
    assert loads == ["local:a"]            # reused while the same persona stays selected
    ask(client, "local:b", "three")
    assert [k[0] for k in server.cache] == ["local:b"]   # A is no longer held
    ask(client, "local:a", "four")
    assert loads == ["local:a", "local:b", "local:a"]
    assert len(seen["local:a"]) == 3       # three calls, none of them carrying B's text
    assert "three" not in repr(seen["local:a"])


def test_revoked_persona_is_never_called_and_error_does_not_echo(env):
    client, _, approved, seen, loads = env
    ask(client, "local:a", "kept")
    del approved["local:b"]
    result = ask(client, "local:b", "SECRET-B")
    assert result.status_code == 409
    assert "SECRET-B" not in result.text
    assert "local:b" not in seen and "local:b" not in loads


def test_unknown_persona_tag_is_refused_without_loading(env):
    client, _, _, _, loads = env
    result = ask(client, "local:missing", "SECRET")
    assert result.status_code == 409 and "SECRET" not in result.text
    assert loads == []


def test_replies_keep_their_own_model_tag(env):
    client, *_ = env
    for tag in ("local:a", "local:b", "local:a"):
        assert ask(client, tag, "x").json()["model"] == tag

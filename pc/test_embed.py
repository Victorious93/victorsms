
"""Tests for the /embed endpoint of shim.py (no Ollama needed). Run: python3 -m pytest pc/test_embed.py"""
import json
import os
import sys
import tempfile
from pathlib import Path

import httpx

TMP = Path(tempfile.mkdtemp())
os.environ.update(VSMS_TOKEN="t" * 43, VSMS_DATA_DIR=str(TMP), VSMS_OLLAMA_URL="http://ollama.test")
os.environ.pop("VSMS_EMBED_MODEL", None)
sys.path.insert(0, str(Path(__file__).parent))
import shim  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

c = TestClient(shim.app)
AUTH = {"Authorization": "Bearer " + "t" * 43}
SECRET = "the private message text"


def tags(*names):
    async def get(self, url, **kw):
        return httpx.Response(200, json={"models": [{"name": n} for n in names]})
    return get


def embed_reply(vectors, status=200):
    async def post(self, url, json=None, **kw):
        embed_reply.seen = {"url": url, "body": json}
        return httpx.Response(status, json={"embeddings": vectors})
    return post


def enable(monkeypatch, model="nomic-embed-text"):
    monkeypatch.setattr(shim, "EMBED_MODEL", model)


def test_embed_needs_the_token():
    assert c.post("/embed", json={"texts": ["a"]}).status_code == 401
    assert c.post("/embed", headers={"Authorization": "Bearer wrong"}, json={"texts": ["a"]}).status_code == 401
    assert c.get("/embed/status").status_code == 401


def test_embed_is_off_until_the_pc_owner_configures_a_model(monkeypatch):
    monkeypatch.setattr(shim, "EMBED_MODEL", "")
    r = c.post("/embed", headers=AUTH, json={"texts": [SECRET]})
    assert r.status_code == 503
    assert SECRET not in r.text
    assert c.get("/embed/status", headers=AUTH).json() == {"enabled": False, "model": None, "model_installed": False}
    assert c.get("/status", headers=AUTH).json()["embeddings"] == {"enabled": False, "model": None}


def test_status_reports_embeddings_when_configured(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("nomic-embed-text:latest"))
    assert c.get("/embed/status", headers=AUTH).json() == {"enabled": True, "model": "nomic-embed-text", "model_installed": True}
    assert c.get("/status", headers=AUTH).json()["embeddings"] == {"enabled": True, "model": "nomic-embed-text"}
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("something-else"))
    assert c.get("/embed/status", headers=AUTH).json()["model_installed"] is False


def test_an_invalid_model_name_counts_as_not_configured(monkeypatch):
    monkeypatch.setattr(shim, "EMBED_MODEL", "bad model; rm -rf")
    assert c.post("/embed", headers=AUTH, json={"texts": ["a"]}).status_code == 503


def test_embed_proxies_to_local_ollama_with_the_configured_model(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("nomic-embed-text:latest"))
    monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply([[0.1] * 8, [0.2] * 8]))
    r = c.post("/embed", headers=AUTH, json={"texts": ["one", "two"], "model": "attacker-model"})
    assert r.status_code == 200
    assert r.json() == {"model": "nomic-embed-text", "embeddings": [[0.1] * 8, [0.2] * 8]}
    assert embed_reply.seen["url"] == "http://ollama.test/api/embed"
    assert embed_reply.seen["body"]["model"] == "nomic-embed-text"  # a model named by the caller is ignored
    assert embed_reply.seen["body"]["input"] == ["one", "two"]


def test_bad_requests_are_refused_before_ollama_is_called(monkeypatch):
    enable(monkeypatch)
    called = []

    async def post(self, url, json=None, **kw):
        called.append(url)
        return httpx.Response(200, json={"embeddings": []})
    monkeypatch.setattr(httpx.AsyncClient, "post", post)
    bad = [
        b"not json", json.dumps(["a"]).encode(), json.dumps({}).encode(), json.dumps({"texts": []}).encode(),
        json.dumps({"texts": "a"}).encode(), json.dumps({"texts": [1]}).encode(), json.dumps({"texts": ["  "]}).encode(),
        json.dumps({"texts": ["x" * 2001]}).encode(), json.dumps({"texts": ["a"] * 33}).encode(),
        json.dumps({"texts": ["y" * 2000] * 21}).encode(),
    ]
    for b in bad:
        r = c.post("/embed", headers=AUTH, content=b, headers_extra=None) if False else c.post("/embed", headers={**AUTH, "Content-Type": "application/json"}, content=b)
        assert r.status_code == 400, b[:40]
    big = json.dumps({"texts": ["z" * 1900] * 32, "pad": "p" * 300000}).encode()
    assert c.post("/embed", headers={**AUTH, "Content-Type": "application/json"}, content=big).status_code == 413
    assert called == []


def test_a_model_that_is_not_installed_is_reported_and_never_pulled(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("other-model"))
    called = []

    async def post(self, url, json=None, **kw):
        called.append(url)
        return httpx.Response(200, json={})
    monkeypatch.setattr(httpx.AsyncClient, "post", post)
    r = c.post("/embed", headers=AUTH, json={"texts": [SECRET]})
    assert r.status_code == 409 and called == [] and SECRET not in r.text


def test_ollama_failures_are_502_and_never_echo_the_text(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("nomic-embed-text"))

    async def boom(self, url, json=None, **kw):
        raise httpx.ConnectError(SECRET)
    monkeypatch.setattr(httpx.AsyncClient, "post", boom)
    r = c.post("/embed", headers=AUTH, json={"texts": [SECRET]})
    assert r.status_code == 502 and SECRET not in r.text

    monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply([], status=500))
    assert c.post("/embed", headers=AUTH, json={"texts": [SECRET]}).status_code == 502


def test_unusable_vectors_are_refused(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("nomic-embed-text"))
    cases = [
        ([[0.1] * 8], ["a", "b"]),                       # wrong count
        ([[0.1] * 8, [0.1] * 9], ["a", "b"]),            # different sizes
        ([[0.0] * 8], ["a"]),                            # all zeros
        ([[0.1] * 4], ["a"]),                            # too short
        ([["x"] * 8], ["a"]),                            # not numbers
        ([[True] * 8], ["a"]),                           # booleans
        ("nonsense", ["a"]),
    ]
    for vectors, texts in cases:
        monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply(vectors))
        assert c.post("/embed", headers=AUTH, json={"texts": texts}).status_code == 502, vectors


def test_non_finite_numbers_are_refused(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("nomic-embed-text"))

    async def post(self, url, json=None, **kw):
        return httpx.Response(200, content=b'{"embeddings": [[NaN, 0.1, 0.1, 0.1, 0.1, 0.1, 0.1, 0.1]]}', headers={"content-type": "application/json"})
    monkeypatch.setattr(httpx.AsyncClient, "post", post)
    assert c.post("/embed", headers=AUTH, json={"texts": ["a"]}).status_code == 502


def test_limits_are_inclusive_and_a_full_request_is_accepted(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("nomic-embed-text"))
    # 32 texts is the most allowed; 20 x 2000 chars = 40000 is exactly the total limit.
    monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply([[0.1] * 8] * 32))
    assert c.post("/embed", headers=AUTH, json={"texts": ["a"] * 32}).status_code == 200
    monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply([[0.1] * 8] * 20))
    assert c.post("/embed", headers=AUTH, json={"texts": ["y" * 2000] * 20}).status_code == 200
    monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply([[0.1] * 8]))
    assert c.post("/embed", headers=AUTH, json={"texts": ["x" * 2000]}).status_code == 200


def test_vector_length_limits_are_inclusive(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("nomic-embed-text"))
    monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply([[0.1] * 4096]))
    assert c.post("/embed", headers=AUTH, json={"texts": ["a"]}).status_code == 200
    monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply([[0.1] * 4097]))
    assert c.post("/embed", headers=AUTH, json={"texts": ["a"]}).status_code == 502
    monkeypatch.setattr(httpx.AsyncClient, "post", embed_reply([[0.1] * 7]))
    assert c.post("/embed", headers=AUTH, json={"texts": ["a"]}).status_code == 502


def test_unreadable_ollama_answers_are_502_and_never_echo_the_text(monkeypatch):
    enable(monkeypatch)
    monkeypatch.setattr(httpx.AsyncClient, "get", tags("nomic-embed-text"))
    answers = [
        httpx.Response(200, content=b"<html>" + SECRET.encode() + b"</html>"),   # not JSON
        httpx.Response(200, json={"other": []}),                                  # no embeddings key
        httpx.Response(200, json=[1, 2, 3]),                                      # not an object
        httpx.Response(200, json={"embeddings": None}),
    ]
    for answer in answers:
        async def post(self, url, json=None, _a=answer, **kw):
            return _a
        monkeypatch.setattr(httpx.AsyncClient, "post", post)
        r = c.post("/embed", headers=AUTH, json={"texts": [SECRET]})
        assert r.status_code == 502, answer.content[:30]
        assert SECRET not in r.text

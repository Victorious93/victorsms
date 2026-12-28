"""Shape checks for POST /v1/draft-chat. Every case is refused with 400 before any model is loaded, so this file
needs no torch. Test only; no behaviour change."""
import pytest

GOOD = [{"role": "system", "content": "s"}, {"role": "user", "content": "u"}]


@pytest.fixture
def client(tmp_path, monkeypatch):
    from fastapi.testclient import TestClient
    monkeypatch.setenv("VPE_ROOT", str(tmp_path))
    monkeypatch.setenv("VSMS_TOKEN", "t" * 40)
    import shim
    from . import server
    monkeypatch.setattr(shim, "TOKEN", "t" * 40)
    monkeypatch.setattr(server, "predict", lambda *_: pytest.fail("predict must not run for a bad request"))
    c = TestClient(server.app)
    c.headers["Authorization"] = "Bearer " + "t" * 40
    return c


@pytest.mark.parametrize("body", [
    {"model": "local:x", "messages": []},
    {"model": "local:x", "messages": GOOD[:1]},
    {"model": "local:x", "messages": GOOD + [GOOD[1]]},
    {"model": "local:x", "messages": GOOD[::-1]},
    {"model": "local:x", "messages": [GOOD[0], {"role": "assistant", "content": "u"}]},
    {"model": "local:x", "messages": [GOOD[0], {"role": "user", "content": "u", "name": "n"}]},
    {"model": "local:x", "messages": [GOOD[0], {"role": "user"}]},
    {"model": "local:x", "messages": [GOOD[0], {"role": "user", "content": 5}]},
    {"model": "local:x", "messages": [GOOD[0], {"role": "user", "content": None}]},
    {"model": "local:x", "messages": [GOOD[0], "user"]},
    {"model": "local:x", "messages": "hello"},
    {"model": "local:x", "messages": {"role": "system"}},
    {"model": 7, "messages": GOOD},
    {"model": None, "messages": GOOD},
    {"messages": GOOD},
    {"model": "local:x"},
    [],
    "text",
    None,
])
def test_wrong_shape_is_400(client, body):
    result = client.post("/v1/draft-chat", json=body)
    assert result.status_code == 400
    assert "Invalid draft request" in result.text


@pytest.mark.parametrize("raw", [b"", b"not json", b"{", b'{"model": "local:x", "messages": [}', b"\xff\xfe"])
def test_unparseable_body_is_400_with_fixed_message(client, raw):
    result = client.post("/v1/draft-chat", content=raw)
    assert result.status_code == 400
    assert result.json() == {"detail": "Invalid draft request"}


def test_deeply_nested_body_is_400(client):
    result = client.post("/v1/draft-chat", content=b"[" * 50000 + b"]" * 50000)
    assert result.status_code == 400


def test_error_body_never_echoes_private_text(client):
    body = {"model": "local:x", "messages": [{"role": "user", "content": "private-secret-text"}, GOOD[1]]}
    result = client.post("/v1/draft-chat", json=body)
    assert result.status_code == 400 and "private-secret-text" not in result.text


def test_size_limit_is_exact(client):
    # 131072 bytes is still read; one more is refused with 413 before parsing.
    assert client.post("/v1/draft-chat", content=b"x" * 131072).status_code == 400
    assert client.post("/v1/draft-chat", content=b"x" * 131073).status_code == 413

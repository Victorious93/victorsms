import json

import pytest


@pytest.fixture
def client(tmp_path, monkeypatch):
    from fastapi.testclient import TestClient
    monkeypatch.setenv("VPE_ROOT", str(tmp_path))
    monkeypatch.setenv("VSMS_TOKEN", "t" * 40)
    import shim
    from . import server
    monkeypatch.setattr(shim, "TOKEN", "t" * 40)
    return TestClient(server.app)


def test_authorization_and_rollback(client, tmp_path):
    assert client.get("/v1/draft-models").status_code == 401
    assert client.post("/v1/draft-chat").status_code == 401
    client.headers["Authorization"] = "Bearer " + "t" * 40
    assert client.get("/v1/draft-models").json() == {"models": []}
    pointer = tmp_path / "selection.json"
    pointer.write_text(json.dumps({"active": "a" * 32}))
    tag = client.get("/v1/draft-models").json()["models"][0]
    pointer.write_text(json.dumps({"active": None}))
    data = {"model": tag, "messages": [{"role": role, "content": "private"} for role in ("system", "user")]}
    result = client.post("/v1/draft-chat", json=data)
    assert result.status_code == 409 and "private" not in result.text
    assert client.post("/v1/draft-chat", json={}).status_code == 400
    assert client.post("/v1/draft-chat", content=b"x" * 131073).status_code == 413


def test_real_adapter_endpoint(client, tmp_path, monkeypatch):
    from types import SimpleNamespace
    from . import school
    from .test_school import tiny, examples, write
    from . import server
    monkeypatch.setattr(server, "cache", {})
    args = SimpleNamespace(base=tmp_path / "base", data=write(tmp_path / "pairs", examples()),
                           device="cpu", epochs=3, command="promote", reviewed=True)
    tiny(args.base)
    monkeypatch.setenv("VPE_BASE", str(args.base))
    args.version = school.fit(args, tmp_path)["version"]
    school.select(tmp_path, args)
    client.headers["Authorization"] = "Bearer " + "t" * 40
    tag = client.get("/v1/draft-models").json()["models"][0]
    data = {"model": tag, "messages": [{"role": "system", "content": school.SYSTEM},
                                        {"role": "user", "content": "free on day 2"}]}
    result = client.post("/v1/draft-chat", json=data)
    assert result.status_code == 200, result.text
    assert result.json()["model"] == tag and result.json()["message"]["content"]
    args.command = "rollback"
    school.select(tmp_path, args)
    assert client.post("/v1/draft-chat", json=data).status_code == 409


def test_imported_picker_requires_approval_and_honors_revocation(client, tmp_path, monkeypatch):
    from . import models, server
    from .test_school import tiny
    monkeypatch.setattr(server, "cache", {})
    monkeypatch.delenv("VPE_ROOT")
    monkeypatch.setenv("VPE_LIBRARY", str(tmp_path))
    monkeypatch.setenv("VPE_DEVICE", "cpu")
    path = tmp_path / "weights"
    tiny(path)
    item = models.inspect_model("small", path)
    models.update(tmp_path, item.name, item)
    client.headers["Authorization"] = "Bearer " + "t" * 40
    data = {"model": item.tag, "messages": [{"role": "system", "content": "system"},
                                           {"role": "user", "content": "free on day 2"}]}
    assert client.get("/v1/draft-models").json()["models"] == []
    assert client.post("/v1/draft-chat", json=data).status_code == 409
    models.update(tmp_path, item.name, allow=True, reviewed=True)
    assert client.get("/v1/draft-models").json()["models"] == [item.tag]
    result = client.post("/v1/draft-chat", json=data)
    assert result.status_code == 200 and result.json()["model"] == item.tag

    def revoke(_):
        models.update(tmp_path, item.name, allow=False)
        return "must be discarded"
    server.cache[(item.tag, models.registry(tmp_path)[item.name])] = revoke
    assert client.post("/v1/draft-chat", json=data).status_code == 409
    assert client.get("/v1/draft-models").json()["models"] == []

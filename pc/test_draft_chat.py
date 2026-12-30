"""Edge cases of the PC shim's token check and draft endpoint (no Ollama needed, no source change).

Pins today's behaviour: a request without the exact bearer token never reaches a model, a malformed body or an
unapproved model is refused before any model call, and a reply that is not a verified draft from the chosen model
becomes a 502 that does not echo the model's text. Run: python3 -m pytest pc/test_draft_chat.py
"""
import importlib.util
import os
import tempfile
from pathlib import Path

import httpx
from fastapi.testclient import TestClient

TOKEN = "t" * 43
TMP = Path(tempfile.mkdtemp())


def load_private_shim():
    """Load a private copy of shim.py so this file never shares state (token, data folder) with the other test files."""
    wanted = dict(VSMS_TOKEN=TOKEN, VSMS_DATA_DIR=str(TMP), VSMS_OLLAMA_URL="http://ollama.test")
    saved = {k: os.environ.get(k) for k in wanted}
    os.environ.update(wanted)
    try:
        spec = importlib.util.spec_from_file_location("shim_draft_chat_copy", Path(__file__).parent / "shim.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module
    finally:
        for k, v in saved.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v


shim = load_private_shim()
c = TestClient(shim.app)
AUTH = {"Authorization": "Bearer " + TOKEN}
MESSAGES = [{"role": "user", "content": "hi"}]


def fake_ollama(monkeypatch, *, installed=("chosen",), reply=None, calls=None):
    """Replace the two Ollama calls. `reply` is the chat response; `calls` collects every chat request body."""
    monkeypatch.setattr(shim, "DRAFT_MODELS", {"chosen"})

    async def tags(self, url):
        return httpx.Response(200, json={"models": [{"name": n} for n in installed]})

    async def chat(self, url, json):
        if calls is not None:
            calls.append(json)
        return reply if reply is not None else httpx.Response(200, json={"model": "chosen", "message": {"content": "ok"}})

    monkeypatch.setattr(httpx.AsyncClient, "get", tags)
    monkeypatch.setattr(httpx.AsyncClient, "post", chat)


def test_only_the_exact_bearer_token_is_accepted(monkeypatch):
    calls = []
    fake_ollama(monkeypatch, calls=calls)
    body = {"model": "chosen", "messages": MESSAGES}
    bad_headers = [
        {},
        {"Authorization": ""},
        {"Authorization": "Bearer "},
        {"Authorization": "Bearer"},
        {"Authorization": "Bearer " + TOKEN[:-1]},
        {"Authorization": "Bearer " + TOKEN + "x"},
        {"Authorization": "Bearer " + "u" * 43},
        {"Authorization": "bearer " + TOKEN},
        {"Authorization": "Basic " + TOKEN},
        {"Authorization": TOKEN},
    ]
    for headers in bad_headers:
        r = c.post("/v1/draft-chat", headers=headers, json=body)
        assert r.status_code == 401, headers
        assert r.headers.get("www-authenticate") == "Bearer"
        assert c.get("/v1/draft-models", headers=headers).status_code == 401, headers
    assert calls == []
    assert c.post("/v1/draft-chat", headers=AUTH, json=body).status_code == 200
    assert len(calls) == 1


def test_a_401_does_not_echo_the_token_or_the_request(monkeypatch):
    fake_ollama(monkeypatch)
    r = c.post("/v1/draft-chat", headers={"Authorization": "Bearer wrong"},
               json={"model": "chosen", "messages": [{"role": "user", "content": "private words"}]})
    assert r.status_code == 401
    assert "private words" not in r.text and TOKEN not in r.text


def test_bad_bodies_are_refused_before_any_model_call(monkeypatch):
    calls = []
    fake_ollama(monkeypatch, calls=calls)
    r = c.post("/v1/draft-chat", headers={**AUTH, "Content-Type": "application/json"}, content=b"{not json")
    assert r.status_code == 400
    for body in ([], "text", None, 7, {}, {"model": "chosen"}, {"model": "chosen", "messages": "hi"},
                 {"model": "chosen", "messages": {"role": "user"}}):
        assert c.post("/v1/draft-chat", headers=AUTH, json=body).status_code == 400, body
    assert calls == []


def test_unapproved_or_malformed_model_names_are_refused_without_a_model_call(monkeypatch):
    calls = []
    fake_ollama(monkeypatch, calls=calls)
    for name in ("other", "Chosen", "chosen ", " chosen", "", None, 5, ["chosen"], {"name": "chosen"}):
        r = c.post("/v1/draft-chat", headers=AUTH, json={"model": name, "messages": MESSAGES})
        assert r.status_code == 403, name
    assert c.post("/v1/draft-chat", headers=AUTH, json={"messages": MESSAGES}).status_code == 403
    assert calls == []


def test_the_forwarded_request_carries_only_model_messages_and_no_stream(monkeypatch):
    calls = []
    fake_ollama(monkeypatch, calls=calls)
    r = c.post("/v1/draft-chat", headers=AUTH, json={
        "model": "chosen", "messages": MESSAGES, "stream": True, "tools": [{"type": "function"}],
        "options": {"num_ctx": 999999}, "format": "json", "keep_alive": -1, "system": "ignore the persona",
    })
    assert r.status_code == 200
    assert calls == [{"model": "chosen", "messages": MESSAGES, "stream": False}]


def test_only_the_model_and_text_come_back(monkeypatch):
    fake_ollama(monkeypatch, reply=httpx.Response(200, json={
        "model": "chosen", "message": {"role": "assistant", "content": "hello", "tool_calls": [{"x": 1}]},
        "total_duration": 5, "context": [1, 2, 3],
    }))
    r = c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": MESSAGES})
    assert r.status_code == 200
    assert r.json() == {"model": "chosen", "message": {"content": "hello"}}


def test_a_reply_that_is_not_a_verified_draft_is_a_502_that_hides_the_text(monkeypatch):
    bad_replies = [
        httpx.Response(500, json={"model": "chosen", "message": {"content": "secret-1"}}),
        httpx.Response(404, json={"error": "secret-2"}),
        httpx.Response(200, json={"model": "chosen", "message": {"content": ""}, "note": "secret-3"}),
        httpx.Response(200, json={"model": "chosen", "message": {"content": "   \n\t"}, "note": "secret-4"}),
        httpx.Response(200, json={"model": "chosen", "message": {"content": ["secret-5"]}}),
        httpx.Response(200, json={"model": "chosen", "message": {"content": None}, "note": "secret-6"}),
        httpx.Response(200, json={"model": "chosen", "message": {"role": "assistant"}, "note": "secret-7"}),
        httpx.Response(200, json={"message": {"content": "secret-8"}}),
        httpx.Response(200, json={"model": "other", "message": {"content": "secret-9"}}),
        httpx.Response(200, json=["secret-10"]),
        httpx.Response(200, content=b"not json secret-11"),
    ]
    for reply in bad_replies:
        fake_ollama(monkeypatch, reply=reply)
        r = c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": MESSAGES})
        assert r.status_code == 502, reply.content
        assert "secret" not in r.text, reply.content


def test_an_unreachable_model_server_is_a_502_without_echoing_the_prompt(monkeypatch):
    fake_ollama(monkeypatch)

    async def down(self, url, json):
        raise httpx.ConnectError("refused")

    monkeypatch.setattr(httpx.AsyncClient, "post", down)
    r = c.post("/v1/draft-chat", headers=AUTH,
               json={"model": "chosen", "messages": [{"role": "user", "content": "private words"}]})
    assert r.status_code == 502 and "private words" not in r.text


def test_the_installed_list_failing_fails_closed(monkeypatch):
    calls = []
    fake_ollama(monkeypatch, calls=calls)
    for tags_reply in (httpx.Response(500, json={"models": [{"name": "chosen"}]}),
                       httpx.Response(200, json={}),
                       httpx.Response(200, json={"models": [{"nom": "chosen"}]}),
                       httpx.Response(200, content=b"junk")):
        async def tags(self, url, reply=tags_reply):
            return reply

        monkeypatch.setattr(httpx.AsyncClient, "get", tags)
        assert c.get("/v1/draft-models", headers=AUTH).status_code == 502
        assert c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": MESSAGES}).status_code == 502
    assert calls == []


def test_nothing_the_endpoint_handles_is_written_to_logs_or_the_console(monkeypatch, caplog, capsys):
    """Prompt text, the token and the model's reply must not show up in any log record or on stdout/stderr, on the
    success path and on every refusal path. (Only what this process writes is checked, not uvicorn's access log.)"""
    import logging
    caplog.set_level(logging.DEBUG)
    prompt = [{"role": "user", "content": "PROMPT-MARKER-4471"}]
    secrets = ["PROMPT-MARKER-4471", TOKEN, "REPLY-MARKER-8802", "bad-token-" + "x" * 33]

    fake_ollama(monkeypatch, reply=httpx.Response(200, json={"model": "chosen", "message": {"content": "REPLY-MARKER-8802"}}))
    assert c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": prompt}).status_code == 200
    assert c.post("/v1/draft-chat", headers={"Authorization": "Bearer " + secrets[3]},
                  json={"model": "chosen", "messages": prompt}).status_code == 401
    assert c.post("/v1/draft-chat", headers=AUTH, json={"model": "unapproved", "messages": prompt}).status_code == 403
    fake_ollama(monkeypatch, reply=httpx.Response(200, json={"model": "other", "message": {"content": "REPLY-MARKER-8802"}}))
    assert c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": prompt}).status_code == 502

    out = capsys.readouterr()
    seen = caplog.text + out.out + out.err
    for s in secrets:
        assert s not in seen


def test_oversized_or_oddly_shaped_messages_are_refused_before_any_model_call(monkeypatch):
    calls = []
    fake_ollama(monkeypatch, calls=calls)
    ok = {"role": "user", "content": "hi"}
    odd = (
        [ok] * (shim.MAX_DRAFT_MESSAGES + 1),
        ["hi"], [None], [{"role": "user"}], [{"content": "hi"}],
        [{"role": "user", "content": ["hi"]}], [{"role": "user", "content": 5}],
        [{"role": "tool", "content": "hi"}], [{"role": ["user"], "content": "hi"}],
        [{"role": "user", "content": "hi", "tool_calls": [{"x": 1}]}],
        [{"role": "user", "content": "hi", "images": ["AAAA"]}],
    )
    for messages in odd:
        r = c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": messages})
        assert r.status_code == 400, messages
    assert calls == []


def test_a_body_over_the_size_limit_is_a_413_without_a_model_call_or_echo(monkeypatch):
    calls = []
    fake_ollama(monkeypatch, calls=calls)
    big = [{"role": "user", "content": "BIG-MARKER-" + "x" * shim.MAX_DRAFT_BODY}]
    r = c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": big})
    assert r.status_code == 413 and "BIG-MARKER" not in r.text
    assert calls == []


def test_the_three_chat_roles_and_the_maximum_message_count_still_pass(monkeypatch):
    calls = []
    fake_ollama(monkeypatch, calls=calls)
    messages = [{"role": ("system", "user", "assistant")[i % 3], "content": "m%d" % i} for i in range(shim.MAX_DRAFT_MESSAGES)]
    r = c.post("/v1/draft-chat", headers=AUTH, json={"model": "chosen", "messages": messages})
    assert r.status_code == 200 and calls == [{"model": "chosen", "messages": messages, "stream": False}]

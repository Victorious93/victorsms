"""Checks for the adapter (`persona:`) path of the optional draft endpoint (ROADMAP: persona-switch leak test).

`server.predict` loads a trained adapter only with torch and peft. These tests put small fakes in their
place (`sys.modules`, plus fake `school.load` / `school.resolve`), so no torch, no weights and no network
are used. They pin what the endpoint does today, with no change to behaviour: only the current adapter can
be called, the cache holds one model and a switch to another model or back loads fresh, a changed selection
mid-draft returns no text, an empty or too-long result is refused, and error bodies never echo the request.
This is not a test of the real model: real adapter generation is still untested here.
"""
import sys
from dataclasses import dataclass
from types import ModuleType, SimpleNamespace

import pytest

TOKEN = "t" * 40
VERSION = "a" * 32
OTHER = "b" * 32


@dataclass(frozen=True)
class Item:
    tag: str
    kind: str = "safetensors"


class FakeOutput:
    def __init__(self, text):
        self.text = text

    def __getitem__(self, _key):
        return self.text


@pytest.fixture
def env(monkeypatch, tmp_path):
    from fastapi.testclient import TestClient
    monkeypatch.setenv("VSMS_TOKEN", TOKEN)
    monkeypatch.setenv("VPE_ROOT", str(tmp_path))
    monkeypatch.setenv("VPE_BASE", str(tmp_path))
    monkeypatch.delenv("VPE_LIBRARY", raising=False)
    import shim
    from . import models, school, server
    monkeypatch.setattr(shim, "TOKEN", TOKEN)
    monkeypatch.setattr(server, "cache", {})

    state = SimpleNamespace(active=VERSION, loads=[], prompts=[], generated="adapter reply",
                            ids=[1, 2, 3], max_positions=4096, on_generate=None)
    pointer = tmp_path / "selection.json"

    def select(version):
        state.active = version
        import json
        pointer.write_text(json.dumps({"active": version}))

    select(VERSION)

    class Tokenizer:
        eos_token_id = 0

        def apply_chat_template(self, messages, **_):
            state.prompts.append(messages)
            return list(state.ids)

        def decode(self, text, skip_special_tokens=True):
            return text

    class Peft:
        def __init__(self, model):
            self.model = model
            self.device = "cpu"
            self.config = SimpleNamespace(max_position_embeddings=state.max_positions)

        @staticmethod
        def from_pretrained(model, folder, local_files_only=False):
            assert local_files_only is True
            return Peft(model)

        def eval(self):
            return self

        def generate(self, **_):
            state.on_generate and state.on_generate()
            return FakeOutput(state.generated)

    class NoGrad:
        def __enter__(self):
            return self

        def __exit__(self, *_):
            return False

    torch = ModuleType("torch")
    torch.no_grad = NoGrad
    torch.tensor = lambda value, device=None: value
    torch.ones = lambda shape, device=None, dtype=None: [1]
    torch.long = "long"
    peft = ModuleType("peft")
    peft.PeftModel = Peft
    monkeypatch.setitem(sys.modules, "torch", torch)
    monkeypatch.setitem(sys.modules, "peft", peft)

    def fake_load(base, device):
        state.loads.append("adapter-base")
        return Tokenizer(), object()

    monkeypatch.setattr(school, "load", fake_load)
    monkeypatch.setattr(school, "resolve", lambda root, version, base: (tmp_path / version, {}))
    approved = {"local:a": Item("local:a")}
    monkeypatch.setattr(server, "approved_imports", lambda: dict(approved))
    seen = []

    def load_chat(item, device):
        state.loads.append(item.tag)

        def chat(messages):
            seen.append(messages)
            return "reply from " + item.tag
        return chat

    monkeypatch.setattr(models, "load_chat", load_chat)
    client = TestClient(server.app)
    client.headers["Authorization"] = "Bearer " + TOKEN
    return client, server, state, select, seen


def ask(client, tag, secret):
    body = {"model": tag, "messages": [{"role": "system", "content": "persona " + secret},
                                       {"role": "user", "content": "text " + secret}]}
    return client.post("/v1/draft-chat", json=body)


def test_current_adapter_answers_and_sees_only_its_own_messages(env):
    client, _, state, _, _ = env
    first = ask(client, "persona:" + VERSION, "SECRET-ONE")
    assert first.status_code == 200
    assert first.json() == {"model": "persona:" + VERSION, "message": {"content": "adapter reply"}}
    assert ask(client, "persona:" + VERSION, "SECRET-TWO").status_code == 200
    assert len(state.prompts) == 2
    assert "SECRET-ONE" not in repr(state.prompts[1])
    assert "SECRET-TWO" not in repr(state.prompts[0])
    assert state.loads == ["adapter-base"]     # one load, reused while the selection stays the same


@pytest.mark.parametrize("tag", ["persona:" + OTHER, "persona:", "persona:../x"])
def test_only_the_current_adapter_can_be_called(env, tag):
    client, _, state, _, _ = env
    result = ask(client, tag, "SECRET")
    assert result.status_code == 409
    assert "SECRET" not in result.text
    assert state.loads == [] and state.prompts == []


def test_no_selected_adapter_means_nothing_is_loaded(env):
    client, _, state, select, _ = env
    select(None)
    result = ask(client, "persona:" + VERSION, "SECRET")
    assert result.status_code == 409 and "SECRET" not in result.text
    assert state.loads == [] and state.prompts == []


def test_switching_to_an_imported_model_and_back_loads_fresh(env):
    client, server, state, _, seen = env
    ask(client, "persona:" + VERSION, "SECRET-ADAPTER")
    assert [k for k in server.cache] == ["persona:" + VERSION]
    assert ask(client, "local:a", "SECRET-LOCAL").json()["message"]["content"] == "reply from local:a"
    assert [k[0] for k in server.cache] == ["local:a"]       # the adapter is no longer held
    ask(client, "persona:" + VERSION, "SECRET-ADAPTER-2")
    assert state.loads == ["adapter-base", "local:a", "adapter-base"]
    assert "SECRET-ADAPTER" not in repr(seen)                # the imported model never saw adapter text
    assert "SECRET-LOCAL" not in repr(state.prompts)         # the adapter never saw imported-model text


def test_a_selection_change_while_drafting_returns_no_text(env):
    client, _, state, select, _ = env
    state.on_generate = lambda: select(OTHER)
    result = ask(client, "persona:" + VERSION, "SECRET")
    assert result.status_code == 409
    assert "adapter reply" not in result.text and "SECRET" not in result.text


def test_a_rollback_loads_the_old_adapter_again(env):
    client, server, state, select, _ = env
    ask(client, "persona:" + VERSION, "one")
    select(OTHER)
    assert ask(client, "persona:" + VERSION, "SECRET").status_code == 409
    assert ask(client, "persona:" + OTHER, "two").status_code == 200
    select(VERSION)
    assert ask(client, "persona:" + VERSION, "three").status_code == 200
    assert state.loads == ["adapter-base"] * 3               # each selection started from a fresh load
    assert list(server.cache) == ["persona:" + VERSION]


def test_empty_output_is_refused(env):
    client, _, state, _, _ = env
    state.generated = ""
    result = ask(client, "persona:" + VERSION, "SECRET")
    assert result.status_code == 409 and "SECRET" not in result.text


def test_a_too_long_prompt_is_refused_before_generating(env):
    client, _, state, _, _ = env
    state.ids = list(range(4096 - 96 + 1))
    state.on_generate = lambda: pytest.fail("generate must not run")
    result = ask(client, "persona:" + VERSION, "SECRET")
    assert result.status_code == 413 and "SECRET" not in result.text


def test_a_prompt_that_just_fits_is_answered(env):
    client, _, state, _, _ = env
    state.ids = list(range(4096 - 96))
    assert ask(client, "persona:" + VERSION, "x").status_code == 200


def test_a_failing_load_returns_a_generic_error(env, monkeypatch):
    client, _, _, _, _ = env
    from . import school

    def boom(base, device):
        raise RuntimeError("SECRET path /private/weights")

    monkeypatch.setattr(school, "load", boom)
    result = ask(client, "persona:" + VERSION, "SECRET")
    assert result.status_code == 503
    assert "SECRET" not in result.text and "/private" not in result.text

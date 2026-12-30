"""How the PC shim reads VSMS_DRAFT_MODELS (no Ollama needed, no source change).

Pins today's behaviour: the owner's list is split on commas, spaces around a name are dropped, blank entries and
names longer than 200 characters are ignored, and with no setting only the default model is approved. An empty
or blank setting approves nothing, so no model can be chosen for drafts. Run: python3 -m pytest pc/test_draft_models_env.py
"""
import importlib.util
import os
import tempfile
from pathlib import Path

import pytest

TOKEN = "t" * 43
TMP = Path(tempfile.mkdtemp())


def load_shim(draft_models):
    """Load a private copy of shim.py with the given VSMS_DRAFT_MODELS (None = unset)."""
    wanted = dict(VSMS_TOKEN=TOKEN, VSMS_DATA_DIR=str(TMP), VSMS_OLLAMA_URL="http://ollama.test")
    keys = list(wanted) + ["VSMS_DRAFT_MODELS"]
    saved = {k: os.environ.get(k) for k in keys}
    os.environ.update(wanted)
    os.environ.pop("VSMS_DRAFT_MODELS", None)
    if draft_models is not None:
        os.environ["VSMS_DRAFT_MODELS"] = draft_models
    try:
        spec = importlib.util.spec_from_file_location("shim_draft_env_copy", Path(__file__).parent / "shim.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module
    finally:
        for k, v in saved.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v


def test_unset_approves_only_the_default_model():
    shim = load_shim(None)
    assert shim.DRAFT_MODELS == frozenset({shim.DEFAULT_MODEL})


def test_names_are_split_on_commas_and_trimmed():
    shim = load_shim(" qwen2.5:1.5b ,qwen2.5:7b,  llama3:8b")
    assert shim.DRAFT_MODELS == frozenset({"qwen2.5:1.5b", "qwen2.5:7b", "llama3:8b"})


def test_duplicates_collapse_and_names_stay_exact():
    shim = load_shim("a:1,a:1,A:1,a")
    assert shim.DRAFT_MODELS == frozenset({"a:1", "A:1", "a"})


@pytest.mark.parametrize("setting", ["", "   ", ",", " , ,, "])
def test_blank_settings_approve_nothing(setting):
    assert load_shim(setting).DRAFT_MODELS == frozenset()


def test_over_long_names_are_dropped_and_the_limit_is_200():
    ok, too_long = "m" * 200, "m" * 201
    shim = load_shim(f"{too_long},good:1,{ok}")
    assert shim.DRAFT_MODELS == frozenset({"good:1", ok})

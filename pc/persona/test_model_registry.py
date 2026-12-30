"""Owner model registry rules, checked with fake GGUF files only (ROADMAP: model registry safety).

A GGUF here is just a header: the magic, a version, and a non-zero tensor count, then padding. No torch, no
safetensors, no llama_cpp and no network are needed, so this runs anywhere. It pins what `models.inspect_model`
and `models.update` promise before any model is ever loaded: strict names, header checks, a new name for every
registration, review before a model may be served, a re-check of the file on allow, and a private folder.
"""
import json
import os
import stat

import pytest

from . import models


def gguf(path, *, magic=b"GGUF", version=3, tensors=1, pad=64):
    path.write_bytes(magic + version.to_bytes(4, "little") + tensors.to_bytes(8, "little") + b"\0" * pad)
    return path


def root(tmp_path):
    folder = tmp_path / "library"
    folder.mkdir(mode=0o700)
    return folder


def test_valid_gguf_is_registered_off_and_tagged_by_its_digest(tmp_path):
    item = models.inspect_model("tiny", gguf(tmp_path / "a.gguf"))
    assert item.kind == "gguf" and not item.allowed and not item.trainable
    assert item.adapter is None and item.adapter_digest is None
    assert item.tag == f"local:tiny:{item.digest[:16]}" and len(item.digest) == 64
    assert item.size_mib == 1 and item.weights_mib("cpu") == item.size_mib == item.weights_mib("gpu")
    summary = item.summary()
    assert summary["allowed"] is False and summary["trainable"] is False
    assert summary["base_fingerprint"] == item.digest


@pytest.mark.parametrize("name", ["", "-lead", "_lead", "has space", "dot.name", "slash/name", "x" * 49, "naïve"])
def test_bad_model_names_are_refused(tmp_path, name):
    with pytest.raises(ValueError, match="Invalid model name"):
        models.inspect_model(name, gguf(tmp_path / "a.gguf"))


def test_a_name_of_exactly_48_characters_is_accepted(tmp_path):
    assert models.inspect_model("a" * 48, gguf(tmp_path / "a.gguf")).name == "a" * 48


@pytest.mark.parametrize("bad", [
    dict(magic=b"GGML"), dict(version=1), dict(version=4), dict(tensors=0)])
def test_bad_gguf_headers_are_refused(tmp_path, bad):
    with pytest.raises(ValueError, match="Invalid GGUF header"):
        models.inspect_model("bad", gguf(tmp_path / "bad.gguf", **bad))


def test_a_truncated_file_is_refused(tmp_path):
    path = tmp_path / "short.gguf"
    path.write_bytes(b"GGUF\x03\x00")
    with pytest.raises(ValueError, match="Invalid GGUF header"):
        models.inspect_model("short", path)


def test_a_single_file_must_be_a_gguf_and_takes_no_adapter_or_expected_base(tmp_path):
    other = tmp_path / "weights.bin"
    other.write_bytes(b"GGUF" + b"\0" * 32)
    with pytest.raises(ValueError, match="single GGUF"):
        models.inspect_model("x", other)
    good = gguf(tmp_path / "a.gguf")
    with pytest.raises(ValueError, match="single GGUF"):
        models.inspect_model("x", good, adapter=tmp_path)
    with pytest.raises(ValueError, match="single GGUF"):
        models.inspect_model("x", good, expected_base="0" * 64)


def test_a_missing_path_is_an_error_and_a_symlink_is_resolved(tmp_path):
    with pytest.raises(FileNotFoundError):
        models.inspect_model("gone", tmp_path / "nope.gguf")
    real = gguf(tmp_path / "real.gguf")
    link = tmp_path / "link.gguf"
    link.symlink_to(real)
    assert models.inspect_model("linked", link).path == str(real.resolve())


def test_the_same_bytes_give_the_same_digest_and_a_changed_byte_does_not(tmp_path):
    a = models.inspect_model("a", gguf(tmp_path / "a.gguf"))
    b = models.inspect_model("b", gguf(tmp_path / "b.gguf"))
    c = models.inspect_model("c", gguf(tmp_path / "c.gguf", pad=65))
    assert a.digest == b.digest != c.digest


def test_registration_needs_a_new_name_and_an_off_model(tmp_path):
    folder = root(tmp_path)
    item = models.inspect_model("tiny", gguf(tmp_path / "a.gguf"))
    models.update(folder, "tiny", item)
    with pytest.raises(ValueError, match="new model name"):
        models.update(folder, "tiny", item)
    with pytest.raises(ValueError, match="new model name"):
        models.update(folder, "other", item)  # name must match the model
    on = models.Model(**{**item.__dict__, "name": "on", "allowed": True})
    with pytest.raises(ValueError, match="new model name"):
        models.update(folder, "on", on)  # a model cannot arrive already allowed
    assert list(models.registry(folder)) == ["tiny"]


def test_a_model_is_served_only_after_review_and_the_file_is_rechecked_on_allow(tmp_path):
    folder = root(tmp_path)
    path = gguf(tmp_path / "a.gguf")
    models.update(folder, "tiny", models.inspect_model("tiny", path))
    with pytest.raises(ValueError, match="Review first"):
        models.update(folder, "tiny", allow=True)
    assert not models.registry(folder)["tiny"].allowed
    path.write_bytes(path.read_bytes() + b"x")
    with pytest.raises(ValueError, match="changed"):
        models.update(folder, "tiny", allow=True, reviewed=True)
    assert not models.registry(folder)["tiny"].allowed
    path.write_bytes(path.read_bytes()[:-1])
    models.update(folder, "tiny", allow=True, reviewed=True)
    assert models.registry(folder)["tiny"].allowed
    path.write_bytes(path.read_bytes() + b"x")
    models.update(folder, "tiny", allow=False)  # turning a model off never needs the file
    assert not models.registry(folder)["tiny"].allowed


def test_an_unknown_name_cannot_be_allowed_disallowed_or_removed(tmp_path):
    folder = root(tmp_path)
    for kwargs in (dict(allow=True, reviewed=True), dict(allow=False), dict()):
        with pytest.raises(ValueError, match="Unknown model"):
            models.update(folder, "ghost", **kwargs)


def test_removing_a_model_never_deletes_its_file(tmp_path):
    folder = root(tmp_path)
    path = gguf(tmp_path / "a.gguf")
    models.update(folder, "tiny", models.inspect_model("tiny", path))
    models.update(folder, "tiny")
    assert models.registry(folder) == {} and path.exists()


def test_the_library_folder_must_be_private(tmp_path):
    folder = tmp_path / "open"
    folder.mkdir(mode=0o755)
    os.chmod(folder, 0o755)
    item = models.inspect_model("tiny", gguf(tmp_path / "a.gguf"))
    with pytest.raises(ValueError, match="mode 700"):
        models.update(folder, "tiny", item)
    assert not (folder / "models.json").exists()


def test_a_new_library_folder_is_created_private_and_the_registry_round_trips(tmp_path):
    folder = tmp_path / "fresh" / "library"
    item = models.inspect_model("tiny", gguf(tmp_path / "a.gguf"))
    models.update(folder, "tiny", item)
    assert stat.S_IMODE(folder.stat().st_mode) & 0o077 == 0
    assert models.registry(folder) == {"tiny": item}
    rows = json.loads((folder / "models.json").read_text())
    assert [r["name"] for r in rows] == ["tiny"] and rows[0]["allowed"] is False
    assert not [p for p in folder.iterdir() if p.name not in ("models.json", ".lock")]


def test_registering_a_second_model_keeps_the_first_and_its_allowed_flag(tmp_path):
    folder = root(tmp_path)
    models.update(folder, "one", models.inspect_model("one", gguf(tmp_path / "a.gguf")))
    models.update(folder, "one", allow=True, reviewed=True)
    models.update(folder, "two", models.inspect_model("two", gguf(tmp_path / "b.gguf", pad=80)))
    got = models.registry(folder)
    assert list(got) == ["one", "two"] and got["one"].allowed and not got["two"].allowed

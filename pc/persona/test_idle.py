import fcntl
import json
from types import SimpleNamespace

import pytest

from . import idle, school
from .test_school import examples, tiny, write


@pytest.fixture
def job(tmp_path, monkeypatch):
    monkeypatch.setattr(idle, "idle_seconds", lambda: 1200)
    data = write(tmp_path / "pairs", examples())
    data.chmod(0o600)
    base = tmp_path / "base"
    base.mkdir()
    return SimpleNamespace(root=tmp_path, base=base, data=data, device="cpu", epochs=1,
                           min_train=6, min_exam=2, seconds=900)


@pytest.mark.parametrize("props,seconds", [
    ("Sessions=4\nIdleHint=yes\nIdleSinceHintMonotonic=1000000", 999),
    ("Sessions=4\nIdleHint=no\nIdleSinceHintMonotonic=1000000", 0),
    ("Sessions=\nIdleHint=yes\nIdleSinceHintMonotonic=1000000", None),
    ("Sessions=4\nIdleHint=yes\nIdleSinceHintMonotonic=0", None),
    ("Sessions=4\nIdleHint=yes\nIdleSinceHintMonotonic=invalid", None),
])
def test_logind(props, seconds, monkeypatch):
    monkeypatch.setattr(idle.subprocess, "run", lambda *a, **k: SimpleNamespace(stdout=props))
    monkeypatch.setattr(idle.time, "monotonic", lambda: 1000)
    assert idle.idle_seconds() == seconds


@pytest.mark.parametrize("age,reason", [(None, "idle_unknown"), (899, "user_active")])
def test_fail_closed(job, monkeypatch, age, reason):
    monkeypatch.setattr(idle, "idle_seconds", lambda: age)
    with pytest.raises(idle.Deferred, match=reason):
        idle.attempt(job)


def test_activity_and_exclusion(job):
    with (job.root / ".idle.lock").open("a") as handle:
        fcntl.flock(handle, fcntl.LOCK_EX)
        with pytest.raises(idle.Deferred, match="worker_busy"):
            idle.attempt(job)
    marker = job.root / ".draft-activity"
    with marker.open("a") as handle:
        fcntl.flock(handle, fcntl.LOCK_SH)
        with pytest.raises(idle.Deferred, match="draft_running"):
            idle.attempt(job)
    with pytest.raises(idle.Deferred, match="recent_draft"):
        idle.attempt(job)


def test_imported_model_activity(job, monkeypatch):
    monkeypatch.setenv("VSMS_TOKEN", "t" * 40)
    monkeypatch.setenv("VPE_ROOT", str(job.root))
    from . import server

    def imported(tag, messages):
        with pytest.raises(idle.Deferred, match="draft_running"):
            idle.attempt(job)
        return "ok"

    monkeypatch.setattr(server, "imported_draft", imported)
    assert server.predict("local:example", []) == "ok"
    with pytest.raises(idle.Deferred, match="recent_draft"):
        idle.attempt(job)


def test_dataset_rules(job):
    job.data.chmod(0o644)
    with pytest.raises(ValueError, match="private"):
        idle.attempt(job)
    job.data.chmod(0o600)
    job.min_exam = 3
    with pytest.raises(idle.Deferred, match="insufficient_examples"):
        idle.attempt(job)
    rows = examples()
    rows[0]["approved"] = False
    write(job.data, rows)
    with pytest.raises(ValueError, match="unapproved"):
        idle.attempt(job)


def test_modified_export_aborts(job, monkeypatch):
    def fit(*args, guard, **kwargs):
        job.data.write_text("")
        guard()

    monkeypatch.setattr(school, "fit", fit)
    with pytest.raises(idle.Deferred, match="dataset_changed"):
        idle.attempt(job)


def test_real_idle_fit_aborts_on_return_and_never_promotes(job, monkeypatch):
    tiny(job.base)
    pointer = job.root / "selection.json"
    pointer.write_text(json.dumps({"active": None, "history": []}))
    original = pointer.read_bytes()
    with monkeypatch.context() as m:
        checks = iter([1200, 1200, 0])
        m.setattr(idle, "idle_seconds", lambda: next(checks, 0))
        with pytest.raises(idle.Deferred, match="user_active"):
            idle.attempt(job)
    assert not list(idle.reports(job.root))
    result = idle.attempt(job)
    assert result["status"] == "review_required"
    assert idle.status(job.root)["versions_newest_first"][0]["version"] == result["version"]
    assert "sure see you" not in json.dumps(result)
    with pytest.raises(idle.Deferred, match="already_trained"):
        idle.attempt(job)
    assert pointer.read_bytes() == original

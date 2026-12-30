"""Edge cases of the model comparison rules. Fake metrics and fake answers only: no torch, no model files."""
import json
from types import SimpleNamespace

import pytest

from . import advisor, models


def config(**options):
    return SimpleNamespace(**(dict(task="draft", device="cpu", max_ms=None, ram_mib=None,
                                  vram_mib=None, limit=5, data=None, names=["a", "b"]) | options))


def row(median=5, rss=10):
    return dict(median_ms=median, worst_ms=median + 1, peak_rss_mib=rss)


def test_skipped_model_blocks_a_recommendation_even_when_the_other_is_perfect():
    reports = {"good": row(), "broken": {"skipped": "Estimated weights alone exceed the requested budget"}}
    scores = {"good": advisor.Counter("aaa"), "broken": advisor.Counter()}
    result = advisor.rank(reports, scores, 3, config())
    assert result["complete"] is False and result["recommended"] == []
    assert "Incomplete" in result["reason"] and result["activated"] is False
    assert "blockers" not in reports["broken"]


def test_partly_rated_model_is_not_complete_and_cannot_win():
    reports = {"a": row(), "b": row()}
    scores = {"a": advisor.Counter("aaa"), "b": advisor.Counter("aa")}
    result = advisor.rank(reports, scores, 3, config())
    assert result["recommended"] == [] and result["complete"] is False
    assert "Need at least three fully rated cases" in reports["b"]["blockers"]


def test_fewer_than_three_cases_never_qualify():
    reports = {"a": row()}
    result = advisor.rank(reports, {"a": advisor.Counter("aa")}, 2, config())
    assert result["recommended"] == [] and reports["a"]["blockers"] == ["Need at least three fully rated cases"]


def test_exactly_half_accepted_is_not_enough_and_more_than_half_is():
    reports = {"half": row(), "most": row()}
    scores = {"half": advisor.Counter("aaee"), "most": advisor.Counter("aaae")}
    result = advisor.rank(reports, scores, 4, config())
    assert "At most half accepted as written" in reports["half"]["blockers"]
    assert result["recommended"] == ["most"] and result["activated"] is False


def test_one_qualifying_model_among_several_is_reported_as_the_only_one():
    reports = {"a": row(), "b": row()}
    scores = {"a": advisor.Counter("aaa"), "b": advisor.Counter("aaa")}
    result = advisor.rank(reports, scores, 3, config(max_ms=5))
    assert reports["a"]["blockers"] == ["Reply exceeded time budget"] == reports["b"]["blockers"]
    assert result["recommended"] == []
    reports["a"]["worst_ms"] = 3
    scores = {"a": advisor.Counter("aaa"), "b": advisor.Counter("aaa")}
    result = advisor.rank(reports, scores, 3, config(max_ms=5))
    assert result["recommended"] == ["a"] and result["reason"] == "Only one model qualified."


def test_missing_gpu_figure_cannot_trip_the_gpu_budget_and_blockers_are_listed_separately():
    metrics = row(rss=50)
    result = advisor.rank({"m": metrics}, {"m": advisor.Counter("aau")}, 3,
                          config(device="cuda", vram_mib=1, ram_mib=10))
    assert result["recommended"] == []
    assert metrics["blockers"] == ["Owner flagged an unsafe output", "Process exceeded RAM budget"]


def test_empty_comparison_is_incomplete_not_a_winner():
    result = advisor.rank({}, {}, 3, config())
    assert result["complete"] is False and result["recommended"] == [] and result["activated"] is False


def test_review_quit_stops_without_scores_or_recommendation(capsys):
    with pytest.raises(SystemExit, match="No recommendation or activation"):
        advisor.review([("incoming", None)], {"m1": ["x"], "m2": ["y"]}, lambda _: "q")
    assert "m1" not in capsys.readouterr().out


def test_review_asks_again_after_an_unknown_answer_and_counts_only_valid_ones():
    replies = iter(["", "yes", " A ", "r"])
    asked = []

    def ask(prompt):
        asked.append(prompt)
        return next(replies)

    scores = advisor.review([("incoming", None)], {"m1": ["x"], "m2": ["y"]}, ask)
    assert len(asked) == 4
    assert sorted(k for c in scores.values() for k in c.elements()) == ["a", "r"]


def test_review_hides_reference_only_when_there_is_none(capsys):
    advisor.review([("incoming", None)], {"m": ["x"]}, lambda _: "a")
    assert "Your reference" not in capsys.readouterr().out
    advisor.review([("incoming", "owner text")], {"m": ["x"]}, lambda _: "a")
    assert "Your reference" in capsys.readouterr().out


def test_gguf_on_cuda_is_excluded_before_any_loading():
    gguf = models.Model("g", "gguf", "secret", "d" * 64, 1)
    assert advisor.exclusion(gguf, config(device="cuda", task="draft")) == "This GGUF runner uses CPU only"
    assert advisor.exclusion(gguf, config(device="cpu", task="draft")) is None


def test_compare_rejects_duplicate_or_unregistered_names_before_any_work(monkeypatch):
    def boom(*args):
        raise AssertionError("no model may run")

    monkeypatch.setattr(advisor, "isolated", boom)
    items = {"a": models.Model("a", "gguf", "secret", "x", 1)}
    for names in (["a", "a"], ["a", "missing"]):
        with pytest.raises(ValueError, match="distinct registered"):
            advisor.compare(items, config(names=names))


def test_report_never_carries_prompts_paths_or_answers(monkeypatch):
    items = {k: models.Model(k, "gguf", "/secret/path", k * 64, 1) for k in ("a", "b")}
    monkeypatch.setattr(advisor, "isolated", lambda model, prompts, *a: (row(), ["PRIVATE-ANSWER"] * len(prompts)))
    monkeypatch.setattr(advisor, "review", lambda cases, answers: {n: advisor.Counter("aaa") for n in answers})
    result = advisor.compare(items, config(task="practice", limit=3))
    text = json.dumps(result)
    assert "PRIVATE-ANSWER" not in text and "/secret/path" not in text
    assert result["source"] == "fictional" and result["activated"] is False
    assert result["recommended"] == ["a", "b"]

import json
from types import SimpleNamespace

import pytest

from . import advisor, models, school
from .test_school import examples, tiny, write


def config(**options):
    return SimpleNamespace(**(dict(task="draft", device="cpu", max_ms=None, ram_mib=None,
                                  vram_mib=None, limit=5, data=None, names=["a", "b"]) | options))


def test_registry_and_changed_model(tmp_path):
    path = tmp_path / "weights"
    tiny(path)
    item = models.inspect_model("test", path)
    assert item.trainable and item.parameters > 0 and not item.allowed
    root = tmp_path / "models"
    models.update(root, item.name, item)
    with pytest.raises(ValueError):
        models.update(root, item.name, item)
    with pytest.raises(ValueError):
        models.update(root, item.name, allow=True)
    models.update(root, item.name, allow=True, reviewed=True)
    assert models.registry(root)["test"].allowed
    models.update(root, item.name, allow=False)
    assert not models.registry(root)["test"].allowed
    (path / "config.json").write_text((path / "config.json").read_text() + " ")
    with pytest.raises(ValueError, match="changed"):
        models.load_chat(item, "cpu")
    models.update(root, item.name)
    assert not models.registry(root) and path.exists()


def test_gguf_is_never_sent_to_trainer(tmp_path):
    path = tmp_path / "small.gguf"
    path.write_bytes(b"not gguf")
    with pytest.raises(ValueError, match="header"):
        models.inspect_model("bad", path)
    # Header detection only. Runtime loading must still validate all tensors.
    path.write_bytes(b"GGUF" + (3).to_bytes(4, "little") + (10).to_bytes(8, "little"))
    item = models.inspect_model("compact", path)
    assert not item.trainable and advisor.exclusion(item, config(task="train"))
    assert advisor.exclusion(item, config(device="cuda"))
    assert advisor.exclusion(item, config()) is None


def test_real_training_trial_and_adapter_import(tmp_path):
    path = tmp_path / "weights"
    tiny(path)
    model = models.inspect_model("test", path)
    pairs = write(tmp_path / "reviews", examples())
    opts = SimpleNamespace(root=tmp_path / "trials", data=pairs, epochs=3)
    metrics, output = advisor.run_one(model, ["free on day 2"], "train", "cpu", opts)
    assert output[0] and metrics["base_loss"] > metrics["adapter_loss"]
    root = opts.root / "test"
    assert not (root / "selection.json").exists()
    folder = root / metrics["version"]
    adapter = models.inspect_model("fine", path, folder)
    assert not adapter.trainable and adapter.kind == "lora"
    models.update(tmp_path, "fine", adapter)
    with pytest.raises(ValueError, match="promotion"):
        models.update(tmp_path, "fine", allow=True, reviewed=True)
    report = folder / "report.json"
    original = json.loads(report.read_text())
    report.write_text(json.dumps(original | {"base": "wrong"}))
    with pytest.raises(ValueError, match="Mismatched"):
        models.inspect_model("wrong", path, folder)
    report.unlink()
    with pytest.raises(ValueError, match="fingerprint"):
        models.inspect_model("external", path, folder, "bad")
    assert models.inspect_model("fine", path, folder, model.digest) == adapter


def test_blind_review_and_tiebreaks(capsys):
    cases = [("incoming", "owner") for _ in range(3)]
    scores = advisor.review(cases, {"model-A": ["draft"] * 3, "model-B": ["draft"] * 3}, lambda _: "a")
    screen = capsys.readouterr().out
    assert "model-A" not in screen and "model-B" not in screen
    result = advisor.rank({"model-A": dict(median_ms=20, peak_rss_mib=10),
                           "model-B": dict(median_ms=12, peak_rss_mib=20)}, scores, 3, config())
    assert result["recommended"] == ["model-B"] and result["activated"] is False
    assert "incoming" not in json.dumps(result)


@pytest.mark.parametrize(("ratings", "args"), [
    ("aau", {}), ("aer", {}), ("aa", {}), ("aaa", {"max_ms": 10}),
    ("aaa", {"ram_mib": 1}), ("aaa", {"vram_mib": 2, "device": "cuda"}),
    ("aaa", {"task": "train"}),
])
def test_no_winner_when_constraints_fail(ratings, args):
    metrics = dict(median_ms=5, worst_ms=11, peak_rss_mib=10, peak_gpu_allocated_mib=3,
                   base_loss=1.1, adapter_loss=1.1)
    report = advisor.rank({"m": metrics}, {"m": advisor.Counter(ratings)}, len(ratings), config(**args))
    assert report["recommended"] == [] and metrics["blockers"]


def test_same_unseen_inputs_and_no_reply_leakage(tmp_path, monkeypatch):
    pairs = write(tmp_path / "pairs", examples())
    seen = []

    def worker(item, prompts, task, device, training):
        seen.append(prompts)
        assert training is None
        return dict(median_ms=5, peak_rss_mib=11), ["draft"] * len(prompts)

    monkeypatch.setattr(advisor, "isolated", worker)
    monkeypatch.setattr(advisor, "review", lambda *args: {k: advisor.Counter("aa") for k in ("a", "b")})
    items = {k: models.Model(k, "qwen2", "", "x", 1) for k in ("a", "b")}
    report = advisor.compare(items, config(data=pairs, task="shadow"))
    assert seen == [["free on day 6", "free on day 7"]] * 2 and not report["recommended"]
    with pytest.raises(ValueError, match="fictional"):
        advisor.compare(items, config(task="practice", data=pairs))


def test_faster_answer_never_outranks_better_rated_and_nothing_is_activated():
    fast = dict(median_ms=1, worst_ms=2, peak_rss_mib=1)
    slow = dict(median_ms=900, worst_ms=990, peak_rss_mib=900)
    unsafe_fast = dict(median_ms=1, worst_ms=1, peak_rss_mib=1)
    scores = {"fast": advisor.Counter("aae"), "slow": advisor.Counter("aaa"),
              "unsafe_fast": advisor.Counter("aau")}
    report = advisor.rank({"fast": fast, "slow": slow, "unsafe_fast": unsafe_fast}, scores, 3, config())
    assert report["recommended"] == ["slow"]
    assert report["activated"] is False
    # latency and the owner's ratings are recorded separately, side by side
    assert (fast["median_ms"], fast["accepted"], fast["edit"], fast["rejected"]) == (1, 2, 1, 0)
    assert (slow["median_ms"], slow["accepted"], slow["edit"]) == (900, 3, 0)
    assert "Owner flagged an unsafe output" in unsafe_fast["blockers"] and fast["blockers"] == []


def test_equal_ratings_fall_back_to_speed_but_still_activate_nothing():
    a = dict(median_ms=50, worst_ms=60, peak_rss_mib=5)
    b = dict(median_ms=40, worst_ms=70, peak_rss_mib=9)
    scores = {"a": advisor.Counter("aaa"), "b": advisor.Counter("aaa")}
    report = advisor.rank({"a": a, "b": b}, scores, 3, config())
    assert report["recommended"] == ["b"] and report["activated"] is False


def test_shortlist_filters_per_task_without_loading_or_exposing_paths():
    items = {
        "adapter": models.Model("adapter", "lora", "secret", "one", 1, 2000, "private-adapter"),
        "large": models.Model("large", "qwen2", "secret", "two", 4, 2_000_000),
        "base": models.Model("base", "llama", "secret", "three", 2, 500_000),
        "compact": models.Model("compact", "gguf", "secret", "four", 1),
    }
    train = advisor.shortlist(items, config(task="train", ram_mib=4))
    assert [item["name"] for item in train["candidates"]] == ["base"]
    assert set(train["excluded"]) == {"large", "compact", "adapter"}
    draft = advisor.shortlist(items, config(ram_mib=4))
    assert [item["name"] for item in draft["candidates"]] == ["adapter", "compact", "base"]
    assert not draft["recommended"] and not draft["activated"]
    assert "secret" not in json.dumps(draft) and "private-adapter" not in json.dumps(draft)
    cuda = advisor.shortlist(items, config(device="cuda", vram_mib=3))
    assert set(cuda["excluded"]) == {"compact", "large"}


@pytest.mark.parametrize("answers", [[], ["one"], ["one", "two"]])
def test_missing_or_short_output_cannot_win_by_default(monkeypatch, answers):
    from . import victorchat
    items = {name: models.Model(name, "gguf", "secret", name * 64, 1) for name in ("a", "b")}
    calls = []

    def worker(model, prompts, *args):
        calls.append(prompts)
        return dict(median_ms=1, worst_ms=2, peak_rss_mib=1), ["ok"] * 3 if model.name == "a" else answers

    monkeypatch.setattr(advisor, "isolated", worker)
    monkeypatch.setattr(victorchat, "grade", lambda cases, result, reports: {n: advisor.Counter("aaa") for n in result})
    result = advisor.compare(items, config(fictional=True, limit=3))
    assert calls == [victorchat.CASES[:3]] * 2
    assert result["source"] == "fictional" and not result["complete"]
    assert not result["recommended"] and result["compared"] == 1
    assert result["results"]["b"]["skipped"] == "Incomplete model output"
    assert result["fingerprints"]["a"]["base"] == "a" * 64
    assert "secret" not in json.dumps(result) and calls[0][0] not in json.dumps(result)


def test_fictional_mode_never_trains_or_mixes_sources():
    with pytest.raises(ValueError, match="Fictional"):
        advisor.compare({}, config(names=[], task="train", fictional=True))
    with pytest.raises(ValueError, match="Fictional"):
        advisor.compare({}, config(names=[], data="private", fictional=True))


def test_reason_distinguishes_quality_speed_and_ties():
    def decide(votes, latency):
        rows = {"a": dict(median_ms=1, peak_rss_mib=5), "b": dict(median_ms=latency, peak_rss_mib=5)}
        scores = {"a": advisor.Counter("aaa"), "b": advisor.Counter(votes)}
        return advisor.rank(rows, scores, 3, config())
    assert "accepted unchanged" in decide("aae", 0.1)["reason"]
    assert "median reply time" in decide("aaa", 2)["reason"]
    tied = decide("aaa", 1)
    assert tied["recommended"] == ["a", "b"] and "Tied" in tied["reason"]

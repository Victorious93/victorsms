import json
from types import SimpleNamespace

import pytest

from . import school


def examples():
    return [dict(approved=True, conversation=str(i), split="train" if i < 6 else "exam",
                 context=f"free on day {i}", reply=f"sure see you day {i}") for i in range(8)]


def write(path, rows):
    path.write_text("\n".join(map(json.dumps, rows)))
    return path


@pytest.mark.parametrize("change", [
    {"approved": "false"}, {"approved": False}, {"conversation": "0"},
    {"reply": " Sure see you DAY 0 "}, {"context": "free on day 0"}, {"reply": " "},
    {"phone": "not allowed"}
])
def test_reject_bad_data(tmp_path, change):
    rows = examples()
    rows[-1].update(change)
    with pytest.raises(ValueError):
        school.dataset(write(tmp_path / "pairs", rows))


def test_revoked_example_is_absent_from_training(tmp_path):
    rows = examples()
    before = school.dataset(write(tmp_path / "before", rows))
    revoked = (rows[2]["context"], rows[2]["reply"])
    assert revoked in before["train"]
    del rows[2]  # the owner revokes it: the row leaves the file before the queued run
    after = school.dataset(write(tmp_path / "after", rows))
    assert revoked not in after["train"] + after["exam"]
    assert len(after["train"]) == len(before["train"]) - 1
    assert after["exam"] == before["exam"]


def test_revoked_flag_on_a_training_row_stops_the_run(tmp_path):
    rows = examples()
    rows[2]["approved"] = False  # fail closed: never skipped quietly
    with pytest.raises(ValueError, match="line 3"):
        school.dataset(write(tmp_path / "pairs", rows))


@pytest.mark.parametrize("exam_name", [" ALEX ", "alex", "Alex\t"])
def test_holdout_conversation_ignores_case_and_spacing(tmp_path, exam_name):
    rows = examples()
    rows[0]["conversation"] = "Alex"
    rows[7].update(conversation=exam_name, context="other context", reply="other reply")
    with pytest.raises(ValueError):
        school.dataset(write(tmp_path / "pairs", rows))


def test_one_conversation_may_repeat_inside_its_own_split(tmp_path):
    rows = examples()
    rows[1]["conversation"] = rows[0]["conversation"]
    result = school.dataset(write(tmp_path / "pairs", rows))
    assert len(result["train"]) == 6 and len(result["exam"]) == 2


@pytest.mark.parametrize("field,value", [("reply", "sure   see\tyou  day 0"), ("context", " Free  ON day 0 ")])
def test_text_repeated_across_splits_is_refused_after_normalising(tmp_path, field, value):
    rows = examples()
    rows[7][field] = value
    with pytest.raises(ValueError, match="Repeated"):
        school.dataset(write(tmp_path / "pairs", rows))


def test_example_length_limit_is_exactly_2000_characters(tmp_path):
    rows = examples()
    rows[0]["context"] = "a" * 2000
    assert school.dataset(write(tmp_path / "ok", rows))["train"][0][0] == "a" * 2000
    rows[0]["context"] = "a" * 2001
    with pytest.raises(ValueError, match="line 1"):
        school.dataset(write(tmp_path / "long", rows))


@pytest.mark.parametrize("bad", ["", "   ", "[]", "null", "5", '"text"', "{not json"])
def test_a_blank_or_non_object_line_stops_the_run_and_names_its_line(tmp_path, bad):
    lines = [json.dumps(row) for row in examples()]
    lines.insert(3, bad)  # becomes line 4
    path = tmp_path / "pairs"
    path.write_text("\n".join(lines))
    with pytest.raises(ValueError, match="line 4"):
        school.dataset(path)


def test_an_empty_file_and_a_one_split_file_are_refused(tmp_path):
    (tmp_path / "empty").write_text("")
    with pytest.raises(ValueError, match="Both train and exam"):
        school.dataset(tmp_path / "empty")
    rows = [r for r in examples() if r["split"] == "train"]
    with pytest.raises(ValueError, match="Both train and exam"):
        school.dataset(write(tmp_path / "train-only", rows))


@pytest.mark.parametrize("missing", ["approved", "conversation", "split", "context", "reply"])
def test_a_row_missing_any_field_is_refused(tmp_path, missing):
    rows = examples()
    del rows[4][missing]
    with pytest.raises(ValueError, match="line 5"):
        school.dataset(write(tmp_path / "pairs", rows))


def test_an_unknown_split_name_is_refused(tmp_path):
    rows = examples()
    rows[0]["split"] = "validation"
    with pytest.raises(ValueError, match="line 1"):
        school.dataset(write(tmp_path / "pairs", rows))


def tiny(base):
    import torch
    from tokenizers import Tokenizer, models, pre_tokenizers
    from transformers import PreTrainedTokenizerFast, Qwen2Config, Qwen2ForCausalLM
    torch.manual_seed(42)
    torch.set_num_threads(1)
    vocab = "UNK END system user assistant free on day sure see you 0 1 2 3 4 5 6 7".split()
    raw = Tokenizer(models.WordLevel({word: i for i, word in enumerate(vocab)}, unk_token="UNK"))
    raw.pre_tokenizer = pre_tokenizers.Whitespace()
    tok = PreTrainedTokenizerFast(tokenizer_object=raw, unk_token="UNK", eos_token="END")
    tok.chat_template = ("{% for m in messages %}{{ m.role + ' ' + m.content + ' END ' }}{% endfor %}"
                         "{% if add_generation_prompt %}assistant {% endif %}")
    tok.save_pretrained(base)
    model = Qwen2ForCausalLM(Qwen2Config(vocab_size=len(vocab), hidden_size=32, intermediate_size=64,
                             num_attention_heads=4, num_key_value_heads=2, num_hidden_layers=2,
                             max_position_embeddings=1024, eos_token_id=1, bos_token_id=0))
    model.save_pretrained(base)
    return tok


def test_fit_reload_and_selection(tmp_path, monkeypatch):
    base = tmp_path / "base"
    tok = tiny(base)
    prefix = school.prompt(tok, "free on day 1")
    ids, labels = school.encode(tok, ("free on day 1", "sure"))
    assert labels == [-100] * len(prefix) + ids[len(prefix):]
    args = SimpleNamespace(base=base, data=write(tmp_path / "pairs", examples()),
                           device="cpu", epochs=3, command="promote", reviewed=False)
    report = school.fit(args, tmp_path)
    print(report)
    assert report["train"] == 6 and report["exam"] == 2
    assert report["base_loss"] > report["adapter_loss"]
    assert not (tmp_path / "selection.json").exists()
    args.version = report["version"]
    with pytest.raises(ValueError, match="Manual review"):
        school.select(tmp_path, args)
    args.reviewed = True
    assert school.select(tmp_path, args)["active"] == report["version"]
    args.version = "active"
    monkeypatch.setattr("builtins.input", lambda _: "free on day 2")
    assert school.draft(tmp_path, args)["version"] == report["version"]
    args.command = "rollback"
    assert school.select(tmp_path, args)["active"] is None
    with pytest.raises(ValueError, match="previous"):
        school.select(tmp_path, args)
    (base / "config.json").write_text("{}")
    with pytest.raises(ValueError, match="Wrong base"):
        school.resolve(tmp_path, report["version"], base)


def test_practice_requires_confirmation(tmp_path, monkeypatch):
    import torch
    tok = tiny(tmp_path / "teacher")

    class Teacher:
        device = "cpu"

        def eval(self):
            pass

        def generate(self, input_ids, **kwargs):
            return torch.cat((input_ids, torch.tensor([[5, 6, 7, 11]])), dim=1)

    monkeypatch.setattr(school, "load", lambda *_: (tok, Teacher()))
    args = SimpleNamespace(base="teacher", device="cpu", split="train", data=tmp_path / "practice")
    answers = iter(["my answer", "no", "my answer", "YES"])
    monkeypatch.setattr("builtins.input", lambda _: next(answers))
    assert not school.practice(args)["saved"]
    assert not args.data.exists()
    args.data.touch(mode=0o600)
    assert school.practice(args)["saved"]
    row = json.loads(args.data.read_text())
    assert row["reply"] == "my answer" and row["context"] == "free on day 0"


def test_compare_reloads_both_versions_without_changing_selection(tmp_path):
    base = tmp_path / "base"
    tiny(base)
    args = SimpleNamespace(base=base, data=write(tmp_path / "pairs", examples()),
                           device="cpu", epochs=3, command="promote", reviewed=True)
    first = school.fit(args, tmp_path)
    args.version = first["version"]
    initial = school.compare(tmp_path, args)
    assert initial["active"] == "base"
    assert initial["active_loss"] == pytest.approx(first["base_loss"])
    assert initial["candidate_loss"] == pytest.approx(first["adapter_loss"])
    assert not (tmp_path / "selection.json").exists()
    school.select(tmp_path, args)
    pointer = tmp_path / "selection.json"
    original = pointer.read_bytes()
    with pytest.raises(ValueError, match="Already active"):
        school.compare(tmp_path, args)

    args.epochs = 1
    second = school.fit(args, tmp_path)
    args.version = second["version"]
    write(args.data, examples()[::-1])
    result = school.compare(tmp_path, args)
    assert result["active"] == first["version"] and result["candidate"] == second["version"]
    assert result["active_loss"] == pytest.approx(first["adapter_loss"])
    assert result["candidate_loss"] == pytest.approx(second["adapter_loss"])
    assert result["active_wins"] + result["candidate_wins"] + result["ties"] == result["exam"] == 2
    assert "free on day" not in json.dumps(result)
    assert pointer.read_bytes() == original

    changed = examples()
    changed[-1]["reply"] = "different reply"
    write(args.data, changed)
    with pytest.raises(ValueError, match="held-out exam"):
        school.compare(tmp_path, args)
    write(args.data, examples())
    report = tmp_path / first["version"] / "report.json"
    first.pop("exam_id")
    report.write_text(json.dumps(first))
    with pytest.raises(ValueError, match="held-out exam"):
        school.compare(tmp_path, args)
    assert pointer.read_bytes() == original

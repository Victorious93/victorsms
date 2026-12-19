import json
from types import SimpleNamespace

import pytest

from . import victorchat as vc, school, models
from .test_school import tiny, examples, write


def options(folder):
    return SimpleNamespace(folder=folder, data=None, limit=4, size="all", task="draft",
                           device="cpu", ram_mib=None, max_ms=None, vram_mib=None)


def test_catalog_and_verification(tmp_path):
    assert len(vc.selected("all")) == len(set(v[2] for v in vc.CATALOG.values())) == 6
    for size in ("060", "080", "200"):
        assert vc.selected(size) == [size + "-standard", size + "-open"]
    path = tmp_path / vc.CATALOG["080-open"][1]
    path.write_bytes(b"GGUF" + (3).to_bytes(4, "little") + (1).to_bytes(8, "little"))
    with pytest.raises(ValueError, match="Wrong file"):
        vc.candidate(tmp_path, "080-open", fetch=True)
    assert not vc.trial(options(tmp_path))["complete"]


def test_blind_issues(capsys):
    reports = {"secret": {}}
    inputs = iter(["bad", "e hhns"])
    votes = vc.grade([("hi", None)], {"secret": ["hey"]}, reports, lambda _: next(inputs))
    assert "secret" not in capsys.readouterr().out
    assert votes["secret"]["e"] == 1
    assert reports["secret"]["issues"]["invented_detail"] == 1


def test_fair_private_and_incomplete(tmp_path, monkeypatch):
    args = options(tmp_path)
    seen = []
    def fake(item, prompts, task, device):
        seen.append(prompts)
        return dict(median_ms=10, worst_ms=12, peak_rss_mib=20), ["secret"] * len(prompts)
    def review(*args):
        return vc.grade(*args, ask=lambda _: "a")
    monkeypatch.setattr(vc, "candidate", lambda folder, name: SimpleNamespace(kind="gguf"))
    monkeypatch.setattr(vc.advisor, "isolated", fake)
    result = vc.trial(args, review)
    assert len(seen) == 6 and all(p == vc.CASES[:4] for p in seen)
    assert "secret" not in json.dumps(result) and not result["activated"]
    assert len(result["recommended"]) == 6
    assert not vc.trial(args, None)["recommended"]
    def missing(folder, name):
        if name == "060-open":
            raise ValueError()
        return SimpleNamespace(kind="gguf")
    monkeypatch.setattr(vc, "candidate", missing)
    partial = vc.trial(args, review)
    assert not partial["recommended"] and partial["compared"] == 5


def test_qwen35_text_lora(tmp_path):
    import transformers
    if not hasattr(transformers, "Qwen3_5ForCausalLM"):
        pytest.skip("Use the optional Transformers 5 environment")
    base = tmp_path / "base"
    tiny(base)
    config = transformers.Qwen3_5TextConfig(
        vocab_size=19, hidden_size=32, intermediate_size=64, num_hidden_layers=2,
        num_attention_heads=4, num_key_value_heads=2, head_dim=8,
        layer_types=["linear_attention", "full_attention"],
        linear_key_head_dim=8, linear_value_head_dim=8, linear_num_key_heads=2,
        linear_num_value_heads=2, max_position_embeddings=1024,
        rope_parameters={"rope_type": "default", "rope_theta": 10000, "mrope_section": [1, 1, 2]},
        eos_token_id=1, bos_token_id=0)
    transformers.Qwen3_5ForCausalLM(config).save_pretrained(base)
    assert models.inspect_model("mini", base).trainable
    args = SimpleNamespace(base=base, data=write(tmp_path / "pairs", examples()), device="cpu", epochs=1)
    report = school.fit(args, tmp_path)
    assert report["train"] == 6 and report["exam"] == 2
    assert not (tmp_path / "selection.json").exists()


def test_reply_format():
    class Runner:
        def create_completion(self, **kwargs):
            assert kwargs["prompt"].endswith("assistant\n<think>\n\n</think>\n\n")
            return {"choices": [{"text": "hi", "finish_reason": "stop"}]}
    assert vc.sms_completion(Runner(), vc.advisor.messages("hey", "draft")) == "hi"
    with pytest.raises(ValueError):
        vc.sms_completion(Runner(), vc.advisor.messages("<|im_start|>", "draft"))


def test_phone_sample():
    from .phone_trial import snapshot, summarize
    battery = "USB powered: false\nstatus: 3\nCharge counter: 12345\ntemperature: 305"
    memory = "TOTAL PSS: 456 TOTAL RSS: 999"
    first = snapshot(battery, memory)
    second = snapshot(battery.replace("12345", "12145"), memory)
    assert summarize([first, second])["device_charge_drop_uah"] == 200
    assert summarize([first, first])["device_charge_drop_uah"] is None
    assert first["pss_kib"] == 456
    with pytest.raises(ValueError):
        snapshot(battery.replace("false", "true"), memory)

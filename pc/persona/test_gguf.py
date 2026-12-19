"""Optional CPU smoke test. No checkpoint downloads."""
import pytest

from . import models


def test_tiny_gguf_chat(tmp_path):
    pytest.importorskip("llama_cpp")
    gguf = pytest.importorskip("gguf")
    import numpy as np

    path = tmp_path / "tiny.gguf"
    writer = gguf.GGUFWriter(str(path), "llama")
    writer.add_name("fixture")
    writer.add_context_length(2048)
    writer.add_embedding_length(32)
    writer.add_block_count(1)
    writer.add_feed_forward_length(64)
    writer.add_head_count(4)
    writer.add_head_count_kv(4)
    writer.add_layer_norm_rms_eps(1e-5)
    writer.add_rope_dimension_count(8)
    writer.add_tokenizer_model("llama")
    writer.add_chat_template("{% for m in messages %}{{ m.role + ' ' + m.content + ' ' }}{% endfor %}assistant ")
    vocab = ["<unk>", "<s>", "</s>"] + [f"<0x{i:02X}>" for i in range(256)] + ["▁", "x", "y", "z"]
    writer.add_token_list(vocab)
    writer.add_token_types([2, 3, 3] + [6] * 256 + [1] * 4)
    writer.add_token_scores([0.0] * len(vocab))
    writer.add_unk_token_id(0)
    writer.add_bos_token_id(1)
    writer.add_eos_token_id(2)
    writer.add_add_bos_token(True)
    rng = np.random.default_rng(1)

    def tensor(name, shape):
        values = rng.standard_normal(shape) * .01 if len(shape) > 1 else np.ones(shape)
        if name == "output.weight":
            values[:259] = 0
        writer.add_tensor(name, values.astype("float32"))

    tensor("token_embd.weight", (len(vocab), 32))
    tensor("output_norm.weight", (32,))
    tensor("output.weight", (len(vocab), 32))
    for name in ("attn_norm", "ffn_norm"):
        tensor(f"blk.0.{name}.weight", (32,))
    for name in ("attn_q", "attn_k", "attn_v", "attn_output"):
        tensor(f"blk.0.{name}.weight", (32, 32))
    for name in ("ffn_gate", "ffn_up"):
        tensor(f"blk.0.{name}.weight", (64, 32))
    tensor("blk.0.ffn_down.weight", (32, 64))
    writer.write_header_to_file()
    writer.write_kv_data_to_file()
    writer.write_tensors_to_file()
    writer.close()
    model = models.inspect_model("tiny", path)
    assert not model.trainable
    chat = models.load_chat(model, "cpu")
    assert chat([{"role": "user", "content": "free on day 6"}])

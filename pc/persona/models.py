"""Owner-managed local model references. Never download or change a checkpoint."""
from dataclasses import asdict, dataclass, replace
import fcntl
import hashlib
import json
import math
import os
from pathlib import Path
import re
import tempfile

from . import school
from .school import check

MIB = 1024 * 1024


@dataclass(frozen=True)
class Model:
    name: str
    kind: str
    path: str
    digest: str
    size_mib: int
    parameters: int = 0
    adapter: str | None = None
    adapter_digest: str | None = None
    allowed: bool = False

    @property
    def tag(self):
        return f"local:{self.name}:{self.digest[:16]}"

    @property
    def trainable(self):
        return self.kind in school.TRAINABLE and self.adapter is None

    def weights_mib(self, device):
        if self.kind == "gguf":
            return self.size_mib
        return math.ceil(self.parameters * (4 if device == "cpu" else 2) / MIB)

    def summary(self):
        return dict(name=self.name, format=self.kind, trainable=self.trainable, size_mib=self.size_mib,
                    cpu_weight_mib=self.weights_mib("cpu"), allowed=self.allowed,
                    base_fingerprint=self.digest, adapter_fingerprint=self.adapter_digest)


def inspect_model(name, path, adapter=None, expected_base=None):
    check(re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_-]{0,47}", name), "Invalid model name")
    path = path.expanduser().resolve(strict=True)
    if path.is_file():
        check(path.suffix.lower() == ".gguf" and not adapter and not expected_base,
              "Use a single GGUF for inference, or a local chat checkpoint directory")
        with path.open("rb") as stream:
            check(stream.read(4) == b"GGUF" and int.from_bytes(stream.read(4), "little") in (2, 3)
                  and int.from_bytes(stream.read(8), "little") > 0, "Invalid GGUF header")
            stream.seek(0)
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        return Model(name, "gguf", str(path), digest, math.ceil(path.stat().st_size / MIB))

    from safetensors import safe_open
    config = json.loads((path / "config.json").read_text())
    kind = config.get("model_type")
    check(kind in school.TRAINABLE and not config.get("quantization_config"),
          "Use a supported unquantized chat checkpoint")
    if kind in ("qwen3_5", "qwen3_5_text"):
        import transformers
        check(hasattr(transformers, "Qwen3_5ForCausalLM"), "Use the optional Qwen3.5 training environment")
    check(not (path / "adapter_config.json").exists(), "Pass adapters separately with their exact base")
    tokenizer = json.loads((path / "tokenizer_config.json").read_text())
    check(tokenizer.get("chat_template") or (path / "chat_template.jinja").is_file(),
          "A local chat template is required")
    index = path / "model.safetensors.index.json"
    shards = {"model.safetensors"}
    if index.exists():
        shards = set(json.loads(index.read_text())["weight_map"].values())
    check(shards and all(isinstance(s, str) and Path(s).name == s and s.endswith(".safetensors")
                         for s in shards), "Invalid shard paths")
    check({p.name for p in path.glob("*.safetensors")} == shards, "Incomplete or ambiguous weights")
    size = parameters = 0
    for shard in shards:
        size += (path / shard).stat().st_size
        with safe_open(path / shard, framework="pt", device="cpu") as weights:
            parameters += sum(math.prod(weights.get_slice(k).get_shape()) for k in weights.keys())
    check(parameters > 0, "Empty checkpoint")
    digest = school.fingerprint(path)
    adapter_hash = None
    if adapter:
        adapter = adapter.expanduser().resolve(strict=True)
        cfg = json.loads((adapter / "adapter_config.json").read_text())
        check(cfg.get("peft_type") == "LORA" and cfg.get("task_type") == "CAUSAL_LM",
              "Only causal language model LoRA adapters are supported")
        adapter_hash = school.fingerprint(adapter, True)
        with safe_open(adapter / "adapter_model.safetensors", framework="pt", device="cpu") as weights:
            keys = weights.keys()
            check(any(".lora_A." in k for k in keys) and any(".lora_B." in k for k in keys),
                  "Missing LoRA weights")
            parameters += sum(math.prod(weights.get_slice(k).get_shape()) for k in keys)
        report_path = adapter / "report.json"
        if report_path.exists():
            report = json.loads(report_path.read_text())
            check(report["base"] == digest and report["adapter"] == adapter_hash, "Mismatched adapter report")
        else:
            check(expected_base == digest, "Supply the exact trusted base fingerprint for external LoRA")
        size += (adapter / "adapter_model.safetensors").stat().st_size
        kind = "lora"
    else:
        check(expected_base is None, "Only specify an expected base with an adapter")
    return Model(name, kind, str(path), digest, math.ceil(size / MIB), parameters,
                 str(adapter) if adapter else None, adapter_hash)


def verify(model):
    current = inspect_model(model.name, Path(model.path), Path(model.adapter) if model.adapter else None,
                            model.digest if model.adapter else None)
    check(current == replace(model, allowed=False), "Model files changed. Register the new version separately.")


def registry(folder):
    file = folder / "models.json"
    if not file.exists():
        return {}
    return {row["name"]: Model(**row) for row in json.loads(file.read_text())}


def update(folder, name, model=None, *, allow=None, reviewed=False):
    folder.mkdir(parents=True, exist_ok=True, mode=0o700)
    check(folder.stat().st_mode & 0o077 == 0, "Keep the model library private (mode 700)")
    with (folder / ".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        items = registry(folder)
        if model:
            check(name not in items and model.name == name and not model.allowed, "Use a new model name")
            items[name] = model
        elif allow is None:
            check(name in items, "Unknown model")
            del items[name]
        else:
            check(name in items, "Unknown model")
            if allow:
                check(reviewed and not items[name].adapter,
                      "Review first. Serve trained adapters via the existing promotion gate.")
                verify(items[name])
            items[name] = replace(items[name], allowed=allow)
        with tempfile.NamedTemporaryFile(mode="w", dir=folder, delete=False) as tmp:
            json.dump([asdict(item) for item in items.values()], tmp, indent=2)
        os.replace(tmp.name, folder / "models.json")


def load_chat(model, device):
    """Load one local candidate and return a callable for plain chat messages."""
    verify(model)
    if model.kind == "gguf":
        from llama_cpp import Llama
        check(device == "cpu", "This GGUF runner only supports CPU")
        from .victorchat import PINNED, sms_completion
        opts = dict(n_threads=2, n_threads_batch=2) if model.digest in PINNED else {}
        runner = Llama(model_path=model.path, n_ctx=2048, n_gpu_layers=0, seed=17, verbose=False, **opts)
        check(runner.metadata.get("tokenizer.chat_template"), "GGUF needs an embedded chat template")

        def chat(messages):
            if model.digest in PINNED:
                return sms_completion(runner, messages)
            result = runner.create_chat_completion(messages=messages, max_tokens=96, temperature=0, stream=False)
            return result["choices"][0]["message"]["content"].strip()
        return chat

    import torch
    tokenizer, runner = school.load(Path(model.path), device)
    if model.adapter:
        from peft import PeftModel
        runner = PeftModel.from_pretrained(runner, model.adapter, local_files_only=True)
    runner.eval()

    def chat(messages):
        ids = school.chat_ids(tokenizer, messages)
        check(0 < len(ids) <= min(4096, runner.config.max_position_embeddings) - 96, "Prompt too long")
        with torch.inference_mode():
            tokens = torch.tensor([ids], device=runner.device)
            output = runner.generate(input_ids=tokens, attention_mask=torch.ones_like(tokens),
                                     do_sample=False, max_new_tokens=96, pad_token_id=tokenizer.eos_token_id)
        return tokenizer.decode(output[0, len(ids):], skip_special_tokens=True).strip()
    return chat

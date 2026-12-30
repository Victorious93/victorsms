"""Optional standalone VictorSMS endpoint. Run from pc/ with the standard PC token."""
import fcntl
import json
import os
from pathlib import Path
import threading

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.concurrency import run_in_threadpool
from shim import require_auth

from . import models, school

app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None, dependencies=[Depends(require_auth)])
lock = threading.Lock()
cache = {}


def active():
    if not os.environ.get("VPE_ROOT"):
        return None
    root = Path(os.environ["VPE_ROOT"])
    pointer = root / "selection.json"
    return json.loads(pointer.read_text())["active"] if pointer.exists() else None


def approved_imports():
    library = os.environ.get("VPE_LIBRARY")
    if not library:
        return {}
    try:
        return {item.tag: item for item in models.registry(Path(library)).values()
                if item.allowed and not item.adapter}
    except Exception:
        raise HTTPException(503, "Model library unavailable") from None


@app.get("/v1/draft-models")
def catalog():
    version = active()
    tags = ["persona:" + version] if version else []
    return {"models": tags + sorted(approved_imports())}


def imported_draft(tag, messages):
    item = approved_imports().get(tag)
    if not item:
        raise HTTPException(409, "Select an approved model")
    key = (tag, item)
    if key not in cache:
        cache.clear()
        device = "cpu" if item.kind == "gguf" else os.environ.get("VPE_DEVICE", "cpu")
        cache[key] = models.load_chat(item, device)
    text = cache[key](messages)
    if not text or approved_imports().get(tag) != item:
        cache.clear()
        raise HTTPException(409, "Model no longer available")
    return {"model": tag, "message": {"content": text}}


def predict(tag, messages):
    root = os.environ.get("VPE_ROOT")
    if not root:
        return generate(tag, messages)
    marker = Path(root) / ".draft-activity"
    with marker.open("a") as activity:
        fcntl.flock(activity, fcntl.LOCK_SH)
        marker.touch()
        try:
            return generate(tag, messages)
        finally:
            marker.touch()


def generate(tag, messages):
    with lock:
        if tag.startswith("local:"):
            return imported_draft(tag, messages)
        import torch
        from peft import PeftModel
        version = active()
        if not version or tag != "persona:" + version:
            raise HTTPException(409, "Select the current adapter")
        if tag not in cache:
            cache.clear()
            base = Path(os.environ["VPE_BASE"]).resolve(strict=True)
            folder, _ = school.resolve(Path(os.environ["VPE_ROOT"]), version, base)
            tokenizer, model = school.load(base, os.environ.get("VPE_DEVICE", "cpu"))
            cache[tag] = tokenizer, PeftModel.from_pretrained(model, folder, local_files_only=True).eval()
        tokenizer, model = cache[tag]
        ids = tokenizer.apply_chat_template(messages, tokenize=True, return_dict=False,
                                            add_generation_prompt=True)
        if len(ids) + 96 > min(4096, model.config.max_position_embeddings):
            raise HTTPException(413, "Shorten the persona or conversation")
        with torch.no_grad():
            output = model.generate(input_ids=torch.tensor([ids], device=model.device),
                                    attention_mask=torch.ones((1, len(ids)), device=model.device, dtype=torch.long),
                                    do_sample=False, max_new_tokens=96, pad_token_id=tokenizer.eos_token_id)
        text = tokenizer.decode(output[0, len(ids):], skip_special_tokens=True).strip()
        if not text or active() != version:
            raise HTTPException(409, "Draft unavailable or selection changed")
        return {"model": tag, "message": {"content": text}}


@app.post("/v1/draft-chat")
async def chat(request: Request):
    raw = bytearray()
    async for chunk in request.stream():
        if len(raw) + len(chunk) > 131072:
            raise HTTPException(413, "Request too large")
        raw.extend(chunk)
    try:
        body = json.loads(raw)
        messages = body["messages"]
        tag = body["model"]
        if not (isinstance(tag, str) and isinstance(messages, list) and len(messages) == 2 and
                all(set(m) == {"role", "content"} and m["role"] == role and isinstance(m["content"], str)
                    for m, role in zip(messages, ("system", "user")))):
            raise ValueError
    except (ValueError, TypeError, KeyError, RecursionError):
        raise HTTPException(400, "Invalid draft request")
    try:
        return await run_in_threadpool(predict, tag, messages)
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "Draft model unavailable") from None

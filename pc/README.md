# VictorSMS PC AI (Ubuntu, AMD ROCm)

One command sets up the PC side of **Draft reply** and **Voice note** for Victorious's PC
(Ryzen 5 5500, Radeon RX 6800 XT 16 GB = gfx1030 → **ROCm, not CUDA**, 16 GB RAM).

> Status: written and statically checked (shellcheck, dry-run, GPU-free shim tests).
> **Not yet run on the real PC.** Expect to fix small things on first run.

```bash
git clone https://github.com/Victorious93/victorsms && cd victorsms/pc
./setup.sh --dry-run      # see exactly what it will do
./setup.sh                # install/update (idempotent; re-run any time)
./setup.sh --uninstall    # remove shim service + venv (add --purge to delete token and voices)
```
Options: `--bind IP` (default: the `tailscale0` mesh IPv4, else `127.0.0.1`; never `0.0.0.0` unless you ask),
`--port 8765`, `--model qwen2.5:14b`, `--rotate-token`.

## What it installs
| Piece | Details |
|---|---|
| ROCm 6.2.4 | Skipped if `rocminfo` exists. Uses `amdgpu-install --usecase=rocm --no-dkms`; adds you to `render`,`video` (log out/in after). |
| Ollama | Official installer (adds ROCm runtime on AMD). Pinned to `127.0.0.1:11434` via a systemd drop-in, so only the shim is reachable from the mesh. |
| Model | `qwen2.5:14b` (Apache-2.0, ~9 GB Q4: fits 16 GB VRAM with room for TTS). Smaller: `--model qwen2.5:7b`. |
| Chatterbox TTS | `chatterbox-tts` (MIT) in `~/.local/share/victorsms-pc/venv` on PyTorch 2.6.0 **ROCm 6.2.4** wheels. The script aborts if a CUDA torch slips in. Chatterbox adds Resemble's Perth watermark to output. |
| Shim | `shim.py` (FastAPI) as systemd **user** service `victorsms-shim` (+ `loginctl enable-linger`). |

## API (matches `app/.../assist/PcEndpoints.kt`)
All except `/healthz` need `Authorization: Bearer <token>`.
| Method | Path | Body → Response |
|---|---|---|
| POST | `/api/chat` | Ollama format `{model, messages, stream:false}` → Ollama JSON (`message.content`). By default this legacy route uses the configured model (the app's default `llama3.1` is replaced). |
| POST | `/tts` | `{"text","voice"}` → `audio/wav`. 403 unless the voice has a recorded consent file. Max 1000 chars. |
| GET | `/status` | `{ok, llm:{reachable,model,model_present}, tts:{loaded,device,error}, voices:[consented ids]}` for status checks / a voice-clone status proxy. |
| GET | `/healthz` | `{"ok":true}` only (no auth, no details). |

In the app (Settings → Assistant & persona): LLM URL `http://<mesh-ip>:8765`, Voice URL `http://<mesh-ip>:8765/tts`, PC token = the token printed once by setup.

## Choose a model for personal drafts

Update the shim with setup.sh. The picker defaults to the configured model alone.
Run `ollama list` and choose exact installed local names including tags.
Use `systemctl --user edit victorsms-shim.service` to add a drop-in like this,
substituting your own names.

```ini
[Service]
Environment="VSMS_DRAFT_MODELS=qwen2.5:1.5b,qwen2.5:7b"
```

Run `systemctl --user restart victorsms-shim.service` and tap **Find PC models** in Assistant & persona.
This list replaces the picker default. Leave VSMS_ALLOW_MODEL_OVERRIDE off.
Use a trusted private PC with local inference only. Names alone cannot establish
where a backend processes messages. Avoid cloud-backed tags.

The authenticated GET /v1/draft-models returns the intersection of the list and
installed tags. POST /v1/draft-chat rechecks approval and installation before
forwarding messages and verifies the returned model name. A denied (403),
removed (409) or failed/mismatched (502) model gets no retry on another model.
These checks apply to the picker routes only. Legacy /api/chat remains available.

## Token
Generated on the PC with `secrets.token_urlsafe(32)`, stored at `~/.config/victorsms-pc/token` (0600), printed **once**.
Never commit it. Lost it? `./setup.sh --rotate-token` and re-enter it in the app.

## Voices (consent gate)
Only your own voice, or someone who gave explicit consent:
```bash
~/.local/share/victorsms-pc/venv/bin/python ~/.local/share/victorsms-pc/app/voicectl.py add --id me --wav ~/me.wav --own
.../voicectl.py add --id mom --wav mom.wav --consent-from "Mom" --consent-note "Verbal, recorded 2026-10-30"
.../voicectl.py list | remove --id mom
```
This writes `voices/<id>/consent.json`; the shim refuses any voice without it. Then add the same id in the app.

## Troubleshooting
`systemctl --user status victorsms-shim`, `journalctl --user -u victorsms-shim` (no texts or tokens are logged),
`rocminfo | grep gfx1030`, `ollama ps` (shows GPU vs CPU).

## Tests (no GPU)
`pip install fastapi httpx pytest && python3 -m pytest pc/test_shim.py`

## Alias calls: `voice_shim.py` – TwiML webhooks for alias calls

Python 3 standard library only. Twilio calls these endpoints; the phone does not.

| Endpoint | Used as | Returns |
|---|---|---|
| `POST /voice` | TwiML App Voice URL | `<Dial callerId=CallerId><Number>To</Number></Dial>` only if `CallerId` is one of your Twilio numbers (fetched live, cached 60 s); otherwise a spoken refusal + hangup |
| `POST /incoming` | Voice URL of an owned alias | `<Dial><Client>alex</Client></Dial>` if `To` is owned |

Requests without a valid `X-Twilio-Signature` get 403. Request bodies are never logged.

Both endpoints require an international E.164 number after removing only ASCII spaces, dots,
hyphens and balanced parentheses around digit groups. Extensions, post-dial digits written with
pause/wait delimiters, `tel:` URIs, markup, control characters and other unexpected input are
refused with a spoken refusal and hangup, not rewritten into a different destination. The caller
ID is still checked against the owned-number list and emitted in canonical E.164 form.

```sh
export TWILIO_ACCOUNT_SID=AC... TWILIO_API_KEY_SID=SK... TWILIO_API_KEY_SECRET=...   # from your password manager
export TWILIO_AUTH_TOKEN=...                       # signature check
export SHIM_PUBLIC_URL=https://voice.example.net   # exact public https URL Twilio uses
python3 pc/voice_shim.py                           # listens on 127.0.0.1:8787
```

Expose it over https (your reverse proxy or a tunnel). Never commit these values.
No token server is needed: the app mints its own short-lived Voice access token.

Tests: `cd pc && python3 -m unittest test_voice_shim`.

## Personal texting model

See [Night School](persona/README.md) for local training, evaluation and rollback. It uses a separate virtual environment and does not alter the Ollama service.

## PC node status (victorlinux_node_v1)

GET /node (same bearer token as /status) returns read-only node and capability status: LLM, TTS with consented voice count, embeddings, GPU summary when torch is already loaded. Optional VSMS_NODE_NAME sets the node name (default victorlinux-pc). It never lists voice ids, paths or tokens.

# VictorSMS Night School

Train a LoRA adapter on a local Ubuntu PC. Use the CLI alone or the optional
VictorSMS model picker from PR #146. Nothing reads your phone, uploads training
data, imports saved personas automatically, or sends messages.

[Import models and compare them on your own texting tasks](ADVISOR.md) before choosing a model to train or serve.

## Install in an isolated environment

From the repository root, with Python 3.12 and venv installed, run

```bash
cd pc
python3.12 -m venv "$HOME/.venvs/vsms-persona"
source "$HOME/.venvs/vsms-persona/bin/activate"
python -m pip install --index-url https://download.pytorch.org/whl/cpu torch==2.8.0
python -m pip install -r persona/requirements.txt
python -m pytest -q persona
```

This is the CPU path tested with a tiny randomly initialized Qwen2 fixture.
For GPU use a separately verified PyTorch build for your GPU and driver, then pass
`--device cuda` before the command. ROCm also uses that device label. No GPU
compatibility or performance result is implied. CPU weights alone need about
6 GB for 1.5 billion parameters in float32, before working memory and the OS.
On an 8 GB PC start smaller.

Supply trusted, already downloaded Hugging Face chat checkpoints with local
safetensors, tokenizer and chat template. Qwen2-family and Llama model types
are supported when the template accepts a system message and preserves its
generation prefix. Ollama tags and GGUF files cannot serve as training weights.
These paths are examples. Point them at your own local directories.

```bash
umask 077
export VPE_BASE="$HOME/models/Qwen2.5-0.5B-Instruct"
export VPE_ROOT="$HOME/.local/share/vsms-personas/personal-qwen"
export TEACHER="$VPE_BASE"
export PAIRS="$HOME/.local/share/vsms-personas/reviewed.jsonl"
mkdir -p "$VPE_ROOT"
school() { python persona/school.py --root "$VPE_ROOT" --base "$VPE_BASE" "$@"; }
practice_sms() { python persona/school.py --root "$VPE_ROOT" --base "$TEACHER" practice "$PAIRS" --split "$1"; }
```

Use a separate root per persona and student. The teacher can be another local
checkpoint. Keep data and artifacts outside the repository in private, encrypted
storage. The JSONL and model files are sensitive and this tool does not encrypt them.

## Build a reviewed dataset

Run `practice_sms train` for one fictional incoming text. Write your own reply,
then type YES to keep the pair. Repeat with fresh situations and use
`practice_sms exam` for distinct evaluation cases. The teacher only creates
incoming prompts. It never sees previous examples. You can also prepare JSONL
manually in the same schema, with one reviewed pair per line.

```jsonl
{"approved":true,"conversation":"a","split":"train","context":"Free after work?","reply":"yeah around 6"}
{"approved":true,"conversation":"b","split":"exam","context":"Did you get home?","reply":"just got in"}
```

Use anonymous conversation IDs. Keep an entire conversation in one split.
Remove personal details and secrets yourself. The tool checks approval flags,
group boundaries and repeated normalized contexts or replies across splits.
It cannot detect paraphrases or know who authored imported text. A tiny exam is
useful for checking plumbing only. Keep a separate fresh set for final review.

## Train, compare and select

```bash
school train "$PAIRS" --epochs 1
read -rp 'Paste the version printed above: ' VERSION
school draft --version base
school draft --version "$VERSION"
```

Enter the same fictional context at both prompts. Review several unseen contexts
for voice, unwanted disclosure, invented facts and promises. Training masks
prompt tokens, limits each pair to 512 tokens, trains attention q/v adapters
and reloads the saved adapter against a fresh base. Each version has a
report.json with mean per-example reply loss on the exam. Lower means better
prediction of those tokens. It does not measure personality as a percentage.
The promotion gate compares with the unadapted base only. Compare against
the current active version too before replacing it.

### Compare with the active version

```bash
school compare "$VERSION" "$PAIRS"
```

The PC reloads the active adapter and candidate one at a time. With no active
adapter it uses the base. The JSON summary identifies both versions and shows
mean reply loss, wins and ties. Each example counts once. A win means lower
loss on that reply. Review actual drafts for style and factual accuracy before
switching. Comparing leaves the active model and rollback history untouched.

New training reports include a fingerprint of the exact exam pairs. Keep the
exam fixed when adding training examples. Reordering rows is fine. If either
report lacks the fingerprint or the exam changed, compare refuses to rank
the versions. Older versions still support drafts and rollback. Train fresh
candidates with a shared exam for a verified comparison. Keep reports private
along with the reviewed examples.

### Select or roll back

After reviewing the candidate, run

```bash
school promote "$VERSION" --reviewed
school draft
```

Promotion requires lower exam loss and your explicit review. Use
`school rollback` to restore the prior selection. Rolling back the first
promotion restores the base in the CLI and removes the adapter from the server.
Each training run starts from the original base. Do not modify live checkpoints
or registry files. Deleting a dataset does not remove learned information
from existing adapters.

## Optional Android draft endpoint

Use the existing VictorSMS PC token from pc/setup.sh or set VSMS_TOKEN to
a private random token of at least 32 characters. The server shares the
shim's authentication helper. Start from pc/ in the same shell after promotion.

```bash
python -m uvicorn persona.server:app --host 127.0.0.1 --port 8766 --no-access-log
```

For a connected Android phone with authorized USB debugging, run
`adb reverse tcp:8766 tcp:8766` on the PC. In Assistant & persona enter
`http://127.0.0.1:8766` as LLM URL with the matching PC token. Tap
**Find PC models** and select the promoted version. To switch back to
Ollama restore the previous PC URL and choose a model again. The standalone
service only implements the two authenticated picker routes. It has no legacy
chat fallback. After promotion or rollback refresh and reselect. Long prompts
are rejected above the smaller of 4,096 tokens or the model limit including
96 reserved output tokens. First use loads the model and may exceed the phone
timeout. Stop the service before training if memory is limited. Keep it
on loopback and remove the USB mapping with `adb reverse --remove tcp:8766`.

## Optional Ubuntu idle training

Use one private root per immutable base and profile. Transfer a complete reviewed
Teach Mode JSONL export privately to the PC. Set PAIRS, VPE_ROOT and VPE_BASE
as above. Keep the file owner-only. Replacing it atomically between exports is
preferable to editing in place. Start in pc/ with the virtual environment active.

```bash
chmod 600 "$PAIRS"
python -m persona.idle --root "$VPE_ROOT" run --data "$PAIRS" --base "$VPE_BASE"
python -m persona.idle --root "$VPE_ROOT" status
```

The default CPU job requires 30 training pairs and 10 exam pairs, 15 minutes
of login-session idle time and 15 minutes without a draft in the persona service
using this VPE_ROOT. These are adjustable operational defaults, not quality
thresholds. Use run --help for overrides. Missing logind session information
returns idle_unknown and skips training. A desktop that never reports idle will
need manual training. Other inference services, system load and available GPU
memory are not monitored. Avoid concurrent manual training or model advisor trials.

The worker checks for changed data between examples and checks activity roughly
every five seconds at training and evaluation boundaries, plus before publishing.
A long model load or batch can delay cancellation. Interrupted attempts restart
from scratch on the next eligible tick. A completed job is identified by export
bytes, base path and epoch count. Keep checkpoints immutable. A changed file may
start another run. The maximum export size is 16 MiB. Only completed candidates
are retained. Review with the draft and promote commands above. Automatic
training never changes the selected model.

### Enable or disable the timer

The unit expects ~/victorsms/pc and ~/.venvs/vsms-persona. Adjust the installed
unit for other locations. Use absolute paths without quotes or newlines in the
environment file. The following setup writes the dedicated Night School settings
and unit files and enables the timer for the current Linux user.

```bash
umask 077
mkdir -p "$HOME/.config/victorsms-pc" "$HOME/.config/systemd/user"
printf 'VPE_ROOT=%s\nVPE_BASE=%s\nPAIRS=%s\n' "$VPE_ROOT" "$VPE_BASE" "$PAIRS" > "$HOME/.config/victorsms-pc/night-school.env"
install -m 600 persona/victorsms-night-school.{service,timer} "$HOME/.config/systemd/user/"
systemctl --user daemon-reload
systemctl --user enable --now victorsms-night-school.timer
journalctl --user -u victorsms-night-school.service -n 20
```

The first check runs about two minutes after activation and repeats about
15 minutes after each job finishes while the user manager runs. To disable
future checks and stop any current attempt, run

```bash
systemctl --user disable --now victorsms-night-school.timer
systemctl --user stop victorsms-night-school.service
```

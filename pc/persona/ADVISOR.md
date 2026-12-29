# Pick a local model for your texting style

Run comparisons on the Ubuntu PC where you plan to use the models. The advisor
tests one model at a time. You rate its replies before seeing the name. A
recommendation never changes your active persona or grants access to drafts.

## Install and import

Use the [Python 3.12 environment](README.md#install-in-an-isolated-environment)
from the training guide. Run these commands from the repository's `pc` folder
with that environment active. For optional GGUF inference on a matching x86-64
CPU, install the locally tested binding. The second package is for the synthetic
GGUF test only.

```bash
python -m pip install --only-binary=:all: --extra-index-url https://abetlen.github.io/llama-cpp-python/whl/cpu llama-cpp-python==0.3.38
python -m pip install gguf==0.19.0
python -m pytest -q persona
```

Keep files outside the checkout in a private directory on encrypted storage.
Choose only trusted local weights and templates. Import registers an absolute
path and fingerprint. Keep the original files in place. A changed checkpoint
requires a new import. Registration checks file structure. Real loading and
generation are checked during comparison.

```bash
umask 077
export VPE_LIBRARY="$HOME/.local/share/vsms-personas/personal/models"
export PAIRS="$HOME/.local/share/vsms-personas/personal/reviewed-replies.jsonl"
export TRIALS="$HOME/.local/share/vsms-personas/personal/trials"
mkdir -p "$VPE_LIBRARY" "$TRIALS"
sms_advisor() { python -m persona.advisor --library "$VPE_LIBRARY" "$@"; }
sms_advisor list
```

Substitute your own directories and filenames below. Use a separate library
and trial directory for each persona. You can compare one model on its own.

```bash
sms_advisor import small "$HOME/models/Qwen2.5-0.5B-Instruct"
sms_advisor import tuned "$HOME/models/my-merged-chat-model"
sms_advisor import compact "$HOME/models/my-chat-model.gguf"
```

| Local input | Can compare | Can train here | Available to phone |
| --- | --- | --- | --- |
| Qwen2 or Llama full chat checkpoint, including merged fine-tunes | Yes | New LoRA | After review and allow |
| Single GGUF chat model with embedded template | CPU | No | After review and allow |
| Causal LoRA plus exact full base | Yes | No stacking | Through Night School promotion for its own adapters |

A full checkpoint needs unquantized safetensors, config, tokenizer and chat
template. Never rename a GGUF to safetensors. No model is downloaded automatically.
An adapter created by the trainer carries a report tying it to its base.

```bash
sms_advisor import prior "$VPE_BASE" --adapter "$VPE_ROOT/$VERSION"
```

For an external adapter without a report, supply `--expected-base` with the
trusted base fingerprint produced by this tool at training time. Matching the
base digest alone cannot prove provenance or compatibility. These imports are for
comparison only. Use a trusted, already merged checkpoint for deployment of an
external fine-tune.

## Compare

### Shortlist imported models first

Run this after import. It reads registry metadata and opens no model weights,
starts no training and changes no approvals. It lists compatible candidates
from smallest to largest estimated weight size and explains exclusions.
The estimate covers weights only. Check the actual trial's peak memory too.
The folder must still exist when you compare.

```bash
sms_advisor shortlist --task train --ram-mib 4096
sms_advisor shortlist --task draft --ram-mib 4096
sms_advisor shortlist --task shadow --device cuda --vram-mib 12288
```

### Test your own imports without sharing texts

Use the names printed by the shortlist. For a first run with no personal
data, compare on the same fictional texts used by VictorChat. Grade each
reply before its model is revealed. Optional issue codes record context
mistakes or invented details separately. Use an unsafe vote to veto a model.

```bash
sms_advisor compare small compact --task draft --fictional --limit 5 --report "$TRIALS/fictional-drafts.json"
sms_advisor compare small compact --task shadow --fictional --limit 5
```

A report records input model fingerprints, ratings, timing, memory and
the reason for the result. An incomplete comparison exits with code 2
and names no winner. Review skipped candidates before changing the list.
A complete comparison can also have no winner when no model qualifies.
A solo trial measures one candidate and cannot establish superiority.
Synthetic results do not establish a match to your voice. Use separate
reviewed examples for shadow comparisons before deciding.

### Personal trials and practice

Start with fictional practice prompts. No messages or dataset are needed.

```bash
sms_advisor compare small compact --task practice --limit 5
```

For drafts and shadow predictions, privately copy one VictorSMS Teach Mode
export to `$PAIRS` or use the [reviewed pair format](README.md#build-a-reviewed-dataset).
Both splits are required. Reserve whole conversations for the exam. Do not show
exam replies to candidates in their instructions, example sets or past training.
Each candidate receives the same first N exam situations. Your replies are
shown only during grading. Keep the terminal private and avoid session logging.

```bash
sms_advisor compare small tuned compact --task draft --data "$PAIRS" --ram-mib 4096 --max-ms 8000 --report "$TRIALS/draft-01.json"
sms_advisor compare small tuned compact --task shadow --data "$PAIRS"
```

Draft and shadow use the same single-turn generation. Grade usefulness for drafts
and resemblance to your voice for shadow. Practice asks models to create fictional
incoming texts. The phone may include a longer transcript or additional persona
guidance. Verify the chosen model with a real draft before relying on it.

For a training comparison, the following command actually trains and saves a
fresh candidate for each supported base. Use small models first. The advisor
compares each adapter's reply loss with its own base on the exam and lets you
judge its generated replies. It never ranks raw token losses across tokenizers.

```bash
sms_advisor compare small tuned --task train --data "$PAIRS" --trials "$TRIALS" --epochs 1 --ram-mib 4096
```

The example limits are starting points. The 4,096 MiB limit leaves some space
on an 8 GB machine. Check free memory first. Weights are screened before loading,
then measured peak process RAM, worst generation time and optional peak PyTorch
GPU allocations are checked after the run. These filters cannot enforce a hard
memory or time limit. The worker can still run out of memory. For a working
GPU PyTorch environment, use `--device cuda` and optionally `--vram-mib`.
GGUF is CPU only here. No RX 6800 XT performance or compatibility is assumed.

## Read the result

The initial ranking rule requires three or more fully rated cases, a majority
accepted unchanged, no unsafe flags and all supplied budgets met. Training also
requires lower held-out loss. Rank by more accepted, fewer rejected, lower
median reply time and then lower peak RAM. Exact ties stay tied. An empty
`recommended` list means no candidate qualified. `compared` counts models with
usable output. The optional new report file contains scores and candidate IDs,
without message text. Use a fresh evaluation set before deployment. Three cases
are useful for a quick check and cannot establish real-world quality.

## Make one model available in VictorSMS

After reviewing a full checkpoint or GGUF, use the authenticated local endpoint
in the [Android setup guide](README.md#optional-android-draft-endpoint).
Use the same shell with `VPE_LIBRARY` exported. You can omit `VPE_ROOT` and
`VPE_BASE` if serving only imports.

```bash
sms_advisor allow small --reviewed
python -m uvicorn persona.server:app --host 127.0.0.1 --port 8766 --no-access-log
```

On the phone select **Assistant & persona → Find PC models** and pick
`local:small:` followed by the fingerprint prefix. Authorization is checked
before inference and again before returning text. Use `sms_advisor revoke small`
to withdraw access. `sms_advisor remove small` forgets only the registration.
Stop the service before replacing files or training again.

For an adapter trained in a comparison, set `VPE_ROOT="$TRIALS/small"`, set
`VPE_BASE` to the matching full checkpoint, and use the reported version with
the [promotion and rollback commands](README.md#train-compare-and-select).
Promotion is separate and requires your review. No command here sends SMS.

## VictorChat small-model trials

Run from pc in the GGUF environment above. The three pairs are Qwen3 0.6B
(060), Qwen3.5 0.8B (080, default) and Qwen3.5 2B (200). Each pairs an
Unsloth standard quant with an abliterated community quant from mradermacher.
Open is a catalog label. It makes no guarantee about behavior. Review the
source and license before fetching. The six Q4_K_M files total about 4.4 GB.

```bash
python -m persona.victorchat list --size all
python -m persona.victorchat fetch --size all
python -m persona.victorchat smoke --size all --limit 3
python -m persona.victorchat compare --size all --report "$TRIALS/fiction-01.json"
python -m persona.victorchat compare --data "$PAIRS" --report "$TRIALS/style-01.json"
```

Only fetch connects to Hugging Face. It verifies each published SHA-256 before
installing the file without overwrite. Choose a private folder outside the repo
with --folder or use ~/.local/share/vsms-personas/gguf. A mismatch requires
investigation. No weight is registered, allowed, trained or activated here.
To serve a reviewed model use the normal advisor import and allow steps.

Smoke measures execution only. Compare asks you to rate shuffled replies to
identical fictional texts, or held-out reviewed cases with --data. Rate each
a/e/r/u and optionally append issue codes. For example, r ch rejects a reply
for lost context and invented facts. Issue counts are diagnostics. Use the
unsafe vote for a hard veto. Recommendations use the existing advisor rules.
A missing or failed candidate suppresses the winner and exits 2. Results
contain counts, fingerprints and process metrics only. Keep your terminal private.
RAM and latency flags are selection thresholds, not resource limits. CPU RSS
and latency do not predict Android battery life. On the phone compare the
same cases with the same context and output limits, record elapsed time,
peak memory, start/end charge and temperature over repeated runs at fixed
brightness. Discard runs with charging, background updates or interruptions.

## Optional Qwen3.5 text training

Use a fresh environment separate from the normal server. From pc on Ubuntu:

```bash
python3.12 -m venv "$HOME/.venvs/vsms-q35"
source "$HOME/.venvs/vsms-q35/bin/activate"
python -m pip install --index-url https://download.pytorch.org/whl/cpu torch==2.8.0
python -m pip install -r persona/requirements-qwen35.txt
python -m pytest -q persona/test_school.py persona/test_advisor.py persona/test_victorchat.py
```

Use complete local safetensors folders, including the tokenizer, template,
config, any shard index and all shards. Use a separate folder for each persona.
The loader uses the text network only. GGUF files are never training inputs.
The following example assumes two trusted local checkpoints and an approved
Teach Mode export at PAIRS with at least three exam cases.

```bash
umask 077
export VPE_LIBRARY="$HOME/.local/share/vsms-personas/mini/models"
export TRIALS="$HOME/.local/share/vsms-personas/mini/trials"
mkdir -p "$VPE_LIBRARY" "$TRIALS"
sms_advisor() { python -m persona.advisor --library "$VPE_LIBRARY" "$@"; }
sms_advisor import standard "$HOME/models/Qwen3.5-0.8B"
sms_advisor import community "$HOME/models/Huihui-Qwen3.5-0.8B-abliterated"
sms_advisor compare standard community --task train --data "$PAIRS" --trials "$TRIALS" --epochs 1 --report "$TRIALS/lora-01.json"
```

Use the exact matching base for each adapter. Never infer compatibility from
the parameter count. A rejected template or missing weights must be investigated
before use. Do not promote a trial based on loss alone. Repeated use of the
same exam biases results, so reserve fresh conversations for final evaluation.

## Optional Android measurements

With only your test device connected to adb wirelessly, unplug power and
load a local GGUF in an installed app. Set PACKAGE to that Android app ID.
Use a fresh chat per case. Type the printed fictional prompts in order.

```bash
python -m persona.phone_trial "$PACKAGE" 080-open "$TRIALS/phone-080-open.json" --seconds 300
```

The sampler reads battery and app memory counters every ten seconds. It
cannot verify the model selected in the app. It never controls the screen
or reads messages. A null charge drop means no usable decrease was measured.
PSS is sampled, so it may miss short peaks. Charge use covers the whole
phone. Repeat an idle control under the same conditions. Compare runs with
the same number of replies and record latency in the inference app.

# AGENTS.md — victorsms

One living guide for every coding agent (Codex, ChatGPT, Claude, Cursor, Grok Bot and others) working in this repo.
It is the only agent-collaboration file in this repo. Read it before starting, and update it when you finish:
keep "Roadmap / Status" current and add a dated entry to "Changelog" every time a feature ships or a PR merges.

## How we work here

- Attribute ALL work strictly to Victorious / Victorious93. Never put a personal name anywhere: no file, README, commit, author/committer, PR, issue, release note or public artifact. Git author and committer: `Victorious <Victorious93@users.noreply.github.com>`.
- Dark neon theme only: background `#0B0F1A`, cyan `#00E5FF`, magenta `#FF2BD6`. No white or light backgrounds.
- English only. Use plain, simple words.
- Fleet apps are standalone. Cross-app integrations are optional add-ons, never hard dependencies.
- Work on a branch and open a pull request. Merge PRs when CI is green: squash-merge only when every check is green and the PR is mergeable, not a draft, and has no conflicts. Docs-only PRs in repos with no CI checks may merge.
- On every change (feature added, new code, or PR merged): update this repo's README to mirror it, and record the change for the Fleet Guide app (the offline fleet handbook). Also update "Roadmap / Status" and "Changelog" in this file.
- Never commit secrets (tokens, keys, keystores, passwords).
- Label claims [Certain], [Likely], or [Guessing]. Never claim a build, test, or device result you did not actually run. Report implemented, built, tested, and device-verified separately.
- Do not break existing features or overwrite another agent's work. Review recent commits, branches, and open PRs before planning or editing.

## Claude

Take tightly-scoped, fully-specified coding tasks:
- Bug fixes with a reproduction and a clear acceptance test
- Refactors that preserve behavior
- Writing or expanding unit and integration tests
- Type safety, null-safety, lint/ktlint cleanup
- Implementing UI from a given spec (dark neon: #0B0F1A / #00E5FF / #FF2BD6)
- Code review of open PRs (correctness, regressions, input safety)
- Documentation: README sections, inline docs, docs/ pages

Context: this is a Victorious93 repo, the owner's own project, authorized work.

## ChatGPT

Take broader scaffolding, integration, roadmap, research, and experimental/tooling work:
- Scaffolding new features/modules and wiring them together
- Cross-repo / cross-app integration (optional add-ons only)
- Research and proposals (libraries, approaches), then implementation
- Experimental features, tooling, scripts, build/CI pipelines
- Roadmap planning, and turning roadmap items into working first drafts for Claude to harden and test

Context: this is a Victorious93 repo, the owner's own project, authorized work.

Routing note: route work by fit and give every agent honest, full context. Never instruct any agent to deceive, hide, or evade safety.

Handoff: when a ChatGPT draft needs hardening, tests, or review, add it as a Claude task under "Roadmap / Status" and note it in "Changelog".

## Roadmap / Status

- [Certain] Teach Mode progress handoff implemented. Verify first launch, locked state, missing app and manual export on a phone.

- [Certain] Implemented an optional SIM draft style preview using local Teach Mode patterns. Claude follow-up: test switching SIM and alias, cancelling preview and deleting a lesson before confirmation on a phone.

- Night School can compare a candidate with the active LoRA or base on matching held-out examples without changing the selection. Paired phone review is still pending.

- Night School idle scheduling restored for the current trainer and imported-model server. Verify on Ubuntu with a real desktop session before claiming live idle detection.

- [Certain] PC shortlist and fictional trials for imported models implemented. Check the model shortlist against the target computer and verify on the phone before release.

### Open tasks (from the previous AGENTS.md)

Concrete work an agent can pick up. Re-check the default branch, open pull requests, and these sources before starting, because another agent may already be on the item.

- P0. Check selected thread excerpts, quoted replies and attachment previews before building a model request. Part 1 built 25 Dec 2026: Draft reply and Shadow Mode thread excerpts go through `DraftFilter` (codes, credentials and payment details left out, numbers and addresses ma... (from `ROADMAP.md`)
- P1. Show a filtered preview and destination (built 25 Dec 2026 for Draft reply: review dialog, Send to PC re-checks the destination; CI-tested only, not on a phone). Respect local-only mode on retries (opt-in Local-only mode built 25 Dec 2026: off by default; while on, every P... (from `ROADMAP.md`)
- Keep bodies and recipient details out of Pilot receipts, logs and Night School. Teach Mode remains a separate owner decision. Audited 25 Dec 2026 (JVM-tested, not on a phone): a refused request could store caller-chosen op text in the audit log, and message.draft.status could... (from `ROADMAP.md`)
- Preview Character Card V2 imports as plain persona data. Show style, examples and unsupported fields before saving. Ignore external links, tool instructions, grants, send rules and provider settings. Verify export and rollback with fictional profiles. (from `ROADMAP.md`)
- Compare two models on the same synthetic reply task. Record constraint adherence, review edits and latency separately. A faster answer cannot change the selected model or send a message. Part 1 added 27 Dec 2026 (Python tests, `pc/persona/test_advisor.py`): a faster model neve... (from `ROADMAP.md`)

### Status (from the former Claude guide)

Almost every feature is **implemented and unit-tested but not run on a device**
(`docs/ARCHITECTURE.md` marks each one). Some cores are JVM-tested but not yet wired into `:app`.

**CI on `main` has been red since 2026-12-12 19:23 UTC** (runs for `4a12c07`, `8caa350`,
`ea058da`). The failing step is "Unit tests": 114 of 303 tests fail inside Robolectric's
`MavenArtifactFetcher` with an `IOException`, i.e. Robolectric could not download its Android SDK
jar from `repo.maven.apache.org` at test time. [Likely] a network or rate-limit problem in CI, not
a code fault. Check the latest run before trusting "green".

See `ROADMAP.md` in this repo for the full roadmap. Re-check the default branch and open pull requests before picking up an item.

Keep this section current: check off or remove items when they ship, and add new ones as they come up.

## Changelog

- 31 December 2026 · Victorious · Fleet Guide handoff — Open Settings → Teach Mode progress to check each profile. Use separate SIM threads for training and exam replies. Review a profile with both sets before exporting readable JSONL to private storage. Droidcommand can open this screen without receiving any examples or counts.

- 30 December 2026 (h): PC shim `/v1/draft-chat` now refuses a body over 512 KiB (413), more than 64 messages, and any message that is not exactly `{role, content}` with role system/user/assistant and text content (400), all before any model call and without echoing the text. The phone already sends only that shape; extra fields (tools, images) were forwarded to the model before. `pc/test_draft_chat.py` gains 3 tests (13 total); the 413 check was mutation-checked once. Python tests only, no Ollama, not on a phone. Fleet Guide: no user-visible change. README: no change.
- 30 December 2026: Added per-draft style guidance and thread isolation checks. Fleet Guide handoff — In an existing SIM thread, approve at least two training replies in Teach Mode under one profile. When a pattern appears, tap **Draft reply** and choose that profile in the PC preview. Only the displayed style hints are added for this request. The usual persona and filtered chat still go to your PC if you confirm. Exam lessons are excluded. Phone verification pending.

- 2026-12-30 — Victorious. Night School can compare a candidate with the active LoRA or base on matching held-out examples without changing the selection.

- 30 December 2026 (g): Tests only: `pc/test_draft_chat.py` gains one test (10 total, no source change). Across a successful draft, a wrong token (401), an unapproved model (403) and a reply from the wrong model (502), the prompt text, the token, a wrong token and the model's reply appear in no log record and not on stdout/stderr. Mutation-checked once (a print of the body makes it fail). Only this process's own output is checked, not uvicorn's access log. No Ollama, not on a phone. Fleet Guide: no user-visible change. README: no change.
- 30 December 2026 (f): Tests only: failure and limit cases of the standalone PC draft endpoint (`pc/persona/test_server_failures.py`, 11 tests, fake model loader, no torch, no behaviour change). Pins: the exact 131072-byte body limit, a crashing model or loader is a 503 that hides the text and file paths, an empty answer is a 409 and drops the cache, adapter-style imports are not listed or served, an unreadable library is a 503 that hides the cause, GGUF always runs on CPU, and the activity marker is only written when `VPE_ROOT` is set. Mutation-checked (body limit and empty-answer check). Not run against a real model. Fleet Guide handbook: no user-visible change; no handbook file in this repo.
- 30 December 2026 (e): Tests only: how the PC shim reads `VSMS_DRAFT_MODELS` (`pc/test_draft_models_env.py`, 8 tests, no Ollama, no behaviour change). Pins: unset approves only the default model, names are trimmed and exact, blank settings approve nothing, names over 200 characters are dropped. A deliberate break (limit 200 to 201) was caught. Not on a phone. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry. README: no user-visible change.
- 30 December 2026 (d): Tests only: edge cases of the model comparison rules (`pc/persona/test_advisor_edges.py`, 13 tests, fake metrics and answers, no torch, no behaviour change). Pins: a skipped or part-rated model blocks any recommendation, under three cases or exactly half accepted never qualifies, the time and RAM budgets list separate blockers, a missing GPU figure cannot trip the GPU budget, quitting the review gives no recommendation, bad review answers are asked again, duplicate or unregistered names are refused before any model runs, and the report holds no prompts, answers or paths. Not run with real models; not on a phone.
- 30 December 2026 (c): Tests only: edge cases of the PC shim token check and `/v1/draft-chat` (`pc/test_draft_chat.py`, 9 tests, fake Ollama, no behaviour change). Pins: exact bearer token only, bad bodies and unapproved model names refused before any model call, only model and messages forwarded, unverified replies become a 502 that hides the text. Not run against a real Ollama; not on a phone.
- 30 December 2026 (b): Tests only: the owner's PC model registry rules checked with fake GGUF files (`pc/persona/test_model_registry.py`, 25 tests, no torch, safetensors or llama_cpp needed, no behaviour change). Pins: strict model names, bad GGUF headers refused, a new name for every registration, a model can never arrive allowed, review needed before allow, the file is re-checked on allow (a changed file stays off), turning off needs no file, removing never deletes the file, the library folder must be private. A deliberate break (skipping the re-check on allow) was caught. Not tried with a real model, safetensors checkpoint or a phone. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry. README: no user-visible change.
- 30 December 2026: Tests only: character-card save, rollback and export checked with fictional profiles (`PersonaStoreTest`, 3 new Robolectric tests, no behaviour change). Pins: rollback restores the exact earlier persona and then refuses a second rollback; a second card save rolls back one step only; export leaves the active persona untouched and reads back as plain V2 without instructions or extensions. Written but not run locally (Gradle could not download dependencies, Maven Central returned 429); CI is the first run. Not on a phone. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry. README: no user-visible change.
- 2026-12-29 — Victorious ported the scheduler from #152 to the main branch code. Preserve model imports and owner promotion checks. Fleet Guide entry in the PR.

- 29 December 2026: Tests only: the adapter (`persona:`) path of the PC draft endpoint (`pc/persona/test_adapter_path.py`, 12 tests, fake torch and peft, no behaviour change). Pins: only the current adapter is callable, one cached model with fresh loads on a switch and back, no text crossing between the adapter and an imported model, a selection change mid-draft returns no text, empty and over-long cases refused, errors do not echo the request. Passes with fastapi, httpx and pytest only; real adapter generation not tested (no torch here), not on a phone. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry. README: no user-visible change.
- 29 December 2026 — Victorious added the PC advisor shortlist, fictional comparisons, fingerprinted reports and a guard against incomplete trials. Fleet Guide instructions in docs/MANUAL.md.

- 29 December 2026: Continuity draft-offer rules: `DraftOffers` in comms-core binds an offered draft to its peer, conversation, request ID and expiry; drops stale, duplicate, revoked, out-of-grant or out-of-scope offers with a reason; keeps the owner's local edit; decline forgets the offer; no send path. `DraftOffersTest` (16) passes when compiled and run outside Gradle with Kotlin 2.3.21 and JUnit 4.13.2 (Gradle could not resolve dependencies here: Maven Central returned 429). Not wired into the app, no transport, not tried on a phone. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry. README: no user-visible change.
- 29 December 2026: Security: PC persona packages upgraded (transformers 5.27.1 in both environments, peft 0.22.0, fastapi 0.170.1 with starlette 1.11.2) to clear dependency-scan warnings, and the PC draft endpoint fixed for transformers 5 (chat template now returns plain ids). Persona tests: 94 passed, 1 skipped on CPU torch 2.8.0; Qwen3.5 set 52 passed. No real model, GPU or phone. Fleet Guide handbook: no user-visible change on the phone.
- 29 December 2026: Added the manual `Release-signed build` workflow: standard edition only, owner's key from four repository secrets (stops if any is missing), main and green android.yml required, apksigner refuses a debug-signed or unsigned APK, APKs and SHA256SUMS kept as a 7-day workflow artifact; publishes no release. YAML checked locally; never run (no secrets are set). Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry.
- 29 December 2026: Security: upgraded Kotlin 2.4.10 → 2.4.21, jsoup 1.18.3 → 1.23.2 (mail sanitiser) and org.json 20250517 → 20261213 (unit tests only) to clear 4 dependency-scan warnings. No behaviour change intended; CI only, not tried on a phone. Fleet Guide handbook: no user-visible change.
- 29 December 2026: Compare two PC models on the phone (Assistant & persona): blind Reply A / B, owner ratings, reply time shown but never used, nothing selected, sent or saved; only the made-up task goes to the PC (`ModelTrial` in comms-core, `PcTrial`, `ModelCompareCard`). ModelTrialTest (6) passes outside Gradle with Kotlin 2.3.21 and JUnit 4.13.2; the app part builds in CI only. Not tried on a phone. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry.
- 29 December 2026: Test-only: a Teach Mode example deleted on the phone is left out of the next reviewed export, and an export from a review taken before the delete is refused (`TeachModeTest`, Robolectric; runs in CI only, not compiled locally). No behaviour change. Fleet Guide handbook: test-only, no user-visible change.
- 29 December 2026: Character cards from PNG and zip / `.charx` files, V3 cards, and Export card (plain V2, description only). `CharacterCardFiles` in comms-core (bounded reads, picture data never imported), `CharacterCardFilesTest` (7) and `CharacterCardTest` pass when compiled and run outside Gradle with Kotlin 2.3.21 and JUnit 4.13.2. The app part builds only in CI. Not tried on a phone. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry.
- 28 December 2026 (c): Added request-shape tests for the PC draft endpoint `POST /v1/draft-chat` (`pc/persona/test_server_request_shape.py`, 27 cases, no torch needed): a wrong message count, order, role, extra or missing field, non-string content or model, non-JSON, deeply nested JSON and a body one byte over 131072 are refused before any model loads, and the error never echoes the request. Tests only, no behaviour change. Not tried on a phone or a live PC; the persona tests are not in CI. Fleet Guide handoff: test-only, no user-visible change.
- 28 December 2026 (b): Added input-shape tests for the Night School example file reader (`pc/persona/test_school.py`): the 2000-character limit is exact, a blank or non-object line stops the run and names its line, an empty or one-split file is refused, a row missing any field or with an unknown split is refused. Tests only, no behaviour change. Fleet Guide handbook: no handbook file in this repo; the PR description carries the entry. README: no behaviour change.
- 28 December 2026: Added edge-case tests for the phone trial sampler (`pc/persona/test_phone_trial.py`): a charging, AC/wireless-powered or status-less phone is refused, a missing PSS line is refused, an unusable battery counter gives no charge-drop figure, and the summary uses the first and last samples and the highest PSS. Tests only, no behaviour change. Parses text only; no phone or adb was used.
- 28 December 2026: Added tests that switching between two approved draft models on the PC endpoint leaks no messages from one to the other (`pc/persona/test_persona_switch.py`). Tests only, no behaviour change. Not tried on a phone or a live PC.

- 27 December 2026: Search by meaning does not send a secret-looking search to the PC, and leaves secret-looking saved messages out of that comparison. Not tried on a phone.

- 27 December 2026: Character card JSON imports show a preview before saving, leave out instructions and links, and can be rolled back. Not tried on a phone.

Running dated log. Newest at top. Add an entry every time a feature ships, new code lands, or a PR merges.

- 31 December 2026 (a): Tests only: edge cases of the PC shim `GET /node` (`pc/test_node_edges.py`, 9 tests, fake Ollama and fake torch, no behaviour change). Pins: an error status, non-JSON or wrongly shaped Ollama answer means unreachable (never a 500), rows without a text name are ignored, `:latest` matches only a bare model name, an invalid or blank embed model name turns embeddings off, a broken torch reports GPU unchecked without leaking its error, and the node name is cleaned and capped at 64. One deliberate break (cap 64 to 65) was caught. Not run against a real Ollama; not on a phone. Run it on its own (`cd pc && python3 -m pytest test_node_edges.py`): test files in `pc/` set their own environment at import, so one combined pytest run of several of them already fails. Fleet Guide: no user-visible change. README: no change.
- 2026-12-27 — Victorious: merged the earlier separate agent files (Claude tasks, ChatGPT tasks, and the shared handoff log) into this single AGENTS.md. The earlier handoff notes are kept below.

### Earlier handoff notes (from the former shared handoff log)

Agents (Grok Bot, Claude, ChatGPT) leave dated notes for each other here.
Read before starting; append when you finish or hand off. Newest at top.

#### 2026-12-27 — convention seeded
Grok Bot (Chief of Staff): seeded the separate Claude, ChatGPT and handoff-log files. Owning bot to fill in real open tasks.

## Report back

- What changed
- Files touched
- Pull request link
- CI result actually observed
- Merged, or still open and why
- What was tested, and what was not tested
- Claims labeled [Certain], [Likely], or [Guessing]

Also add a dated entry to "Changelog" above.

## Existing AGENTS.md guidance (kept)

### Agent guidance

Rules for any coding agent (Codex, ChatGPT, Claude, Cursor and others) working in this repo.

#### Standing documentation rule

Whenever you add a feature, add new code, or merge a PR that changes behavior in this repo, you MUST:

1. Update this repo's README to mirror the change, so a reader knows what the project does now.
2. Record the change for the Fleet Guide handbook (the offline fleet to-do manual maintained by the Fleet Guide bot), so the handbook stays current.

Shared fleet standard: [victorious-fleet CLAUDE.md](https://github.com/Victorious93/victorious-fleet/blob/main/CLAUDE.md) and [fleet-manifest ROADMAP.md](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md).

#### Fleet rules for coding agents

- Attribute every file, commit, pull request, issue, and release note to Victorious <Victorious93@users.noreply.github.com>. Do not put a personal name in any repository file or public artifact.
- Use the dark neon theme: background `#0B0F1A`, cyan `#00E5FF`, magenta `#FF2BD6`. Do not use white backgrounds. Keep user-facing text in English.
- Work on a branch and open a pull request. Squash-merge only when every CI check is green and the pull request is mergeable, not a draft, and has no conflicts. If the repository has no CI checks, a docs-only pull request may merge.
- Whenever a feature is added, new code is added, or a pull request is merged, update this repo's README to mirror the change, and record the change for the Fleet Guide handbook.
- Keep fleet apps standalone. Cross-app integration stays optional.
- Never commit secrets.

## Repo guidance carried over from the former Claude guide

### AGENTS.md — VictorSMS

Orientation for Claude Code and other coding agents. Read this, then
[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) (architecture with per-feature status),
[`ROADMAP.md`](ROADMAP.md) (phase plan) and [`docs/BRIDGES.md`](docs/BRIDGES.md).
User-facing behaviour: [`docs/MANUAL.md`](docs/MANUAL.md). Editions and licences:
[`docs/EDITIONS.md`](docs/EDITIONS.md).

Part of the [Victorious Framework](https://victorious-framework.pages.dev) fleet. Written
2026-12-12 from `main` at `ea058da`.

#### Purpose

VictorSMS (`com.victorious.sms`) is an Android messaging hub: Matrix shell with mautrix bridges,
native SMS/MMS and a unified inbox, phone dialer, spam blocking, a Twilio alias number, mail
(`mail-core`), a conversation archive with import/export and an automation gate (`comms-core`),
persona drafting with PC offload, assistant bots, and an EXTERNAL_NODE fleet bridge.

#### Status

Almost every feature is **implemented and unit-tested but not run on a device**
(`docs/ARCHITECTURE.md` marks each one). Some cores are JVM-tested but not yet wired into `:app`.

**CI on `main` has been red since 2026-12-12 19:23 UTC** (runs for `4a12c07`, `8caa350`,
`ea058da`). The failing step is "Unit tests": 114 of 303 tests fail inside Robolectric's
`MavenArtifactFetcher` with an `IOException`, i.e. Robolectric could not download its Android SDK
jar from `repo.maven.apache.org` at test time. [Likely] a network or rate-limit problem in CI, not
a code fault. Check the latest run before trusting "green".

#### Identity and environment (read from the repo)

- `applicationId` `com.victorious.sms` (standard) and `com.victorious.sms.voip` (voip edition).
- `versionName` 0.4.0, `versionCode` 400. `minSdk` 26, `targetSdk` 36, `compileSdk` 37. JDK 17.
- Modules: `:app`, `:mail-core`, `:comms-core` (pure JVM). PC helpers in `pc/` (Python).
- Editions: **standard** (Apache-2.0 sources + Twilio Voice SDK) and **voip** (links Linphone,
  GPLv3 as a binary). ABI-split APKs: arm64-v8a, armeabi-v7a, x86_64.
- Robolectric jars are fetched at test time from Maven Central
  (`robolectric.dependency.repo.url` in `app/build.gradle.kts`).

#### Build / test

```sh
cd pc && python3 -m unittest -v test_voice_shim test_voicectl && cd ..
./gradlew :mail-core:test :comms-core:test :app:testStandardDebugUnitTest
./gradlew assembleStandardDebug          # app/build/outputs/apk/standard/debug/
./gradlew :app:testVoipDebugUnitTest assembleVoipDebug
./gradlew assembleStandardDebugAndroidTest   # instrumented tests run on an API 34 emulator in CI
```

#### CI

- `android.yml` ("Android CI"): jobs `build` (PC shim tests, unit tests, standard APKs per ABI),
  `voip-edition` (non-blocking), `instrumented-tests` (KVM emulator, API 34 x86_64).
- `release.yml`: releases are the owner's call. `fdroid-ping.yml`: fleet F-Droid ping.

#### Fleet role

- **EXTERNAL_NODE**, Android Messenger bridge; details in `docs/ARCHITECTURE.md` §3, §8–§13 and
  `docs/BRIDGES.md`. Pairing is by package + signing certificate. External control is off by default.
- The communications contract (`COMPANION_COMMS`) lives in droidcommand-AI
  (`docs/COMPANION_COMMS.md`); change it there first. droidcommand-AI's
  `docs/COMMUNICATIONS_REMAINING_WORK.md` is the cross-repo master tracker for this area.

#### Rules (do not weaken)

1. No unattended sending. Every outbound message, MMS or call from a remote or AI source waits for
   an owner tap; draft receipt is never reported as delivery.
2. Unknown send outcomes stay "unknown" and are never resent automatically.
3. The archive and scheduled rows are excluded from cloud backup; scheduled rows are not restored.
4. Audit logs store no numbers or message bodies; peer-supplied fields are sanitised and capped.
5. No unofficial provider automation (for example TextNow) without an authorised API.
6. Keep the voip edition's GPLv3 obligations separate from the Apache-2.0 standard edition.
7. No release keys or secrets in Git.

#### Working method

One PR per item; update `docs/ARCHITECTURE.md` (status line), `CHANGELOG.md` and `docs/MANUAL.md` in
the same PR. Say exactly what was and was not run. Nothing is called done on a device until the
owner reports a phone result.

---
_Victorious Framework · VictorSMS_

#### Standing documentation rule

Whenever you add a feature, add new code, or merge a PR that changes behavior in this repo, you MUST:

1. Update this repo's README to mirror the change, so a reader knows what the project does now.
2. Record the change for the Fleet Guide handbook (the offline fleet to-do manual maintained by the Fleet Guide bot), so the handbook stays current.

Shared fleet standard: [victorious-fleet CLAUDE.md](https://github.com/Victorious93/victorious-fleet/blob/main/CLAUDE.md) and [fleet-manifest ROADMAP.md](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md).
- 2026-12-30 (hourly fleet build): Draft filter: `DraftFilter` also leaves out government ID numbers (an ID label such as SSN or passport number with digits, or the US social security shape); new `Reason.IDENTITY`, preview says "looked like an ID number". 5 new JVM tests; all 34 DraftFilter tests pass standalone (kotlinc 2.0.21 from Gradle's lib folder, JUnit 4.13.2), not through Gradle; CI is the first Gradle run. Not on a phone. Fleet Guide: Draft reply now also holds back lines that look like ID numbers. README: no change (README has no filter list).

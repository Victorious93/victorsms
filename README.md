<div align="center">

<img src="docs/assets/logo.png" alt="VictorSMS logo: a glass chat bubble with a neon V and signal waves" width="320" />

# VictorSMS

**One inbox for texts, calls, email and chat networks, with a second number you own and spam blocking built in.**

Works on its own; fleet integration (droidcommand-AI) is optional

<p>
  <a href="https://github.com/Victorious93/victorsms/releases"><img src="https://img.shields.io/github/v/release/Victorious93/victorsms?include_prereleases&style=flat-square&label=Release&labelColor=0B0F1A&color=00E5FF" alt="Latest release" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-FF2BD6?style=flat-square&labelColor=0B0F1A" alt="License: Apache-2.0" /></a>
  <a href="https://github.com/Victorious93/victorsms/actions/workflows/android.yml"><img src="https://img.shields.io/github/actions/workflow/status/Victorious93/victorsms/android.yml?branch=main&style=flat-square&label=Android%20CI&labelColor=0B0F1A&color=00E5FF" alt="Android CI" /></a>
  <a href="https://victorious-framework.pages.dev"><img src="https://img.shields.io/badge/Fleet-Victorious_Framework-FF2BD6?style=flat-square&labelColor=0B0F1A" alt="Victorious Framework fleet" /></a>
</p>

</div>

**Package id:** `com.victorious.sms` (standard edition). The voip edition uses `com.victorious.sms.voip` and can be installed beside it.

> **Testing status:** CI builds the standard debug APK and runs the unit tests (`mail-core`, `comms-core`, and the app). Nothing has been tested on a real device, or against a live Twilio account, a Matrix homeserver, or the PC AI stack. The latest published APKs ([v0.4.0](https://github.com/Victorious93/victorsms/releases/tag/v0.4.0)) were built from commit `2e0672a`; anything merged after that is in `main` but **not** in them.

## Why VictorSMS

- **[Choose a local texting model](pc/persona/ADVISOR.md#shortlist-imported-models-first).** Filter imports by task and memory, compare them on fictional texts or reviewed examples, and see why a model qualified. An incomplete run recommends nothing.

Most unified inboxes only gather chats. VictorSMS is also the phone app around them:

- **A second number you own.** Text and call from a real number in your own Twilio account, chosen per chat, with an alias inbox. The price shows before every paid send, call or number purchase, and nothing happens until you confirm.
- **Spam blocking for calls and texts.** Android call screening, a blocklist with number patterns and keywords, and a Spam folder; blocked texts never reach the inbox.
- **A dialer and email in the same app**, beside SMS and MMS.
- **Chat networks on your terms.** WhatsApp, Telegram, Signal and more come in through mautrix bridges on a Matrix homeserver you run, set up from **Settings → Connect chat networks**.
- **Nothing sends behind your back.** Remote, scheduled and AI-drafted messages wait for your tap, and an uncertain send is never resent automatically.

The first-run screen walks through these, and none of them is required. As the status note below says, none has been tried on a phone yet.

## Features

- [Compare texting adapters](pc/persona/README.md#compare-with-the-active-version) on the same reviewed exam before switching. The PC reports losses and per-reply win counts. You keep control of promotion.
- [Night School idle training](pc/persona/README.md#optional-ubuntu-idle-training) lets a private Ubuntu PC train from reviewed examples while you are away. You choose whether to activate each candidate.

Everything optional stays **off by default**. Each item is described in the [manual](docs/MANUAL.md). Items below are in the code; none of them have been tried on a phone.

- **Native SMS and MMS**, plus a unified inbox.
- **Email** in that inbox (IMAP/SMTP, an outbox that protects against uncertain sends, and desktop drafts that wait for your review). Included in the `v0.3.0` pre-release.
- **Matrix** multi-account client (Matrix Rust SDK). Needs a sliding-sync homeserver.
- **Conversation archive and Import Center** (import wizard, Update, Undo, share target; optional recording of new texts, off by default). Included in `v0.3.0`. Tested on the JVM and under Robolectric only.
- **Export one saved conversation** to CSV, JSON or plain text through the system file picker (Saved conversations → Export). VictorSMS reads its own CSV and JSON back in. It is **VictorSMS's own layout, not TextNow's** (TextNow does not publish its export format), and the file is **not encrypted**. Included in `v0.3.0`; the picker has never run on a device.
- **Scheduled texts** from a saved one-to-one SMS conversation. An inexact alarm sends the text you wrote; one that is more than 15 minutes late is marked missed and never sent late, and a send interrupted by a crash is never resent. Pending, missed and uncertain texts are listed in Settings. Included in `v0.3.0`; no real alarm or carrier send has ever run on a device.
- **Phone dialer** (`ROLE_DIALER`, in-call screen, call log) and **spam blocking** (call screening, blocklist, Spam folder).
- **Second number:** send texts and place calls from an owned Twilio alias, with a per-chat identity picker and an alias inbox. The app shows the price and waits for confirmation before any paid send, call, or number purchase. This is a real number you own, not a spoofed one. Twilio has not been tested live.
- **Alias calls** over the Twilio Voice SDK in the standard edition (the old SIP-calling stub was replaced).
- **Phone-to-phone relay** between two devices that both run the app (paired over mutual TLS, with on-device approval for remote sends and calls).
- **Persona drafter and voice notes**, behind a consent gate. The LLM and TTS run on a PC; a setup script is in [`pc/`](pc/README.md). That script has been statically checked but **has not been run on the real PC**.
- **In-app bots:** a summarizer/triage bot and a droidcommand-AI fleet command bot.
- **SMS remote-command trigger:** a sender whitelist and a code word forward a command to droidcommand-AI (`sms.remote_command.forward`). VictorSMS **forwards only; it never executes** remote commands.
- **Fleet bridge** (optional): pairing with other fleet apps, node status, config export/import, and remote SMS that still needs a tap on the phone. A read-only **assistant connector** can open archive conversations you switch on one by one (off by default); that is included in `v0.3.0` and has not been run against the real droidcommand-AI or on a device. Paired droidcommand-AI can also hand over drafts that you review and approve in the app (see the [changelog](CHANGELOG.md)).
- **Fleet theme:** when VictorLaunch is installed and lists VictorSMS as a trusted app, the shared theme is applied live; otherwise the built-in neon theme is used.
- **Two editions** (see [docs/EDITIONS.md](docs/EDITIONS.md)): **standard** (Apache-2.0 sources, Twilio Voice SDK, no SIP engine) and **voip** (`com.victorious.sms.voip`, GPLv3 binary because it links Linphone, no Twilio Voice SDK). CI builds it on every change (the `voip-edition` job runs `assembleVoipDebug`) and it currently compiles. No voip APK is in the GitHub release, and the SIP engine has never been run against a real server.

## Screenshots

No screenshots have been captured yet. Real ones will be added after testing on a device; none of the images in this repo are app screenshots.

## Install / download

**Debug-signed pre-release, not finished software.** It is signed with this repo's public debug key. A manual **Release-signed build** workflow (`.github/workflows/release-signed.yml`) can build the standard edition with your own key once you add the four `VICTORSMS_RELEASE_*` secrets; it stops if any is missing, refuses a debug-signed APK, and keeps the APKs as a 7-day workflow artifact without publishing a release. It has not been run yet. Sideload only; not Play Store or production-signed. Install only if you understand the risk. The APKs attached to the release were not run on any device or emulator.

- Latest release: [v0.4.0](https://github.com/Victorious93/victorsms/releases/tag/v0.4.0) (pre-release, published 3 December 2026, built from commit [`2e0672a`](https://github.com/Victorious93/victorsms/commit/2e0672aa9a2c0b3baf5399a46423fdc5cfc30957))
- Per-ABI debug APKs (standard edition only; file names changed from v0.2.0):
  - [`app-standard-arm64-v8a-debug.apk`](https://github.com/Victorious93/victorsms/releases/download/v0.4.0/app-standard-arm64-v8a-debug.apk) — arm64-v8a, about 95 MB
  - [`app-standard-armeabi-v7a-debug.apk`](https://github.com/Victorious93/victorsms/releases/download/v0.4.0/app-standard-armeabi-v7a-debug.apk) — armeabi-v7a, about 68 MB
  - [`app-standard-x86_64-debug.apk`](https://github.com/Victorious93/victorsms/releases/download/v0.4.0/app-standard-x86_64-debug.apk) — x86_64, about 101 MB
- Checksums: [`SHA256SUMS`](https://github.com/Victorious93/victorsms/releases/download/v0.4.0/SHA256SUMS) — verify with `sha256sum -c SHA256SUMS`

> **APK size:** builds from `main` after 15 December 2026 store native libraries compressed, so the arm64 debug APK is about 48 MB instead of 95 MB (it takes more space once installed). Details in [docs/EDITIONS.md](docs/EDITIONS.md#apk-size).

> **What `v0.4.0` contains:** everything merged through pull request #60 (commit `2e0672a`). Compared with `v0.3.0` that adds carrier MMS, per-message SIM selection and send-outcome tracking, the remote action log, Matrix rooms ordered by latest activity, and review fixes; the [changelog](CHANGELOG.md) lists each change. The `SHA256SUMS` file matches all three APKs. None of it has run on a real device.

> **Merged after `v0.4.0` (in `main`, not in the release APKs).** All of this is host-tested only (JVM and Robolectric); none of it has run on a phone or against the real droidcommand-AI.
>
> - **On-device multi-persona library** with a safe switch (stored personas are kept when you autosave before switching).
> - **Search by meaning and secrets** (27 December 2026): a secret-looking search is not sent to the PC, and secret-looking saved messages are left out of that comparison. Not tried on a phone.
> - **Compare two PC models** (29 December 2026): ask two approved PC models the same made-up task, rate Reply A and Reply B before seeing which is which. Reply time is shown but never decides, and nothing is selected, sent or saved. Not tried on a phone.
> - **Character card preview** (27 December 2026): a Character Card JSON import shows style and examples before saving, leaves out instructions, extensions and web links, and can be rolled back. Since 29 December 2026 it also reads cards inside PNG pictures and zip / `.charx` files, and **Export card** writes the persona as a plain card. Not tried on a phone.
> - **Fleet bridge ops** over `EXTERNAL_NODE` (External control stays off by default): `sms.list_threads` and `sms.read_thread`, one exact shared conversation preview without listing the archive, and `persona.list` / `persona.switch`. `persona.switch` needs its own **Switch persona** grant, separate from Read-only. Refused bridge callers are logged (rate-limited).
> - **Fixes:** the SIM that receives a message is now used and recorded (MMS download on a dual-SIM phone); an email whose character set Java does not know no longer blocks its folder from syncing; a refused email recipient is now shown as Rejected, not "may have been delivered"; discarded messages leave the Outbox; IMAP sync no longer skips older mail in a large mailbox.
> - **Private AI drafts** (30 December 2026): before a draft request goes to the PC, Draft reply leaves out a line that looks like a government ID number, and a line with a password or token inside a link. Not tried on a phone.
> - **Safety checks:** drafts stay declined after an encrypted reload, paired draft review cannot submit after consent is revoked, and live-thread privacy rules fail closed.
> - **Docs:** a provider audit ([docs/PROVIDERS_AUDIT.md](docs/PROVIDERS_AUDIT.md)) of send limits, SIM handling, delivery status and retry rules as the code implements them, plus a [CLAUDE.md](CLAUDE.md) and [ROADMAP.md](ROADMAP.md) phase plan. The full list is under *Unreleased* in the [changelog](CHANGELOG.md).

Older pre-releases, [v0.3.0](https://github.com/Victorious93/victorsms/releases/tag/v0.3.0), [v0.2.0](https://github.com/Victorious93/victorsms/releases/tag/v0.2.0) and [v0.1.0-debug](https://github.com/Victorious93/victorsms/releases/tag/v0.1.0-debug), are still available. They use the older file names `app-<abi>-debug.apk`.

## Build from source

JDK 17. Kotlin + Jetpack Compose. minSdk 26, compileSdk 37, targetSdk 36.

```sh
./gradlew :mail-core:test :comms-core:test :app:testStandardDebugUnitTest
./gradlew assembleStandardDebug
```

That builds the **standard** edition (Apache-2.0 sources + Twilio Voice SDK; no SIP engine). ABI-split outputs land under `app/build/outputs/apk/standard/debug/`.

The **voip** edition (`assembleVoipDebug`, package `com.victorious.sms.voip`) links Linphone and is licensed GPLv3 as a binary. See [docs/EDITIONS.md](docs/EDITIONS.md). CI tries that assemble in a non-blocking job.

Debug builds use this repo's fixed debug keystore at `app/debug.keystore`. It is not a release key. Release keys are never committed; a release signing config is created only when the `VICTORSMS_RELEASE_*` environment variables are all set.

The PC-side persona and voice stack is a separate setup: see [pc/README.md](pc/README.md). The PC draft endpoint refuses malformed requests before loading any model (request-shape tests in `pc/persona/`; not run on a live PC). The script has not been run on the real PC yet.

## Manual

Open Settings → Teach Mode progress to check each profile. Use separate SIM threads for training and exam replies. Review a profile with both sets before exporting readable JSONL to private storage. Droidcommand can open this screen without receiving any examples or counts.

In an existing SIM thread, approve at least two training replies in Teach Mode under one profile. When a pattern appears, tap **Draft reply** and choose that profile in the PC preview. Only the displayed style hints are added for this request. The usual persona and filtered chat still go to your PC if you confirm. Exam lessons are excluded.

How-to: [docs/MANUAL.md](docs/MANUAL.md)

Also: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) · [docs/BRIDGES.md](docs/BRIDGES.md) · [docs/EDITIONS.md](docs/EDITIONS.md)

## License

The standard edition and this repository's own source files are Apache-2.0 — see [LICENSE](LICENSE).

Third-party: the QR scanner and encoder (zxing-android-embedded 4.3.0 and ZXing core) are Apache-2.0 and ship in both editions. SQLCipher for Android 4.21.0 (BSD-style, with OpenSSL under Apache-2.0 and SQLite in the public domain) encrypts the archive in both editions; its notice is in the manual. See [docs/EDITIONS.md](docs/EDITIONS.md).

The voip edition binary, if distributed, is GPLv3 because it links Linphone — see [LICENSE-GPL-3.0](LICENSE-GPL-3.0) and [docs/EDITIONS.md](docs/EDITIONS.md). That is an engineering split, not legal advice.

## Security checks

`.github/workflows/security-scan.yml` scans for committed secrets (gitleaks, full git history) and known-vulnerable dependencies (osv-scanner, plus direct Gradle dependencies) on every pull request, on pushes to `main` and weekly. It is report-only: findings show as warnings and in the run summary, with secret values redacted, and never block a merge.

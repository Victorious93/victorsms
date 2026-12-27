# CLAUDE.md — VictorSMS

Orientation for Claude Code and other coding agents. Read this, then
[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) (architecture with per-feature status),
[`ROADMAP.md`](ROADMAP.md) (phase plan) and [`docs/BRIDGES.md`](docs/BRIDGES.md).
User-facing behaviour: [`docs/MANUAL.md`](docs/MANUAL.md). Editions and licences:
[`docs/EDITIONS.md`](docs/EDITIONS.md).

Part of the [Victorious Framework](https://victorious-framework.pages.dev) fleet. Written
2026-12-12 from `main` at `ea058da`.

## Purpose

VictorSMS (`com.victorious.sms`) is an Android messaging hub: Matrix shell with mautrix bridges,
native SMS/MMS and a unified inbox, phone dialer, spam blocking, a Twilio alias number, mail
(`mail-core`), a conversation archive with import/export and an automation gate (`comms-core`),
persona drafting with PC offload, assistant bots, and an EXTERNAL_NODE fleet bridge.

## Status

Almost every feature is **implemented and unit-tested but not run on a device**
(`docs/ARCHITECTURE.md` marks each one). Some cores are JVM-tested but not yet wired into `:app`.

**CI on `main` has been red since 2026-12-12 19:23 UTC** (runs for `4a12c07`, `8caa350`,
`ea058da`). The failing step is "Unit tests": 114 of 303 tests fail inside Robolectric's
`MavenArtifactFetcher` with an `IOException`, i.e. Robolectric could not download its Android SDK
jar from `repo.maven.apache.org` at test time. [Likely] a network or rate-limit problem in CI, not
a code fault. Check the latest run before trusting "green".

## Identity and environment (read from the repo)

- `applicationId` `com.victorious.sms` (standard) and `com.victorious.sms.voip` (voip edition).
- `versionName` 0.4.0, `versionCode` 400. `minSdk` 26, `targetSdk` 36, `compileSdk` 37. JDK 17.
- Modules: `:app`, `:mail-core`, `:comms-core` (pure JVM). PC helpers in `pc/` (Python).
- Editions: **standard** (Apache-2.0 sources + Twilio Voice SDK) and **voip** (links Linphone,
  GPLv3 as a binary). ABI-split APKs: arm64-v8a, armeabi-v7a, x86_64.
- Robolectric jars are fetched at test time from Maven Central
  (`robolectric.dependency.repo.url` in `app/build.gradle.kts`).

## Build / test

```sh
cd pc && python3 -m unittest -v test_voice_shim test_voicectl && cd ..
./gradlew :mail-core:test :comms-core:test :app:testStandardDebugUnitTest
./gradlew assembleStandardDebug          # app/build/outputs/apk/standard/debug/
./gradlew :app:testVoipDebugUnitTest assembleVoipDebug
./gradlew assembleStandardDebugAndroidTest   # instrumented tests run on an API 34 emulator in CI
```

## CI

- `android.yml` ("Android CI"): jobs `build` (PC shim tests, unit tests, standard APKs per ABI),
  `voip-edition` (non-blocking), `instrumented-tests` (KVM emulator, API 34 x86_64).
- `release.yml`: releases are the owner's call. `fdroid-ping.yml`: fleet F-Droid ping.

## Fleet role

- **EXTERNAL_NODE**, Android Messenger bridge; details in `docs/ARCHITECTURE.md` §3, §8–§13 and
  `docs/BRIDGES.md`. Pairing is by package + signing certificate. External control is off by default.
- The communications contract (`COMPANION_COMMS`) lives in droidcommand-AI
  (`docs/COMPANION_COMMS.md`); change it there first. droidcommand-AI's
  `docs/COMMUNICATIONS_REMAINING_WORK.md` is the cross-repo master tracker for this area.

## Rules (do not weaken)

1. No unattended sending. Every outbound message, MMS or call from a remote or AI source waits for
   an owner tap; draft receipt is never reported as delivery.
2. Unknown send outcomes stay "unknown" and are never resent automatically.
3. The archive and scheduled rows are excluded from cloud backup; scheduled rows are not restored.
4. Audit logs store no numbers or message bodies; peer-supplied fields are sanitised and capped.
5. No unofficial provider automation (for example TextNow) without an authorised API.
6. Keep the voip edition's GPLv3 obligations separate from the Apache-2.0 standard edition.
7. No release keys or secrets in Git.

## Working method

One PR per item; update `docs/ARCHITECTURE.md` (status line), `CHANGELOG.md` and `docs/MANUAL.md` in
the same PR. Say exactly what was and was not run. Nothing is called done on a device until the
owner reports a phone result.

---
_Victorious Framework · VictorSMS_

## Standing documentation rule

Whenever you add a feature, add new code, or merge a PR that changes behavior in this repo, you MUST:

1. Update this repo's README to mirror the change, so a reader knows what the project does now.
2. Record the change for the Fleet Guide handbook (the offline fleet to-do manual maintained by the Fleet Guide bot), so the handbook stays current.

Shared fleet standard: [victorious-fleet CLAUDE.md](https://github.com/Victorious93/victorious-fleet/blob/main/CLAUDE.md) and [fleet-manifest ROADMAP.md](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md).

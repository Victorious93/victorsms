# VictorSMS editions and licensing

| Edition | Task | Contains | Licence of the distributed binary |
|---|---|---|---|
| **standard** | `assembleStandardRelease` | Apache-2.0 sources, Twilio Voice SDK (alias calls), Firebase push, zxing-android-embedded (relay-pairing QR, Apache-2.0); **no** SIP engine | Apache-2.0 for our code; Twilio Voice SDK under Twilio's terms |
| **voip** (`.voip` app id) | `assembleVoipRelease` | Same sources + Linphone SDK (own SIP server calling) + zxing-android-embedded (QR provisioning, Apache-2.0); **no** Twilio Voice SDK, no Firebase | **GPLv3** (see `LICENSE-GPL-3.0`) because it links Linphone |

Our own source files stay Apache-2.0 (one-way compatible with GPLv3); the voip *binary* as a whole is GPLv3, so anyone distributing it must offer the corresponding source of the whole app. The editions can be installed side by side. Twilio SMS/REST features (no SDK) exist in both.
This is an engineering split, not legal advice: have the licences reviewed before publishing the voip edition, including Linphone's own third-party components.
Status: both editions compile here (`assembleStandardDebug`, `assembleVoipDebug`; CI builds the voip edition as a non-blocking job). `LinphoneSipEngine` pins the server certificate (`CertPin`, unit-tested) but has **never run on a device or against a SIP server**.

## voip-only extras

- **SIP provisioning screen** (`app/src/voip/.../SipProvisioningActivity.kt`): scan the `victor-voip add-device` QR code or paste its JSON, review the server and pin, Test connection via `CertPin`, confirm, and save encrypted. The parser and review helpers (`SipProvisioning`) live in shared sources so CI unit-tests them.
- **QR scanner**: `com.journeyapps:zxing-android-embedded:4.3.0` (Apache-2.0, with `com.google.zxing:core`, Apache-2.0) is an `implementation` dependency of **both** editions since the relay-pairing QR scan (14 December 2026): the voip edition uses it for SIP provisioning and relay pairing, the standard edition only for relay pairing. Both declare the `CAMERA` permission (asked at runtime, only when you tap a Scan button) and camera hardware as not required, so the app still installs on devices without a camera. Apache-2.0 is one-way compatible with the voip edition GPLv3 and with the standard edition Apache-2.0 (nothing to relicense).
- **Archive encryption**: net.zetetic:sqlcipher-android:4.21.0 (BSD-style Community Edition licence; bundles OpenSSL, Apache-2.0, and SQLite, public domain) and androidx.sqlite 2.7.0 (Apache-2.0) are implementation dependencies of **both** editions since 14 December 2026. Both licences are compatible with the standard edition Apache-2.0 and the voip edition GPLv3. The BSD notice is reproduced in docs/MANUAL.md, which ships as the in-app Help.

## APK size

Measured on the v0.4.0 pre-release (`app-standard-arm64-v8a-debug.apk`, 95.4 MB): 76.5 MB was native
libraries stored **uncompressed** (`libmatrix_sdk_ffi.so` 64.7 MB, `libtwilio_voice_android_so.so`
11.6 MB; both already stripped of debug symbols), and 46.6 MB of dex code stored compressed to 17.5 MB.

Since 15 December 2026:

- **Native libraries are compressed in the APK** (`packaging.jniLibs.useLegacyPackaging = true`), in
  every build. The two libraries compress to about 28 MB, so the download roughly halves. The trade-off:
  Android extracts the libraries when it installs the app, so the space used on the phone after install
  is larger than before (APK plus about 76 MB of extracted libraries). For an app installed from GitHub
  the download is what people see first; switch the flag back if install space matters more.
- **Release builds use R8 and resource shrinking** (`app/proguard-rules.pro`). CI builds an unsigned
  standard release on every push and reports its size. Published pre-releases are still **debug** builds
  (`release.yml`), so R8 does not reach users until the owner decides to publish release builds, and a
  shrunk build has **not been run on a phone**: the Matrix SDK uses JNA and Twilio and Linphone use JNI,
  which R8 can break at run time even when the build passes.
- Measured in CI on 15 December 2026 (job summaries of the `build` and `release-size` jobs):

  | ABI | v0.4.0 debug | debug now | release with R8 (unsigned) |
  |---|---|---|---|
  | arm64-v8a | 95.4 MB | 47.9 MB | 31.2 MB |
  | armeabi-v7a | 68.4 MB | 43.7 MB | 28.1 MB |
  | x86_64 | 101.3 MB | 50.4 MB | 33.1 MB |

- The Matrix Rust SDK dominates and cannot be shrunk from here. A smaller Matrix client would mean a
  different SDK, which is a larger decision.
- **Importers for Signal, Messenger and Instagram exports** (15 December 2026): no new dependency and no third-party code. They read the published output shape of signalbackup-tools (GPL-3.0) and signal-export (AGPL-3.0), which are separate programs the owner runs on a computer; nothing of either is bundled, copied or linked, so neither licence applies to VictorSMS.

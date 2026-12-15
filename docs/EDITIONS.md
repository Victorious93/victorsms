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

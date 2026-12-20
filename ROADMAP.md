# Roadmap — VictorSMS

Phase plan. Status: **done** = merged with tests · **next** · **queued** · **owner** = needs the
owner (device, carrier, decision or release). Nothing has been run on a phone yet. Per-feature
detail lives in `docs/ARCHITECTURE.md`; the cross-repo communications tracker is droidcommand-AI
`docs/COMMUNICATIONS_REMAINING_WORK.md`. Part of the
[Victorious Framework](https://victorious-framework.pages.dev) fleet. Written 2026-12-12.

## Built (summary, from `docs/ARCHITECTURE.md`)

| Area | Status |
|---|---|
| Matrix shell, multi-account, mautrix bridges | done, not device-tested |
| Native SMS/MMS, unified inbox, owner-reviewed MMS drafts | done, not device-tested |
| Phone dialer, spam call/text blocking | done, not device-tested |
| Twilio alias number, second identity, alias calls; voip edition with Linphone and certificate pin | done, Twilio not tested live |
| Fleet bridge: envelope, `node.status.get`, config export/import, remote `sms.send`, remote-action audit log | done, not device-tested |
| Persona drafter, multi-persona library, voice notes (PC side separate) | done, not device-tested |
| Assistant bots (summarizer, fleet bot), SMS remote-command trigger (forward-only) | done, not device-tested |
| Conversation archive, import, export, automation gate (`comms-core`) | done |
| Scheduled texts: core and Android engine, settings screen | done, a real alarm has never fired |
| Mail (`mail-core`), outbox | done, not device-tested |

## Phase queue

| # | Item | Status | Notes |
|---|---|---|---|
| 0 | Make the unit-test job reliable again: Robolectric's Android jar download from Maven Central fails in CI | done | #88: Gradle resolves the jars and Robolectric runs offline. CI on `main` was green on `ed4871a`. |
| P0 | Device and carrier tests: default SMS role, carrier MMS with a consenting recipient, multi-SIM, dialer, fleet pairing, remote send approval, emergency stop | owner | Release gates in droidcommand-AI `COMMUNICATIONS_REMAINING_WORK.md`. |
| 1 | Provider audit: official SMS/MMS, email and provider capabilities, size limits, multi-SIM, delivery status, retry rules | first pass done | `docs/PROVIDERS_AUDIT.md`, from the code only; published carrier/Android/Twilio limits not checked. |
| 1a | Fix audit gaps: failed MMS download handling, receiving-SIM for MMS download and stored messages, Twilio unknown-outcome state | next | `docs/PROVIDERS_AUDIT.md` "Gaps found". Receiving SIM (gaps 2 and 3) fixed in code, not device-tested; failed MMS downloads (1) now raise one generic notice and are listed in SMS activity with an owner-tapped Try again, not device-tested; Twilio now shows an unknown outcome (4), warns before the same message is sent again, and lets the owner check unknown sends against Twilio's sent list or clear them, not tested against Twilio. A refused "reply with text" now raises a notice (6), not device-tested. |
| 2 | Import/handoff for unsupported services (redacted exports for parser tests) | in progress | Telegram Desktop JSON chat export reader added (synthetic fixtures; not yet checked against a real export). Signal text exports (signalbackup-tools, signal-export) and Facebook Messenger / Instagram JSON readers added 15 Dec 2026 (synthetic fixtures; not checked against real exports). Google Voice Takeout text threads (.html) added 15 Dec 2026 (synthetic fixture; not checked against a real Takeout). Signal encrypted .backup files, iMessage and HTML exports are not supported. TextNow live automation stays out of scope. |
| 3 | Audio bridging for alias calls and voice notes sent as MMS or Matrix audio | in progress | 15 Dec 2026: voice notes can be sent as carrier MMS (review step then Send MMS) or to a Matrix room (confirm box), and received Matrix audio plays from memory; JVM and emulator-tested pieces only, not device-tested. Call-audio bridging (relay and alias calls) is not built and needs device work. See ARCHITECTURE section on audio bridging. |
| 4 | QR exchange for phone-to-phone relay pairing | done (not device-tested) | Don approved the camera permission on 14 Dec 2026. The waiting phone shows a QR, the other scans it, strict parsing, key pinned, same 6-digit confirm, all grants off. Never run on a phone. |
| 5 | VictorLinux coordination: node discovery, draft queue status, PC inference/TTS | built (not device-tested) | 20 Dec 2026: PC shim GET /node (victorlinux_node_v1), owner-tapped "Check PC node" card with capability badges and owner-entered addresses, draft queue summary in the card and as an additive draft_queue domain in node.status.get. No VictorLinux or droidcommand-AI contract existed; VictorLinux-side wiring still open. See docs/ARCHITECTURE.md. |
| 6 | P2 audit: semantic archive search, follow-up reminders, at-rest protection, translation | in progress | Follow-up reminders built 14 Dec 2026 (remind-only, schema v5, not device-tested). Archive search built 14 Dec 2026 (ranked FTS4 search with filters, snippets and open-at-message; schema v6; related-words list; the PC embedding provider is a disabled stub; not device-tested). At-rest protection built 14 Dec 2026 (SQLCipher archive with Keystore-wrapped key, safe migration, persona/voice/originals files encrypted; email DB, Matrix store and email attachments not yet); second part 15 Dec 2026: SMS/MMS send journals (SQLCipher), spam folder, MMS recovery copies and voice notes encrypted too; not device-tested). Translation built 19 Dec 2026 (owner-triggered translation of a message or draft through the PC LLM endpoint; JVM-tested, not device-tested, not tried against a live PC). Search by meaning on the PC built 20 Dec 2026 (opt-in, owner-triggered, PC shim /embed, in-memory vectors; JVM and Python tested, not device-tested, not tried against a live PC). Tracker P2. | Mail cache (victor_mail.db) encrypted with SQLCipher 20 Dec 2026 (JVM + emulator tested, not on a phone); mail attachment files and the Matrix store (needs Don's OK) remain. Draft and outbox mail attachment files encrypted 20 Dec 2026 (JVM + emulator tested, not on a phone); the Matrix store (needs Don's OK) and persona label file names remain.
| R | Signed release with checksums | owner | Releases need the owner's OK. |

---
_Victorious Framework · VictorSMS_

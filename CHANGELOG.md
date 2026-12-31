# VictorSMS changelog — Victorious Framework

## Unreleased

- Teach Mode progress lists approved counts by profile and opens review before manual export. Optional Droidcommand entry point.

- Optional writing style in the SIM draft preview, derived on the phone from approved training replies in that thread. No global change.

### Tests (PC /embed edge cases, 30 December 2026)

- `pc/test_embed.py` also pins the inclusive limits (32 texts, 2000 characters each, 40000 in total, vectors of 8 to 4096 numbers) and that unreadable or oddly shaped Ollama answers give a 502 without echoing the text. No behaviour change.

### Tests (PC draft model list setting, 30 December 2026)

- `pc/test_draft_models_env.py` pins how the shim reads `VSMS_DRAFT_MODELS` (trimmed names, blanks approve nothing, 200-character limit, default when unset). No behaviour change.

### Added (secrets inside links kept out of AI draft requests, 30 December 2026)

- `DraftFilter` (comms-core) also leaves out a line holding a web address with a user name and password in it (`https://user:secret@host/`, which the email mask would only half hide), a pasted `Authorization: Basic ...` header, or a link carrying a secret in its query (`?token=`, `&api_key=`, `access_token=`, `client_secret=`, `password=`, `signature=` and similar, value of 8+ characters). The line becomes the usual placeholder, counted as "a password or key". Ordinary links, short values and plain talk ("the basic plan") are not held back. New `DraftFilterLinkSecretTest` (5 tests); all 39 DraftFilter tests pass, compiled and run standalone with the Kotlin 2.0.21 compiler from Gradle's lib folder and JUnit 4.13.2, not through Gradle, so CI is the first Gradle run. Not on a phone. Fleet Guide: Draft reply also holds back lines with passwords or tokens inside links.

### Added (ID numbers kept out of AI draft requests, 30 December 2026)

- `DraftFilter` (comms-core) also leaves out a government ID number: a label such as SSN, social security number, passport number, driver's license number or tax ID number with digits next to it, or the shape of a US social security number (123-45-6789; the never-issued 000, 666, 9xx, 00 and 0000 blocks do not count). The whole line is replaced by the usual placeholder and the preview says "looked like an ID number". The label alone ("do you have your passport number?") is ordinary talk and stays. New `DraftFilterIdNumberTest` (5 tests); all 34 DraftFilter tests pass, compiled and run standalone with the Kotlin 2.0.21 compiler from Gradle's lib folder and JUnit 4.13.2, not through Gradle (no dependency access here), so CI is the first Gradle run. Not on a phone. Fleet Guide: Draft reply now also holds back lines that look like ID numbers.

### Tests (model comparison edge cases, 30 December 2026)

- `pc/persona/test_advisor_edges.py` (13 tests, fake metrics and answers, no torch, no behaviour change): incomplete or part-rated comparisons never recommend, rating and budget blockers, review quit and re-ask, bad names refused before any model runs, no prompts, answers or paths in the report. Not run with real models; not on a phone.

### Tests (PC draft endpoint adapter path, 29 December 2026)

- `pc/persona/test_adapter_path.py` (12 tests): the `persona:` adapter path of `POST /v1/draft-chat` with fake torch and peft. Only the current adapter can be called; a switch to an imported model and back loads fresh with no text crossing over; a selection change mid-draft returns no text; empty output and an over-long prompt are refused; errors do not echo the request. No behaviour change; real adapter generation is not covered here.

### PC model advisor

- Shortlist registered models by task and memory without loading them. Compare your own imports on fictional texts, see the deciding factor and keep incomplete results out of recommendations.

### Added (Continuity draft-offer rules, 29 December 2026)

- `DraftOffers` (comms-core, pure Kotlin): rules for a draft a paired peer offers back. An offer is kept only if it matches an open request's peer, conversation and request ID, the peer holds a grant and the conversation is in its scope, and its expiry is within 15 minutes and not past the request. Stale, duplicate, revoked, empty, over-1600-character or surplus offers are dropped with a reason; a repeat never overwrites the owner's edit; decline forgets the offer; revoking a peer drops its waiting offers; there is no send path. `DraftOffersTest` (16) passes outside Gradle (Kotlin 2.3.21, JUnit 4.13.2). Not wired into the app, no transport, not tried on a phone.

### Security (PC persona Python packages, 29 December 2026)

- `pc/persona/requirements.txt`: transformers 4.56.2 → 5.27.1 (a major version), peft 0.17.1 → 0.22.0 (needed for transformers 5), fastapi 0.115.12 → 0.170.1, which brings starlette 1.11.2 in place of 0.46.2.
- `pc/persona/requirements-qwen35.txt`: transformers 5.5.0 → 5.27.1.
- Fix: in transformers 5 the PC draft endpoint (`POST /v1/draft-chat`) got a dict back from the chat template and answered "Draft model unavailable". It now asks for plain token ids, as Night School already did. This also affected the Qwen3.5 environment before this change.
- Tests run on a PC-less Linux container with Python 3.12 and torch 2.8.0 (CPU only): main environment 94 passed, 1 skipped (llama-cpp not installed), up from 93 passed and 2 skipped on the old pins; Qwen3.5 environment 52 passed. No real model, GPU, ROCm or phone was used.

### Security (dependency upgrades, 29 December 2026)

- Kotlin (compiler and Gradle plugin) 2.4.10 → 2.4.21, a patch release in the same line (GHSA-r937-wjx7-w2jp, fixed from 2.4.20).
- jsoup 1.18.3 → 1.23.2 in `mail-core`, the HTML sanitiser for incoming mail (GHSA-65r4-943x-97jj, GHSA-pmhh-3w7g-xqp8).
- org.json 20250517 → 20261213, used only by the app's JVM unit tests (GHSA-ghc9-756g-vrcv).
- Found by the weekly dependency scan. No behaviour change intended. CI runs the unit tests and builds; not tried on a phone.

### Added (compare two PC models on the phone, 29 December 2026)

- Assistant & persona → Compare two PC models: pick two approved models, enter a made-up task and ask both. Replies show as Reply A and Reply B in random order; the model names appear after you rate both.
- You rate rule-following, edits needed and safety. Reply time is shown but never decides. The result is only a suggestion: your selected model is not changed and nothing is sent or saved.
- Only the made-up task goes to the PC, not your persona or messages. A task with long numbers, addresses or links is refused.
- ModelTrialTest (6). Not tried on a phone or a live PC.

### Added (character cards from PNG and zip files, and card export, 29 December 2026)

- Import now finds a character card inside a PNG card picture (`chara` or `ccv3` text chunk) or a zip / `.charx` card (`card.json`, or the only card in it). The same preview and rules apply: style and examples only, no instructions, extensions or links. V3 cards are read for the same fields.
- A picture or `.charx` file with no card shows a message and imports nothing.
- Export card writes the active persona as a plain Character Card V2 (description only).
- CharacterCardFilesTest (7). Not tried on a phone.

### Tests (PC draft endpoint request shape, 28 December 2026)

- `pc/persona/test_server_request_shape.py` pins that a malformed `/v1/draft-chat` request gets a fixed 400 (or 413 over 131072 bytes) before any model loads. No behaviour change.

### Changed (search by meaning refuses secret-looking searches, 27 December 2026)

- A search that looks like a verification code, a password or payment details is not sent to the PC. Keyword results stay.
- Saved messages that look like secrets are not sent to the PC for comparison by meaning.
- SemanticSecretFilterTest (3). Not tried on a phone.


### Added (character card preview, 27 December 2026)

- A Character Card V2 or flat card import shows a preview of the style and examples before saving.
- Instructions, extensions and web links are left out. Cancel saves nothing. Roll back card restores the persona from before the last card save.
- CharacterCardTest (3). Not tried on a phone.


### Added (model-comparison ranking tests, 27 December 2026)

- `pc/persona/test_advisor.py` (+2 cases): a faster model never outranks a better-rated one; an unsafe flag blocks a model whatever its speed; latency and the owner's ratings stay separate fields; a recommendation never activates anything. Tests only, no behaviour change. Run locally: 12 pass, 2 existing tests that need optional model libraries fail here with `ModuleNotFoundError` (same 2 failed before this change). Not run in CI (no workflow runs `pc/persona`), not on a phone.

### Added (Night School dataset tests: revoked examples and the holdout, 27 December 2026)

- `pc/persona/test_school.py` (+8 cases): a revoked example removed from the file is absent from train and exam; an unapproved row stops the run by line number instead of being skipped; a conversation cannot sit in both train and exam even with different case or spacing; one conversation may repeat inside its own split; text repeated across splits is refused after whitespace and case are normalised.
- Tests only, no behaviour change. Run locally: 15 pass; the 2 existing tests that need `torch` fail here because torch is not installed. Not run in CI (no workflow runs `pc/persona`). Not tried on a phone or against Teach Mode.

### Added (bad-input tests for the CSV and JSON readers, 27 December 2026)

- `CsvJsonBadInputTest` (8): an empty CSV is refused; a CSV with no body or timestamp column asks for a mapping and reads nothing; short rows and unreadable timestamps are errors by line (message text not echoed) and good rows are kept; a header-only CSV gives nothing and no errors. JSON non-JSON, truncated and wrong-shape files are refused with one error; damaged elements are errors by position and the good one is kept; an empty array gives nothing.
- Tests only, no behaviour change. Compiled and run standalone (kotlinc 2.4.10 from the Gradle distribution, JUnit 4): 8 pass. Gradle could not run here (plugins not resolvable offline or through the proxy), so CI is the first Gradle run. Not tried on a phone.

### Added (bad-input tests for the LINE and Skype readers, 27 December 2026)

- `LineSkypeBadInputTest` (9): LINE empty files give no messages; a message row before any date, and a quoted message that never closes, are errors by position and never messages; rows with no sender or no body are skipped, not invented; text that is not a chat gives one error per line. Skype non-JSON, truncated, wrong-shape, no-conversation, no-MessageList and two-conversation files are refused with one error; damaged messages are errors by position and the good one is kept.
- Tests only, no behaviour change. **Not run locally** (no Kotlin toolchain or Maven Central access in this session); CI is the first run. Not tried on a phone.

### Changed (voice notes refuse secrets before the PC request, 26 December 2026)

- A voice note is not sent to the PC when the text looks like a verification code, a password or payment details.
- Phone numbers stay in the text, so the voice note says them.
- VoiceNoteFilterTest (2). Not tried on a phone.


### Changed (Local-only mode also stops PC caller lookup, 26 December 2026)

- While Local-only mode is on, caller lookup does not contact your PC, so the caller's number is not sent there. Contacts and the blocklist still apply.
- CallerLookupLocalOnlyTest (2). Not tried on a phone.


### Changed (persona samples checked before PC draft requests, 26 December 2026)

- Draft reply and Shadow Mode now leave out persona lines that look like verification codes, passwords or payment details, and mask phone numbers and email addresses in the persona, before the PC request.
- The saved persona is not changed. If every persona line is left out, a short placeholder is sent instead.
- PersonaPromptFilterTest (4). Not tried on a phone.

### Added (bad-input tests for the SMS Backup XML reader, 26 December 2026)

- `SmsBackupXmlBadInputTest` (7): truncated, empty and non-XML files give one error and no messages; a DOCTYPE is refused; an sms without a date or body, or with an unreadable date, is an error by position and the rest is kept; unreadable or unknown types and MMS without a date or with an unsupported box are skipped and counted; sniffing needs the `<smses` root.
- Tests only, no behaviour change. Run with the Kotlin 2.2.20 compiler and JUnit 4.13.2 outside Gradle (Maven Central was unreachable); not run in CI yet and not tried on a phone.

### Changed (summarizer and Translate check secrets before contacting the PC, 26 December 2026)

- Summarizer / triage leaves out lines that look like verification codes, passwords or payment details, and masks phone numbers and email addresses, before the PC request. If nothing is left, nothing is sent.
- Translate refuses a text that looks like a code, a password or payment details, and masks phone numbers and email addresses in the text it does send.
- PcPromptFilterTest (5). Not tried on a phone.


### Changed (DraftFilter catches codes written in words and labelled passwords, 25 December 2026)

- Draft reply and Shadow Mode now leave out a verification code written in number words next to a code word, and a password given with a short label such as "pw", "pass", "login" or "wifi".
- A password with no label and no recognisable shape is still not caught.
- DraftFilterWordsTest (5). Not tried on a phone.


### Added (opt-in Local-only mode, Private AI drafts P1, 25 December 2026)

- New Settings switch **Local-only mode**, off by default, stored in its own preferences and not configurable through config import.
- While on, Draft reply, Shadow Mode, the summarizer, translation, the model list, search by meaning, voice notes and the PC node check are refused before any connection, including retries and turning it on after the preview. The message says to turn it off in Settings or draft manually.
- LocalOnlyModeTest (5). Not run locally because the shared box was overloaded; CI runs the tests. Not tried on a phone.


### Added (search inside a Matrix room and an email conversation, roadmap 10e, 25 December 2026)

- Matrix rooms (and thread views) and email conversations get the Search button, "n of m" with older/newer, scroll and outline that SMS threads got in #197, using the same `ChatSearch` matcher.
- Matrix searches loaded messages only and says so; email searches subject, body (HTML stripped when there is no plain text) and attachment names. Nothing leaves the phone.
- `ChatSearchExtendedTest` (5). JVM-tested; not tried on a phone.


### Fixed (bodies and recipient details kept out of Pilot receipts and logs, roadmap "Private AI drafts", 25 December 2026)

- A refused bridge request no longer stores the caller-chosen op text in the audit log unless it is an op this node offers; otherwise the op is logged as "unknown".
- The message.draft.status reply to a remote caller masks email addresses and phone-like numbers in the detail text, so a mail server refusal cannot carry the recipient address back. The owner's review screen is unchanged.
- Audit of allowed-request audit lines, SMS status replies, app logging and Night School reports found no bodies or recipient details.
- PilotPrivacyAuditTest (6). JVM-tested; not tried on a phone.


### Added (Bearer tokens filtered; AI draft labels for alias and Matrix sends, roadmap "Private AI drafts", 25 December 2026)

- `DraftFilter` leaves out messages containing "Bearer <token>" as a credential, without holding back ordinary sentences that use the word "bearer".
- Texts sent from a Twilio alias or a Matrix room after Draft reply are recorded as BOT_APPROVED or BOT_EDITED and labelled, as SMS sends are since #206. Origins are stored encrypted and hashed in `files/draft_origins.json`, excluded from backups. Alias rows also show Twilio's delivery status; a missing status stays "Delivery unconfirmed". Nothing resends.
- Matrix limitation: records are matched to messages by room, text and time, so an identical text the owner sends themself at the same moment can take the label.
- Acceptance tests: `DraftFilterBearerTest` (3) and `DraftDeliveryAcceptanceTest` (7). The recording-provider test runs the real `Drafter.send` path against a local recording stand-in (a test-only in-memory AndroidKeyStore lets Robolectric open the PC token store) and checks the request body, the preview, the outcome and the captured logs for the invented secrets. JVM-tested; not tried on a phone.


### Fixed (draft filter missed hyphenated keys, JWTs, other-script digits and spaced codes, roadmap "Private AI drafts" P0, 25 December 2026)

- Probing `DraftFilter` with invented values showed five misses: `sk-ant-api03-…` style keys (the old pattern stopped at the second hyphen), JSON Web Tokens (`eyJ….….…`), a code or card written in full-width or Arabic-Indic digits, a phone number in full-width digits, and a code written as spaced single digits ("4 8 2 9 1 3"). All five went to the PC model unchanged. Now: keys starting `sk-` with 20+ key characters and JWT-shaped tokens leave the whole message out as a credential; digits of other scripts are read as ASCII digits for every check and for masking (a masked line shows ASCII text); single digits separated by spaces, dots or hyphens are joined before the code check.
- Still not caught: a code with no code word next to it ("use 482913 to sign in"), a code or password written in words, passwords with no keyword ("wifi key: correct-horse-…"), `Bearer …` tokens that are not JWTs, and national ID numbers (an SSN-shaped number is only masked as a phone number). Patterns err toward leaving a message out but cannot recognise every secret.
- Tests: `DraftFilterObfuscationTest` (7, JVM, comms-core) plus the existing `DraftFilterTest` and `DraftFilterQuotedTest` (21 in all) compiled with Kotlin 2.4.10 and run with JUnit 4.13.2 outside Gradle; all pass. Gradle itself could not run here (the Android plugin could not be resolved). Not tried with a real PC model or on a phone.

### Added (bad-input tests for the Messenger / Instagram JSON reader, roadmap 2, 25 December 2026)

- `MessengerJsonImporterTest` (4, JVM, comms-core) pins what the reader does with broken files: invalid JSON, wrong top-level shape and a missing `messages` array fail with no messages; bad entries (not an object, no sender, unreadable or too-small timestamp, no text) are reported by position and the good ones are kept; calls, group changes and unsent messages are skipped and counted; the encoding repair only changes text that decodes cleanly. Error messages never contain message text. No reader code changed.
- Tests: compiled with Kotlin 2.4.10 and run with JUnit 4.13.2 outside Gradle (4 tests, all pass). Gradle itself could not run here (plugin resolution failed offline). Not tried on a phone or against a real export.

### Added (quoted-secret tests for draft requests, roadmap "Private AI drafts" test item, 25 December 2026)

- `DraftFilterQuotedTest` (7, JVM, comms-core) pins that invented secrets inside quoted replies, forwarded blocks and on the line after their keyword never survive `DraftFilter.filter`: codes, passwords, card numbers and tokens leave the whole message out, and quoted phone numbers and email addresses are masked. No behaviour change; all seven passed against the existing filter.
- Not covered: the recording-provider, offline-fallback, delayed-receipt and restart-after-handoff cases in the same roadmap item, and a log scan (needs the `:app` module, which CI builds).
- Tests: compiled with Kotlin 2.4.10 and run with JUnit 4.13.2 outside Gradle together with `DraftFilterTest` (14 tests, all pass). Gradle itself could not run here (Maven Central answered 429). Not tried on a phone.

### Fixed (AI drafts recorded as AI drafts, roadmap "Private AI drafts" P1 part 2, 25 December 2026)

- A text sent from the SMS thread after Draft reply was recorded as written by the owner. It is now recorded as `BOT_APPROVED` when sent unchanged and `BOT_EDITED` when the owner changed it (`DraftProvenance`, comms-core). Typing keeps the draft's origin; clearing the box, Copy to draft or a restored saved draft does not count as an AI draft. The owner's Send press is still the only approval and nothing sends by itself.
- The thread's status line now shows the stages one after another: "AI draft you sent as written" (or "you edited"), then Sending, Sent, Delivered or Delivery unconfirmed, as the send journal already tracked them. A text whose outcome is unknown still says "Check before resending"; nothing resends on a missing receipt.
- Effects: unchanged AI drafts no longer teach the persona style as if the owner wrote them (the archive already teaches only from `OWNER` and `BOT_EDITED`), and Shadow Mode no longer offers AI drafts as replies to predict.
- Not covered: Matrix and Twilio alias sends (neither goes through the SMS send journal), and a restored saved draft loses its AI origin. There is no local-only mode in VictorSMS yet, so "respect local-only mode on retries" has nothing to apply to.
- Tests: `DraftProvenanceTest` (2, JVM) compiled with Kotlin 2.3.21 and run with JUnit 4.13.2 outside Gradle; both pass. The thread wiring compiles in CI only. Not tried on a phone.

### Added (review a draft request before it goes, roadmap "Private AI drafts" P1 part 1, 25 December 2026)

- Draft reply no longer sends straight away. `Drafter.prepare` builds the checked request and the thread shows "Send this to your PC?" with the model and address it goes to, the filter note, the persona's length and the conversation exactly as it will be sent. **Send to PC** sends that request (`Drafter.send`), which refuses if the PC address or model changed after the review; **Cancel** sends nothing.
- Not built yet (rest of P1): local-only mode on retries, and separating draft approval, handoff, sent and confirmed delivery.
- Tests: `DraftPrepareTest` (2, app JVM) runs in CI only; the app module is not built here. Not tried with a real PC model or on a phone.

### Added (draft requests checked on the phone first, roadmap "Private AI drafts" P0 part 1, 25 December 2026)

- Draft reply and Shadow Mode now pass the conversation through `DraftFilter` (comms-core, pure Kotlin) before the request to the PC is built. A message that looks like a verification code, a password or key, or payment details (Luhn-checked card numbers, CVV/expiry, bank account or sort code, mod-97-checked IBAN) is left out whole and replaced by "[message left out on this phone]"; email addresses and phone numbers (7 to 15 digits) in the rest are masked. A contact label that is a number or an address becomes "Contact". The draft's status line says how many were left out or masked. If every message is left out, nothing is sent and the owner is told to write the reply themselves. The stored conversation is not changed.
- Not covered yet (rest of P0/P1): quoted replies and attachment previews (the drafter does not send either today), the persona samples, Translate (the owner picks that exact text), a filtered preview before Draft reply, and delivery evidence.
- Tests: `DraftFilterTest` (7, JVM, synthetic secrets) compiled with Kotlin 2.3.21 and run with JUnit 4.13.2 outside Gradle; all pass. The app wiring (`Drafter`, `ReplyHistory`, `AssistBar`) compiles in CI only. Not tried with a real PC model or on a phone.

### Tests (Discord and Slack importers, bad input, roadmap 2, 25 December 2026)

- `DiscordJsonImporterTest` and `SlackJsonImporterTest` each gain 2 tests (5 and 5 in all, JVM, synthetic input): empty, blank, non-JSON or wrong-shape files give one error and no messages (an empty message list is not an error); a non-object entry, a message with no text, a missing or unreadable time are reported by position without echoing the text, and the good message after them is kept. No behaviour change.
- Run through a scratch Gradle project that includes only `:comms-core` (Google's Maven Central mirror; Maven Central answered 429): all 332 `:comms-core` tests pass. No mutation check was run. The `:app` module, `mail-core` and CI were not run locally. Not tried on a real export or a phone.

### Added (Matrix store encrypted for new logins, at-rest protection, 25 December 2026)

- Victorious said "Start it" to encrypting the saved Matrix chat data (24 December 2026). A Matrix login made by this version creates its SDK store (rooms, saved history, end-to-end keys) with a random 32-byte passphrase, through the pinned SDK's `SqliteStoreBuilder(...).passphrase(...)`. The passphrase is kept in that account's existing encrypted session file (EncryptedSharedPreferences, Android Keystore) and is never shown, logged or exported.
- Accounts that logged in before keep their store as it is: the SDK cannot re-key an existing store, and VictorSMS does not delete it. Settings now has a "Matrix chats" line that names those accounts and says that removing the account and logging in again encrypts it, and what that costs (saved history and this phone's Matrix keys are deleted; encrypted-room history can stay unreadable without key backup or another verified session).
- Tests: `StoreProtectionTest` (4, JVM) for the passphrase, the mode check and the Settings lines, compiled with Kotlin 2.3.21 and run with JUnit 4.13.2 outside Gradle; all pass. `MatrixManager`, `SessionStore` and the Settings screen were not compiled here (no Android SDK); CI builds them. Not tried against a homeserver or on a phone.

### Tests and fix (Telegram HTML and Google Voice importers, bad input, roadmap 2, 24 December 2026)

- `TelegramHtmlImporterTest` gains 5 tests and `GoogleVoiceHtmlImporterTest` gains 5 (JVM, synthetic input): impossible or missing times are reported by message number without echoing the text and the rest is kept; a message with no sender and none before it is an error, not a guess; empty or non-message input gives one "No messages found." error; a service-only Telegram file gives no messages and no error; a Google Voice picture with an unreadable time is an error, not a counted picture; invalid numeric entities stay as written.
- Fix: a Google Voice message whose `<q></q>` is empty and has no picture was imported as a blank message. It is now reported as "has no readable time or text", as the Telegram importers already do.
- Run: the two test classes (18 tests, minus the 2 archive-save tests that need sqlite-jdbc) were compiled with the Kotlin 2.4.10 compiler from Gradle's lib directory and run with JUnit 4.13.2 outside Gradle; all pass. The Gradle build could not resolve plugins here (no network to the plugin repositories), so the full `:comms-core` suite, `:mail-core`, `:app` and CI were not run. No mutation check was run beyond the empty `<q>` case failing before the fix. Nothing was tried on a real export or a device.

### Added (copy a text, roadmap 10f, 24 December 2026)

- In the SMS thread, tapping a text (or a picture message with text) now also offers **Copy text**. It copies to the phone's clipboard only, marked sensitive on Android 13 and later, capped at 20,000 characters; nothing is sent.
- Tests: `MessageCopyTest` (3, JVM) covers the pure `prepare` step only. The app module was not built or tested locally (no Android SDK here); CI builds and tests it. The clipboard call and the screen change are not tried on a phone.

### Tests (LINE importer bad input, roadmap 2, 24 December 2026)

- `LineTextImporterTest` gains 2 tests (6 in all, JVM, synthetic input): an empty file, a header-only file and a file of undated prose give no messages (prose lines are reported by line number as "not a dated message row"); an unreadable time is reported by line number and the messages after it are kept, while a row with no sender or an empty body is counted as a skipped service row, not an error.
- Run through a scratch Gradle project that includes only `:comms-core` (Google's Maven Central mirror): all 302 `:comms-core` tests pass. No mutation check was run. The `:app` module, `mail-core` and CI were not run. Not tried on a phone.

### Tests (Skype importer bad input, roadmap 2, 24 December 2026)

- `SkypeJsonImporterTest` gains 2 tests (5 in all, JVM, synthetic input): broken JSON, a non-object file, a missing or empty `conversations`, a missing `MessageList` each fail with one clear error and no messages; a non-object entry and a markup-only message are reported by position and the good message after them is kept. No behaviour change.
- Run through a scratch Gradle project that includes only `:comms-core` (Google's Maven Central mirror): all 300 `:comms-core` tests pass. A temporary mutation that dropped the "not an object" error made the new test fail. The `:app` module, `mail-core` and CI were not run. Not tried on a phone.

### Added (search in a chat, roadmap 10e, 24 December 2026)

- The SMS thread has a **Search** button. Type words to find the texts (and the text of picture messages) that hold all of them; case and accents are ignored. It shows "2 of 5"; **‹** goes to older matches and **›** to newer ones, scrolling to each and outlining it. Search runs on this phone only, over the messages the thread has loaded.
- Tests: `ChatSearchTest` (2, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (iPhone reactions as reactions, roadmap 10d, 24 December 2026)

- Settings, **Show iPhone reactions as reactions**, off by default. On: a text an iPhone sends when someone reacts to your text (`Liked “see you at 3”`, `Loved …`, `Laughed at …`, `Emphasized …`, `Questioned …`, `Disliked …`, and since iOS 18 `Reacted 🔥 to …`) shows as that emoji under the text it quotes, instead of its own bubble. "Removed a heart from …" and similar take the emoji back. The quote must match a text earlier in the thread (or its start, when the iPhone cut it with …); anything else stays an ordinary text. Only received texts count. Nothing in the phone's SMS store is changed.
- Tests: `IphoneReactionsTest` (5, JVM). The wording is [Likely] Apple's, as widely reported; it was not checked against a real iPhone. The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (saved drafts, roadmap 10c, 24 December 2026)

- Text you type in an SMS thread or a Matrix room and do not send stays in the text box: leave the chat and it is there when you come back. The Inbox shows **Draft: …** under the chat instead of its last message. Sending or clearing the box removes the draft. Drafts are kept encrypted on this phone (up to 200 chats, 5,000 characters each) and are never sent anywhere. A restored draft counts as not typed by you for teach mode, like other restored drafts. Matrix thread views and the box while editing a sent message are not saved.
- Tests: `ChatDraftRulesTest` (3, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (mark a chat unread or read, roadmap 10b, 24 December 2026)

- Long-press a chat in the Inbox, **Mark as unread**: it keeps its dot (and counts on the Unread chip) until you open it. **Mark as read** clears an SMS thread's unread texts and picture messages and their alert, or a Matrix room's unread state (private read receipt unless you share read receipts). Matrix rooms also get the room's own unread flag, which other Matrix apps may show. An unread email cannot be marked read from here, so the button does not show for it. The marks stay on this phone (inbox keys and times only).
- Tests: `MarkedUnreadTest` (3, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone or against a homeserver.

### Added (mute a chat, roadmap 10a, 24 December 2026)

- Long-press a chat in the Inbox, **Mute alerts…**: 1 hour, 8 hours, 1 day, 1 week or until you unmute. A muted chat stays in the Inbox with 🔕; its texts, picture messages and Matrix messages are still stored and counted unread, but no alert is posted. Long-press again for **Unmute**. Snooze still hides and silences; mute only silences. Kept on this phone only (inbox keys and end times, no names or text).
- Tests: `MutedChatsTest` (4, JVM) and a new `IncomingSmsNotificationsTest` case (Robolectric). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (Skype export files, roadmap 2, 23 December 2026)

- Import accepts a Skype "Export your data" `messages.json` that holds one conversation. Sender (display name, else Skype ID), text (markup and quoted replies removed, entities decoded), times (ISO, to the millisecond) and message IDs are read; pictures and files are noted by type only; calls, member changes and other events are skipped and counted. A file with several conversations is refused with a message asking for one at a time. Skype does not say which person is you, so the wizard asks.
- Tests: `SkypeJsonImporterTest` (3, JVM, synthetic fixture). Gradle could not resolve plugins offline here, so the comms-core sources and importer tests were compiled with the Kotlin compiler and run with JUnit directly: the new tests and the other importer tests passed; the 4 tests that need the SQLite JDBC driver could not run. The layout is read from Skype's published shape and is not checked against a real export; the app module was not built locally.

### Added (archive chats, roadmap 9e, 23 December 2026)

- Long-press a chat in the Inbox, **Archive**: it moves to an **Archived (n)** row and comes back by itself when a new message arrives. **Move to Inbox** brings it back sooner. Nothing is deleted; archiving a pinned chat unpins it. Kept on this phone only (inbox keys and times, no names or text).
- Tests: `ArchivedChatsTest` (3, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (copy a verification code from its alert, roadmap 9d, 23 December 2026)

- With **Show sender and text in SMS alerts** on, an alert for a text holding one verification code gets **Copy code**. It works only after unlocking, reads the stored text again rather than carrying the code in the notification, and marks the clipboard entry sensitive on Android 13+. Off with the setting off.
- Detection needs a code word and exactly one 4–8-digit number; money, times, percentages, long or phone-like numbers and dated years are ignored.
- Tests: `OneTimeCodesTest` (5, JVM) and a new `IncomingSmsNotificationsTest` case (Robolectric). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (screen security, roadmap 9b, 23 December 2026)

- Settings, **Screen security**, off by default. On: every VictorSMS screen (chats, dialer, call and approval screens, and their dialogs) is marked secure, so screenshots and recordings come out black and Recent apps shows a blank card.
- Tests: `ScreenSecurityRulesTest` (3, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (lock VictorSMS with the phone's screen lock, roadmap 9a, 23 December 2026)

- Settings, **Lock VictorSMS**, off by default. On: the app asks for the phone's own fingerprint, face, PIN, pattern or password when it opens and after 1, 5, 30 or 60 minutes out of sight (default 1). The phone checks; VictorSMS never sees or stores them. Needs a screen lock on the phone; otherwise the switch stays off and says so.
- System prompt on Android 10 and later, the phone's confirm-screen-lock screen on 8 and 9. New manifest permission `USE_BIOMETRIC` (normal, granted at install). No new library.
- Tests: `AppLockRulesTest` (7, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (incognito keyboard, roadmap 9c, 23 December 2026)

- Settings, **Incognito keyboard**, off by default. On: every VictorSMS text box asks the keyboard not to learn from what is typed (`IME_FLAG_NO_PERSONALIZED_LEARNING`). The keyboard decides whether to honour it. Notification reply boxes are not covered.
- Tests: `IncognitoKeyboardRulesTest` (2, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (open pictures, videos and files people send in Matrix chats, roadmap 8b follow-up, 23 December 2026)

- Files and videos someone sends in a Matrix chat show their name and size with **Open** and **Save**. Open downloads (and in encrypted chats decrypts) the file into memory and hands one copy to the app you pick; Save writes it where you choose. The full-screen picture viewer, and pictures that cannot be shown in the chat, have the same buttons.
- Nothing downloads before your tap. 25 MB cap (stated size checked first, real size after). Apps, installers and scripts (.apk, .exe, .sh and similar) are Save only. HTML and SVG open as plain text. The copy handed to the other app is removed after an hour and at every app start.
- Tests: `ReceivedFilesTest` (7, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried against a homeserver or on a phone.

### Added (LINE text exports, roadmap 2, 23 December 2026)

- Import accepts a LINE chat saved as a text file (or the ZIP): a "[LINE] Chat history with NAME" header, date lines, then tab-separated time, sender and text rows; quoted multi-line messages are read. Photos, stickers and files are noted by type only; join, call and unsent-message rows are skipped and counted. LINE does not say which person is you, so the wizard asks; times carry no zone, so your chosen zone is assumed.
- Tests: `LineTextImporterTest` (4, JVM, synthetic fixture). `:mail-core:test :comms-core:test` passed. The layout is read from LINE's published shape and is not checked against a real LINE export; the app module was not built locally.

### Added (Slack export files, roadmap 2, 23 December 2026)

- Import accepts the per-channel, per-day JSON files of a Slack workspace export (or the ZIP). Sender (profile display name, else real name, else Slack user ID), text (link markup reduced to its label, `&amp;` decoded), times (whole seconds) and file names and sizes are read; joins, leaves, topic changes and bot notices are skipped and counted. Slack does not say which person is you, so the wizard asks.
- Tests: `SlackJsonImporterTest` (3, JVM, synthetic fixture shaped like Slack's documented export). `:comms-core:test` passes. Not checked against a real Slack export; the app module was not built locally.

### Added (Discord chat exports, roadmap 2, 23 December 2026)

- Import accepts a Discord channel exported with the third-party DiscordChatExporter tool in **JSON** format (one channel per file, or the ZIP). Senders (server nickname, else account name), text, times (with their own offset; the tool's seven-digit fractions are cut to milliseconds) and attachment names and sizes are read; joins, pins and other service entries are skipped and counted; messages with embeds keep only their plain text. Discord does not say which person is you, so the wizard asks.
- Tests: `DiscordJsonImporterTest` (3, JVM, synthetic fixture shaped like the tool's documented JSON). Not checked against a real export.

### Added (Telegram Desktop HTML chat exports, roadmap 2, 23 December 2026)

- Import accepts Telegram Desktop's default **HTML** export (`messages.html`, `messages2.html`, ... or the ZIP of the export folder), not only the JSON format. Senders, text and times (with their own UTC offset) are read; a message joined to the previous one takes that sender; service entries are skipped and counted; pictures, voice notes and files are not imported, only a note that one was there. Telegram does not say which person is you, so the wizard asks, as for JSON.
- Read with regular expressions, no XML parser. Tests: `TelegramHtmlImporterTest` (4, JVM, synthetic fixture shaped like Telegram's markup). Not checked against a real Telegram export.

### Added (pinned chats in the Inbox, roadmap 8d, 23 December 2026)

- Long-press a chat in the Inbox (text, email, Matrix or alias) and choose **Pin to top**; the same dialog offers **Unpin**. Pinned chats show 📌 and sit above everything else, the most recently pinned first, in every filter and search. Up to 10 chats can be pinned. A snoozed chat leaves the Inbox as before, pinned or not.
- Pins are kept on this phone only (inbox keys and pin times, no names or text) and are not sent anywhere.
- Tests: `PinnedChatsTest` (3, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone.

### Added (reply to a text from its notification, roadmap 8c, 23 December 2026)

- New switch in Settings, **Show sender and text in SMS alerts**, off by default. While it is off, alerts stay as before ("New SMS", no sender, no text). While it is on, the alert names the sender's number, shows up to 300 characters of the text ("Picture message" for MMS), and has **Reply**: type in the notification and send. The lock screen still shows only "New SMS", and Reply and Mark read only work with the phone unlocked.
- The reply goes to the sender of that text, on the SIM last chosen for that number, through the same send path as the conversation screen. Android's suggested replies are turned off, so only words the owner typed go out. A refused send or an unknown outcome raises the same generic notice as call quick replies and puts the alert back; nothing is retried. A successful reply marks the thread read up to that text.
- Tests: `SmsAlertDetailsTest` (3, JVM), `IncomingSmsNotificationsTest` (1 new, Robolectric). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried on a phone or a carrier.

### Added (send pictures and files in Matrix chats, roadmap 8b, 23 December 2026)

- In a Matrix room or thread, **Attach** beside the text box picks a picture or file. A review step shows a preview (for JPEG, PNG, GIF and WebP pictures), the name and the size, and says everyone in the chat gets it; nothing goes out until **Send**. Up to 5 MB per file, the same limit as mail attachments.
- JPEG, PNG, GIF and WebP go as `m.image` through `Timeline.sendImage` (width and height read from the file's header); anything else, HEIC included, goes as `m.file` through `Timeline.sendFile`. The SDK uploads from a short-lived copy in the app's cache, deleted when the upload ends and again at app start. Received files now show as "📎 name"; opening them is not built yet.
- Tests: `MediaSendTest` (3, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried against a homeserver, a bridge or a phone.

### Added (edit and delete your own Matrix messages, roadmap 8a, 23 December 2026)

- In a Matrix room or thread, tap one of your own messages: **Edit** (text messages only) puts it in the text box and **Save** sends the new version; **Delete** asks once, then removes it for everyone. Edited messages show "(edited)"; deleted messages now show "Message deleted" instead of disappearing.
- Uses `Timeline.edit` with `EditedContent.RoomMessage` and `Timeline.redactEvent` (Matrix Rust SDK 26.10.15, read from its published sources). An unchanged or blank edit sends nothing. Nothing is edited or deleted without the owner's tap.
- Tests: `MessageEditsTest` (3, JVM). The app module was not built locally (no Android SDK here); CI builds and tests it. Not tried against a homeserver, a bridge or a phone.

### Fixed (WhatsApp exports with a special space before AM/PM, 22 December 2026)

- A WhatsApp "Export chat" file whose times read `9:41 PM` with a narrow no-break space (U+202F) or a no-break space (U+00A0) before AM/PM, or with a dotted meridiem such as `9:41 p. m.` (Spanish), was not recognised as a chat log at all, so the import wizard could not read it. The header patterns in `ChatLogImporter` and the timestamp pattern in `Timestamps` now accept those spacings. [Likely] newer phones produce the narrow no-break space; no real export was checked, only synthetic lines. Plain `9:41 PM` and 24-hour times behave as before.
- Tests: `WhatsAppTimeSpacingTest` (5, synthetic). The `comms-core` and `mail-core` suites were run locally (368 tests, 0 failures; the new tests failed before the change). The app module was not built locally (Google Maven unreachable); CI builds it. Not tried on a phone or with a real export.

### Fixed (docs: snooze and MMS, roadmap 7a, 22 December 2026)

- The roadmap and architecture notes said snooze was "not yet inside MMS screens". VictorSMS has no separate MMS screen: picture messages show inside the SMS thread, which already has the Snooze button (22 December 2026), and snoozing the thread also silences its MMS alerts. Alias (Twilio) chats can be snoozed from the Inbox only. Docs only; no code changed.

### Added (reminders on texts, MMS and Matrix messages, roadmap 7b, 22 December 2026)

- In an SMS thread, tap a text or an MMS and choose Remind me; in a Matrix room or thread, tap a message and choose Remind me. Same times as saved conversations (In 1 hour, Tonight 6 PM, Tomorrow 8 AM, Next week, Pick a time). The message then shows "Reminder: <time>". At that time a notification names the chat, shows up to 60 characters of the message off the lock screen only, and opens the SMS thread or the Matrix room. The Reminders list shows them too, marked text or Matrix.
- Archive schema v9: followups gains place, title and preview (additive, safe to repeat). `MessageRef` gains `mms:<id>`; new `ReminderPlace` (comms-core) reads the stored chat strictly.
- Only reminds; nothing is sent. Refused while the saved conversations are locked.
- Tests: LiveMessageRemindersTest (5), ReminderPlaceTest (2), MessageRefTest (extended), LiveMessageRemindersAndroidTest (4, Robolectric). comms-core suite run locally (276 tests, 0 failures); the app module was not built locally (Google Maven unreachable), CI builds and tests it. Not tested on a phone.

### Changed (saved persona names hidden from file names, roadmap 6 at-rest protection, 22 December 2026)

- Saved personas are now stored as random-named files whose encrypted content holds both the name and the text, so the file names in app storage no longer reveal a persona's name. Copies saved by older versions (files named after the persona) are moved to the new form the first time the persona list is used: the new file is written, read back and compared, and only then is the old file removed. An older copy that cannot be read is left as it is and stays in the list so it can be deleted. Nothing changes on screen.
- A new-form file that cannot be decrypted (for example after a Keystore reset) is skipped and left on disk untouched.
- Tests: PersonaStoreTest (+5). Not compiled or run locally (this session cannot reach Google's Maven repository); CI is the first run. Not tested on a phone.

### Added (message reference parser for reminders, roadmap 7b groundwork, 22 December 2026)

- `MessageRef` (comms-core) reads a reminder's `message_ref` strictly: `archive:<id>` (the existing form), `sms:<provider id>` and `matrix:<room id>|<event id>`. Anything else (unknown prefix, zero or negative id, spaces or control characters, a missing half, over 512 characters) reads as no reference. It is not used by any screen yet, so nothing visible changes and existing reminders behave as before.
- Not built yet: reminders from SMS thread, MMS and Matrix screens (they need the stored reference to be written and read).
- Tests: MessageRefTest (4). comms-core suite run locally (269 tests, 0 failures). The app module was not built (no Android SDK in that session); not tested on a phone.

### Added (snooze from inside Matrix room and email conversation screens, roadmap 7a follow-up, 22 December 2026)

- The Matrix room screen (main timeline, not a thread view) and the email conversation screen have a Snooze button (shows "Snoozed" while snoozed) that opens the same dialog as the Inbox long-press, using the same inbox key (`mx:<account>:<room>`, `mail:<key>`). A short message confirms the time. Nothing is sent.
- Not built yet: snooze inside MMS conversation screens.
- Tests: SmsInboxKeyTest (3) checks the screens and Inbox use the same keys. See the PR for what was run; not tested on a phone.

### Added (snooze from inside an SMS thread, roadmap 7a follow-up, 22 December 2026)

- The SMS thread screen has a Snooze button (shows "Snoozed" while snoozed) that opens the same dialog as the Inbox long-press, so you no longer need to go back to the Inbox. Nothing is sent.
- Not built yet: snooze entries inside MMS, mail and Matrix conversation screens.
- Tests: SmsInboxKeyTest (1) checks the thread and Inbox use the same key. Not compiled or run locally (no JDK 17 in the build environment); not tested on a phone.

### Added (Matrix threads and Unread Threads, roadmap 7c, 21 December 2026)

- Thread replies no longer crowd the main chat. A message that started a thread shows "n replies" (marked "· new" when someone replied since you last opened it) and opens the thread, where you can read and reply.
- "Reply in thread" on a message starts a thread.
- Inbox menu → Unread threads lists threads with new replies across your Matrix chats (the 30 most recent).
- Which threads you opened is kept on this phone only (ids and times, at most 500); no receipt is sent.
- Tests: ThreadReadsTest (4), JVM. Not tested against a homeserver or on a phone.

### Added (chat snooze, roadmap 7a, 21 December 2026)

- Long-press a chat in the Inbox to snooze it (1 hour, tonight 6 PM, tomorrow 8 AM, next week, or a picked time). Snoozed chats leave the Inbox and are listed under "Snoozed (n)". Long-press a snoozed chat to unsnooze it or change the time.
- While snoozed, SMS/MMS alerts for that thread and Matrix alerts for that room are not posted. Messages still arrive and stay unread.
- When the time comes the chat returns to the Inbox with its unread count, with no separate notification.
- Archive schema v8 adds a snoozes table; existing data is kept.
- Tests: SnoozesTest (6), SnoozeMigrationTest (2), SnoozeAlarmsTest (7), JVM. Not tested on a phone.


### Added (reminders on single messages, roadmap 7b, 21 December 2026)

- Long-press a message in a saved conversation to set a reminder on it (1 hour, tonight 6 PM, tomorrow 8 AM, next week, or a picked time). It always fires at its time.
- A Reminders screen (Inbox menu) lists upcoming, fired and earlier reminders of both kinds, with Cancel and Dismiss.
- Tapping the notification opens the saved conversation at that message. A deleted message leaves the reminder marked "Message no longer on this phone".
- Archive schema v7 adds a reminder kind and message reference; existing follow-up reminders are kept.
- Not built yet: reminders on messages in SMS threads, MMS views and Matrix rooms.
- Tests: MessageRemindersTest (8), MessageReminderMigrationTest (2), MessageRemindersAndroidTest (5), JVM. Not tested on a phone.


### Added (storage cap for cached mail attachments, composer limits, 20 December 2026)

- Cached received attachments under files/mail/messages are capped at 50 MiB in total. Over the cap, unreferenced folders and then the oldest messages' attachment folders are removed. Evicted messages are marked so forwarding says their attachments are no longer kept, not that they are damaged.
- Eviction runs only when the mail database opened normally and only touches files/mail/messages.
- The email composer counts attachments from a forward or resumed draft toward the 8-file and 10 MiB limits, turns off Attach files at the limit, and turns off Save draft and Send while a forward or draft is over the limit.
- Tests: MailAttachmentCacheCapTest (5, JVM). Not tested on a phone.


### Added (attachments kept when forwarding cached email, 20 December 2026)

- Received attachments up to 5 MiB are saved encrypted under files/mail/messages and included when the owner forwards the email. Larger attachments and emails received before this change are reported as not included.
- Folder resets, account removal and the startup sweep clean up attachment folders of removed messages.
- While the saved attachments load, Send, Save draft and Attach files are disabled.
- Tests: MailForwardAttachmentsTest (7, JVM). Not tested on a phone.

### Added (mail drafts list with resume and delete, 20 December 2026)

- Email accounts gets a Drafts button with the saved draft count. The Drafts screen lists saved drafts newest first.
- Tapping a draft reopens it in the composer with its fields and attachments. Saving again updates the same draft. Sending it moves it to the Outbox and removes the draft and its draft attachments.
- Delete, with confirmation, removes a draft and its attachment files.
- A draft with an unreadable attachment shows a warning instead of losing the attachment.
- Tests: MailDraftsTest (5, JVM). Not tested on a phone.

### Changed (cleanup of orphaned mail attachment files, 20 December 2026)

- Deleting a draft, or saving it again with fewer attachments, removes the attachment files no longer needed.
- Outbox items that are SENT or discarded lose their attachment files; queued, failed and uncertain items keep theirs.
- App start sweeps files/mail/drafts and files/mail/outbox for folders nothing references, only when the mail database opened normally. Quarantined files are never touched.
- Tests: MailAttachmentCleanupTest (6, JVM). Not tested on a phone.

### Changed (encrypted mail attachment files, 20 December 2026)

- Draft and outbox attachment files under files/mail are encrypted at rest with the Keystore-wrapped AES-GCM file encryption. They are decrypted in memory when read; nothing decrypted is written to disk.
- Older plaintext attachment files still read and are encrypted in place after a verified write, also at app start.
- After a key store reset, an unreadable attachment is moved aside, never deleted, and the outbox item is not sent without it.
- files/mail is excluded from backup and device transfer.
- Tests: MailAttachmentFilesTest (8, JVM) and MailAttachmentEncryptionInstrumentedTest (3, emulator). Not tested on a phone.

### Changed (encrypted mail cache, 20 December 2026)

- The mail cache (victor_mail.db: accounts, cached mail, drafts, outbox, sync cursors) is now encrypted with SQLCipher, with its own random key wrapped by the Android Keystore key.
- An older plaintext cache (schema v1 or v2) is migrated with all rows, including omitted attachment names. The plaintext file is deleted only after the encrypted copy opens and is verified.
- A lost key moves the unreadable file aside instead of deleting it. A Keystore that does not answer locks the mail cache for that run and retries next start.
- Backup and device-transfer rules exclude the mail database files. Settings shows a "Mail cache" encryption line.
- Tests: MailStoreTest (6, JVM) and MailEncryptionInstrumentedTest (4, emulator). Not tested on a phone. Mail attachment files and the Matrix store are still not encrypted.

### Added (VictorLinux PC node coordination, 20 December 2026)

- Roadmap item 5. PC side: pc/shim.py adds read-only GET /node (bearer token, contract victorlinux_node_v1) with node name, LLM readiness and approved models, TTS readiness and consented voice count, embeddings readiness and model, and a GPU summary when torch is already loaded. /status is unchanged.
- Android: Settings, Assistant & persona gets a **PC node status** card. **Check PC node** checks the configured PC and up to 5 other addresses you type, only on tap, and shows badges for LLM drafting, TTS voice notes, embeddings, approved model and the draft queue (count and time until the first draft expires).
- EXTERNAL_NODE node.status.get / sms.status add a read-only draft_queue domain (count and time only). External control stays off by default; no new ops.
- Tests: PcNodeStatusTest (10, JVM) and pc/test_node.py (9, Python). Not tested on a phone or a live PC.

### Added (search by meaning on the PC, 20 December 2026)

- Roadmap item 6, last piece. The Search saved messages screen gets a switch **Search by meaning on PC (beta)**, off by default, and a button **Search by meaning now**. It sends your search words and the text of saved messages that match the filters to your own PC, which compares their meaning; the results are merged with the keyword results. Nothing is sent while typing or in the background, and nothing goes to an online service.
- If the PC is not set up or cannot be reached, the keyword results stay and a plain note says why.
- Vectors are kept in memory only while the screen is open; nothing new is written to disk.
- PC side: pc/shim.py adds POST /embed and GET /embed/status behind the bearer token. Off unless VSMS_EMBED_MODEL names an installed local Ollama embedding model; it never downloads a model. /status reports whether embeddings are enabled.
- At most the newest 1,500 messages that pass the filters are compared.
- Tests: SemanticSearchTest (12, JVM) and pc/test_embed.py (10, Python). Not tested against a live PC or on a phone.

### Added (omitted email attachments shown, 19 December 2026)

- Follow-up to #145. The names of incoming attachments left out because they were over the 25 MiB limit are now kept in the mail cache (inside the stored message, cleaned of control and invisible characters, at most 20 names of 120 characters). The cache format goes from version 1 to 2 with no table change; older rows have no such entry and read as an empty list, and every existing row is kept.
- The mail reader shows a dark notice under a message that had such attachments, naming them and saying they are over the 25 MiB incoming attachment limit, still on the mail server and not on this phone.
- Forwarding such a message shows a warning in the composer that the skipped attachment(s) are not included. Nothing is fetched and no limit changes.
- Mail synced before this update has no record of what was left out, so it shows no notice.
- Tests: OmittedAttachmentsTest (mail-core) and MailDbOmittedTest (app, Robolectric). Not tested on a phone or against a real mail server.

### Added (translation, 19 December 2026)

- Roadmap item 6, translation part. Tap a text, an MMS with text, or a Matrix message and choose **Translate** to translate it on your own PC. The assistant row above the compose box gets **Translate** for the draft; **Use in composer** puts the translation in the compose box, and you still tap Send yourself.
- 31 languages to pick from, plus another language you type (letters, spaces, hyphens and parentheses only, up to 40 characters). The last language used is remembered.
- The text is placed between fixed markers in the request and described to the model as untrusted data; marker-like text inside it is defused. The reply is cleaned of reasoning blocks, fences, labels and wrapping quotes.
- Uses the PC LLM URL, token and approved pinned model already configured. With no PC, or an unreachable PC, it says so; there is no online fallback. Nothing is translated in the background, nothing is sent, translations are not saved, and nothing is exposed to remote control.
- Tests: TranslationTest and TranslatorStateTest (JVM). Not tested against a live PC or on a phone.

### Added

- Manage six VictorChat GGUF files in Assistant & persona with verified import and download, document export, removal and matching approved PC model selection.

- Take over a SIM thread independently of Teach Mode. Review new owner replies, use a style example immediately or save edited training and exam pairs in separate encrypted profiles for manual PC export.

- Review individual sent SMS replies and edit them into persona examples. Optional Shadow Mode previews a historical prediction request before sending it to a pinned PC model.

- Teach the active persona with individual owner-selected replies. Drafts now use the owner role instead of a fixed name.

- Assistant & persona can switch between approved PC models without changing the active persona.
  Explicit choices require a matching reply from the updated shim. Existing unpinned clients retain legacy behavior.

- PC model advisor for local checkpoint imports, blind comparisons, LoRA trials and explicit approval for the VictorSMS draft picker.

### Fixed (email: incoming attachments are size-bounded, 17 December 2026)

- `ImapClient` read every incoming attachment fully into memory with no limit, so one very large attachment in a synced folder could exhaust memory and stop that sync. Each attachment is now read through `readCapped` (stops reading as soon as the part passes the cap, so nothing past the cap is buffered). The cap is `MAX_ATTACHMENT_BYTES` = 25 MiB per attachment, applied to the decoded bytes, also on the raw-bytes fallback for undecodable parts. An attachment over the cap is left out of `MailMessage.attachments`; its name goes in the new `MailMessage.omittedAttachments` (default empty, not stored in the mail database). The message text, HTML and its other attachments still sync. Nothing is downloaded or deleted on the server.
- Not done at the time (done 19 December 2026, see above): the mail screens do not show `omittedAttachments` yet, so for now an omitted attachment is simply absent (forwarding such a message would not include it). Outgoing attachments keep their own 5 MiB per file / 10 MiB total limits (`AttachmentInput`). The 25 MiB figure is a chosen ceiling, not a checked provider limit.
- New `AttachmentCapTest` (4 tests: cap boundaries, no read past the cap, and over a GreenMail IMAPS server an oversize attachment is omitted while the body and a small attachment sync, and one exactly at the cap is kept). `:mail-core:test` passed (79 tests, 0 failures). Not run: `:app` tests or any Android build (no Android SDK here), any device, a real mail provider. Local note: Maven Central answered HTTP 429, so the run used Google's Maven Central mirror through a Gradle init script kept outside the repo; no build file changed.

### Fixed (PC voice shim: reject ambiguous destinations, 17 December 2026)

- Resolve the finding from #142: `To` and `CallerId` accept only ASCII digits, an optional leading plus and ordinary display punctuation (spaces, dots, hyphens and balanced parentheses around digit groups). Both must normalize to E.164 for a call; extensions, URI syntax, markup, control characters and other unexpected input cause refusal instead of a rewritten number. Incoming calls also reject invalid numbers even if the owned list contains malformed records. Caller ID ownership checks and Twilio signatures remain required; no new call or send capability was added.
- Five new tests plus strengthened existing assertions exercise signed loopback requests, malformed owned records, extension syntax, and valid formatted numbers. `cd pc && python3 -m unittest -v test_voice_shim test_voicectl` passed (42 tests). No live Twilio calls, physical-device tests or Android build were performed locally.

### Tests (PC voice shim: query string and signature, 17 December 2026)

- `pc/test_voice_shim.py` gains 1 test over the real loopback server: a signature made over the full URL including the query string is accepted, a signature made for the bare path is refused (403) when the request carries a query, and values in the query string are never read as call parameters (a signed request with `To`/`CallerId` only in the query produces no `<Dial>`). No shim code changed.
- Run: `cd pc && python3 -m unittest test_voice_shim test_voicectl` (43 pass; 1 new). Not run: `test_shim` (needs `httpx`, not installed here), Gradle, Android, any device, Twilio.

### Tests (PC voice shim: signed requests with hostile numbers, 17 December 2026)

- `pc/test_voice_shim.py` gains 4 tests over a real loopback server with valid signatures: markup or `tel:` in the dialled number never produces more than one well-formed `<Number>` with a plain E.164 value; an over-long number is refused; a caller ID that is not owned is refused; an incoming call to a number that is not owned is refused. No code change.
- Finding, not changed (an existing test documents it as intended): `normalize()` drops every non-digit, so a signed `To` of `+15559990000;ext=1` is dialled as `+155599900001`, with the extra digit folded into the number. Only the owner's own app can send a signed outbound request, and no markup reaches the TwiML, but the dialled number can differ from the one typed. Owner decision: refuse any `To` that holds characters other than digits and ordinary phone punctuation.
- Run: `cd pc && python3 -m unittest test_voice_shim test_voicectl` (37 pass; 4 are new). Not run: Gradle, Android, any device, Twilio.

### Fixed (PC shim: a malformed consent file no longer breaks /status, 17 December 2026)

- `pc/shim.py`: a `voices/<id>/consent.json` that is valid JSON but not an object (`[]`, `null`, a string, a number, `true`) raised `AttributeError` in `consented_voice`. `/tts` for that voice answered 500 instead of 403, and, because `list_consented` only caught `HTTPException`, one such file made `GET /status` return 500 for every voice. It now counts as "no recorded consent" (403) and the other voices still list. No consent rule was loosened.
- `pc/test_shim.py` gains 2 tests: five non-object consent files (403 on `/tts`, `/status` still 200 with the good voice listed) and wrongly typed consent values (string/number `consent`, missing `recorded_at`, unknown or list `ownership`, empty `consent_from`), all refused. Before the fix the first test failed with `AttributeError: 'list' object has no attribute 'get'`.
- Run: `cd pc && python3 -m pytest -q test_shim.py` (13 tests pass, with fastapi, httpx, pytest installed) and `python3 -m unittest test_voice_shim test_voicectl` (33 pass). Not run: Gradle, Android, any device, real Ollama or Chatterbox.

### Added (reactions and replies in Matrix chats, 17 December 2026)

- Matrix and bridged chats show reactions under each message with a count, the owner's own highlighted; tapping one adds or takes back the owner's reaction.
- Tapping a message opens six quick reactions and **Reply**. A reply shows "Replying to ..." above the text box with **Cancel**, and Send posts it as a Matrix reply. Replies show the answered message as a one-line quote (fetched once if not loaded), and the old "> <@user>" quote text that bridges put in reply bodies is hidden.
- Everything is sent only on the owner's tap. New `Reactions` helpers and ReactionsTest (plain JVM). **Not tested against a real homeserver, bridge or phone.**

### Fixed (PC voice shim stalled clients, 17 December 2026)

- `pc/voice_shim.py` now sets a 10-second socket timeout (`REQUEST_TIMEOUT`) on each connection. The server is single-threaded, so a client that connected and went quiet, sent half the headers, or promised a body (valid `Content-Length`) and stopped sending blocked every later call, signed or not, until it closed. The stdlib drops a timed-out connection. TwiML, signature and size checks are unchanged.
- `pc/test_voice_shim.py` gains 4 tests (silent connection, headers cut off, body cut off, the handler's timeout is the module constant); with the timeout line removed three of them fail by timing out.
- Run: `cd pc && python3 -m unittest -v test_voice_shim test_voicectl` (33 tests, all pass, Python 3.13). Not run: Gradle, Android, any device, real Twilio, a reverse proxy in front of the shim (a proxy that buffers requests would also hide this).

### Fixed (PC voice shim request size, 17 December 2026)

- `pc/voice_shim.py` now checks `Content-Length` before reading a request body: a missing header counts as 0; a negative, non-numeric or otherwise malformed value gets HTTP 400, and anything over 64 KiB gets HTTP 413, with the connection closed and nothing read. Before, a negative value made `rfile.read(-1)` wait for the peer to close (stalling this single-threaded server), and a huge value was read into memory before the signature check. A body of exactly 64 KiB is still read and then refused by the signature check as before. TwiML and signature behaviour are unchanged.
- `pc/test_voice_shim.py` gains 6 tests: malformed lengths (400), oversized lengths without sending a body (413), the server still answering after refusals, a body at the limit reaching the 403 signature gate, `content_length` parsing, and `normalize` plus proof that markup in `To` cannot reach the TwiML (digits only).
- Run: `cd pc && python3 -m unittest test_voice_shim test_voicectl` (29 tests, all pass). Mutations (the 400 and 413 gates removed) are caught. Not run: Gradle (Maven Central returned HTTP 429 here), Android, any device, real Twilio, a reverse proxy in front of the shim.

### Added (alerts for Matrix and bridged chats, 16 December 2026)

- New messages in Matrix and bridged chats now raise an alert with the chat's name and how many are new, never the text or the sender; the lock screen shows only "New chat message". Tapping it opens the chat. One alert per chat, updated as more arrive; the chat open on screen never alerts, and a backlog that was waiting at start does not alert.
- **Settings → Keep chats connected in the background (Matrix)**, off by default: a foreground service with a quiet permanent notification keeps Matrix sync running so alerts arrive while the app is closed. It restarts after a reboot or update only while it is on. It uses battery and data. It uses the special-use foreground service permission the app already declared; no new permission.
- No push gateway is used, so with the switch off a closed app catches up when it is opened.
- New MatrixAlertRulesTest (plain JVM). **Not tested against a real homeserver or on a phone**: no alert has been seen, and battery use is unmeasured.

### Tests (context retrieval, 16 December 2026)

- `RetrievalTest` gains 5 tests for `ContextRetriever`: relevant older matches never repeat a recent turn, `relevant` is capped and oldest-first, style examples are only the owner's own outgoing messages not already shown (incoming and bot text excluded), the budget drops examples before relevant turns, and an empty conversation gives empty context. No behaviour change. Written without a local Gradle run (Maven Central returned 429 here); CI is the first run.

### Tests (search dates, 16 December 2026)

- `comms-core` gains `SearchDatesTest` (7 tests) for `SearchDates`: `-` `/` `.` separators and spaces, blank and invalid dates give null, the exclusive end bound, a 23-hour US daylight-saving day, and `lastDays` using the local date (Tokyo). No behaviour change.
- Run: the test and `SearchDates.kt` compiled with the Kotlin 2.0.21 compiler and run with JUnit 4.13.2 directly (7 tests pass). Not run: Gradle (`:comms-core:test` failed here, Maven Central returned HTTP 429 resolving the Android plugin), `:app` tests, any device. CI is the first Gradle run.

### Tests (synonym index, 16 December 2026)

- `comms-core` gains `SynonymIndexTest` (8 tests) for `SynonymIndex` and its stemmer, which only had indirect coverage through archive search: endings are dropped only from words of five or more letters and never below four letters; lookup is case-insensitive and returns lower-case words; duplicate words in a group are listed once; a word in two groups belongs to the first; empty tables and one-word groups give nothing; an inflected query finds its group and only the exact typed word is left out; every default group has at least two distinct words; and `NoSemanticIndex` / `SynonymIndex` report their name and availability and return no `nearest` result. No production code changed.
- Run: `./gradlew :mail-core:test :comms-core:test` (pass). A mutation (first group wins changed to last group wins) is caught. Not run: `:app` tests (no Android SDK here), any device.

### Added (unread counts, read state and typing in Matrix chats, 16 December 2026)

- Matrix and bridged chats in the inbox show how many messages are new ("3 new · account") and count toward the **Unread** filter and its number. Chats marked unread on another device count too.
- Opening a chat marks it read and clears the unread mark. By default the receipt is **private** (`m.read.private`): your own devices see it as read, nobody in the chat does, and no typing notices are sent. **Settings → Show when I read and type (Matrix)** switches to normal read receipts and typing notices (at most one every 4 seconds while typing, and a "stopped" notice on send or leaving the chat).
- The chat shows who is typing ("Alex is typing…", "3 people are typing…"), using display names from the chat when known.
- New ReadPrivacyTest (plain JVM). **Not tested against a real homeserver or bridge**; whether a bridge passes read state or typing on to WhatsApp, Signal and others depends on the bridge.

### Tests (mail TLS policy, 16 December 2026)

- `mail-core` gains `NetPolicyTest` (7 tests) for `Net`, which only had indirect coverage: implicit TLS sets the `smtps`/`imaps` keys and checks the server hostname; STARTTLS is `required`, never optional; a pinned server turns the hostname check off because the pin is the identity; timeouts apply to connect, read and write; OAuth selects XOAUTH2 and disables password mechanisms while a password account leaves them alone; the OAuth token is fetched fresh on each use; and real TLS handshakes against a self-signed server show that system trust refuses it, the exact pin accepts it (upper case and colon form too), and a wrong or truncated pin refuses it. No production code changed.
- Run: `./gradlew :mail-core:test :comms-core:test` (pass). Two mutations (STARTTLS `required` set to false; pin comparison `&&` changed to `||`) are each caught by the new tests. Not run: `:app` tests (no Android SDK in this environment), any device, a real mail server.

### Tests (PC shim chat, status and TTS limits, 16 December 2026)

- `pc/test_shim.py` gains 7 pytest tests for `pc/shim.py`: `/api/chat` refuses non-JSON, non-object and missing/invalid `messages` (400); an unreachable Ollama gives 502 without echoing the prompt; an upstream error status is passed through; a requested model is used only when `VSMS_ALLOW_MODEL_OVERRIDE` is on (otherwise the configured model is forced); `/status` reports Ollama down, up with the model, and up without it; `/tts` refuses non-JSON, blank, missing and over-long text and accepts text of exactly the limit; a failed synthesis returns only the exception type (never the text) and a later success clears the error. No shim code changed.
- Run: `cd pc && pip install -r requirements-shim.txt pytest && python3 -m pytest test_shim.py` (11 pass, including the 4 older ones). A mutation (502 changed to 500) is caught. `test_shim.py` is pytest-style and is not part of the CI "PC shim tests" step, which runs only `test_voice_shim` and `test_voicectl`. Not run: Gradle (offline cache empty; Maven Central returned HTTP 429), Android, any device, a real Ollama or Chatterbox.

### Tests (PC voice shim HTTP handler, 16 December 2026)

- `pc/test_voice_shim.py` gains 7 tests: the owned-number cache (60 s TTL), refusing a call whose To equals the caller ID, and a real loopback HTTP server covering a signed outbound call, a signed incoming call, a missing or wrong `X-Twilio-Signature` (403, no TwiML), a signature made for a different path (403), an unknown path (404), and a failed Twilio number lookup (call refused, no `<Dial>`). No shim code changed.
- Run: `cd pc && python3 -m unittest test_voice_shim test_voicectl` (23 tests, all pass). Not run: Gradle, Android, any device, real Twilio.

### Tests (ZIP import limits, 16 December 2026)

- `ZipImporter` now takes its entry cap and expansion limit as constructor parameters (defaults unchanged: 500 entries, 256 MB), so the two safety limits can be tested without building a 256 MB archive. New tests in `ImportersTest`: `aZipWithTooManyEntriesIsStoppedWithAnErrorButKeepsWhatWasReadBefore` and `textThatExpandsPastTheSafetyLimitIsRefusedWithAnError`. Before this, neither limit had a test.
- NOT run: the Gradle test suite. Gradle could not download dependencies in this session (HTTP 429 from Maven Central), so neither the change nor the new tests have been compiled or executed locally; CI will be their first run. Nothing device-tested.

### Changed (ambiguous WhatsApp export rows, 16 December 2026)

- Some WhatsApp system notices contain the same colon delimiter as ordinary messages. The importer keeps those rows and warns in the preview when the apparent sender includes a known notice phrase. It does not discard an archived message based on someone’s display name. Plain-text imports do not use the WhatsApp heuristic. Recognized lines without a sender delimiter still use the existing skipped-system-line behavior.

### Fixed (archive search synonyms, 16 December 2026)

- The related-words list used by archive search stripped only one ending, so "meetings" and "addresses" never reached the "meeting" / "address" word groups and added no related words. The ending is now stripped until nothing more can go, on both the typed word and the table, so they meet. Full-text matching and exact words are unchanged; only the extra related words can differ.
- Test: `ArchiveSearchTest.pluralsOfIngAndSsWordsReachTheirSynonymGroup`. Run: `SemanticIndex.kt` compiled on its own with Kotlin 2.0.21 and the old and new code compared on sample words (old: "meetings" and "addresses" gave no related words; new: they do). NOT run: the Gradle test suite (Gradle could not download plugins, HTTP 429 from Maven), so the new JUnit test has not been executed; CI will be its first run. Nothing device-tested.

### Added (SMS part count while typing, 15 December 2026)

- Provider audit gap 5. Under the text box, a line now shows how many characters are left in a one-part SMS, or how many parts a long text will be sent as. It explains that special characters or emoji make parts shorter, says that Twilio bills each part when sending from an alias, and warns above 10 parts that some carriers turn long texts into MMS or refuse them.
- Long texts are still sent whole, as before; nothing is cut or blocked. The count follows the GSM 7-bit and UCS-2 rules and does not model carrier national language tables, so it is an estimate.
- New SmsSegmentsTest (plain JVM). Not looked at on a phone.

### Fixed (WhatsApp / chat-log importer, 15 December 2026)

- A system notice that runs over several lines (for example a changed group description) no longer produces "Line has no timestamp" errors for its later lines. They are skipped with the notice and counted in the existing "system lines skipped" warning. Message text is unchanged.
- Known limit, not changed: a system line that itself contains ": " (for example a subject change with a colon inside the quoted name) can still be read as a message from a sender with that name, because the format has no marker to tell them apart.
- Test: `ImportersTest.aSystemLineThatContinuesOnLaterLinesIsSkippedWholeWithoutErrors`. CI ran it: it first failed only because the last message body keeps the file's trailing newline (existing behaviour, untouched), so the test now trims the end. Not run locally (Gradle could not fetch plugins in this sandbox).

### Added (audio bridging for voice notes, 15 December 2026)

- Roadmap item 3, voice-note part. A voice note you made can now be **sent as a carrier MMS** (the MMS composer opens with the note attached; you still tap Review and then Send MMS) or **sent to a Matrix room** (a "Send this voice note?" box names the room and warns that bridged rooms reach the other side; only its Send button uploads). Nothing sends by itself and no remote app can send a voice note.
- **Received Matrix audio and voice messages** now show a Play button with the length. They download only when you tap Play, play from memory and are never written to disk; anything over 20 MB is refused.
- MMS only carries MP3, M4A and AMR: a WAV voice note is refused with a plain explanation. The PC voice request now also sends "format":"mp3" (additive; a wrapper that ignores it still works). The saved note's type now comes from its header.
- Matrix upload uses one short-lived plain cache copy (deleted right after the upload and at app start) because the SDK uploads from a file path. Stored voice notes stay encrypted.
- **Not built:** bridging phone-call audio (relay calls and Twilio alias calls); it needs device work (default dialer role, call-audio capture) that cannot be tested here.
- Tests: AudioBridgeTest (JVM) and AudioBridgeInstrumentedTest (emulator). Not tested with a real Matrix server, a real MMS or real sound.

### Fixed (Google Voice importer, 15 December 2026)

- A Google Voice Takeout message that is only a picture or other media (no text) is now left out with a warning that says how many, instead of being counted as a parse error. One new JVM test in GoogleVoiceHtmlImporterTest; not run locally (Gradle could not download dependencies: HTTP 429 from Maven Central). The markup for such messages is assumed, not checked against a real Takeout.

### Added (Google Voice importer, 15 December 2026)

- Roadmap item 2: the import wizard reads Google Voice text threads from Google Takeout ("Name - Text - date.html", or the ZIP). Your "Me" messages are read as sent by you, times keep their own offset, and only the text is imported (pictures, voicemail and call records are not). Read with regular expressions, not an XML parser. Saved into the encrypted archive like every other import; imported history never causes replies.
- New import-only provider label googlevoice. Other HTML files are still not supported.
- 4 new JVM tests (GoogleVoiceHtmlImporterTest) with a synthetic fixture, including detection, ZIP handling and re-import adding nothing. Not checked against a real Takeout export.

### Added (send journals, spam and voice notes encrypted, 15 December 2026)

- Roadmap item 6, second part of at-rest protection. The **SMS and MMS send journals** (numbers, bodies, delivery state) are now SQLCipher files like the archive, each with its own Keystore-wrapped key. An older plain journal is copied, every table's row count compared, and only then replaced; the plain file is deleted only after that check. A lost key moves the unreadable journal aside (never deleted) and starts a new one; a Keystore that does not answer gives a temporary in-memory journal for that run (texts still send, their history is not kept) and the real journal opens again next start.
- Also encrypted: the **spam folder** (spam_sms.json; spam arriving while the key store is down is held in memory and written later), **MMS recovery copies** and **generated voice notes**. Play and Share of a voice note use a temporary decrypted copy that is cleared at the next app start. Older plain files are converted in the background.
- **Settings** shows "Send history (texts and picture messages): encrypted on this phone" (or not yet / locked, with the reason). Cloud backup and device transfer rules exclude all the new files.
- **Still not encrypted** (ARCHITECTURE section 25 lists the reasons): the email database and attachments, the Matrix SDK store (cannot be re-keyed without a new login), persona label file names, plain non-secret settings and short-lived MMS cache files.
- 15 new JVM tests (AtRestMoreTest) and 3 emulator tests (AtRestMoreInstrumentedTest). Not tested on a real phone.

### Added (Signal, Messenger and Instagram importers, 15 December 2026)

- Roadmap item 2: three more readers in the import wizard, all saved into the (encrypted) archive and the encrypted originals store like every other import. Nothing here turns on a grant, an automation or remote control, and imported history never causes replies.
- **Signal, as text** (two tools that read Signal on your own computer): signalbackup-tools "--exporttxt" files ([2023-07-10 01:23] <alice> text, attachment lines, service lines skipped) and signal-export Markdown ([2019-05-29, 15:04] Me: text, attachment links pulled out of the text; "Me" is read as you, because that is how the tool marks sent messages). Times have no zone, so the chosen zone is assumed and said so. Attachment files are not imported, only their names. Reaction notes that the exporter appends stay in the text and are reported.
- **Facebook Messenger and Instagram** "Download your information" JSON (message_1.json and so on, or the ZIP): sender, exact millisecond time, text, attachment names, shared links. Facebook's older broken character encoding (an accented letter or emoji written as several characters) is repaired only when it decodes cleanly, otherwise the text is kept as written. Calls, group changes, unsent messages and reactions are counted and skipped. The file does not say which person is you, so the wizard asks.
- **Not supported, on purpose:** Signal's own encrypted .backup files (decrypting them means re-implementing Signal's AGPL backup format; use signalbackup-tools to export text or SMS-style XML instead, VictorSMS reads those), Signal Desktop's own export format (not checked against a real export), HTML exports, iMessage chat.db, and Instagram/Facebook HTML downloads. signalbackup-tools "--exportxml" produces SMS Backup & Restore XML, which already imports, but as an SMS conversation.
- New provider labels signal, messenger and instagram (import only; VictorSMS cannot send on them). ZIPs now also read .md files.
- 11 new JVM tests in ChatExportImportersTest with synthetic fixtures, including detection against WhatsApp, a ZIP, and the real import engine. Not checked against a real Signal, Facebook or Instagram export.

### Added (stored data encrypted on this phone, 14 December 2026)

- Roadmap item 6 (at-rest part): the **conversation archive is now encrypted** with SQLCipher for Android 4.21.0 (AES-256). That covers every saved message, the search index, follow-up reminders, scheduled texts, import records and the assistant request log. The database key is 32 random bytes, wrapped by an AES-GCM key in the Android Keystore that does not need a screen unlock, so reminders, scheduled texts and SMS intake keep working in the background. The wrapped key lives in the app's no-backup folder. The key is never logged, shown, exported or backed up, and there is no key export or recovery.
- **Upgrading moves an existing archive over safely.** The old plain archive is copied into a new encrypted file, and every table's row count and the schema version are compared. Only when they match is the new file put in place (one atomic rename) and the old plain file deleted with its -wal, -shm and -journal files. If anything fails, the plain archive keeps working, nothing is deleted, and the move is retried at the next app start.
- Also encrypted (AES-GCM, a second Keystore-wrapped key): the active persona text, saved personas, the voice consent list and the original files kept from imports. Older plain copies are still read and are converted in the background at app start. Writes never fall back to plain text.
- **Settings** now opens with **Stored messages: encrypted on this phone** (or "not encrypted yet" or "locked right now" with the reason).
- **If the key is lost** (for example after the Keystore was reset), the unreadable archive is moved aside, never deleted, a new empty encrypted archive starts, and Settings says so. If the Keystore is only unavailable for a moment, the archive is **locked** for that run: nothing is touched, live saving pauses, alarms stay armed, and it tries again at the next start. No crash loop, no silent wipe.
- Backups: allowBackup was already off. New explicit data-extraction and backup rules also exclude the archive, its sidecar files, the persona and voice files and the import originals from cloud backup and from phone-to-phone transfer.
- **Not encrypted yet** (see ARCHITECTURE section 25): the email database and attachments, the carrier SMS/MMS send journals, the Matrix SDK store, spam_sms.json, MMS attachments, generated voice notes and plain (non-secret) settings.
- 26 new JVM tests (AtRestKeysTest 9, ArchiveDbOpenerTest 10, AtRestRuntimeTest 7) with a fake Keystore and a fake cipher engine, because Robolectric can't load SQLCipher or the Keystore. AtRestInstrumentedTest (2, emulator CI, passing) runs the real Keystore and real SQLCipher. APK size (CI release-size job, R8, unsigned): arm64-v8a 31.2 -> 32.3 MB, armeabi-v7a 28.1 -> 28.8 MB, x86_64 33.2 -> 34.3 MB (about +0.7 to +1.1 MB). The emulator tests found three real bugs in the first version (export connection, ATTACH could not create the file, key array zeroed too early); all fixed and green in CI. Not tried on a phone.
### Added (pictures in Matrix chats, 15 December 2026)

- Images in Matrix and bridged chats (WhatsApp photos, a bridge's QR code) now show in the chat instead of a file name, with the caption under them. Tap one to see it full screen; scaling keeps hard pixel edges so a QR code stays scannable.
- Downloaded through the Matrix SDK (which decrypts media from encrypted rooms) only when the message is on screen, using the server's 800-pixel thumbnail when there is one. Files over 20 MB or images over 50 million pixels are refused; image bounds are read before decoding. Decoded pictures are kept in memory only (24 MB), never written to storage by VictorSMS.
- Bridge setup now says to tap a QR code and scan it from another phone, since a phone cannot scan its own screen. That replaces the earlier "use another Matrix client" note.
- New ImageSamplingTest (plain JVM). **Not tested against a real homeserver**: no image has been downloaded, decrypted or shown on a phone.
### Changed (welcome screen and README headline, 15 December 2026)

- Gap report item "lean into your edge". First start now shows a welcome screen instead of a Matrix sign-in: make VictorSMS your SMS app, spam blocking, a second number you own (price shown before any charge), email, and Matrix chat networks as an optional last step. Each button only opens that screen or Android's prompt.
- Fix: a phone without a Matrix account used to land on the Matrix sign-in at every start, even after "Skip: use SMS only". Once the welcome is finished, VictorSMS opens the inbox.
- README: a new tagline and a "Why VictorSMS" section that lead with the second number, spam blocking, the dialer and email, and bridges on your own server; a note on the smaller APK size from `main`.
- New WelcomeScreenTest (Robolectric). **Not looked at on a phone.**

### Changed (smaller APK, 15 December 2026)

- Gap report item "shrink the APK". The v0.4.0 arm64 APK was 95.4 MB, and 76.5 MB of it was the Matrix and Twilio native libraries stored uncompressed (already stripped).
- Native libraries are now stored compressed in the APK in every build. Measured in CI: the arm64 debug APK goes from 95.4 MB to 47.9 MB, and an R8 release build is 31.2 MB (table in `docs/EDITIONS.md`). Android extracts them at install, so the space used after install is larger than before. Details and the trade-off in `docs/EDITIONS.md` "APK size".
- Release builds now use R8 code shrinking and resource shrinking with keep rules for JNA (Matrix SDK), Twilio, Linphone and Angus Mail. A new CI job builds an unsigned standard release and reports its size. Published pre-releases stay debug builds; a shrunk release has **not been run on a phone**.
### Added (connect chat networks from the app, 15 December 2026)

- Gap report item "bridges breadth". **Settings → Connect chat networks (bridges)**: for WhatsApp, Telegram, Signal, Google Messages, Discord, Instagram and Messenger, check that the bridge bot exists on your homeserver, open your private chat with it (reusing the one in `m.direct`, or creating one with only the bot invited), and send `help`, `login` or (WhatsApp) `login phone` with one tap. The bot name defaults to the mautrix name on your server and can be changed.
- Only the listed commands can be sent from the setup screen, only on a tap, and only to your own homeserver with your account's token (never logged). Bot ids and room ids are checked before use.
- `pc/bridges/`: a Docker Compose starter for the WhatsApp, Telegram and Signal bridges with one PostgreSQL, and a "Quick path" section in `docs/BRIDGES.md`.
- VictorSMS still does not show pictures in Matrix chats, so QR-only sign-ins (Signal, Google Messages) need another Matrix client for now; WhatsApp and Telegram can sign in with text codes.
- New BridgeSetupTest (plain JVM). **Not tested against a real homeserver or bridge**, and the compose starter has not been run end to end.
### Added (review Twilio sends with no known outcome, 15 December 2026)

- Provider audit gap 4, last part. The Twilio screen now shows **Sends with no known outcome: N** when an alias text's answer was lost in the last 7 days.
- **Check with Twilio** reads the alias's sent list (`GET /Messages.json?From=alias`, newest 100, a read: nothing is sent or charged) and clears each unknown send whose exact text, sender and recipient Twilio lists as created at or after the attempt (with a 10-minute clock allowance). Those reached Twilio; their delivery status is in the alias messages. It says how many it found and how many are still unknown.
- **Clear list…** empties the list after a confirm, for when you checked the alias messages yourself. Nothing is resent or deleted at Twilio.
- Storage is unchanged: still only a hash and a time, never the number or text. Bodies from Twilio's list are compared in memory and not kept. Picture messages cannot be matched, because Twilio does not return the original media link, and nor can texts Twilio rewrote (for example smart-quote replacement).
- New UnknownSendsReviewTest (6 tests, plain JVM). **Not tested against a real Twilio account**: the list request and Twilio's real body and date formats are taken from Twilio's documented response shape only.
### Added (try again for picture messages that did not download, 15 December 2026)

- Provider audit gap 1, second part. A picture message (MMS) whose download failed with a carrier error, came back empty, could not start, or got no answer within 30 minutes is now listed at the top of **SMS activity** under *Picture messages that did not download*. Each entry shows when it arrived and how often it was tried, never the sender, number, link or content. **Try again** starts one new download on the SIM that received it; **Dismiss** forgets it. Nothing is retried automatically.
- The carrier link is kept only on the phone, in app-private storage outside backup (`noBackupFilesDir`), for 7 days and at most 20 entries. Downloads too large to open or that could not be saved are not kept, because a retry would not help. A download that could not even start was dropped silently before; it now raises the same generic notice.
- The notice text now says you can try again from SMS activity, and that the carrier may delete the message after a few days.
- New MmsPendingDownloadsTest (8 tests, Robolectric). **Not tried on a phone or carrier**: no real MMS download, failure or retry has ever run, and how long real carriers keep an undelivered MMS is unknown.

### Added (archive search, 14 December 2026)

- Roadmap item 6 (second part): **Search saved messages**. One search box over every saved conversation, imported (SMS backups, Telegram exports and so on) or saved live. Results are ranked best match first, show a short snippet with the matched words highlighted, and tapping a result opens that conversation at that message. Reach it from Settings, or from *Saved conversations* → **Search all**.
- Filters: source (sms, telegram, ...), who wrote it (anyone, me, them, bot drafts), a date range (7 days, 30 days, 1 year, or custom dates typed as YYYY-MM-DD), and a contact name or number. The contact box is only used to narrow results on screen; it is never saved or exported. The last word you type also matches as you type ("dinn" finds "dinner"). Case and accents are ignored. A switch matches any word instead of every word.
- Built on the SQLite FTS4 index the archive already had. **Schema version 6**: the index is recreated with a prefix index and refilled from every stored message in the same transaction as the version bump (a failure rolls back to the old index and version 5), and a timestamp index is added for date filters. Existing archives migrate and keep every message. FTS5 was not used because Android only guarantees it from Android 11 and the app supports Android 8 (API 26).
- Ranking (BM25-style, computed in Kotlin so the same code runs in tests and on the phone): rarer words count more, a word in a short message counts more than in a long one, words in the order you typed them get a bonus, and ties go to the newer message. Snippets are plain text plus highlight ranges, never markup, so a message containing HTML or a script is shown as literal text. Words in a query are always quoted for the index, so a query can never become an index operator, and wildcards typed in the contact box are matched literally.
- **Related words (off by default)**: a switch adds words from a small fixed English list (cancel also finds postponed). It runs on the phone with no model and no network, and the results say which extra words were used. Behind it is a `SemanticIndex` interface. A `PcEmbeddingIndex` **stub** marks where search by meaning on your PC will plug in later; it is disabled, never opens a connection and is never called, because the PC contract with VictorLinux does not exist yet.
- **Privacy and external control**: queries, filters and results are never logged, saved or exported, and the screen keeps nothing between visits except the related-words switch. This search is **not** exposed to droidcommand-AI or any other app; the existing Archive-read search (only conversations you shared, only with the grant) is unchanged. Nothing was added to the fleet protocol.
- 29 new tests: ArchiveSearchTest (25, comms-core: migration and backfill, atomic rollback, ranking, filters, snippets, hostile queries, synonyms, the disabled PC stub) and ArchiveSearchAndroidTest (4, Robolectric, both editions). Local run: comms-core 191, standard 370, voip 370 tests, 0 failures. **Not tried on a phone**: the screen, tapping a result and scrolling to the message have never run on a device; the migration ran only on JDBC and Robolectric SQLite, never on a real phone's database. Large archives are untested for speed (a query ranks at most 400 newest candidates, 800 with related words).

### Added (follow-up reminders, 14 December 2026)

- Roadmap item 6 (first part): "remind me if nobody replied". On a saved conversation, pick 4 hours, 1 day, 3 days or 1 week. When it comes due, if nothing was received in that conversation since you set it, you get one notification ("No reply yet from …"; the lock screen shows only "Follow-up reminder"). If a reply arrived, nothing is shown. A reminder that is due late is still shown.
- It only reminds you. It never sends, drafts or replies, and is not an automation trigger. One reminder per conversation, at most 100 open. Cancel or dismiss it on the conversation screen. If notifications are off, the fired reminder stays visible there.
- No new permission: an inexact alarm, re-armed after a reboot or app update. The archive gains a table (schema version 5); existing archives migrate and keep everything. Deleting a conversation deletes its reminders.
- 18 new tests: FollowUpsTest (12, comms-core), FollowUpRemindersTest (6, Robolectric). Not run on a phone: no real alarm has fired and no notification has been seen on a screen. There is no list of all reminders yet, and no repeating reminders.

### Changed (app theme aligned with the fleet theme, 14 December 2026)

- The built-in dark theme now uses the fleet base **#0B0F1A** instead of #16181C, for the app background, the window and the status and navigation bars. Primary stays **#00E5FF** and secondary **#FF2BD6**; the tertiary colour is now #FF2BD6 as well (it was a default purple).
- Cards and other surfaces are lifted from that base (#101624, #141B2D, #171F35, #1B2540), and the muted text, outline and container colours are set explicitly, so Material defaults (grey-purple) no longer show through. There is no white background. The only white left is the notification icon, which Android requires.
- The VictorLaunch fleet palette still overrides these colours per key when it is available. Its surface and tile colours now also drive the card container levels.
- New FleetThemeColorsTest pins the colours and checks text contrast on the background, surfaces and buttons. Only checked as numbers in unit tests; not looked at on a phone, so spacing and how it looks are unconfirmed.

### Added (QR pairing for the phone relay, 14 December 2026)

- Roadmap item 4, approved by Victorious with the camera permission. After **Wait for pairing**, the waiting phone shows a QR code (its address and certificate fingerprint, both public; no token, code or permission). On the other phone, **Scan QR code** fills the address and remembers that fingerprint. Typing the address still works and is unchanged.
- The camera permission is requested only when **Scan QR code** is tapped, never at launch. If it is denied the app says so and manual entry keeps working. Camera hardware is declared not required.
- A scan is untrusted input: strict check (200-character limit, exact scheme and version, three fields, IPv4 or DNS host, port 1 to 65535, 64-hex fingerprint). Anything else is refused with a fixed message that does not repeat the scan. Nothing is logged. The scan never pairs by itself: you still tap **Pair**, both phones still show the 6-digit code to compare, and every permission of the new phone starts off. External control is unchanged.
- The pair request is pinned to the scanned fingerprint, so a different phone at that address is refused ("not the one in the QR code"). Manual pairing without a scan is not pinned, as before.
- The QR uses fleet colours: dark modules on a cyan tile, because scanners need dark-on-light contrast.
- zxing-android-embedded 4.3.0 and ZXing core (Apache-2.0) are now dependencies of both editions (voip had them for SIP provisioning). Licence notes in README and docs/EDITIONS.md. The voip edition stays GPLv3 as a whole; Apache-2.0 is compatible.
- New RelayPairingQrTest (parsing, malformed, oversized, wrong-scheme, round trip through a real QR decoder, no grants). **Not tried on a phone: the camera, the permission prompt and a real scan between two phones have never run.**

### Added (Telegram Desktop chat export import, 14 December 2026)

- Roadmap item 2. The import wizard now reads a Telegram Desktop "Export chat history" file in **JSON** format (result.json, or the zip around it). One chat per file; a whole-account export is refused with a message to export one chat at a time.
- Time comes from Telegram's exact UTC field; if only the zoneless local date is present, the wizard's chosen zone is used and a warning says so. Formatted text is joined; link addresses of formatted links are not kept (counted in a warning). Service entries (calls, joins, pins) are skipped and counted. Photos, voice notes and files are not imported, only their name, type and size; a message with neither text nor a recognised attachment is reported as an error, never given an invented body. Telegram does not mark which messages are yours, so the wizard asks who you are, as for other exports. Telegram is an import-only provider (no sending).
- 12 JVM tests (`TelegramJsonImporterTest`, synthetic fixtures including a zip and a full import with re-import). Only checked against invented samples shaped like Telegram's format, not a real export and not on a phone. HTML exports remain unsupported.

### Fixed (a quick reply from the incoming-call screen could vanish silently, 14 December 2026)

- "Reply with text" ignored the send result. A refused send (no default SMS SIM on a dual-SIM phone, missing permission, unusable number) left no message and no record. It now raises a notice with the reason, and one saying to check SMS activity when the outcome is unknown. The notice holds no number or text, and nothing is retried. If notifications are off for the app or the Incoming SMS channel, there is still no notice, and the typed text is not kept.
- New `QuickReplyTest`. Not tried on a phone.

### Added (warning before resending an alias message with no known outcome, 14 December 2026)

- Each Twilio alias message is now recorded (a hash and a time only: no number, text or link), in the encrypted Twilio settings, before the request goes out. The record is removed when Twilio accepts or rejects it or nothing was sent. If the same message to the same number from the same alias is about to be sent again while a record remains, the confirm dialog warns that it may arrive twice. It never blocks or resends by itself. Records last 7 days, at most 100; **Remove** credentials clears them.
- New `UnknownSendsTest`. Not tried on a phone or against Twilio.

### Fixed (a Twilio send with no answer is "outcome unknown", not "failed", 13 December 2026)

- If the connection dropped or timed out after a Twilio message request went out, or Twilio answered with neither success nor a rejection, the app showed "Failed", inviting a resend of a message Twilio may have accepted. It now says the outcome is unknown and to check the alias messages first. The request body is streamed, so the HTTP stack cannot replay it.
- New `TwilioSendOutcomeTest` (loopback stand-in, plain HTTP). Not tested against Twilio or on a phone. The unknown state is not saved: there is still no Twilio send journal, so it is forgotten when the screen closes.

### Fixed (a failed MMS download was dropped silently, 14 December 2026)

- Provider audit gap 1 (roadmap item 1a). When the carrier download of a picture message failed, `MmsDownloadedReceiver` just deleted the staged file: no notice, nothing stored. The owner never learned a message had been lost. Now a failed download (any non-OK platform result), an OK result with an empty file, a download over the 8 MiB decoder limit (also silent before), and a download that arrived but could not be saved, each raise one notice: "A picture message could not be downloaded", with a one-line reason.
- The notice is generic: no sender, number, carrier link, transaction id or content, and a lock-screen version with only the title. A newer failure replaces the older notice instead of stacking. It uses the existing Incoming SMS channel, so its notification settings apply, and it is skipped if notifications are off.
- No automatic retry. The carrier link in the WAP push is not stored, so the owner cannot retry from the phone; the notice says the sender may need to send it again. Whether VictorSMS should keep the link and offer a retry is an open product question.
- Empty and oversized staged files are now deleted; a downloaded PDU that cannot be saved keeps its staged file as before.
- 9 Robolectric/JVM tests (`MmsDownloadFailureTest`). Not run on a phone, with a real carrier, or against a real MMS download.

### Changed (persona.switch needs its own grant, 13 December 2026)

- `persona.switch` is no longer covered by **Read-only**. It now needs a new, separate Connected apps grant, **Switch persona** (`OpGroup.PERSONA`), which is off until you tick it. A paired app with only Read-only gets `permission_denied` for `persona.switch`. `persona.list` stays under Read-only.
- The existing **Drafts** grant was not reused: it means handing drafts to VictorSMS for your review, not changing which persona writes them.
- Apps that were granted Read-only before this change lose the ability to switch personas until you tick **Switch persona** for them. Pairing grants are stored on the device and are not part of config import, so an import cannot turn the new grant on.
- The Connected apps Read-only label no longer says "switch"; the new grant has its own label.
- Unit tests (`PersonaBridgeOpsTest`) cover Read-only alone being denied and the Switch persona grant being allowed. Unit tests only; not run on a device or against droidcommand-AI.

### Added (remote saved-persona list / switch over EXTERNAL_NODE, 12 December 2026)

- Paired apps with **Read-only** can call `persona.list` and `persona.switch` on the on-device bridge (External control still off by default; both are denied with `external_control_disabled` while it is off).
- `persona.list` is read-only and returns saved persona names only (`personas`, `count`). It never returns persona text, chat samples, or file paths.
- `persona.switch` takes `{"name": "<saved name>"}` and calls `PersonaStore.switchTo`, so unsaved active text is autosaved exactly as the on-device switch does. The reply is `name`, `autosaved`, and `autosavedAs` when an autosave happened. A missing, blank, non-string, or invalid name returns `invalid_parameters`; a valid name with no saved copy returns `not_found`. Either way the active persona is left unchanged.
- No remote delete, no remote import of persona content, no remote send, no voice-note send. The remote action log records only the op and outcome, never the requested name or persona text.
- Both ops are advertised in `capabilities.get`. The Connected apps Read-only label now mentions saved persona names (list and switch).
- 10 Robolectric/JVM tests (`PersonaBridgeOpsTest`). The bound bridge service dispatcher is not exercised by these tests; not run against a real bind or on a device.

### Fixed (the SIM that receives a message is now used and recorded, 13 December 2026)

- MMS download always used the default SIM's `SmsManager`, so on a dual-SIM phone a message pushed to the other SIM could fail to download. It now uses the SIM named on the carrier push, and falls back to the default when the push names none.
- Incoming SMS and MMS are now stored with that SIM's subscription id (outgoing rows already had it).
- New `ReceivingSimTest` (Robolectric, API 34; the pre-31 `SmsManager` path is not tested). Not run on a phone, on a dual-SIM device or against a carrier.

### Docs (provider audit, 13 December 2026)

- Added `docs/PROVIDERS_AUDIT.md`: send limits, SIM selection, delivery status and retry rules as the code implements them, with five gaps found by reading it. No code change; nothing run on a device or against a provider.

### Fixed (one unreadable email stopped a whole folder from syncing, 12 December 2026)

- A message whose text declared a character set or transfer encoding Java does not know made `ImapClient.sync` throw, so no mail in that folder was fetched, on that run or any later one. Such a message is now kept: an unknown character set is read as UTF-8 (non-ASCII characters may be replaced), and an unknown transfer encoding shows the bytes as sent. 2 JVM tests against a fake IMAP server. Not tried against a real mail server or on a device.

### Fixed (a refused email recipient was reported as "may have been delivered", 12 December 2026)

- When the server refused a recipient (for example a mistyped address), the message was marked UNCERTAIN with a warning to check Sent before sending again. Nothing had been sent: the transaction ends before the message data. It is now FAILED and names the refused address. 1 JVM test against a fake SMTP server. Not tried against a real mail server or on a device.

### Added (multi-persona library on device, 12 December 2026)

- `PersonaStore` still keeps the active persona in app-private `persona.txt` (Drafter and other readers of `text()` unchanged). Named copies live under `files/personas/`.
- Assistant & persona screen: save the current active persona under a label, list saved names, switch the active persona to a saved copy, delete a saved copy. External control stays off by default. (Remote list/switch bridge ops were added later; see above.)
- **Switch safety:** if the active text is non-blank and is not already identical to any saved persona, it is written under the reserved name `Autosaved before switch` before the switch (or `Autosaved before switch (previous)` when switching *to* that autosave slot). Unsaved active text is never discarded.
- Name validation rejects blank labels, `/`, `\`, `..`, control characters, and names longer than 64 characters. Persona text and library paths are not logged.
- JVM/Robolectric tests (`PersonaStoreTest`): save, list, switch, delete, name validation, migration of an existing `persona.txt`, and autosave behaviour.

### Fixed (discarded mail leaves the Outbox, 12 December 2026)

- "Discard" in the mail Outbox marked the message FAILED, but the screen lists everything that is not SENT, so the row never went away and the button appeared to do nothing. Discarded messages are now hidden (including ones discarded before this change). The record is kept, so the same draft id cannot be queued or sent again. `discard` also no longer turns an already-sent message into "failed". 4 JVM tests (`OutboxDecisionsTest`). The Outbox screen change was not run on a device.

### Added (fleet persona / voice-clone status over EXTERNAL_NODE, 12 December 2026)

- Paired apps with **Read-only** can call `assist.status` on the on-device bridge (External control still off by default). The reply is booleans and counts only: whether a persona is loaded and its character count, how many consented voices are registered (own vs other), and whether the PC LLM / TTS URLs are configured. It never returns persona text, chat samples, consent notes, voice labels or ids, tokens, URLs, phone numbers, message bodies, or filesystem paths. The remote action log records only the op and outcome. No send, persona switch, or voice-note path is added; the on-device consent gate for registering voices is unchanged.
- Connected-apps Read-only label and docs updated.
- 5 JVM tests (`AssistStatusOpsTest`). Not run against a real bind or on a device.

### Tests (voice consent gate, 11 December 2026)

- 11 Python tests (`pc/test_voicectl.py`, stdlib `unittest`, temporary directory only) pin `voicectl.py`, the consent gate for registering a voice on the PC: only an exact `YES` declaration registers anything; `--own` and `--consent-from` are mutually exclusive and one is required; a consented voice needs a non-blank name and note; ids outside `A-Za-z0-9_-` (1-64 chars, including `../`) and a missing wav are refused before the declaration prompt and before anything is written; the consent record carries ownership, who and how, and the reference wav is copied; `list` and `remove` only touch the voices directory. Test-only; no production code changed. Added to the CI "PC shim tests" step. Run with `cd pc && python3 -m unittest -v test_voice_shim test_voicectl`. A mutation (case-insensitive `yes`) is caught. Not run on a device, and the Gradle suites were not run in this session (Maven Central returned HTTP 429).

### Tests (MIME builder, 11 December 2026)

- 10 JVM tests (`MimeBuilderTest`, no network) pin `MimeBuilder`: From/To/Subject/body, Bcc kept as an envelope recipient and absent from the message when serialised with the SMTP transport's ignore list (`Bcc`, `Content-Length`), Cc written as a header, a Bcc-only draft allowed and a draft with no recipients refused, line breaks in the subject or any address refused, a supplied Message-ID kept and a generated one unique on the sender's domain, In-Reply-To/References written only when present, Reply-To only from the account (Jakarta Mail reports From when absent), non-ASCII subject/name/body round trip with encoded headers, and attachments as `multipart/mixed` with the body first and bytes intact. Test-only; no production code changed. Run with `./gradlew :mail-core:test` (all 7 mail-core test classes pass locally). Not run on a device; real SMTP delivery of Bcc remains covered only by the existing GreenMail test.

### Fixed (mail HTML no longer keeps `ftp:` links, 11 December 2026)

- `HtmlSanitizer` documents that links are limited to http, https and mailto, but jsoup's `relaxed()` list already allowed `ftp`, and `addProtocols` only adds. An `ftp://` link in a received email therefore survived. It is now removed (the link text stays).
- 7 JVM tests (`HtmlSanitizerTest`) pin link protocols and the enforced `rel`/`target`, removal of style/class/id/event attributes, active containers (script, object, embed, iframe, form), the remote-image placeholder and count, `cid:` images, and `https`-only remote images when the owner allows them. The `ftp:` test failed before the fix. Run with `./gradlew :mail-core:test`; not run on a device.

### Tests (mail compose, 11 December 2026)

- 9 JVM tests (`ComposeTest`) pin `Compose`: a reply goes to Reply-To before From, own address is removed case-insensitively and recipients are de-duplicated, reply-all merges To and Cc (and copies the original sender when Reply-To is set), replying to your own message keeps a recipient, threading headers are carried (none when the parent has no Message-ID), a forward starts a new thread with the quoted header block and optional attachments, and `Re:`/`Fwd:` prefixes are not doubled. Test-only; no production code changed. Run with `./gradlew :mail-core:test`. Not run on a device.

### Tests (identity helpers, 11 December 2026)

- 12 JVM tests (`ModelTest`) pin the helpers every importer and the duplicate check rely on: SHA-256 known vectors, one leading BOM stripped from imported text while the file hash still covers the raw bytes, invalid UTF-8 never throws, the fingerprint form (line endings, trim, Unicode composition, case and emoji kept), direction in the content fingerprint, `Direction.fromDb`, the phone suffix key (last ten digits, at least seven), `looksLikePhone`, and participant keys for numbers versus names. Test-only; no production code changed. Run with `./gradlew :comms-core:test`; a mutation (last ten digits to last nine) is caught. Not run on a device.

### Tests (mail threading, 11 December 2026)

- 10 JVM tests (`ThreadingTest`) pin `Threading`: reply/forward prefixes (`Re`, `Fwd`, `Fw`, `AW`, `SV`, `Re[2]`) are stripped only as a leading run, words that merely start with one (`Reunion:`) are kept, the thread key prefers the first `References` id, then `In-Reply-To`, then the message's own id, with a normalised subject only as a last resort, ids are trimmed, and reply headers append the parent id without repeating it and keep at most the last 20 references. Test-only; no production code changed. Run with `./gradlew :mail-core:test`; a mutation (cap 20 to 30) is caught. Not run on a device.

### Tests (provider capability table, 10 December 2026)

- 11 JVM tests (`ProvidersTest`) pin `Providers`: label lookup ignores case and spaces, unknown labels get nothing, the legacy `sms-backup` label is SMS, import-only labels (`whatsapp`, `textnow`, `paste`, `zip`) never send, only `email`, `matrix` and `sms` can send, and the refusal sentences (import-only, unknown, blank, over the limit by one character). No behaviour change. Run with `./gradlew :comms-core:test`; not run on a device.

### Tests (context retrieval budget order, 10 December 2026)

- 5 JVM tests (`RetrievalTest`) pin how `ContextRetriever` trims context to its character budget: examples, older relevant turns, facts and the summary go first, then the oldest recent turns, a single huge message is clipped, and unapproved facts never appear. No behaviour change. Run with `./gradlew :comms-core:test`; not run on a device.

### Fixed (IMAP sync no longer skips older mail in a large mailbox, 8 December 2026)

- A mailbox with more than 500 new messages used to store only the newest 500 and move the sync cursor to the newest one, so every older message was skipped and never fetched again. Sync now takes the oldest messages first and keeps the cursor at the last one it stored, so later syncs catch up.
- Trade-off: on a first sync of a very large mailbox the newest mail arrives last, after the catch-up syncs reach it, instead of first.
- 1 JVM test (`aLimitedSyncDoesNotSkipMailPastTheCursor`). The fix and test come from the unmerged branch `cursor/imap-sync-keeps-older-mail`, re-applied on current `main`. Not run against a real mail server.

### Added (fleet live SMS thread reads over EXTERNAL_NODE, 8 December 2026)

- Paired apps with **Read-only** can call `sms.list_threads` and `sms.read_thread` on the on-device bridge (External control still off by default). List and read are paged and length-capped; blocked senders are hidden; a blocked peer's thread answers `not_found`. The remote action log records only the op and outcome — never numbers or bodies. Sends are unchanged and still need on-device Approve.
- Connected-apps label and docs updated so Read-only no longer says thread reads are unavailable.
- 6 JVM tests (`SmsThreadOpsTest`). Not run against a real bind or on a device.

### Changed (remote action log records refused callers, 4 December 2026)

- Requests the bridge turns away now appear in Settings → Remote action log as *refused_<reason>* (not paired, permission denied, unsupported operation, remote control off), with the app's package name when Android identifies it.
- These come from apps you have not approved, so they are rate-limited: at most 10 lines per 10 minutes, then one counted *suppressed_over_budget* line. A flood of refused requests cannot push your real history out of the log. The operation name in a refused line is whatever that app sent, cut to 64 characters; no numbers, message text or setting values are recorded.
- 9 JVM tests (`RefusalAuditTest`), passing in CI with the rest of the app suite (275 tests, 0 failures). Not run on a device.

### Added (bad-input tests for the Signal text reader, roadmap 2, 25 December 2026)

- `SignalTextImporterTest` (6, JVM, comms-core) pins what the reader does with empty or unrelated text (no messages, one error per stray line, no detection), service lines (skipped and counted), continuation lines, the Markdown "Me" sender, empty and attachment-only Markdown entries, unreadable times (reported by line, no message text in the error) and the assumed-time-zone warning. No reader code changed.
- Tests: compiled with Kotlin 2.4.10 and run with JUnit 4.13.2 outside Gradle (6 tests, all pass). Gradle itself could not run here (the Android plugin could not be resolved offline). Not tried on a phone or against a real export.

## 0.4.0 — debug-signed pre-release, 3 December 2026 (commit `2e0672a`)

Everything below shipped in this pre-release. Nothing in it has run on a real device.
Highlights: carrier MMS (send, receive, inline in the conversation), per-message SIM selection and send-outcome tracking, the remote action log, Matrix rooms ordered by latest activity, and review fixes.

### Changed (remote action log covers more, 3 December 2026)

- The remote action log now also records settings export and import (including your approve or deny), desktop drafts (received, then your Send or Decline), and assistant archive reads. Repeated identical reads from one app merge into a single line with a count.
- Still not logged: requests from apps that are not paired or lack permission, and read-only status polls. The log never records numbers, message text or setting values.
- 6 JVM tests (`AuditOutcomesTest`). Not run on a device.

### Changed (Matrix rooms ordered by latest activity, 3 December 2026)

- Matrix rooms are now ordered by the time of their latest message instead of by name. Rooms with no messages sort last, by name.
- **The unified inbox changes:** Matrix rooms used to carry no date, so they always sat below every text and email. They now sit among them by time, like the other sources.
- A homeserver or bridge that reports a time in the future cannot pin a room to the top: times are capped at 5 minutes ahead of the phone's clock.
- 9 JVM tests. The SDK call (`Room.latestEvent`) has not run against a real homeserver or on a device.

### Added (remote action log, 3 December 2026)

- **Settings → Remote action log** lists remote requests newest first: who asked (a fleet app or a paired phone), what (`sms.send` or `relay.call.place`), and what happened (*requested*, *rejected_<reason>*, *approved_<state>*, *denied*, *expired*, *blocked_by_policy*). It never records phone numbers or message text.
- Bounded to 200 lines, stored encrypted on the phone. Identical consecutive events merge into one line with a count, so a peer that repeats a request cannot push real history out. *Clear log* asks first.
- Covers remote texts and relay calls only. Config import, draft hand-over and archive reads are not logged yet.
- 12 JVM tests were written (`AuditLogTest`). **They have not been run, and the app code has not been compiled**: the author's environment had no Android SDK and could not download dependencies. CI on the pull request is the first compile.

### Carrier SMS

- Open **New text** from the inbox and choose a SIM for each conversation. Remote approvals, assistant drafts and scheduled texts offer their own SIM selection.
- Track Android send callbacks and carrier delivery reports for every SMS segment. The conversation and **Settings → SMS activity** show sending, sent, partial, failed and unknown outcomes.
- Preserve the selected recipient and SIM for a scheduled text. If the recipient changes or the selected SIM becomes inactive, the text is held back.

### Added (MMS in the conversation view, 2 December 2026)

- Received and sent MMS now show inline in the conversation, merged with texts by date: picture thumbnails (tap to enlarge), a play button for voice notes and audio, caption text, a placeholder for unsupported parts, and *sending / sent / failed* with the SIM for your own MMS. MMS from blocked numbers are hidden. Reading the conversation marks its received MMS read.
- Reads are bounded (pictures 4 MiB, audio 1 MiB, 16 parts, 200 MMS), off the main thread, and only when an item is shown. Robolectric tests; not run on a real phone.

### Added (carrier MMS, 2 December 2026)

- **Sent MMS are saved:** pictures and voice notes you send over the carrier now appear in the phone's MMS store (and other SMS apps). They are saved as *outbox* with the SIM used, then marked *sent* or *failed* when Android reports the result. A message the phone already saved is never added twice. Fixes review bug 9.
- **Incoming MMS alert:** an allowed received MMS raises the same private alert as an SMS. It shows no sender, content or message type, uses one alert per conversation, and *Mark read* needs the phone unlocked. Blocked and silenced MMS stay quiet.
- Robolectric tests against an in-memory MMS provider. Nothing here has run on a real phone or carrier.

### Fixed (review of #33–#51, 1 December 2026)

- **Blocked senders' MMS:** a downloaded MMS from a number or keyword rule set to *Block* is no longer written to the system inbox; it goes to the app-private spam folder like a blocked SMS (text only, media is not kept). *Silence* stores it as already read.
- **MMS storage:** MMS that cannot be decoded or saved keep at most 20 recovery copies (32 MiB total), oldest dropped first, so a stream of malformed MMS cannot fill the phone. Decoding and saving now run off the main thread.
- **CSV export:** *Safe to open in a spreadsheet* is now on by default, and it also covers the `id` column. Message text from other people can no longer run as a spreadsheet formula unless you untick it.
- **Email attachments:** very long non-English file names are shortened to fit Android's file-name limit, so *Share / File-Manager* no longer fails on them.
- **Mail sync:** the background job and a manual refresh no longer sync the same inbox at the same time.
- **Export file handle:** a failed export now always closes the file you picked. On some Java/Android versions the file stayed open when the last write failed (an existing test caught it on JDK 17.0.16).
- **CI:** the VoIP edition's unit tests now run in CI, not only its build.
- Unit and Robolectric tests only. None of this has run on a real phone.

## 0.3.0 — debug-signed pre-release, 26 November 2026 (commit `b5c0c4a`)

Everything below shipped in this pre-release. None of it has run on a real device.

### Added (export a saved conversation)
- Saved conversations → *Export…*: writes one conversation to a file you pick with the system file picker, as **CSV**, **JSON** (both read back by VictorSMS's own importer) or plain text. Streams in pages, so a huge conversation does not
  sit in memory. CSV carries a UTF-8 byte-order mark so Excel shows accents and emoji; an optional spreadsheet-safe mode puts `'` before text that starts with `= + - @`. Bot-drafted text can be left out. The file name has no name or number in it.
- **This is VictorSMS's own layout, not TextNow's.** TextNow does not publish its export format and this repo has no sample of it. If you have a real TextNow export, it can be matched exactly (a parser to read it, or a writer to produce it).
- The file is **not encrypted**; the dialog says so. 8 `comms-core` tests (round trip of CSV and JSON with commas, quotes, newlines, emoji and a leading `=`; paging across 1,203 messages sharing one timestamp) and 4 app tests. Mutation-checked in
  `comms-core`. The app screen and the file picker have never run on a device.

### Added (assistant draft review)
- Accept drafts by shared conversation ID from paired DroidCommand-AI with both **Archive read** and **Drafts** grants.
  VictorSMS resolves the address of an eligible native SMS conversation locally and presents the editable draft for approval.
- **Settings → Drafts to review** opens waiting drafts independently of notifications.
- A draft interrupted during submission opens with an unknown outcome after restart and cannot submit again.

### Added (scheduled texts screen)
- Schedule a text from a saved one-to-one SMS conversation and review the recipient, body and time before queuing it.
- Review scheduled, missed and uncertain texts in Settings and cancel pending texts. Active texts stay visible above recent history.
- Recover interrupted sends when the app starts, even when no alarm is pending.

### Fixed (Android CI)
- Use Maven Central's canonical endpoint for Robolectric SDK downloads after its default endpoint returned HTTP 429.

### Added (scheduled texts on Android)
- `ScheduledSms` + `ScheduledSmsReceiver`: an inexact alarm (`setAndAllowWhileIdle`, no exact-alarm permission) wakes the app, which sends due texts as the owner's own words
  through `SmsRepository`. A text more than 15 minutes late is marked MISSED, not sent; a send interrupted by a process death is UNKNOWN and never resent. Alarms are re-armed after a
  reboot, an app update and at app start. New permission: `RECEIVE_BOOT_COMPLETED`.
- `Archive.smsRecipient(conversation)`: the one phone number a conversation can be texted at; groups and name-only conversations return null and the text fails instead of guessing.
- Tests cover the scheduler and Android alarm registration with a fake sender. The alarm and carrier submission still need a phone test.

### Added (scheduled messages, provider capabilities — `comms-core` only)
- `Scheduler`: owner-written messages that go out later. Archive schema **v3** adds a `scheduled` table. A message that comes due while the phone could not send (more than 15 min late)
  becomes MISSED and is never sent late; a send in flight at a restart becomes UNKNOWN and is never resent; sending is refused if the conversation's provider cannot send. It stores and
  decides; it does not send.
- `Providers`: one table of what each provider label can do (`sms`, `matrix`, `email` can send; `whatsapp`, `textnow`, `paste`, `zip` are history only; unknown labels get nothing).
- 12 new `comms-core` tests (99 total, all pass). When this entry was written it was not yet wired into the app; the Android alarm and sender and the screen are the entries above, in the same release. **Never run on a device.**

### Fixed (voip pin, capabilities)
- voip edition: `LinphoneSipEngine` now really pins the server certificate (SHA-256 of the certificate or its public key, fails closed, self-signed accepted only when pinned) and compiles against Linphone 5.3.x; the earlier draft did not compile and its pin was a no-op.
- `capabilities.get` / `sms.capabilities.get` list the `comms.*` archive ops.

### Fixed (review, Nov 24)
- Mail outbox: claiming an item is one atomic step, so two flushes at once (inbox poll + Send, or a double Send on a PC draft) or a double tap on
  *Send again anyway* sends once and no longer throws `IllegalStateException` (which crashed the screen). Compose/Outbox buttons never crash on a
  missing account password.
- Archive migrations: each step records its `user_version` inside its own transaction; a crash between steps no longer leaves an archive that fails
  to open forever.
- Bridge: an exception from an op, or a request reaching a service whose worker was already shut down, is an error reply instead of an app crash.
- ZIP import: media entries are skipped by name without being buffered in memory, so a large export with media cannot exhaust the heap or trip the
  256 MB expansion limit before the chat text is read.
- CI: informational (non-blocking) job that assembles the voip edition, which CI never built before.

### Added
- `comms-core` module: conversation archive schema v1 with FTS4 search, importers (CSV, JSON, SMS Backup XML, WhatsApp-style text, pasted text, ZIP),
  incremental import with duplicate/overlap/conflict handling and rollback, budgeted context retrieval, encrypted backup, selective deletion, and the
  automation gate and idempotent outbox. 58 JVM tests. **Not yet used by the app** (no screen, no Android adapter).
- CI runs `:comms-core:test`.

### Added (Android glue)
- `AndroidSqlDb`, `ArchiveRuntime`, `ImportSession`; Import Center screens (saved conversations, import wizard with preview, Update, Undo, conflicts, delete);
  share target for conversation files (shared text-only now opens a new SMS). Settings entry *Saved conversations (import)*.
- `Archive.search(matchAll = true)` for a search box. 17 new app tests (Robolectric). Never run on a device.

### Added (assistant connector)
- Read-only archive access for droidcommand-AI over the paired bridge: new op group **Archive read**, five `comms.*` ops, and a per-conversation switch (*Let my assistant
  read this conversation*, off by default; archive schema v2 keeps every existing conversation off). A request log shows which app asked, never what it read.
- **Fix:** replies on the droidcommand-AI wire now include `node_id` and a structured error (`category`, `message`, `code`). droidcommand-AI's validator rejected the old shape.
- 15 `comms-core` tests and 17 app tests; reply frames pinned in both repositories. **Never run against the real droidcommand-AI or on a device.**

### Fixed (status reads)
- `sms.status`, `node.status.get` and `sms.capabilities.get` are now answered (they used to fall through to `not_implemented` or be refused), so droidcommand-AI's
  *Check paired apps* no longer reports a healthy VictorSMS as having a problem. The READ permission label no longer promises thread reading, which is not built.

### Added (live recording)
- Opt-in (off by default) recording of received and sent texts into the archive: Saved conversations → *Also save new texts here as they arrive and are sent*. Same
  conversation as an SMS Backup import, so a later import merges. Never delays delivery; skips the fleet code word and blocked spam; bot-drafted sends are recorded as
  bot-authored so they cannot teach the owner's style. The SMS Backup importer's provider guess is now `sms` (old `sms-backup` conversations are still found).
- 10 `comms-core` tests and 8 app tests. **The receiver and sender hooks have never run on a device.**

### Not done (see `docs/ARCHITECTURE.md` §24)
- Sending/drafting through the connector, encrypted-backup screen,
  voice messages, interactive AI calls. HTML and TextNow-specific import are unsupported.

## PC persona training preview (18 December 2026)

- Added a standalone offline LoRA trainer, local teacher practice, held-out scoring, owner promotion, rollback and optional authenticated model picker service. See [Night School](pc/persona/README.md).

## Night School scheduling

Added opt-in Ubuntu idle LoRA training, duplicate-run protection, activity checks and local candidate status.

# Roadmap — VictorSMS

### Integrated teaching from the SMS thread

- Implemented — profile counts, split checks and owner-reviewed export in Teach Mode progress.
- Merged in #263 — optional style guidance for a single draft from approved replies in the same thread and profile. Verify on a phone.
- Next — keep correction pairs separate from owner-written lessons, add explicit review for each, and validate the PC handoff. Keep model comparison and activation separate from example collection.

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
| 2 | Import/handoff for unsupported services (redacted exports for parser tests) | in progress | Telegram Desktop JSON chat export reader added (synthetic fixtures; not yet checked against a real export). Signal text exports (signalbackup-tools, signal-export) and Facebook Messenger / Instagram JSON readers added 15 Dec 2026 (synthetic fixtures; not checked against real exports). Google Voice Takeout text threads (.html) added 15 Dec 2026 (synthetic fixture; not checked against a real Takeout). Telegram Desktop HTML exports (messages.html) added 23 Dec 2026 (synthetic fixture; not checked against a real export). Discord channels exported as JSON by DiscordChatExporter added 23 Dec 2026 (synthetic fixture; not checked against a real export). Slack export channel-day JSON files added 23 Dec 2026 (synthetic fixture; not checked against a real export). LINE text exports (.txt) added 23 Dec 2026 (synthetic fixture; layout [Likely], not checked against a real export). Skype messages.json exports (one conversation) added 23 Dec 2026 (synthetic fixture; layout [Likely], not checked against a real export). Bad-input tests for the Telegram HTML and Google Voice readers added 24 Dec 2026. Bad-input tests for the Discord and Slack readers added 25 Dec 2026. Bad-input tests for the Messenger / Instagram and Signal readers added 25 Dec 2026. Bad-input tests for the SMS Backup XML reader added 26 Dec 2026. Bad-input tests for the LINE and Skype readers added 27 Dec 2026. Bad-input tests for the CSV and JSON readers added 27 Dec 2026. Signal encrypted .backup files, iMessage and other HTML exports are not supported. TextNow live automation stays out of scope. |
| 3 | Audio bridging for alias calls and voice notes sent as MMS or Matrix audio | in progress | 15 Dec 2026: voice notes can be sent as carrier MMS (review step then Send MMS) or to a Matrix room (confirm box), and received Matrix audio plays from memory; JVM and emulator-tested pieces only, not device-tested. Call-audio bridging (relay and alias calls) is not built and needs device work. See ARCHITECTURE section on audio bridging. |
| 4 | QR exchange for phone-to-phone relay pairing | done (not device-tested) | Victorious approved the camera permission on 14 Dec 2026. The waiting phone shows a QR, the other scans it, strict parsing, key pinned, same 6-digit confirm, all grants off. Never run on a phone. |
| 5 | VictorLinux coordination: node discovery, draft queue status, PC inference/TTS | built (not device-tested) | 20 Dec 2026: PC shim GET /node (victorlinux_node_v1), owner-tapped "Check PC node" card with capability badges and owner-entered addresses, draft queue summary in the card and as an additive draft_queue domain in node.status.get. No VictorLinux or droidcommand-AI contract existed; VictorLinux-side wiring still open. See docs/ARCHITECTURE.md. |
| 6 | P2 audit: semantic archive search, follow-up reminders, at-rest protection, translation | in progress | Follow-up reminders built 14 Dec 2026 (remind-only, schema v5, not device-tested). Archive search built 14 Dec 2026 (ranked FTS4 search with filters, snippets and open-at-message; schema v6; related-words list; the PC embedding provider is a disabled stub; not device-tested). At-rest protection built 14 Dec 2026 (SQLCipher archive with Keystore-wrapped key, safe migration, persona/voice/originals files encrypted; email DB, Matrix store and email attachments not yet); second part 15 Dec 2026: SMS/MMS send journals (SQLCipher), spam folder, MMS recovery copies and voice notes encrypted too; not device-tested). Translation built 19 Dec 2026 (owner-triggered translation of a message or draft through the PC LLM endpoint; JVM-tested, not device-tested, not tried against a live PC). Search by meaning on the PC built 20 Dec 2026 (opt-in, owner-triggered, PC shim /embed, in-memory vectors; JVM and Python tested, not device-tested, not tried against a live PC). Tracker P2. | Mail cache (victor_mail.db) encrypted with SQLCipher 20 Dec 2026 (JVM + emulator tested, not on a phone); mail attachment files and the Matrix store (needs Victorious's OK) remain. Draft and outbox mail attachment files encrypted 20 Dec 2026 (JVM + emulator tested, not on a phone); the Matrix store is encrypted for logins from 25 Dec 2026 (JVM-tested, not on a phone; older logins keep theirs until removed and logged in again); persona label file names hidden 22 Dec 2026 (Robolectric-tested, not on a phone).
| 7a | Chat snooze (Beeper, Dec 2026) | built (not device-tested) | Built 21 Dec 2026: long-press a chat in the Inbox to snooze it; "Snoozed (n)" row; SMS/MMS and Matrix alerts silenced while snoozed; schema v8 snoozes table. Snooze button inside the SMS thread, Matrix room and email conversation screens (22 Dec 2026). MMS has no screen of its own: picture messages show inside the SMS thread, which has the Snooze button. JVM-tested, not phone-tested. Plan below. |
| 7b | Reminders on single messages, with a Reminders list (Beeper, Dec 2026) | built (not device-tested) | Built 21 Dec 2026 for saved conversations: long-press a message, Remind me; Reminders screen from the Inbox menu; schema v7. 22 Dec 2026: also in the SMS thread (texts and MMS) and Matrix rooms (tap a message, Remind me; schema v9 keeps the chat, title and a 60-character preview). JVM-tested, not phone-tested. Plan below. Builds on follow-up reminders (schema v5). Size M. |
| 7c | Threaded replies and Unread Threads for Matrix rooms (Beeper, Dec 2026) | built (not homeserver- or device-tested) | Built 21 Dec 2026: thread replies leave the main timeline; a root shows "n replies" ("· new" when unread) and opens the thread screen, which sends into the thread; "Reply in thread" starts one; Unread threads screen from the Inbox menu (first page of each of the 30 most recent rooms). Seen marks kept on this phone only. Uses Matrix Rust SDK 26.10.15 `TimelineFocus.Thread`, `MsgLikeContent.threadRoot`/`threadSummary`, `Room.threadListService`. JVM-tested helpers only. Plan below. |
| 8a | Edit and delete your own Matrix messages (Beeper, Google Messages) | built (not homeserver- or device-tested) | Built 23 Dec 2026: tap your own message, Edit (text only) or Delete (asks once). Shows "(edited)" and "Message deleted". Plan below. |
| 8b | Send pictures and files in Matrix chats (Beeper) | built (not homeserver- or device-tested) | Built 23 Dec 2026: Attach beside the text box, a review step (preview for pictures, name and size), Send. Up to 5 MB per file. Plan below. 23 Dec 2026 follow-up: received files, videos and pictures can be opened in another app or saved (Open, Save; 25 MB cap; installers and scripts Save only). |
| 8c | Reply to a text from its notification (Google Messages, Beeper) | built (not device-tested) | Built 23 Dec 2026, opt-in: Settings, "Show sender and text in SMS alerts" (off by default). On: the alert names the sender, shows the text and has Reply (unlocked phone only). The lock screen still says only "New SMS". Plan below. |
| 8d | Pin chats to the top of the Inbox (Google Messages, Beeper) | built (not device-tested) | Built 23 Dec 2026: long-press a chat in the Inbox, Pin to top or Unpin. Pinned chats show 📌 and sit first, newest pin first; up to 10. Kept on this phone only. Plan below. |
| 9a | App lock with the phone's screen lock (Signal) | built (not device-tested) | Built 23 Dec 2026, off by default: Settings, Lock VictorSMS; locks at start and after 1/5/30/60 minutes away. Plan below. |
| 9b | Screen security: no screenshots, blank in Recents (Signal) | built (not device-tested) | Built 23 Dec 2026, off by default: Settings, Screen security; FLAG_SECURE on every activity. Plan below. |
| 9c | Incognito keyboard (Signal) | built (not device-tested) | Built 23 Dec 2026, off by default: Settings, Incognito keyboard; asks the keyboard not to learn (IME_FLAG_NO_PERSONALIZED_LEARNING). Plan below. |
| 9d | Copy a one-time code from its alert (Google Messages) | built (not device-tested) | Built 23 Dec 2026: with the opt-in alert details on, a text holding one verification code gets Copy code (unlocked phone only; clip marked sensitive on Android 13+). Plan below. |
| 9e | Archive chats (Google Messages, Signal, Beeper) | built (not device-tested) | Built 23 Dec 2026: long-press a chat, Archive; Archived (n) row; a new message brings it back; kept on this phone. Plan below. |
| 10a | Mute a chat's alerts and keep it in the Inbox (Signal, Google Messages, Beeper) | built (not device-tested) | Built 24 Dec 2026: long-press a chat in the Inbox, Mute alerts… (1 hour to until unmuted); 🔕 in the Inbox; SMS, MMS and Matrix alerts skipped; kept on this phone. Plan below. |
| 10b | Mark a chat unread or read from the Inbox (Google Messages, Signal, Beeper) | built (not device-tested) | Built 24 Dec 2026: long-press a chat in the Inbox, Mark as unread (kept until opened) or Mark as read (SMS provider and alert; Matrix private receipt and unread flag). Plan below. |
| 10c | Keep an unsent draft per chat, shown as "Draft:" in the Inbox (Signal, Google Messages) | built (not device-tested) | Built 24 Dec 2026: SMS threads and Matrix rooms keep unsent text (encrypted file, 200 chats); the Inbox shows "Draft: …". Plan below. |
| 10d | Show iPhone reactions ("Liked …") as reactions on the text they answer (Google Messages) | built (not device-tested) | Built 24 Dec 2026, off by default: Settings, Show iPhone reactions as reactions; classic and iOS 18 forms, removals, cut quotes; unmatched texts stay. Plan below. |
| 10e | Search inside one chat (Signal, Google Messages) | built (not device-tested) | Built 24 Dec 2026: Search in the SMS thread header; all words, case and accents ignored; "n of m" with older/newer; scrolls and outlines. Matrix rooms and email conversations covered 25 Dec 2026 (Matrix searches loaded messages only; JVM-tested, not on a phone). Plan below. |
| 10f | Copy one text from the SMS thread (Signal, Google Messages) | built (not device-tested) | Built 24 Dec 2026: tap a text or picture message, Copy text; clipboard marked sensitive on Android 13+. Plan below. |
| R | Signed release with checksums | owner | Releases need the owner's OK. |

## Rival feature plans (Beeper, 2026-12-21)

Written before any code. Labels: **[Certain]** read in this repo or on Beeper's own changelog; **[Likely]** strong
inference, not tested; **[Guessing]** assumption. Sizes: **S** about one PR, **M** two or three, **L** four or more
or needs a homeserver/device. Clean-room: Beeper's changelog wording only, no source read or copied.

Source, read 2026-12-20/21, `beeper.com/changelog`: Android 4.70.2 (2026-12-20) "reply in a thread in chats that
support them, like Slack and Discord", "catch up from Unread Threads in your Inbox", "take a chat out of your Inbox
and keep it quiet until the time you pick", "Set reminders on individual messages and find them in the new
Reminders space". iOS 4.6.0 and Desktop 4.3.446 (2026-12-17) added snooze and threads; message reminders were listed
for Android only. **[Certain]**

### 7a. Chat snooze

- **Beeper:** takes a chat out of the Inbox and keeps it quiet until a chosen time.
- **VictorSMS today:** no snooze or mute of a chat anywhere in `app/` (searched for snooze, mute, low priority,
  notification mode). The unified inbox keys every entry (`InboxEntry.key`, for example `sms:<threadId>`), so one
  store can cover SMS, alias, mail and Matrix. Notifications come from `IncomingSmsNotifications`, `Mms.kt` and
  `MatrixAlerts`. **[Certain]**
- **Build approach:** a `Snoozes` table in `comms-core` (schema v7: inbox key, until-time, created-at; at most 200
  rows), encrypted with the rest of the archive. The inbox filters out snoozed keys and shows a "Snoozed (n)" row at
  the bottom that opens them. Long-press or the conversation menu offers 1 hour, tonight 6 PM, tomorrow 8 AM, next
  week, or a picked time. While snoozed, the three notification paths stay silent for that key. Waking reuses
  `FollowUpReminders`' pattern: one inexact `setAndAllowWhileIdle` alarm, re-armed at boot and app start; on wake
  the chat returns to the Inbox with its unread count, and no separate "snooze ended" notification. Open question
  for the owner: should a message from a starred contact break a snooze? Default no, matching Beeper's wording.
  **[Guessing]** that Beeper does not break snooze on new messages.
- **Files likely touched:** `comms-core/.../Schema.kt`, new `comms-core/.../Snoozes.kt`, new
  `app/.../sms/SnoozeAlarms.kt`, `ui/screens/Screens.kt` (inbox filter and row), `SmsScreens.kt` and the Matrix room
  screen (menu), `IncomingSmsNotifications.kt`, `Mms.kt`, `matrix/MatrixAlerts.kt`, `AndroidManifest.xml`
  (receiver), plus `docs/ARCHITECTURE.md`, `docs/MANUAL.md`, `CHANGELOG.md`.
- **Size:** M (core and tests; Android alarm and UI).

### 7b. Reminders on single messages

- **Beeper:** a reminder set on one message, all reminders in one Reminders space.
- **VictorSMS today:** follow-up reminders are per conversation ("remind me if nobody has replied"), one open per
  conversation, on saved archive conversations only, and `docs/ARCHITECTURE.md` lists as not built "a list of all
  reminders" and "a reminder tied to one particular message". **[Certain]**
- **Build approach:** extend `FollowUps` rather than add a second engine. Schema v7 (same migration as 7a) adds a
  nullable `message_ref` (archive message id, SMS provider id or Matrix event id plus room id) and a `kind`
  (`NO_REPLY` as today, `AT_TIME` new). `AT_TIME` reminders always fire, never auto-answer, and several may exist
  per conversation (overall cap stays 100). Long-press a message bubble → "Remind me" with the same time choices.
  The notification shows the conversation name and, only when unlocked, a 60-character snippet; tapping opens the
  conversation scrolled to that message. A new Reminders screen (Inbox menu) lists upcoming and fired reminders of
  both kinds, with Cancel and Dismiss. It still only reminds: it never sends, drafts or replies (rule 1). SMS
  messages that are not in the archive need their provider id stored; a deleted message leaves the reminder with
  "Message no longer on this phone". **[Likely]** the archive id is enough for saved conversations.
- **Files likely touched:** `comms-core/.../FollowUps.kt`, `Schema.kt`, `sms/FollowUpReminders.kt`,
  `ui/screens/FollowUpSection.kt`, `SmsScreens.kt`, `MmsThreadViews.kt`, the Matrix room screen, a new
  `ui/screens/RemindersScreen.kt`, navigation in `Screens.kt`, docs as above.
- **Size:** M.

### 7c. Threaded replies and Unread Threads (Matrix)

- **Beeper:** reply in a thread where the network supports threads (Slack, Discord) and catch up from an Unread
  Threads view in the Inbox.
- **VictorSMS today:** Matrix replies and reactions are built (`TimelineModel`, `Reactions`, `Timeline.sendReply`,
  17 Dec 2026). Nothing reads or sends thread relations; no code mentions `threadRoot`, thread summaries or a
  thread-focused timeline. SMS and MMS have no threads. **[Certain]**
- **Build approach:** first, confirm what Matrix Rust SDK 26.10.15's Kotlin bindings expose for threads (a thread
  root on `MsgLikeContent`, a thread summary, a thread-focused timeline, sending with a thread relation) and record
  it in `docs/ARCHITECTURE.md`. **[Likely]** present, not checked against this version. Then: (1) in the room
  timeline, show a "n replies" chip on thread roots and hide thread replies from the main timeline; (2) a thread
  screen with its own timeline and composer that sends in-thread; (3) Unread Threads: per room, threads with unread
  replies, aggregated into an Inbox row that lists them newest first; read receipts stay private by default
  (`ReadPrivacy`). Bridged networks only show threads where the mautrix bridge maps them (for example Slack); a
  bridge that does not is shown as flat replies. **[Likely]**
- **Files likely touched:** `matrix/MatrixManager.kt`, `TimelineModel`, the Matrix room screen, a new thread
  screen, `ui/screens/Screens.kt` (Unread Threads row), `UnreadCounts.kt`, `MatrixAlerts.kt` (one alert per thread
  reply batch), docs as above.
- **Size:** L. Needs a homeserver to verify, like every Matrix feature here.

## Everyday gaps (round 3, 2026-12-23)

Found by reading this repo's code against features that Beeper and Google Messages ship. **[Likely]** each rival
has the feature; it is well known, but their pages were not re-read for this round. Order: 8a → 8b → 8c → 8d,
one PR each.

- **8a. Edit and delete (S).** `Timeline.edit(EventOrTransactionId, EditedContent.RoomMessage)` and
  `Timeline.redactEvent` (SDK 26.10.15 bindings read from the sources jar). Own text messages only, and only where
  the SDK's `isEditable` says yes; delete asks once on screen. Deleted messages used to vanish from the timeline
  (`MsgLikeKind.Redacted` was dropped); they now show "Message deleted". Bridges decide what the other network sees.
- **8b. Pictures and files (M).** Pick a picture or file, see it in a review step, then send with
  `Timeline.sendImage` / `sendFile`. Size cap and the same short-lived cache file as voice notes.
- **8c. Reply from the notification (S/M).** A Reply action with a text box on the incoming-text notification.
  The owner typing and tapping send is the owner's tap (rule 1); remote or AI text never goes this way.
- **8d. Pinned chats (S).** Pin and unpin from the Inbox long-press; pinned chats sit above the rest. Kept on this
  phone only.

## Privacy and everyday gaps (round 4, 2026-12-23)

Found by reading this repo against Signal, Google Messages and Beeper. Rival features are **[Likely]**: each is
documented on the rival's own help pages or widely reported (Signal: Screen lock, Screen security and Incognito
Keyboard in Settings, Privacy; Google Messages: one-time-code handling and Archive), but those pages were only seen
in search results this round, not read through. Clean-room: no rival source read. One PR each, in this order.
Anything that would show more is opt-in; everything here is off by default.

- **9a. App lock (S).** Phone's own screen lock through the system prompt; VictorSMS never handles the secret.
- **9b. Screen security (S).** `FLAG_SECURE` on VictorSMS windows when switched on: no screenshots or screen
  recording, and a blank card in Recents.
- **9c. Incognito keyboard (S).** Ask the keyboard not to learn from what is typed (`IME_FLAG_NO_PERSONALIZED_LEARNING`)
  in every VictorSMS text box when switched on. The keyboard decides whether to honour it.
- **9d. Copy one-time codes (S).** When an incoming text holds a verification code and alerts already show text
  (8c switch on), the alert gets **Copy code**. Code detection is a pure, tested function; the clipboard copy is
  marked sensitive on Android 13+ so it is not previewed.
- **9e. Archive chats (S).** Long-press a chat, Archive: it leaves the Inbox for an "Archived (n)" row and comes
  back when a new message arrives (Google Messages' behaviour **[Likely]**). Kept on this phone only, like pins.

## Everyday gaps (round 5, 2026-12-24)

Found by reading this repo against Signal, Google Messages and Beeper after round 4. Rival features are **[Likely]**:
each is a long-standing, widely documented feature of that app, but the rivals' pages were not read through for this
round. Clean-room: no rival source read. One PR each, in this order. Anything that changes what VictorSMS shows or
sends is off by default; nothing here sends a message.

- **10a. Mute a chat (S).** Today the only way to quiet a chat is snooze, which also hides it. Mute keeps the chat in
  the Inbox with 🔕 and posts no alerts for it: 1 hour, 8 hours, 1 day, 1 week or until unmuted. Long-press in the
  Inbox; kept on this phone (inbox keys and end times only), like pins. Messages are still stored and counted unread.
- **10b. Mark unread / Mark read (S).** Long-press, **Mark as unread** keeps a dot on the chat until you open it;
  **Mark as read** clears the unread state of SMS threads (provider) and Matrix rooms (private receipt unless read
  receipts are shared, as `ReadPrivacy` already decides). The unread mark is kept on this phone.
- **10c. Saved drafts (S/M).** Text typed in an SMS thread or a Matrix room stays when you leave and comes back when you
  return; the Inbox shows "Draft: …". Stored encrypted (`ProtectedFiles`), capped, removed when sent or cleared. A
  restored draft counts as not typed by you for teach mode, as other restored drafts already do.
- **10d. iPhone reactions (S).** An iPhone that reacts to a text over SMS sends a text such as `Liked "see you at 3"`.
  When **Settings, Show iPhone reactions as reactions** is on (off by default), the SMS thread shows the emoji under
  the matching text instead of a separate bubble; anything that does not match stays a normal text. Detection is a
  pure, tested function; nothing is changed in the phone's SMS store.
- **10e. Search in a chat (S).** A Search button in the SMS thread finds texts (and MMS text) that contain the words,
  shows "2 of 5" with previous and next, and scrolls to each match. Matching is a pure, tested function.

- **10f. Copy text (S).** Tap a text (or the text of a picture message) in the SMS thread, then **Copy text**. Owner-tapped,
  goes only to the phone's clipboard, marked sensitive on Android 13 and later, capped at 20,000 characters. Nothing is sent.

### Suggested order

7b (extends tested code, clearest user value) → 7a (shares the v7 migration, so build them in the same schema
bump) → 7c (largest, needs the SDK check and a homeserver). Nothing above is device-tested, and nothing is called
done until the owner reports a phone result.

## Private AI drafts and delivery evidence (2026-12-24, planned)

- [ ] P0. Check selected thread excerpts, quoted replies and attachment previews **before** building a model request. Part 1 built 25 Dec 2026: Draft reply and Shadow Mode thread excerpts go through `DraftFilter` (codes, credentials and payment details left out, numbers and addresses masked, nothing sent when nothing is left; JVM-tested, not on a phone). Quoted replies and attachment previews are not in draft requests today; check them if they are added. Exclude verification codes, credentials and payment details. Mask identifiers locally. If content cannot be safely filtered, keep it out of the request and offer manual drafting. Preserve the original conversation.
- [ ] P1. Show a filtered preview and destination (built 25 Dec 2026 for Draft reply: review dialog, Send to PC re-checks the destination; CI-tested only, not on a phone). Respect local-only mode on retries (opt-in Local-only mode built 25 Dec 2026: off by default; while on, every PC AI request is refused before any connection, including retries and turning it on after the preview; CI-tested, not on a phone). Separate draft approval, handoff, sent and confirmed delivery (built 25 Dec 2026 for SMS: AI drafts recorded as BOT_APPROVED or BOT_EDITED and labelled ahead of Sending, Sent, Delivered or Delivery unconfirmed; Matrix and alias sends labelled 25 Dec 2026 too, JVM-tested, not on a phone). A missing receipt stays unverified and must never trigger a resend.
- [ ] Keep bodies and recipient details out of Pilot receipts, logs and Night School. Teach Mode remains a separate owner decision. Audited 25 Dec 2026 (JVM-tested, not on a phone): a refused request could store caller-chosen op text in the audit log, and message.draft.status could return a mail server refusal quoting the recipient address; both fixed. Allowed-request audit lines, SMS status replies, app logs and Night School reports were already clean. Teach Mode unchanged. Progress 30 Dec 2026 (Python tests, `pc/test_draft_chat.py`, 9 tests, no source change): the PC draft endpoint refuses anything but the exact bearer token, refuses bad bodies and unapproved model names before any model call, forwards only model and messages (no stream, tools, options or system override), returns only the model name and the text, and turns a reply that is not a verified draft (wrong status, wrong model, empty, odd shape) into a 502 that hides the text. Not run against a real Ollama. Progress 30 Dec 2026 (one more test, same file): prompt text, tokens and model replies stay out of log records and stdout/stderr on success, 401, 403 and 502 paths (uvicorn's access log not covered).

Quoted-text and forwarded-block secrets are pinned in `DraftFilterQuotedTest` (25 Dec 2026, JVM). Hyphenated `sk-` keys, JWTs, other-script digits and spaced-apart codes are caught and pinned in `DraftFilterObfuscationTest` (25 Dec 2026, JVM); codes written in number words ("four eight two nine") next to a code word, and passwords given with a short label such as "pw", "pass", "login" or "wifi" followed by a value with a letter and a digit or symbol, are caught since 25 Dec 2026 (`DraftFilterWordsTest`); a password with no label and no recognisable shape is still not caught. Government ID numbers (a label such as SSN or passport number with digits, or the US social security shape) are left out since 30 Dec 2026 (`DraftFilterIdNumberTest`, JVM; not on a phone). The summarizer bot and Translate now check text with DraftFilter before the PC request (26 Dec 2026, PcPromptFilterTest; not on a phone). Persona samples in draft requests are filtered since 26 Dec 2026 (PersonaPromptFilterTest; not on a phone). Voice notes refuse a secret-looking draft before the PC request since 26 Dec 2026 (VoiceNoteFilterTest; not on a phone). Search by meaning refuses a secret-looking search, and leaves secret-looking saved messages out of the PC comparison, since 27 Dec 2026 (SemanticSecretFilterTest; not on a phone); `Bearer` tokens are caught since 25 Dec 2026 (`DraftFilterBearerTest`). Passwords in a web address (`https://user:pass@host`), `Authorization: Basic` headers and secrets in a link's query (`?token=...`) are left out since 30 Dec 2026 (`DraftFilterLinkSecretTest`, JVM; not on a phone). Preview/recording-provider, offline, delayed-receipt and restart-after-handoff cases are covered by `DraftDeliveryAcceptanceTest` (25 Dec 2026, JVM; the recording test runs the real `Drafter.send` against a local recording stand-in). Local-only mode was built 25 Dec 2026 (PR #216, opt-in, off by default). Since 26 Dec 2026 it also stops caller lookup on the PC (CallerLookupLocalOnlyTest; not on a phone). Require zero secret matches in outbound requests and logs, and at most one send per approval.

Reference — [OpenUltron review](https://github.com/codeWithNitish01/OpenUltron/tree/81de965a08a1bfbfb7838745d6d1d7ab04ad233a).

## Victorious Continuity

Planned under the [shared fleet roadmap](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md#victorious-continuity). Phase numbers follow the fleet plan.

- [ ] **Phases 2–3.** Let a selected peer view approved conversation previews and return a draft or notification reply. Require both a peer grant and conversation scope. Hide private previews and verification codes. Keep final recipient, SIM and content review on the sending phone.
- [ ] Bind the draft to its conversation, request ID and expiry. Drop stale, duplicate or revoked offers. Preserve local edits and let the user decline without affecting the thread. Rules built 29 Dec 2026 (`DraftOffers` in comms-core, `DraftOffersTest` 16, JVM; not wired into the app, no transport, not on a phone): an offer must match an open request's peer, conversation and request ID, the peer must hold a grant and the conversation must be in its scope, expiry is capped (15 minutes, never past the request), repeats and reused IDs are dropped without touching a local edit, revoking a peer drops its waiting offers, and the type has no send path. The peer transport and the review screen are still open.

Use synthetic messages to verify one draft after reconnect, no send on receipt or decline, and no thread access from a second paired device.

---
_Victorious Framework · VictorSMS_

## Mobile AI · Persona Studio and reply quality

Planned · 26 December 2026 · [Fleet comparison protocol](https://github.com/Victorious93/fleet-manifest/blob/main/docs/specs/MOBILE_AI.md)

- [ ] Preview Character Card V2 imports as plain persona data. Part 1 built 27 Dec 2026: JSON cards show a preview, keep style and examples, leave out instructions and extensions, remove links, and can be rolled back (CharacterCardTest; not on a phone). Part 2 built 29 Dec 2026: cards inside PNG pictures (`chara`/`ccv3` chunks) and zip or `.charx` files, V3 cards, and Export card (plain V2, description only) (CharacterCardFilesTest; not on a phone). Show style, examples and unsupported fields before saving. Ignore external links, tool instructions, grants, send rules and provider settings. Verify export and rollback with fictional profiles. Part 3 added 30 Dec 2026 (`PersonaStoreTest`, Robolectric, written but not run locally; CI is the first run; not on a phone): rollback restores the exact earlier persona, a second card save rolls back one step, export leaves the active persona untouched.
- [ ] Compare two models on the same synthetic reply task. Record constraint adherence, review edits and latency separately. A faster answer cannot change the selected model or send a message. Part 1 added 27 Dec 2026 (Python tests, `pc/persona/test_advisor.py`): a faster model never outranks a better-rated one, an unsafe flag blocks a model whatever its speed, latency and the owner's ratings are recorded as separate fields, and a recommendation never activates anything (`activated` stays false). Part 2 built 29 Dec 2026: Assistant & persona → Compare two PC models asks two approved models the same made-up task, shows Reply A and B in random order, hides names until both are rated, keeps reply time separate and never selects a model or sends anything (`ModelTrial`, ModelTrialTest 6; the screen builds in CI only; not on a phone). Part 3 adds a PC shortlist and fictional comparisons for local imports, with the deciding factor and no winner for partial runs. Part 4 added 30 Dec 2026 (Python tests, `pc/persona/test_advisor_edges.py`, fake metrics, no torch): a skipped or part-rated model blocks any recommendation, under three cases or exactly half accepted never qualifies, budget blockers are listed separately, quitting the review recommends nothing, and duplicate or unregistered names are refused before any model runs. Still verify latency and usefulness on real hardware.
- [ ] Keep the conversation holdout separate from Teach Mode. Revoke an example before a queued Night School run and verify that training excludes it. Test a switch between two personas for context leaks. Part 1 added 27 Dec 2026 (Python tests, `pc/persona/test_school.py`): a revoked example left out of the file is absent from training, a row marked unapproved stops the whole run, and the train/exam conversation split ignores case and spacing. Part 2 added 28 Dec 2026 (Python tests, `pc/persona/test_persona_switch.py`, fake model loaders, no torch): switching between two approved models never shows one model the other's messages, the server keeps one loaded model at a time and a switch back loads fresh, a revoked or unknown model is never loaded or called, and error bodies do not echo the request. Part 3 added 28 Dec 2026 (Python tests, `pc/persona/test_school.py`, no torch): the example file reader has an exact 2000-character limit, refuses blank or non-object lines (naming the line), empty or one-split files, rows missing a field, and unknown split names. The adapter (`persona:`) switch path needs torch and is not covered. Part 4 checked 29 Dec 2026: the phone side already works this way. Delete example removes it from the encrypted lesson book, Export writes only the rows the owner just reviewed, and an export from a review taken before a delete is refused. `TeachModeTest.deletedExampleIsLeftOutOfTheNextReviewedExport` pins it (Robolectric, CI only; not on a phone). Part 5 added 29 Dec 2026 (Python tests, `pc/persona/test_adapter_path.py`, fake torch and peft, no weights): the adapter (`persona:`) path of the draft endpoint now has tests. Only the current adapter can be called, nothing loads when none is selected, the cache holds one model and a switch to an imported model and back loads fresh with no text crossing over, a selection change while drafting returns no text, empty output and an over-long prompt are refused, and errors do not echo the request. Real adapter generation is still not tested here (needs torch and a trained adapter). Part 7 added 30 Dec 2026 (Python tests, `pc/persona/test_server_failures.py`, fake loader, no torch): the draft endpoint's body limit, crash, empty-answer, unreadable-library and activity-marker cases are pinned, and no error echoes the request or a file path. Part 6 added 30 Dec 2026 (Python tests, `pc/persona/test_model_registry.py`, fake GGUF headers, no torch): the model registry's rules are pinned without any checkpoint: names, header checks, new-name-only registration, review before allow, re-check of the file on allow, private folder.

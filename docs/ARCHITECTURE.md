# VictorSMS Architecture and Roadmap

**PC persona training preview** — [Night School](../pc/persona/README.md) stores private local datasets and versioned adapters outside the repository. The optional loopback service uses the PC bearer token and the picker contract from #146. CPU fixture and in-process API tested. Physical phone, production checkpoints and ROCm pending.

VictorSMS is an Android messenger that uses Matrix as its single internal transport. Every
other network (SMS/RCS, WhatsApp, Signal, Telegram, and so on) shows up as Matrix rooms through bridges.

## PC model advisor

Shortlist reads only registry metadata. Fictional draft and shadow trials reuse the VictorChat cases and blind grading. The CLI records input fingerprints and withholds recommendations on missing or partial replies. No change to authorization or activation.

Implemented in pc/persona. Models are imported by local reference. Each benchmark candidate runs in its own process. Ratings, resource constraints and per-base held-out improvement govern recommendations. The owner approves full checkpoints and GGUF imports separately from adapter promotion. Both paths share the authenticated picker, lock and single model cache. CPU fixtures tested. No physical device or deployment benchmark.

## 1. Matrix shell

- Client core: the Matrix Rust SDK (Apache-2.0) via its Kotlin bindings, following Element X Android's approach.
- UI/UX patterns borrowed from **Element X Android** and **SchildiChat**
  (unified inbox, room list filters, bridged-network badges).
  - License note: Element X Android is **AGPL-3.0** (newer releases are AGPL-3.0 only, with a
    commercial option from Element). SchildiChat Next is a fork of Element X and inherits AGPL-3.0.
    Copying their *code* would make VictorSMS's distributed builds AGPL. While VictorSMS stays
    Apache-2.0, reuse **patterns and designs only**, and re-implement the code. If we decide to fork code, relicense the
    affected modules to AGPL-3.0 and record it in NOTICE.
  - The Matrix Rust SDK is Apache-2.0 and compatible.
- Every license must be checked again before any code is vendored.

## 2. mautrix bridges

- Server-side bridges on Victorious's homeserver: mautrix-whatsapp, -signal, -telegram, -meta, -gmessages, etc.
  (mautrix bridges are **AGPL-3.0**. They run as separate services and are not linked into the app.)
- The app treats bridged rooms as regular Matrix rooms and reads the bridge/network metadata
  (`m.bridge` / `uk.half-shot.bridge` state) to show network icons and capabilities.
- Bridge login/management goes through each bridge's bot room or provisioning API.
- **Guided setup (implemented 15 December 2026; unit-tested; not tested against a homeserver or bridge):** Settings → Connect chat networks (`BridgeSetupScreen`, `BridgeSetup`, `BridgeSetupApi`). Per network: `GET /profile` checks the bot exists; the bot DM comes from `m.direct` or `POST /createRoom` (`trusted_private_chat`, only the bot invited) and is recorded in `m.direct`; one listed command (`help`, `login`, WhatsApp `login phone`) is sent with `PUT /send/m.room.message` on a tap. Own homeserver and token only. Server starter: `pc/bridges/docker-compose.yml` (WhatsApp, Telegram, Signal, PostgreSQL). QR codes from the bots show as pictures (see the timeline note below) and must be scanned from another phone.
- **Chat alerts (implemented 16 December 2026; not tested against a homeserver):** the room poll in `MatrixManager` compares each room's unread count with the last look (`MatrixAlertRules`; the first look after start is a baseline) and `MatrixAlerts` posts one notification per room (name and count only, private on the lock screen, tap opens the room; the open room never alerts). Opt-in `MatrixSyncService` (foreground, `specialUse`, off by default, restarted on boot only when on) keeps sync running while the app is closed. No push gateway: alerts need the app or that service running.
- **Threads and Unread Threads (implemented 21 December 2026, roadmap 7c; JVM-tested helpers; not tested against a homeserver):** checked against the Matrix Rust SDK 26.10.15 Kotlin bindings (`javap` on the published AAR): `MsgLikeContent.threadRoot` / `threadSummary` (`numReplies`, `latestEvent`), `TimelineFocus.Thread(rootEventId)` through `Room.timelineWithConfiguration`, and `Room.threadListService()` (`paginate`, `items`: root, latest event with `isOwn`, `numReplies`). The main `TimelineModel` leaves out events with a `threadRoot`; a root with replies shows "n replies" and opens `RoomScreen(threadRoot = …)`, a thread-focused timeline whose `send`/`sendReply` post in the thread. [Likely] the SDK adds the thread relation when sending on a thread-focused timeline; not verified against a server. `ThreadReads` keeps per-thread "last opened" times and a first-use baseline in SharedPreferences (ids and times only, capped at 500), so old threads are not flagged; nothing is sent as a receipt. `UnreadThreadsScreen` (Inbox menu) reads the first page of the thread list of the 30 most recent rooms. A bridge that does not map threads shows them as flat messages.
- **Pinned chats (implemented 23 December 2026, roadmap 8d; JVM-tested ordering; not on a phone):** `PinnedChats` stores `pin:<inbox key>` to pin time in SharedPreferences (max 10) and bumps a revision flow. The Inbox orders the filtered entries with `PinnedChats.order` (pinned first by pin time, then by date) and puts the bot rows after the pinned block. The long-press `SnoozeDialog` gains an optional Pin/Unpin button (Inbox only).
- **Notification reply (implemented 23 December 2026, roadmap 8c; JVM and Robolectric tested; not on a phone):** opt-in `SmsAlertDetails` (SharedPreferences, off by default). When on, `IncomingSmsNotifications.post` sets the sender address as title, a folded 300-character preview as text, and adds a `RemoteInput` Reply action (`SEMANTIC_ACTION_REPLY`, generated replies off, authentication required, explicit mutable PendingIntent). The public (lock-screen) version stays "New SMS" with no actions. `IncomingSmsReplyReceiver` refuses while locked or when the switch is off, resolves the exact stored message (`resolveTarget`), sends with `Author.OWNER` on `SmsSubscriptions.preferred(address)`, and maps the result through `QuickReplyProblem`; on a problem it posts the generic notice and reposts the alert, on success it marks read through that message. `SmsInboxEntry` now carries the SMS body (MMS: empty).
- **Pictures and files (implemented 23 December 2026, roadmap 8b; JVM-tested rules; not tested against a homeserver):** `RoomScreen` picks one document (`OpenDocument`), loads it with `AttachmentInput.load` (content URIs from other apps only, permission checked, 5 MB cap) and shows a review dialog. `TimelineModel.sendMedia` writes the bytes to `cache/matrix_media_send/<uuid>/<name>` (name cleaned by `MediaSend.fileName`, since the SDK uses it as the body), then `Timeline.sendImage(params, null, ImageInfo(h, w, mime, size, …))` for JPEG/PNG/GIF/WebP or `Timeline.sendFile(params, FileInfo(mime, size, null, null))` otherwise, and deletes the folder. `VictorApp` empties that folder at start. No thumbnail or blurhash is generated.
- **Opening received files (implemented 23 December 2026, roadmap 8b follow-up; JVM-tested rules; not tested against a homeserver or on a phone):** `TimelineModel` keeps the `MediaSource`, file name, stated MIME type and size of `m.file` and `m.video` events (`UiMessage.file`, `video`), and the name and type of `m.image` events. `MatrixFileView` shows the label and `ReceivedFileActions` (Open, Save); the full-screen image viewer and an image that could not be decoded show the same actions. Nothing is fetched until a tap. `ReceivedFileOpener.download` checks the stated size, calls `Client.getMediaContent` (the SDK decrypts encrypted media) into memory and checks the real size (cap 25 MB, `ReceivedFiles.MAX_BYTES`). Save writes to a `CreateDocument` URI. Open writes one copy to `cache/matrix_received/<uuid>/<name>` (name cleaned by `ReceivedFiles.safeName`), shared through the existing `${applicationId}.files` FileProvider (new `matrix_received/` path) with `ACTION_VIEW` inside a chooser and a read grant for that one URI. Type: the sender's MIME if well formed, else by extension, else `application/octet-stream`; HTML, XHTML and SVG are handed over as `text/plain`. `ReceivedFiles.isRisky` (APK and other installers, executables, scripts, by extension or stated type) disables Open; Save stays. Staged copies older than one hour are removed at the next Open, and `VictorApp` empties the folder at start. Not built: thumbnails for videos, in-app video playback, a download progress bar.
- **Edit and delete (implemented 23 December 2026, roadmap 8a; JVM-tested rules; not tested against a homeserver):** `TimelineModel.edit` calls `Timeline.edit(itemId, EditedContent.RoomMessage(messageEventContentFromMarkdown(text)))` and `delete` calls `Timeline.redactEvent(itemId, null)` (SDK 26.10.15 sources). `MessageEdits` decides who may: own text messages with `EventTimelineItem.isEditable` for edits, own undeleted messages for deletes; unchanged or blank edits send nothing. `MessageContent.isEdited` shows "(edited)", and `MsgLikeKind.Redacted` items now show "Message deleted" instead of being dropped. Both run only from the owner's tap; delete is confirmed first.
- **Reactions and replies (implemented 17 December 2026; unit-tested helpers; not tested against a homeserver):** `TimelineModel` maps each event's `reactions` (key to sender ids) through `Reactions.chips` (distinct senders, most used first, own marked) and `MsgLikeContent.inReplyTo` to a one-line `ReplyQuote`; a quoted event that is not loaded is fetched once with `Timeline.fetchDetailsForEvent`, and the legacy "> <@user>" reply fallback is stripped from bodies (`Reactions.stripReplyFallback`). Taps call `Timeline.toggleReaction(EventOrTransactionId, key)` and Send with a reply target calls `Timeline.sendReply(messageEventContentFromMarkdown(text), eventId)`; replies need a server event id, reactions also work on a local echo.
- **Unread, receipts and typing (implemented 16 December 2026; not tested against a homeserver):** `RoomSummary` carries `RoomInfo.numUnreadMessages` and `isMarkedUnread` for the inbox. `RoomScreen` calls `Room.markAsRead` with `READ_PRIVATE` (default) or `READ` when the owner turns on `ReadPrivacy.shares`, and clears the unread flag. Others typing come from `subscribeToTypingNotifications`; own `typingNotice` is sent only when sharing is on, at most every 4 s.
- **Pictures in rooms (implemented 15 December 2026; not tested against a homeserver):** `TimelineModel` maps `MessageType.Image` to a `UiMessage` with its `MediaSource`; `MatrixImageView` fetches it on screen with `Client.getMediaThumbnail` (800 px) or `getMediaContent` (decrypted by the SDK), refuses over 20 MB or 50 MP (`ImageSampling`), decodes with bounds checked first, caches in memory only (24 MB LRU) and opens full screen on a tap with no smoothing so QR codes stay sharp.

## 3. EXTERNAL_NODE bridge (Android Messenger)

A local, on-device bridge that lets an external node (for example a companion app or the mesh)
drive phone-native messaging (SMS/MMS) through VictorSMS.

- **Transport:** newline-delimited JSON (one JSON object per line, UTF-8).
- **Handshake:** the first message carries `"protocol_major": 1`. A peer with a different major
  is rejected; minor fields are additive.
- **Android entry point:** intent action `com.victorious.sms.action.BRIDGE`, guarded by a
  signature-level permission. Bound service/socket comes later.
- **External control is OFF by default.** The user has to enable it explicitly in settings, per
  client, and can revoke it at any time. Every action gets an audit log entry.
- **Ops** (External control OFF by default; READ / SEND grants per app):
  - `sms.list_threads` – list conversations (paged) — **implemented**
  - `sms.read_thread` – messages in one thread (paged) — **implemented**
  - `sms.send` / `sms.send.status` – send SMS with on-device Approve — **implemented**
  - `sms.mark_read` – mark a thread read — not implemented
  - `sms.subscribe` – stream incoming message events — not implemented
  - `sms.status` / `node.status.get` – node status — **implemented**
  - `assist.status` – persona loaded + consented-voice / PC endpoint flags (booleans and counts only) — **implemented**
  - `persona.list` – saved persona names only (no text, samples, or paths) — **implemented**
  - `persona.switch` – switch the active persona to a saved copy (`{"name"}`); autosaves unsaved active text like the on-device switch — **implemented**
- Example frame:
  ```json
  {"protocol_major":1,"id":"42","op":"sms.send","params":{"to":["+15551234567"],"body":"hi"}}
  ```

## 4. Persona / voice offload

- Heavy persona LLM and voice (STT/TTS) inference can be offloaded to **Victorious's ROCm PC** over the
  Victorious mesh.
- **Consent only:** offload is opt-in for each feature, nothing is sent without explicit consent, the UI
  shows clearly when offload is active, and if the PC is unreachable the app falls back to local processing or does nothing.
- Traffic stays on the encrypted mesh and never goes to third-party clouds by default.

## 5. In-app bots

Three built-in bots appear as Matrix rooms/users:

1. **Assistant bot:** persona chat, summaries and drafting replies (uses offload with consent).
2. **Bridge bot:** helps connect, monitor and troubleshoot mautrix and EXTERNAL_NODE bridges.
3. **Voice bot:** voice notes, transcription and read-aloud (STT/TTS through offload with consent).

## 6. Phone (built, not tried on a phone)

- **Dialer role:** VictorSMS can request `ROLE_DIALER` from the dialer screen (keypad and call log) and
  acts as the phone app through `VictorInCallService` (in-call UI). Optional; SMS works without it.
- **Call screening + blocklist:** `ScreeningService` (via `ROLE_CALL_SCREENING`) checks incoming calls
  against the local blocklist and number patterns and can silence, reject, or allow them. The blocklist
  lives on the device only.
- **Caller lookup order** (`CallerLookup`): (1) on-device contacts and the local blocklist; (2) Victorious's PC
  over the mesh (`GET {pcUrl}?number=...`), only if a URL is set; (3) an online provider, **opt-in only**,
  off by default. **No online provider is implemented**, so step 3 never returns anything today. If a
  step is unavailable or finds nothing, the app moves on, and finally shows the raw number.

## 7. In-app Help / Manual

- The app **must** include an in-app Help/Manual screen that shows `docs/MANUAL.md` content.
- **Keeping the manual current is part of done:** any PR that adds or changes a user-visible
  feature, permission or fleet behavior updates `docs/MANUAL.md` in the same PR.

## 8. Remote-command envelope (ratified)

Remote commands from droidcommand-AI use this envelope:

```json
{
  "requestId": "string",
  "targetNodeRef": "string",
  "actionRef": "string",
  "args": {},
  "nonce": "128-bit unique value",
  "timestampMs": 0,
  "ttlMs": 120000,
  "destructive": false,
  "trigger": { "sourceNumber": "...", "matchedKeyword": "...", "rawExtras": {} }
}
```

- `nonce` is 128-bit and unique per request (replay protection). `ttlMs` defaults to `120000`.
- `trigger` is **informational only** and is **not** used for authorization.
- SMS triggers need a whitelisted sender **and** the secret code word; VictorSMS then forwards to
  droidcommand-AI and never executes actions itself.

## 9. `node.status.get`

Spec: `Victorious93/droidcommand-AI` `docs/specs/STATUS_TRAY.md` (frozen contract).

- Advertised in `capabilities.get` as
  `{"name":"node.status.get","kind":"read","remoteAllowed":true,"requiresConfirm":false}`.
- Returns one `NodeStatusSnapshot`:
  `{ nodeId, packageName, connectionClass, updatedAtMs, domains: [{ name, state, detail? }] }`
  with `connectionClass = "EXTERNAL_NODE"`, `packageName = "com.victorious.sms"`.
- Domains: `sms` (ready to **deliver**, not authorization: `ok` when the default SMS role and
  SMS permissions are held, else `degraded`/`down`) and `node_health` (`ok` while the process answers).
- States: `ok | degraded | down | unknown | off`; `detail` max 200 chars.
- **Never** includes message bodies, phone numbers, the code word or the whitelist.
- Uses the same envelope and authorization (pairing, external-control toggle, replay) as remote control.
- Code: `com.victorious.sms.bridge` (`NodeStatusSnapshot`, `StatusDomain`, `NodeStatusProvider`,
  `NodeStatusCapability`). No live bind yet.

## 10. `config.export` / `config.import`

Spec: `Victorious93/droidcommand-AI` `docs/specs/UNIFIED_BACKUP.md` (DCA #236).

- Capabilities: `config.export` `{kind:"action", remoteAllowed:false, requiresConfirm:false}`;
  `config.import` `{kind:"action", remoteAllowed:false, requiresConfirm:true}`.
- Export entry: `{ packageName, schemaVersion, payload }` inside the controller's bundle (envelope `version` 1).
- **Never exported:** code word, sender whitelist, Matrix tokens, phone numbers, message bodies (also
  passwords, keys, cookies, API tokens). A forbidden-name scan (case-insensitive substrings, `_`/`-`
  ignored) refuses export **and** import with `invalid_parameters` instead of silently stripping.
- Import: `dryRun` (validate and report only), `conflictPolicy` `skip` (default) | `overwrite` |
  `merge-by-id`; requires on-device confirmation; **never** auto-enables `remote.command` / external control.
  Protected keys (`remote.command*`, `remote_command*`, `externalControlEnabled`) are stripped at every depth.
- `merge-by-id` (implemented): maps merge key by key; lists whose elements are all maps with an `id`
  merge element-wise (incoming wins per id, ids only on the device are kept, device order first, new
  ids appended); anything else is replaced by the incoming value.
- Code: `com.victorious.sms.bridge.ConfigBackup.kt` (`ConfigCapabilities`, `ForbiddenKeyScanner`,
  `ConfigExporter`, `ConfigImporter`). Policy logic is unit-tested; the live `config.*` ops and the
  confirm UI are still not wired.

## 11. Matrix client choice (implemented, not device-tested)

- **Library:** `org.matrix.rustcomponents:sdk-android` **26.10.15** from Maven Central (official
  Matrix Rust SDK Kotlin/UniFFI bindings, **Apache-2.0**). Pulls JNA (Apache-2.0 / LGPL-2.1 dual,
  used under Apache-2.0) and kotlinx-coroutines (Apache-2.0). The AAR is ~105 MB because it bundles
  native libraries for all ABIs; ABI splits are a follow-up.
- Chosen over a hand-written REST client because it resolved and gives E2EE, sliding sync and a
  timeline model for free.
- Sync uses native simplified sliding sync (`DISCOVER_NATIVE`). The homeserver must support it
  (recent Synapse / Conduit). Servers without it will log in but not sync.
- Other deps: `androidx.navigation:navigation-compose` 2.10.2, `androidx.security:security-crypto`
  1.1.0 (EncryptedSharedPreferences, key in Android Keystore), `kotlinx-coroutines-android` 1.11.0.
  All Apache-2.0.

### Multi-account

- Several Matrix accounts run at once. Each account has its own homeserver, its own encrypted
  session file (`matrix_session_<account>`, AES-256-GCM, Keystore master key) and its own SDK
  store directory. An encrypted `matrix_accounts` list keeps the ids and the current account.
- Tokens are never logged; login errors only show the exception type.
- The room list top bar has an account switcher with **Add account** and **Remove / log out**.
  Logging out affects only the current account and deletes only its session and store.

## 12. Fleet app pairing (EXTERNAL_NODE Messenger bridge)

- Exported `BridgeService` (action `com.victorious.sms.action.BRIDGE`) speaks `Messenger`. Fleet
  apps (e.g. `com.victorious.launch`, `com.victorious.mesh`, `com.victorious.matchvictorious`)
  connect here.
- **Identity:** `Message.sendingUid` → `PackageManager.getPackagesForUid` → signing cert SHA-256
  (`GET_SIGNING_CERTIFICATES`; multi-signer packages rejected). Never self-reported in the payload.
- **Registry:** encrypted `PairingRegistry` keyed by package + cert SHA-256. An unknown caller gets
  `not_paired` and is recorded as a pending entry so Victorious can review it. A different cert for the
  same package is a different (unapproved) entry.
- **Order of checks:** external-control switch (OFF by default → `external_control_disabled`) →
  paired + approved (`not_paired`) → op group granted (`permission_denied`) → sends always require
  on-device confirmation (`confirmation_required`).
- **Op groups:** `READ` (capabilities, `node.status.get`, thread list/read, `assist.status`, `persona.list`, status), `PERSONA` (`persona.switch`; shown as "Switch persona" in Connected apps, separate from READ) and `SEND`
  (`sms.send`). Nothing is granted by default.
- **Settings → Connected apps:** approve or revoke each app individually, tick op groups, or forget it.
- Current state: authorization is real and the handlers are built (status, `sms.send`, config
  export/import, archive read, draft hand-over). Remote sends show an on-device approval screen
  (`ApproveSendActivity`). Any other op returns `not_implemented`. Not device-tested.

## 13. Remote `sms.send` (implemented, not device-tested)

- Capability: `sms.send` `{kind:"action", remoteAllowed:true, requiresConfirm:true}`;
  `sms.send.status` `{kind:"read", remoteAllowed:true, requiresConfirm:false}`. Both need the
  `SEND` op group.
- Request `params`: `{ to, body, requestId, nonce, timestampMs, ttlMs }`.
  - `nonce`: 128-bit, 32 hex chars, single use. A seen nonce → `replayed_nonce`.
  - `ttlMs`: default 120000, clamped to 1 s–10 min. Stale or future (>30 s skew) `timestampMs` → `expired`.
  - `to` must look like a phone number; `body` 1–1600 chars; duplicate `requestId` → `duplicate_request`.
- Gates (in order): external-control switch ON → paired + approved app (package + cert) → `SEND`
  group granted → valid envelope → **on-device approval**.
- Accepted requests return `{requestId, status:"pending"}` and post a high-priority notification.
  Tapping it opens `ApproveSendActivity` (not exported) with app, recipient and full body;
  **Approve** sends via `SmsManager`, **Deny** rejects. **Never auto-sent.**
- `sms.send.status {requestId}` → `pending | sent | denied | expired | failed`, only for the app
  that created the request (`not_found` otherwise). Unapproved requests become `expired` after `ttlMs`.
- Requests are persisted in EncryptedSharedPreferences (`pending_sms`, AES-256-GCM, Keystore master key)
  with their own expiry, so the approval notification still works after process death. Expired
  records are marked `expired` and purged `ttlMs + 600 s` later (on load and on every access). Nonces
  already seen are not persisted; a restored `requestId` still blocks duplicates.
- `sent` means handed to `SmsManager`; delivery reports are a follow-up.

## 14. Native SMS and unified inbox (implemented, not device-tested)

- **Default SMS role:** `RoleManager.ROLE_SMS` on Android 10+, `ACTION_CHANGE_DEFAULT` before.
- **Required components:** `SmsDeliverReceiver` (`SMS_DELIVER`, `BROADCAST_SMS`; writes to the
  Inbox provider), `MmsWapPushReceiver` (`WAP_PUSH_DELIVER`, `BROADCAST_WAP_PUSH`; parses the
  notification and starts the carrier download, see `MmsDownloader`; needs a SIM to verify), the SIM named on the SMS/MMS push selects the MMS download's `SmsManager` and is stored as the row's subscription id (`receivingSubscription`), a download that fails, comes back empty or oversized, or cannot be saved raises one generic notice via `MmsDownloader.finish` / `MmsDownloadFailure`; a carrier error, an empty download, a download that cannot start or one with no answer after 30 minutes stays in `MmsPendingDownloads` (app-private, no backup, 7 days, at most 20) and SMS activity offers **Try again** (owner tap only, no automatic retry) and **Dismiss** (tested on the JVM only), `HeadlessSmsSendService` (`RESPOND_VIA_MESSAGE`,
  `SEND_RESPOND_VIA_MESSAGE`), `ComposeSmsActivity` (`SEND`/`SENDTO` for sms/smsto/mms/mmsto).
- **Read:** `SmsRepository` queries `Telephony.Sms` (latest row per `thread_id`, polled every 5 s).
- **Part estimate:** `SmsSegments` (pure Kotlin, 3GPP TS 23.038/23.040 GSM 7-bit and UCS-2 rules) shows the part count under the compose box; it never limits a send.
- **Send:** `SmsManager.sendMultipartTextMessage`, then written to `Sms.Sent`. Sends are always
  user-initiated (Send button, respond-via-message, or an approved remote `sms.send`).
- **Unified inbox:** SMS threads plus Matrix rooms from every account, with a source badge.
  Bridged-network detection is a hero-user-id prefix heuristic (`BridgeDetector`); the
  `m.bridge` / `uk.half-shot.bridge` state event is read first and the heuristic is the fallback
  (`MatrixManager.bridgeSource`). Matrix rooms are ordered by the time of their latest event (`Room.latestEvent`, `RoomRecency`); rooms with no event sort last by name. Future timestamps are capped at now + 5 minutes. Not run against a real homeserver.
- Bridges are self-hosted (AGPL-3.0, server-side only); see `docs/BRIDGES.md`.
- The fleet SMS trigger (whitelist + code word → droidcommand-AI) is built (`SmsRemoteTrigger`,
  called after delivery in `SmsDeliverReceiver`). Off by default; forwards only. Not device-tested.

## 15. Per-ABI APKs

- `splits.abi` builds `arm64-v8a`, `armeabi-v7a` and `x86_64` debug APKs, with `universalApk false`.
  CI uploads one artifact per ABI (`victorsms-debug-<abi>`).

## 16. Phone-to-phone relay (implemented, not device-tested)

Two phones running VictorSMS pair with each other. One can then ask the other to send an SMS or
place a call through its SIM, or receive a mirror of the other's incoming texts.

- **Identity:** an EC P-256 key generated in the **Android Keystore** (cannot be exported), with a
  self-signed certificate. A peer is identified by its certificate SHA-256 (pinned).
- **Transport:** **mutual TLS 1.3** (`javax.net.ssl`, no extra library), port **47320**. Both
  sides present their Keystore certs, and each side accepts only pinned peers. One JSON request
  line and one JSON reply line per connection:
  `{"protocol_major":1,"id","op","params":{requestId, nonce, timestampMs, ttlMs, ...}}`.
- **Pairing (numeric comparison):** phone B taps *Wait for pairing* (a 5-minute window in which
  unknown certs may complete TLS but may only call `relay.pair.hello`). Phone A enters B's mesh
  address and taps *Pair*. Both show a 6-digit code = SHA-256 over both cert fingerprints. Victorious
  confirms on **each** phone only if the codes match. That stops a man-in-the-middle, because an
  attacker's cert would produce a different code.
- **Pairing by QR (optional, same flow):** after *Wait for pairing* the waiting phone also shows a QR of
  `victorsms-pair:v1|HOST:PORT|FINGERPRINT` (its first IPv4 address and its 64-hex certificate SHA-256: both public, no token, no
  code, no grant). The other phone taps *Scan QR code*; the scan is parsed strictly by `RelayPairingQr.parse` (200-character cap, exact
  scheme and version, three fields, IPv4 or DNS host with port 1..65535, 64 hex fingerprint; anything else is refused with a fixed message that
  never echoes the scan) and only fills the address and **pins** the fingerprint: `relay.pair.hello` is then sent pinned, so a different
  certificate fails the TLS handshake. It never pairs by itself: the owner taps *Pair*, both phones still show the 6-digit code, and every
  grant of the new phone starts off. Payloads are never logged. The camera permission is asked only when *Scan QR code* is tapped.
  Libraries: zxing-android-embedded 4.3.0 (scanner) with `com.google.zxing:core` (encoder), Apache-2.0, in both editions.
- **Victorious Mesh integration point:** the relay only needs an IP-reachable `host:port`. Today it
  is typed in (the screen lists this phone's IPv4 addresses). Later, Victorious Mesh should provide
  the peer address (for example via a `mesh.peers` query or a Headscale MagicDNS name) and keep it
  updated. The pinned cert, not the address, is the identity, so a changed address is harmless.
- **Ops** (every one validates the fleet envelope: 128-bit nonce single use, `timestampMs`, `ttlMs`
  default 120000, via the shared `ReplayGuard`):
  - `relay.sms.send {to, body}` → approval screen on the receiving phone (reuses
    `ApproveSendActivity`) → sends via its SIM only on Approve. Poll with `relay.sms.send.status`.
  - `relay.sms.inbox {from, body}` → pushed **only** by a phone whose user enabled *Mirror my
    incoming texts* for that peer. Shown as a notification on the receiving phone.
  - `relay.call.place {to}` → approval screen (`ApproveCallActivity`) → on Approve, opens the system
    dialer pre-filled (`ACTION_DIAL`; no `CALL_PHONE` permission, so Victorious still taps call). Poll
    with `relay.call.status` (`pending | dialing | denied | expired`).
- **Permissions per paired phone** (Settings → Paired phones): *allow SMS*, *allow calls*,
  *mirror inbox*. All are **off** after pairing. *Revoke pairing* deletes the pin. The listener
  runs only while the *Phone relay* switch is on (a foreground service, `specialUse`).
- **Call audio bridging is a stub.** The call happens on the remote phone. Options for the
  future: (1) a Twilio SIP plugin (paid; audio leaves the mesh through Twilio); (2) WebRTC over
  the mesh, capturing the remote call audio. Android restricts call-audio capture for third-party
  apps, so this likely needs the default dialer role plus `InCallService` and is not guaranteed on
  every device.
- **Cert pinning after pairing (`PeerPin`):** every outbound request to a paired phone is pinned to
  that phone's own cert SHA-256 (constant-time compare). A different cert, even one belonging to
  another paired phone, fails the TLS handshake and is re-checked after it (`peer_cert_mismatch`).
  Only the first `relay.pair.hello` runs unpinned; non-hello ops without a pin are refused
  (`not_paired`). Re-pairing a different cert at the address of an already-paired phone is refused;
  revoke the old pairing first. Inbound: paired certs always, unknown certs only in the pairing window
  and only for `relay.pair.hello`.
- Pending relay SMS requests use `pending_sms` (above); pending calls use `pending_calls`
  (EncryptedSharedPreferences, same expiry rules). The paired-phones list is in EncryptedSharedPreferences.

## Unit tests (JVM, `app/src/test`)

`./gradlew testDebugUnitTest` covers: fleet envelope build/validation (nonce, `ttlMs` 120000,
timestamp window, `destructive`) and `ReplayGuard`; caller pairing by package + cert
(`PairingPolicy`); `ForbiddenKeyScanner`, import never enabling `remote.command`, merge-by-id;
`sms.remote_command.forward` gates (`SmsTriggerGate`: whitelist AND code word, off by default, code
word stripped); remote `sms.send` approval (never sent without Approve, exactly once, expiry, replay,
persistence); relay `PeerPin` and pending-call persistence; Twilio identity/`FromNumberGuard`; Twilio
Voice access tokens and the owned-number call plan (`VoiceTokenTest`). Android glue (Keystore, TLS sockets,
notifications, `SmsManager`) is not covered and is still not device-tested.

## 17. Spam call and text blocking (implemented, not device-tested)

- `Blocklist` (EncryptedSharedPreferences, local only): per-number action `BLOCK | SILENCE |
  ALLOW`, plus spam patterns. A pattern is either a number pattern (`*` = any digits, e.g. `+1900*`)
  or a text keyword.
- Decision order: explicit per-number entry (ALLOW wins over patterns) → number patterns → for
  SMS, keyword patterns → allow.
- Calls: `ScreeningService` (`CallScreeningService`, `BIND_SCREENING_SERVICE`, needs
  `ROLE_CALL_SCREENING`). BLOCK = disallow + reject, no notification (still in the call log);
  SILENCE = ring silently.
- Texts: in `SmsDeliverReceiver`, BLOCK → app-private **Spam folder** (`spam_sms.json`, max 500),
  not written to the system inbox and not mirrored; SILENCE → inbox, marked read.
- UI: Settings → Blocking & spam (role request, numbers, patterns), Settings → Spam folder
  (Not spam = move to inbox + allow sender; Delete), and **Block** in an SMS thread.
- No online spam database is used.

## 18. Phone dialer (implemented, not device-tested)

- **Role:** `ROLE_DIALER`. Requirements met: `DialerActivity` handles `DIAL` and `DIAL`/`VIEW tel:`;
  `VictorInCallService` (`BIND_INCALL_SERVICE`, `IN_CALL_SERVICE_UI` + `IN_CALL_SERVICE_RINGING`).
- **Keypad + recents:** `DialerActivity` (keypad, `TelecomManager.placeCall`, needs `CALL_PHONE`)
  and a call log from `CallLog.Calls` (`READ_CALL_LOG`).
- **In-call screen:** `InCallActivity` shows over the lock screen. It offers answer/decline, mute
  (`setMuted`), speaker/earpiece (`setAudioRoute`), hold/resume, a DTMF keypad and end. State comes
  from `CallManager` (one active call; call waiting/conference are not handled yet).
- **Caller lookup order (`CallerLookup`):**
  1. device contacts (`PhoneLookup`, `READ_CONTACTS`) and local lists (blocklist labels);
  2. Victorious's PC over the mesh: `GET {pcUrl}?number=…` → `{"name":"…"}`. The URL is configurable
     in Settings → Caller lookup and empty (off) by default. 2.5 s timeout. Stub contract only; no
     PC server ships with the app;
  3. an optional online provider (`OnlineLookupProvider`). **Off by default and none is
     configured.** A paid provider needs Victorious's approval before it is added.
- Cleartext HTTP is allowed (`usesCleartextTraffic`) so mesh endpoints like `http://100.64.x.x`
  work. The mesh is WireGuard-encrypted; use https for anything off the mesh.

### Audio bridging for voice notes and Matrix audio (2026-12-15; implemented, JVM-tested, not device-tested)

- Scope: voice notes made by the voice-note feature can go out over **carrier MMS** or to a **Matrix room** (which includes bridged WhatsApp, Telegram and Signal rooms), and a received Matrix audio or voice message can be played in the room screen. **Not built:** audio bridging of phone calls (relay calls and Twilio alias calls). The relay call still happens on the remote phone, and alias calls use the Twilio Voice SDK's own audio path; capturing call audio needs the default dialer role and device work that cannot be checked here. Listed under Roadmap item 3 as remaining.
- assist/AudioBridge (pure): sniffs the real type from the header (WAV, MP3, M4A, AMR, OGG; the file name and stated type are never trusted). forMatrix accepts any of those up to 20 MB. forMms accepts only AMR, MP3 and M4A (brand "M4A ", the same check MmsSendPdu applies) and says plainly why a WAV or OGG note cannot go; the carrier's own size limit is still enforced by CarrierMms.prepare. Labels such as "Voice message · 0:07".
- **Confirmation, no autosend.** AssistBar gets a VoiceTarget. In an SMS thread, "Send as MMS" opens the existing MmsComposeDialog with the note attached; the dialog's Review step and its separate "Send MMS" button are the confirmation (recipient and SIM shown). In a Matrix room, "Send to room" first shows "Send this voice note?" naming the room and warning that a bridged room reaches the chat on the other side; only its Send button uploads. Neither runs remotely: there is no EXTERNAL_NODE op that sends a voice note (the assist.status op still says so), so remote sends needing on-device approval does not arise.
- **Consent.** The note can only have been made from a registered, consented voice (unchanged VoiceRegistry gate). Bridging adds no new way to make a voice.
- Matrix send: TimelineModel.sendAudio uploads with Timeline.sendAudio (m.audio; the SDK encrypts it in encrypted rooms). The SDK uploads from a path, so one short-lived plain copy is written to cacheDir/matrix_audio_send, deleted in a finally block right after the upload and again at every app start. That is the only plain copy; it is the same trade-off as the temporary playback copy of a note (section 25).
- Matrix receive: TimelineModel maps MessageType.Audio (caption, size, duration, voice flag). MatrixAudioView downloads only when Play is tapped, refuses a stated size over 20 MB, checks the header, and plays from memory through BytesMediaSource (a MediaDataSource), so a received audio message is **never written to disk**. One player at a time (AudioPlayback); it stops when the message leaves the screen.
- Voice contract change (additive): the PC voice request is now {"text","voice","format":"mp3"}. A wrapper that ignores the extra field and returns WAV still works, but its notes cannot go by MMS. The saved note's extension comes from its header.
- Stored audio: generated notes stay AES-GCM encrypted (VoiceNotes, section 25); nothing else new is stored. VoiceNotes.read gives the bytes in memory for a send.
- Tests: AudioBridgeTest (JVM), AudioBridgeInstrumentedTest (emulator: real MediaMetadataRetriever reads a WAV through BytesMediaSource). Not tested: a real Matrix upload or download, a real MMS, real playback sound.

## 19. Twilio alias number + SIP (implemented; not device-tested)

- This is a **real second number owned by Victorious** in his own Twilio account, not spoofing. Texts
  and calls carry that Twilio number as the sender.
- **Credentials:** Account SID, API key SID and API key secret in EncryptedSharedPreferences
  (`twilio_credentials`). They are never logged; errors show only Twilio's message. HTTPS with
  Basic auth (API key).
- **REST (`TwilioClient`):**
  - list numbers: `GET /IncomingPhoneNumbers.json`;
  - list SIP domains: `GET /SIP/Domains.json`;
  - create a SIP domain + credential list + credential, then map it for calls and registrations;
  - search: `GET /AvailablePhoneNumbers/US/Local.json`; price: Pricing API
    `/v1/PhoneNumbers/Countries/US` (local);
  - **buy:** `POST /IncomingPhoneNumbers.json`, called only from the explicit cost-confirmation
    dialog. Never automatic;
  - **alias SMS:** `POST /Messages.json` (`From` = chosen alias). User-initiated only (Twilio
    screen or the identity picker in an SMS thread, see 19a).
    A lost or ambiguous answer after the POST is shown as "outcome unknown" (`SendOutcome.kt`), never resent by the app. Each send is recorded as a hash and time before the request (`UnknownSends.kt`) until Twilio answers or nothing was sent; the confirm dialog warns before the same message is sent again. The Twilio screen shows how many sends have no known outcome; **Check with Twilio** (`TwilioClient.resolveUnknownSends`, a `GET /Messages.json?From=alias`, nothing sent) clears entries whose hash matches a media-free outbound message Twilio created at or after the entry (10-minute clock allowance), and **Clear list** empties it after a confirm. Picture messages and texts Twilio rewrote cannot be matched (unit-tested; Twilio not tested live).
- **Calling: Twilio Voice Android SDK** (see 19b). `android.net.sip` is deprecated since API 31 and
  not used; Linphone and PJSIP (GPL) are not used.
- Costs: alias texts, SIP minutes and numbers are billed by Twilio to Victorious's account.

### 19b. Alias calls over Twilio Voice (implemented; unit-tested; not device-tested; Twilio not tested live)

- **Stack choice:** `com.twilio:voice-android` 6.10.5 (Maven Central). Licence per its POM:
  `TWILIO-TOS` (Twilio Terms of Service, https://www.twilio.com/legal/tos); bundled third-party
  code is listed in the artifact's `ACKNOWLEDGEMENTS.md`. It is proprietary but **not GPL**, so it
  can ship in this Apache-2.0 app as a separate dependency (it is not relicensed). baresip (BSD) via
  NDK was rejected as unrealistic here: no maintained Android build, own audio/ICE/TLS work, and
  Twilio SIP domains would still be needed. Push uses `com.google.firebase:firebase-messaging`
  (Apache-2.0) initialised at runtime from Victorious's own project settings (no `google-services.json`
  in the repo; auto-init and analytics disabled in the manifest).
- **Tokens:** `VoiceToken` mints the Twilio access token (JWT HS256, `cty twilio-fpa;v=1`, Voice
  grant: incoming allowed, `outgoing.application_sid`, `push_credential_sid`, 1 h TTL) on the phone
  from the API key already stored encrypted for REST. So **no token server** is needed. Trade-off:
  Twilio recommends server-side minting; here the phone already holds the key, so nothing new is
  exposed. A scoped key for the phone is a possible later hardening.
- **Caller ID / no spoofing:** `VoiceCalling.placeCall` fetches
  `IncomingPhoneNumbers` live, `VoiceCallPlan.outbound` runs `FromNumberGuard` and E.164 checks,
  `TwilioConnectionService` re-checks against that snapshot, and `pc/voice_shim.py /voice`
  re-checks against its own live list before returning `<Dial callerId=alias>`. `/incoming` only
  rings `<Client>alex</Client>` when `To` is an owned number. Both endpoints require a valid
  `X-Twilio-Signature` and canonical E.164 numbers after ignoring only ASCII display punctuation
  (spaces, dots, hyphens and balanced parentheses around digits). Ambiguous extension/dial-string
  syntax, markup and unexpected characters are refused, not stripped into a different number.
- **Telecom:** `TwilioConnectionService` registers PhoneAccount `twilio-alias`
  (`CAPABILITY_CALL_PROVIDER`). Outgoing: `TelecomManager.placeCall` → `Voice.connect`. Incoming:
  FCM → `VoicePushService` → `Voice.handleMessage` → `addNewIncomingCall` → `CallInvite.accept` on
  answer. Hold/mute/DTMF/disconnect map onto the Twilio `Call`; the existing `VictorInCallService`
  and `InCallActivity` render it.
- **Paid provisioning is never automatic:** SIP domain, TwiML App and number Voice URL changes each
  sit behind a confirmation dialog stating the price (or that Twilio exposes no price API and where
  to look); every call shows the Pricing API per-minute rate first. Push credentials and Firebase are
  created by Victorious in the consoles, not by the app.
- **Tests:** `VoiceTokenTest` (JWT structure, HMAC signature, input checks, owned-number-only plan),
  `pc/test_voice_shim.py` (TwiML, spoof refusal, incoming gating, signature check, request-size limits: malformed `Content-Length` 400, over 64 KiB 413, checked before the body is read; 10-second socket timeout so a stalled client cannot block the single-threaded server).
- **Unverified:** no live Twilio call, no device test, no FCM push received, Telecom behaviour of a
  managed call-provider account on specific OEMs, and audio routing between Telecom and the SDK.

### 19a. Second number / identity picker (implemented; unit-tested; not device-tested; Twilio not tested live)

- **No spoofing, ever.** Every alias send or call first calls `TwilioClient.requireOwned(from)`,
  which fetches `GET /IncomingPhoneNumbers.json` and runs `FromNumberGuard.check` (pure Kotlin):
  the from-number must be valid E.164 and in that freshly fetched owned list, else
  `NotOwnedNumberException`. Unit tests: `FromNumberGuardTest`.
- **Identity model** (`twilio/Identity.kt`): `Identity.Sim | Identity.Alias(number)`, stored as
  `sim` / `alias:+1…`. `IdentityResolver.resolve(threadChoice, default, aliases)`: thread override
  → default → SIM; an alias no longer configured falls back (never sends from an unknown number).
  Tests: `IdentityTest`.
- **Storage:** `TwilioCredentials` (EncryptedSharedPreferences `twilio_credentials`) now holds
  `aliases` (set; the old single `alias` key is migrated), `myPhone`, `identity.default` and
  `identity.thread.<normalized address>`.
- **Outbound SMS/MMS:** `sendMessage(from, to, body, mediaUrl?)` → `POST /Messages.json`
  (`MediaUrl` only for public https URLs). The composer shows the identity in use and requires a
  confirmation dialog with the price from Pricing `GET /v1/Messaging/Countries/US`.
- **Masked call (no-SIP fallback):** `bridgeCall(alias, myPhone, callee)` → `POST /Calls.json`
  with `From`=alias, `To`=Victorious's phone, inline `Twiml` =
  `<Dial callerId="alias"><Number>callee</Number></Dial>` (XML-escaped). Caller ID is an owned
  Twilio number, which Twilio permits. Confirmation dialog shows Pricing
  `GET /v2/Voice/Numbers/{callee}` per-minute price; two legs are billed.
- **Inbound:** polling (no webhook server): inbox every 60 s `GET /Messages.json?To=alias`, grouped
  by (alias, peer) as `InboxEntry.Alias` with an "Alias …1234" badge and an All/SIM/Alias filter.
  A thread fetches both directions for that peer every 30 s and merges them into the SIM thread.
  Only the last 50 messages per query; MMS media is shown as a count only.
- **Logging:** no `Log`/`println` in Twilio code; UI shows only Twilio's error message and the last
  4 digits of an alias.
- **Compliance:** US A2P 10DLC registration (Brand + Campaign, or Sole Proprietor) is required
  for 10DLC texting; toll-free needs verification. STOP/HELP handled by Twilio Advanced Opt-Out by
  default. The app does not register anything or buy anything automatically.
- **Not done / limits:** no push for inbound (polling only), no local MMS attachment upload
  (needs a public URL), message history is not written to the Telephony provider, no SIP.

## 20. Persona drafter + voice notes (implemented, not device-tested; PC side not included)

- **PC endpoints** (`PcSettings`, all empty = off; reached over the mesh):
  - LLM: Ollama-compatible `POST {llmUrl}/api/chat {model, messages, stream:false}` →
    `message.content` (for example Ollama on Victorious's ROCm PC). The model name is configurable.
    PersonaStore.addExample appends one reviewed outgoing sample to the encrypted active
    persona. No background collection. Drafter.prompt labels speakers by role and includes
    recent persona text across contacts. Robolectric coverage added, device test pending.
    The optional PC picker pins a tag and URL separately from PersonaStore. It uses authenticated
    GET /v1/draft-models and POST /v1/draft-chat with exact tag verification and no legacy fallback.
    PC shim tested with simulated Ollama. Android and live inference unverified.
  - Voice: `POST {ttsUrl} {"text","voice"}` → audio bytes (wav, or mp3 by content type). This is
    **our contract**: Chatterbox (MIT) has no standard HTTP API, so the PC needs a small wrapper.
- **Persona import** (`PersonaStore`): SAF picker for `.md`/`.txt`/`.json`/`.csv`, or a `.zip`
  containing them (path-traversal entries skipped). App-private `persona.txt` is the **active**
  persona (capped at 200 KB; the last 24 KB goes into the prompt). Named saved copies live under
  `files/personas/`; the Assistant & persona screen can save, list, switch, and delete them.
  Switching autosaves unsaved active text under a reserved label first. Remote list/switch is available
  through `persona.list` / `persona.switch` (detailed under section 24, Conversation archive); there is no remote delete or import.
- **Draft reply** (`Drafter`): system prompt = persona + samples; user prompt = the last 20
  messages. The result is **placed in the composer only**. Victorious reviews, edits and taps Send.
  **No autosend.** Shown in SMS threads and Matrix rooms.
- **Consent gate** (`VoiceRegistry`): a voice can be added only with a declaration, either
  "my own voice" or "someone else who consented" (who + how/when required). Voice notes can only
  use registered voices (currently the first one). Removing a voice removes it from the app.
  The reference audio lives on the PC.
- **Voice notes:** synthesized from the current draft into `files/voice_notes/`, played locally
  and shared by Victorious through the Android share sheet (`FileProvider`). Sending them automatically
  as MMS or Matrix audio is not built here; see "Audio bridging" below (2026-12-15), which adds both as owner-confirmed sends.
- Privacy: tapping Draft sends the persona text and the last 20 messages of that thread to Victorious's
  PC URL. Nothing is sent otherwise.

## 21. Assistant bots: summarizer + fleet (implemented, not device-tested)

- Two always-pinned inbox rows: **Summarizer / triage** and **Fleet (droidcommand-AI)**.
- **Summarizer:** in-app chat. Each message is sent to the PC LLM (`PcLlm` /
  Settings → Assistant & persona). The system prompt asks for a summary, action items and
  urgency flags. Same endpoint as the persona drafter.
- **Fleet bot:** in-app chat. Format: `<actionRef> [json-args]`. Calls droidcommand-AI over
  EXTERNAL_NODE (`DcaClient`):
  - Action `ai.droidcommand.app.action.BRIDGE`, package `ai.droidcommand.app`
    (queried in the manifest).
  - Wire: MessengerWire (`what=1` Bundle `request` / `what=2` Bundle `response`,
    snake_case `BridgeRequest`: `protocol_major`, `request_id`, `target_node_id`,
    `operation`, `parameters`).
  - Operation: `remote.command` with frozen envelope parameters (`targetNodeRef`,
    `actionRef`, `args`, `nonce`, `timestampMs`, `ttlMs`, `destructive`).
  - **Local gates:** External control ON, and `ai.droidcommand.app` approved (package +
    cert) in Connected apps. The reply's `sendingUid` must belong to that package.
  - VictorSMS **never executes**; DCA decides and may ask for confirmation.
- This node's id is `victorsms-<32 hex>` (`NodeId`), generated once and stored locally.
- **Bridge inbound dual-wire:** `BridgeService` still accepts the legacy `frame` Bundle and
  also the DCA `request`/`response` keys, so either side can talk.
- Honest limit: if droidcommand-AI's inbound receiver is not exported/live yet (the DCA
  docs still mark that as pending), the fleet bot reports that the connection was refused.

## 22. SMS remote-command trigger (implemented, not device-tested)

- Ratified contract (`droidcommand-AI` `docs/specs/REMOTE_CONTROL.md`): inbound SMS from a
  **whitelisted sender AND containing the user-set code word** → VictorSMS forwards
  `sms.remote_command.forward` to droidcommand-AI. **VictorSMS never executes.**
- **Settings** (`SmsRemoteTriggerSettings`, EncryptedSharedPreferences `sms_remote_trigger`):
  enable switch (**OFF by default**), code word, sender whitelist. Empty code word or empty
  whitelist → nothing matches. Code-word match is a case-sensitive substring of the body.
- **Forward** (`SmsRemoteTrigger.maybeForward`, called from `SmsDeliverReceiver` on a
  background thread after spam filtering): gates through `DcaClient` (External control ON +
  droidcommand-AI approved). Envelope: frozen parameters + informational
  `trigger:{sourceNumber, matchedKeyword:true, rawExtras:{nodeId}}`. The code word is stripped
  from the command text before forwarding. Status strings never include the code word, whitelist
  or body.
- **Secrets:** the code word and whitelist are never logged and are covered by the
  `ForbiddenKeyScanner` (export/import refuse). They are not part of `config.export`.
- Live DCA inbound for `sms.remote_command.forward` may still be pending on the DCA side; a
  refused connection is reported without leaking secrets.

## 23. Fleet theme client (implemented, not device-tested)

Contract: VictorLaunch `docs/specs/FLEET_THEME.md`, **schemaVersion 1**. Code:
`ui/theme/FleetThemeClient.kt` (`FleetThemeCodec`, `FleetThemeClient`, `FleetThemeChangedReceiver`)
and `ui/theme/Theme.kt`.

- **Read path:** `VictorSMSTheme` calls `FleetThemeClient.start()` (idempotent) which queries
  `content://com.victorious.launch.theme/current` on a background executor and registers a
  `ContentObserver` on that URI. An exported receiver for
  `com.victorious.launch.action.FLEET_THEME_CHANGED` triggers the same re-query. Broadcast extras
  are a wake-up only and are never trusted.
- **Provider pinning:** before querying, the authority must resolve to package
  `com.victorious.launch` and that package's signing-cert SHA-256 must be in `PINNED_CERTS`
  (spec "current" debug cert) and not in `REVOKED_CERTS`. "next" and "release" are unpublished, so
  nothing else authorizes. Multi-signer packages are refused.
- **Parsing:** `json` column; `schemaVersion` column and JSON must both equal 1, otherwise rejected.
  Palette is applied **per key**: an absent/blank/invalid hex keeps the neon default for its roles.
  Unknown fields are ignored.
- **Mapping (matches VictorLaunch):** background → background, onPrimary, onSecondary, onError;
  surface → surface; primary → primary; secondary → secondary; onBackground → onBackground,
  onSurface; muted → onSurfaceVariant, outline; danger → error; tile → surfaceVariant; stale is
  parsed but not mapped to an M3 role.
- **Failure:** `SecurityException` (our package/cert not pinned by VictorLaunch) or any other
  error publishes `FleetPalette.NONE` → built-in neon scheme.
- **Never writes:** no insert/update/delete calls exist.
- **Tests:** `app/src/test/.../FleetThemeCodecTest.kt` covers hex parsing, schema rejection, per-key
  fallback, and cert pin/revocation logic. Provider/receiver behaviour is not device-tested.

## 24. Conversation archive, import and automation gate — `comms-core` + Android glue (Victorious Framework)

Added 2026-11-24. New pure Kotlin/JVM module `comms-core` (package `com.victorious.comms`, no `android.*`). **Status: BUILT and TESTED
(59 JVM tests against real SQLite at first; 74 with the assistant connector below). The import side is now wired into `:app`** (see "Android glue" below): Settings → *Saved conversations
(import)*. **Never run on a device or emulator** (none was available; verification is JVM, Robolectric and CI compile). **Live texts are recorded only if the owner switches that on** (opt-in, off by default; see "Live recording" below); the
automation gate and outbox still have no caller. VictorSMS is the authoritative owner of communication history; droidcommand-AI only retrieves
budgeted context from it, and only from conversations the owner switched on (see "Assistant connector").

- **Schema** (`Schema.v1` + `Schema.v2`, `PRAGMA user_version`; a newer database is refused; a fresh database runs both, so the upgrade path is always exercised): conversations, participants, messages (content fingerprint
  without timestamp, `origin` import|live, `author` owner|peer|bot_*), imports (history, hashes, counts), message_sources (per-message
  provenance), revisions, conflicts, facts (approved only are used), summaries, auto_rules, outbox, settings; FTS4 `unicode61` index.
- **Importers** (`Importers.all`; add a format by adding one class): CSV, JSON, SMS Backup XML (XXE-hardened), WhatsApp-style chat logs, Signal text exports (signalbackup-tools .txt, signal-export .md; see ChatExportImporters.kt), Google Voice Takeout text threads (GoogleVoiceHtmlImporter, regex-read, no XML parser), Facebook Messenger / Instagram JSON (UTF-8-as-Latin-1 repair only when it decodes cleanly; the owner is asked), Skype messages.json, one conversation (SkypeJsonImporter; "Text"/"RichText" read with markup and quotes stripped, media noted by type, events skipped and counted, several conversations refused; added 23 December 2026, synthetic fixture, layout [Likely], not checked against a real export), LINE text exports (LineTextImporter; tab-separated rows under date lines, quoted multi-line messages, placeholders kept as attachment names, service rows skipped and counted; added 23 December 2026, synthetic fixture, layout [Likely], not checked against a real export), Discord channel JSON from DiscordChatExporter (DiscordJsonImporter; nickname-else-name sender, offset-aware times with .NET seven-digit fractions cut to ms, service entries and embeds skipped and counted; added 23 December 2026, synthetic fixture, not checked against a real export), Slack export channel-day JSON (SlackJsonImporter; top-level array, `ts` read as whole seconds, profile display name else real name else user id as sender, `<url|label>` markup reduced to its label, joins/leaves/topic and bot notices skipped and counted; added 23 December 2026, synthetic fixture, JVM-tested, not checked against a real export), Telegram Desktop HTML chat exports (TelegramHtmlImporter, regex-read; messages*.html, joined messages take the previous sender, offset-aware times; added 23 December 2026, synthetic fixture, not checked against a real export), Telegram Desktop JSON chat exports (one chat per file; exact UTC time from date_unixtime, service entries
  skipped, media kept as attachment metadata only, whole-account exports refused), pasted
  text, ZIP (in memory; entry and size limits). **HTML exports are unsupported. There is no TextNow-specific parser**: TextNow documents Export
  Conversations on Android only and not its file format; supply a CSV/JSON/text export and map columns, or send us a redacted sample.
  Ambiguous day/month order and assumed time zones are reported as warnings, never silently resolved.
- **Incremental update** (`ImportEngine`): preview writes nothing; commit is one transaction. Matching order: stable provider id (a changed body
  becomes an open *conflict*, never an overwrite) then content fingerprint plus time proximity, paired one-to-one so legitimate repeated texts
  ("ok") are neither collapsed nor duplicated. Timestamp precision differences between exports are tolerated. A constant time-zone offset between
  exports is *suggested* in the preview and applied only if the owner passes it. Messages missing from a newer export are never deleted. The
  original file is stored content-addressed and separately. Rollback removes only messages whose sole provenance is that import.
- **Historical import never triggers automation**: imported rows are `origin='import'`; `AutomationGate` and `Outbox.enqueueReply` both refuse them.
- **Automation gate** (`AutomationGate`, `Outbox`): rules default to Approval mode and disabled; one active bot per conversation (unique index);
  emergency stop; operating hours (may wrap midnight); hourly cap; minimum gap (defers); consecutive-auto-reply loop guard; flood guard; refuses
  to answer auto-responders; disclosure once a day. The outbox is idempotent per (trigger message, bot), `markSending` is an atomic
  compare-and-set, and a send in flight at a restart becomes `UNKNOWN` and is never resent.
- **Retrieval/backup/deletion**: `ContextRetriever` returns recent turns, FTS-relevant older turns, approved facts, latest summary and the
  owner's own examples under a hard character budget. Backup is AES-256-GCM with a PBKDF2-HMAC-SHA256 key; wrong passphrase or tampering changes
  nothing. Deleting a conversation removes messages, index entries and (optionally) facts, summaries and original files.
- **Android glue** (`app/.../archive`, `ui/screens/ImportScreens.kt`): `AndroidSqlDb` adapts `SQLiteDatabase` to `SqlDb` (owns `user_version`, typed
  writes, thread-correct nested transactions); `ArchiveRuntime` opens the single archive in app-private storage (`allowBackup` is false app-wide);
  `ImportSession` turns the owner's choices into an `ImportRequest` (file size capped at 64 MB, read lazily off the main thread); screens: saved
  conversations list, import wizard (preview, who-is-me, provider/account, date order, column mapping, manual conversation choice, time-shift
  opt-in), conversation view with **Update conversation**, search (every word), import history with **Undo**, conflict resolution, and delete with
  per-item choices. **Share target:** a shared *file* (WhatsApp "Export chat" shares `text/plain`; CSV, JSON, ZIP, XML) opens the wizard; shared
  *text only* now opens a new SMS with that text. Nothing is read into the archive until the owner confirms the preview.
- **Android verification actually run:** 17 tests: `AndroidArchiveTest` (9, Android's SQLite code via Robolectric native mode, API 34: import,
  update, FTS4 search, rollback, conflicts, partial unique index, typed writes, gate/outbox, encrypted backup, deletion), `ImportSessionTest` (5),
  `ImportScreensTest` (3, Compose rendered on the JVM). **These are not an emulator or device run.** Writing the UI tests exposed one real defect,
  now fixed: only the checkbox, not its label, was tappable.
- **Assistant connector (read-only, schema v2; Victorious Framework, added 2026-11-24c).** Status: **Implemented, Built, Tested (JVM + Robolectric); NEVER RUN on a
  device or against the real droidcommand-AI.** droidcommand-AI can ask this app for saved-conversation text over the existing EXTERNAL_NODE Messenger bridge.
  Two gates, both the owner's, both off by default:
  1. **Op group `ARCHIVE_READ`** (`OpGroup`, granted per app under Settings → Connected apps, behind External control and app approval). It is separate from
     `READ` because message text crosses the bridge. It opens only the five ops below; it does not open `sms.send` or anything else.
  2. **Per-conversation switch** `conversations.assistant_access` (default 0 for every existing and new conversation; an upgrade and a restore of an older backup
     leave everything off): *Let my assistant (droidcommand-AI) read this conversation* on the conversation screen. A conversation that is not switched on answers
     exactly like one that does not exist (`not_found`), so existence cannot be probed.
  Ops (`ArchiveWire`/`ArchiveOps` in `comms-core`, strict parameters): `comms.capabilities`, `comms.conversations.list`, `comms.conversation.read` (cursor paging that never
  splits a run of one timestamp), `comms.messages.search` (every word, then any word, reported as `match`), `comms.context.retrieve` (the same `ContextRetriever`
  budget used for replies). Limits: 200 rows, 4,000 characters per body (clipped, flagged), 45,000 serialized characters of messages per answer (the other side
  refuses over 60,000). No phone number or account is returned in a list. Nothing writes, sends or deletes.
  **Transparency:** every request except `comms.capabilities` writes one `access_log` row (app, operation, conversation id, count, outcome, time; never text). The
  conversation screen shows the latest five; the log keeps 500 rows, is not backed up, and is removed with the conversation. The conversation list marks shared ones.
  **Threading:** archive ops run on a single worker thread and answer asynchronously; every other op still answers on the main thread as before.
  **Wire fix (`DcaFrames`):** replies on the droidcommand-AI wire now carry `node_id` (an echo of the request's `target_node_id`, for correlation only, **not** an
  identity proof: identity is `Message.sendingUid` -> package + signing certificate) and errors as `{category, message, code}`. Before this, that app's strict
  validator rejected every VictorSMS reply (missing `node_id`; undecodable error body), so the existing `sms.send` path could not have validated either. The reply
  frames are pinned as literal copies in `ArchiveBridgeTest`/`DcaFramesTest` and in droidcommand-AI's `VictorSmsFramesContractTest`; change one, copy to the other.
  **Run here:** `comms-core` 74 tests (15 new, real SQLite; 12 deliberate mutations all caught after one test was strengthened), `:app` 125 tests (17 new:
  `ArchiveBridgeTest` 6, `DcaFramesTest` 6, 2 pairing-policy cases, 3 `ImportScreensTest`; 6 mutations all caught), `assembleStandardDebug` (three ABIs).
  **Not verified:** a real bind from droidcommand-AI, the worker-thread reply path on a device, access-log display on a real screen.
- **Status and capabilities reads (fix, 2026-11-24e).** droidcommand-AI's *Check paired apps* and status tray ask VictorSMS for `sms.status` and
  `sms.capabilities.get`. Before this fix `sms.status` and `node.status.get` passed authorization (group `READ`) and then fell through the dispatcher to
  `not_implemented` (`NodeStatusProvider` was written but never called), and `sms.capabilities.get` was not authorized at all, so a correctly paired and approved
  VictorSMS looked unhealthy. `BridgeReads` now defines these ops once and both the authorizer and the dispatcher use it, so an allowed read is always answered;
  `NodeStatusSnapshot.toJson()` is states only (no text, numbers, code word or whitelist). **Tested:** `NodeStatusTest` (5, Robolectric; 4 mutations caught). The
  service dispatcher itself is not run in a test.
- **Live SMS thread reads (added 2026-12-08).** `sms.list_threads` and `sms.read_thread` are answered under the READ grant (External control still OFF by
  default; each send path is unchanged and still needs on-device Approve). List is newest-first and paged (`limit` ≤ 100, optional `beforeDateMs` /
  `beforeThreadId`); read returns one thread's messages oldest-first within the newest page (`beforeDateMs` / `beforeId`). Snippets/bodies/addresses are
  length-capped; blocked senders are omitted from the list and a blocked peer's thread answers `not_found` (same as missing). The remote action log records
  only the op and outcome. If the encrypted number rules cannot be decrypted or parsed, the bridge returns a generic error before querying the provider. **Tested:** `SmsThreadOpsTest` (JVM). **Not verified:** a real bind from droidcommand-AI, Telephony provider behaviour on a device.
- **Persona / voice-clone status (added 2026-12-12).** `assist.status` is answered under the READ grant (External control still OFF by default). Reply
  keys are fixed: `personaLoaded`, `personaCharCount`, `consentedVoiceCount`, `ownVoiceCount`, `otherConsentedVoiceCount`, `ttsConfigured`,
  `llmConfigured` — booleans and counts only. Never persona text, samples, consent notes, voice labels/ids, tokens, URLs, numbers, bodies, or paths. Voice
  registration consent gate (`VoiceRegistry`) is unchanged; this op does not send voice notes or switch personas. **Tested:** `AssistStatusOpsTest` (JVM).
  **Not verified:** a real bind from droidcommand-AI or device behaviour.
- **Remote saved-persona list / switch (added 2026-12-12).** `persona.list` is answered under the READ grant and `persona.switch` under the separate PERSONA grant (since 2026-12-13; a Read-only-only app gets `permission_denied` for switch)
  (External control still OFF by default; denied with `external_control_disabled` while it is off, `not_paired` / `permission_denied` as for other ops).
  `persona.list` takes no params and replies `{"personas": [names...], "count": n}` with saved names only — never persona text, chat samples, or
  file paths. `persona.switch` takes `{"name": "<saved name>"}` and calls `PersonaStore.switchTo`, so unsaved active text is autosaved under the
  reserved autosave label exactly as the on-device switch does; the reply is `{"name", "autosaved", "autosavedAs"?}`. A missing, blank, non-string,
  or invalid name (path separators, `..`, control characters, over 64 chars) returns `invalid_parameters`; a valid but unsaved name returns
  `not_found`. In both failure cases nothing is written and the active persona is unchanged. No remote delete, persona-content import, send, or
  voice-note send is exposed. The remote action log records only the op and outcome, never the requested name or persona text. Both ops run on the
  bridge handler thread (local app-private files only) and are advertised in `capabilities.get`. **Tested:** `PersonaBridgeOpsTest` (Robolectric).
  **Not verified:** the bound `BridgeService` dispatcher, a real bind from droidcommand-AI, or device behaviour.
- **Live recording (opt-in; Victorious Framework, added 2026-11-24d).** Status: **Implemented, Built, Tested on the JVM and under Robolectric; NEVER RUN on a
  device, and the receiver and sender hook sites themselves have not been exercised** (they need a real telephony stack). Settings → Saved conversations → *Also save
  new texts here as they arrive and are sent*, **off by default**. When on, `SmsDeliverReceiver` (after the text is stored and the fleet trigger started),
  `SmsRepository.send` and the on-device-approved remote send call `LiveArchive`, which writes through `LiveIngest` in `comms-core`.
  - *Same conversation as an import:* provider `sms`, no account, other party keyed by `Keys.participant(address)`, so a later SMS Backup import **merges** instead of
    duplicating (tested: 4 recorded texts, then a backup of 7 -> 4 matched, 3 added, one conversation; recorded texts stay `live`). The SMS Backup importer's provider
    guess changed from `sms-backup` (a file format) to `sms`; conversations already saved under the old label are still found by both live recording and new imports.
  - *Never delays or fails delivery:* background thread, `goAsync()` held only until the write finishes, every failure swallowed.
  - *Recording is not automation:* no rule, no outbox row, no reply; a new conversation is **not** shared with any assistant app (that is still the owner's
    per-conversation switch, off by default). Nothing here calls `AutomationGate`, so the "never auto-sent" rule is untouched.
  - *Secrets and spam:* a text containing the fleet code word is never recorded, in either direction; if the code word cannot be read, nothing is recorded (fail
    closed). Spam the blocklist stops never reaches this code.
  - *Authorship:* `SmsRepository.send` takes a mandatory `Author`. The in-app composer and the quick-reply service record `OWNER`; PC drafts the owner approved and
    remote sends approved on the device record `BOT_APPROVED`, which can never teach the owner's writing style. The author at each call site was checked by reading,
    not by a test. Twilio alias sends and MMS are not recorded.
  - *Limits:* "sent" means handed to the phone's SMS sender (delivery status is not tracked, same as the system Sent box); received MMS, group texts and attachments are
    not recorded; texts already in the phone's SMS database are not back-filled (import an SMS Backup for history); there is no de-duplication beyond what imports do.
  - *Privacy:* once on, one-time codes and other private texts also land in the archive's SQLite file (app-private, not separately encrypted). An assistant app can read
    only conversations you switch on, one by one.
  - **Run here:** `LiveIngestTest` 10 (real SQLite; 8 mutations all caught), `LiveArchiveTest` 7 and the new `ImportScreensTest` switch case (Robolectric). Full suites:
    `mail-core` 19, `comms-core` 84, `:app` 133, all passing; `assembleStandardDebug` builds three ABIs. App-layer mutation checks: 6 mutations of the hook and the switch, all caught; one ("recording on by default") survived at first because the tests forced the setting off instead of using the shipped default, and the setup now resets stored state instead.
- **Not at-rest encrypted**: the SQLite file is app-private storage like the rest of the app. Not built: embeddings, scheduling, voice.
- **Reverses a documented rule on purpose, but only behind owner action:** §13/§20 say remote and drafted sends are "never auto-sent".
  `AutomationGate` can return `AutoSend` only for a rule the owner enabled for one bot in one conversation. Nothing calls it yet (no live-message ingest exists).

## 25. Encryption at rest (Victorious Framework, 2026-12-14; implemented, not device-tested)

- Archive: archive/ArchiveDbOpener decides how the archive opens; archive/SqlCipherEngine is the only SQLCipher code (net.zetetic:sqlcipher-android 4.21.0, BSD-style Community Edition, bundles OpenSSL and SQLite; minSdk 23 against our 26). The file is databases/archive-encrypted.db, keyed with a raw 256-bit key (x'..', no KDF). The key is 32 random bytes from atrest/KeyVault, wrapped with AES-256-GCM by a Keystore key (alias victorsms_at_rest_wrap_v1, no user authentication, so receivers and alarms work while the phone is locked) and stored in noBackupFilesDir/archive_db.key (tmp + atomic rename).
- Migration: plain archive.db -> sqlcipher_export into archive-encrypted.db.tmp -> compare every table's row count (FTS shadow tables included, sqlite_ internals excluded) and user_version -> atomic rename -> delete archive.db and its -wal/-shm/-journal. Any failure deletes only the tmp copy and opens the plain archive (status NOT_YET_ENCRYPTED, retried next start). A crash after the rename leaves both files; the next start opens the encrypted one and only then deletes the plain leftovers. The FTS index is exported with the rest and lives inside the encrypted file.
- Key problems: KeyLostException (alias gone, tag mismatch, permanently invalidated, malformed blob, key file missing while the encrypted file exists, or wrong key) moves the encrypted file and sidecars into noBackupFilesDir/unreadable_archive/ (never deleted), creates a new key and archive, and leaves a marker so Settings explains it. KeyUnavailableException (any other Keystore failure) gives LOCKED: an in-memory archive for that process, LiveArchive skips recording, FollowUpReminders and ScheduledSms return without cancelling alarms, nothing on disk is touched. A failure to load the native library is treated the same way.
- Files: atrest/FileCipher (AES-GCM, header VSENC 01, 12-byte IV, a purpose string as AAD) with a second wrapped key (files.key). atrest/ProtectedFiles reads legacy plain files, always writes encrypted (tmp + atomic rename), and never writes plain text without a key. Covered: persona.txt, personas/*, voices.json, originals/* (EncryptedOriginalStore). VictorApp converts old plain copies in the background. If the files key is lost, a new key is made and Settings says older files can't be read; they are left in place.
- Backups: android:allowBackup was already false. data_extraction_rules.xml (cloud + device transfer) and backup_rules.xml now also exclude both archive files with sidecars and the persona, voice and originals files. Keys are in noBackupFilesDir, which is never backed up.
- Tests: Robolectric can't load SQLCipher or AndroidKeyStore, so on Build.FINGERPRINT robolectric the runtime uses plain SQLite (status TEST_PLAINTEXT) and an in-memory wrapper. ArchiveDbOpenerTest uses FakeCipherEngine/FakeKeyWrapper to drive migration success, export failure and retry, count mismatch, crash after swap, lost key, wrong key and Keystore down. AtRestInstrumentedTest (emulator CI) checks the real Keystore wrap/unwrap and alias loss, a real SQLCipher migration with FTS search, that the header is not "SQLite format 3", that platform SQLite can't open it, and that a wrong key is refused.
- **Follow-up (2026-12-15): journals, spam, recovery copies, voice notes.** atrest/ProtectedJournals opens carrier_sms.db and carrier_mms.db (the SMS and MMS send journals: numbers, bodies, delivery state) through the same ArchiveDbOpener, now parametrised by file name (defaulted constructor parameters, logic untouched). Result: databases/carrier_sms-encrypted.db and carrier_mms-encrypted.db, each with its own wrapped 256-bit key (noBackupFilesDir/sms_journal_db.key, mms_journal_db.key) and its own quarantine folder (unreadable_sms_journal, unreadable_mms_journal) and Settings marker. Same migration (export, compare every table count, atomic rename, delete plain files only afterwards), same key-loss rule (move aside, never delete, start a new empty journal) and same Keystore-down rule, with one difference: a LOCKED journal is an in-memory database for that run, so sends still go out but their history is not kept; the next start opens the real file. A journal is opened once per process and cached. VictorApp opens both off the main thread at start. Settings shows "Send history (texts and picture messages)" with the same states as the archive line. spam_sms.json is a ProtectedFiles file (Purpose.SPAM): while the Keystore is down, up to 100 incoming spam messages are held in memory and written on the next successful save, and an unreadable file (lost files key) is renamed spam_sms.json.unreadable-<time> instead of being overwritten. files/mms/*.pdu (MMS recovery copies; write-only, nothing reads them back) are written encrypted (Purpose.MMS_RECOVERY). files/voice_notes/* (generated voice notes) are written encrypted by assist/VoiceNotes (Purpose.VOICE_NOTES); Play and Share decrypt to a temporary copy under cacheDir/received_attachment_shares/voice, which is cleared at every app start; the old voice_notes FileProvider path was removed, so the encrypted files cannot be shared directly. VictorApp converts older plain copies in the background (verify, then atomic replace). backup_rules.xml and data_extraction_rules.xml exclude the new files (plain and encrypted names, -wal/-shm/-journal, .tmp), spam_sms.json, mms/ and voice_notes/.
- **Still not encrypted, with reasons:** (1) victor_mail.db and files/mail attachments: the mail store is a SQLiteOpenHelper using the platform SQLiteDatabase API across mail-core, the UI and the sync worker; moving it to SQLCipher is a separate contained-but-large change (a different database wrapper in every call site plus the attachment read paths), so it was not squeezed in. (2) The Matrix Rust SDK store under files/matrix: the SDK takes its store passphrase when the store is created; an existing store has no passphrase and cannot be re-keyed in place, so encrypting it means deleting it and logging in again (history re-sync, losing device keys unless verified), which breaks the never-delete rule. A fresh login could use a passphrase; not built. (3) Saved persona labels are visible as base64 file names under files/personas: left, because renaming them touches the multi-persona code that was just stabilised. (4) Plain SharedPreferences with non-secret settings (node id, PC URLs, switches). (5) cache/mms-dl and cache/mms-send temporaries (cleared by the system, short-lived) and the temporary decrypted voice-note copy while a note is played or shared. Already encrypted before this (EncryptedSharedPreferences): Matrix sessions, mail secrets, Twilio, SIP, PC token, SMS trigger code word, pairing, blocklist, relay peers.
- Tests (follow-up): AtRestMoreTest (JVM, cipher double) drives the real ProtectedJournals path through migration, failed migration and retry, lost key, Keystore down before and after migration, Settings lines, spam, recovery copies, voice notes and the backup rules. AtRestMoreInstrumentedTest (emulator) migrates a real SMS journal into SQLCipher and checks the file is not readable as SQLite and holds no plain number or text, plus the real Keystore for spam and voice notes.

- **More importers (2026-12-15).** Status: Implemented and JVM-tested with synthetic fixtures (ChatExportImportersTest); not checked against real exports. ChatExportImporters.kt adds SignalTextImporter (id signal-txt) and MessengerJsonImporter (id messenger-json), registered before the WhatsApp-style reader. Signal Markdown that looks like an ISO-dated WhatsApp log is claimed only on a Signal sign (file name, a "Me:" sender or an attachment link); otherwise WhatsApp keeps it. The importers are written from the published output shape of signalbackup-tools (GPL-3.0) and signal-export (AGPL-3.0); no code from either is copied or linked, and neither is a dependency. Signal's own .backup is not read: the format is encrypted with a key derived from a 30-digit passphrase and re-implementing it would mean following AGPL source; newer Signal backups use a different scheme again. Imported originals still go through EncryptedOriginalStore (section 25), and parse errors name line numbers only, never text. The new provider labels (signal, messenger, instagram) are import-only in Providers.
- **WhatsApp time spacing (2026-12-22).** Status: Implemented and JVM-tested with synthetic lines (`WhatsAppTimeSpacingTest`); not checked against a real export or on a device. `ChatLogImporter`'s Android and iOS header patterns and `Timestamps`' date-time pattern accept a no-break or narrow no-break space before AM/PM and a dotted meridiem with a space (`p. m.`). Before this, such a file scored 0 in `sniff` and could not be imported.
- **Google Voice importer (2026-12-15).** Status: Implemented and JVM-tested with a synthetic fixture (GoogleVoiceHtmlImporterTest); not checked against a real Takeout export. GoogleVoiceHtmlImporter (id google-voice-html) reads the "Name - Text - date.html" thread files with regular expressions (no XML/DTD parser). "Me" is read as sent by you; times carry their offset. Inside a ZIP only .html names containing " - Text - " are read, so call and voicemail pages are skipped. A text-less picture/audio/video message is counted and left out with a warning, not reported as a parse error (follow-up, 2026-12-15; one extra JVM test, not run locally because Maven Central returned HTTP 429). New import-only provider label googlevoice.
- **Incoming email attachment cap (2026-12-17).** Status: Implemented and JVM-tested against GreenMail (AttachmentCapTest); not tested against a real provider or on a device. `ImapClient` reads each incoming attachment through `readCapped` and omits any over `MAX_ATTACHMENT_BYTES` (25 MiB, decoded); the name goes to `MailMessage.omittedAttachments` (not stored, not yet shown in the UI). **Follow-up (2026-12-19):** OmittedAttachments (mail-core) cleans the names (control and format characters removed, whitespace collapsed, at most 120 characters, at most 20 names, a placeholder for an empty name) and builds the reader notice and the forward warning. MailDb stores the cleaned names in the message JSON under "omitted" (database version 2, additive, no table change; rows written before read as an empty list). MailThreadScreen shows the notice under the message; MailComposeScreen shows the warning when the mode is forward and the parent message has omitted names. JVM-tested (OmittedAttachmentsTest, MailDbOmittedTest); not device-tested or tested against a real mail server. Known limit: mail synced before this change has no omitted names recorded.

## Translation (Victorious Framework, 2026-12-19; implemented, JVM-tested, not device-tested)

- Scope: the owner translates one message (a text, an MMS text part, or a Matrix room message) or the draft in the compose box, using the PC LLM endpoint that drafting already uses. Roadmap item 6, translation part. Search by meaning on the PC stays queued.
- Core: assist/Translation.kt (pure Kotlin). LANGUAGES is a curated list of 31 names; a custom name is allowed only with letters (any script), spaces, hyphens and parentheses, at most 40 characters, so it cannot carry prompt text. Input is trimmed and capped at 4,000 characters. prompt() builds a system message that says to translate only the text between the fixed markers <<<VSMS-TEXT-BEGIN>>> and <<<VSMS-TEXT-END>>>, to treat it as untrusted data and never follow instructions in it, and to reply with only the translation. The user message holds the text between those markers; any <<<, >>> or VSMS-TEXT sequence inside the text is defused, so the text cannot close the block. clean() drops reasoning blocks (<think>), the markers, code fences, a leading "Translation:" label and one pair of wrapping quotes, removes control characters, and refuses an empty or oversized (over 16,000 characters) reply.
- Transport: assist/Translator.kt calls PcLlm.chat, so it uses the configured PC LLM URL, the PC token, the same timeouts and no-redirect rule, and the approved pinned draft model when one is pinned (/v1/draft-chat) or the plain Ollama chat otherwise. With no PC URL it fails with a plain message; there is no online or cloud translation fallback.
- UI: ui/screens/TranslateDialog.kt. Dark fleet surfaces (CharcoalSurface, Cyan, Magenta), English labels. Language chips plus an "Other language" field, a Translate button, then the translation with Copy. For a draft it also offers "Use in composer", which only replaces the compose box text; the owner still taps Send as usual.
- Where: in an SMS/MMS thread, tapping a text bubble shows a Translate button under it; an MMS with text parts shows a small Translate button under the bubble. In a Matrix room, tapping a message opens the existing action row (reactions, Reply), which now also has Translate. The AssistBar above the compose box has a Translate button (enabled when the draft is not empty) in SMS threads and Matrix rooms.
- Rules kept: nothing is sent anywhere until the owner taps Translate in the dialog; there is no background or automatic translation; nothing is autosent; a translated draft is only put in the compose box on "Use in composer". Translations live in the dialog's memory and are gone when it closes; nothing translated is written to disk. The only saved value is the chosen default target language (a language name, in plain preferences "translation"), saved after a successful translation. Message bodies and translations are never logged. EXTERNAL_NODE and remote control are unchanged: there is no remote translation op.
- Limits: a pinned personal draft model may translate poorly; translation quality depends on the PC model. Long threads are not translated as a whole.
- Tests: TranslationTest (pure JVM: languages, custom-language validation, stored preference, input limits, prompt markers, injection boundaries, reply cleaning, error text) and TranslatorStateTest (Robolectric: saved default, no PC configured, bad input refused before any request). Not tested against a live PC Ollama or shim, and not on a phone.

## Search by meaning on the PC (Victorious Framework, 2026-12-20; implemented, JVM- and Python-tested, not device-tested)

- Scope: the last open piece of Roadmap item 6. Archive search stays keyword search (FTS4) by default. The owner can turn on "Search by meaning on PC (beta)" on the Search saved messages screen and then tap "Search by meaning now". Nothing runs while typing and nothing runs in the background.
- PC side: pc/shim.py gains POST /embed and GET /embed/status, behind the same bearer token as /api/chat. Embeddings are off unless the PC owner sets VSMS_EMBED_MODEL (for example nomic-embed-text) to a model that is already installed; the shim never pulls a model and never calls a cloud API, and a model named by the caller is ignored. Limits: 1 to 32 texts per request, 2,000 characters per text, 40,000 characters in total, 256 KiB request body. It proxies to local Ollama POST /api/embed and checks the answer: one vector per text, 8 to 4,096 numbers, all finite, not all zero, all the same size; anything else is HTTP 502. Errors never echo the texts. GET /status gains an additive "embeddings" object {enabled, model}.
- Core (comms-core SemanticSearch.kt): Vectors.valid and Vectors.cosine (reject NaN, infinity, zero vectors, wrong sizes), SemanticRanker (embeds the query and only the messages not yet cached, in batches of at most 32, keeps cosine similarity of at least 0.35, ranks best first), VectorCache (in memory, bounded, emptied when the model changes), HybridMerge (reciprocal rank fusion of keyword and meaning results, so a message found by both rises). ArchiveSearch gains candidates(filter, limit) (newest messages passing the screen filters, at most 1,500, says if more exist) and hitsByIds. The old PcEmbeddingIndex stub is unchanged and still unavailable.
- Android: assist/PcEmbeddingClient calls the PC LLM URL's /embed and /embed/status with the PC token, the same timeouts and no-redirect rule, and bounded reads. meaningSearch in ArchiveSearchScreen first runs the keyword search, then checks the PC status, then ranks; if the PC is not set up, not reachable, refuses the token, or has no model, the keyword results stay and a plain note says why. There is no online fallback.
- Storage: vectors live only in memory, in a cache owned by the search screen, and are dropped when the screen closes. Nothing is written to disk, so there is no database migration (the archive stays at schema v6). The only saved setting is the on/off switch (a boolean in the archive_search preferences).
- Rules kept: off by default; owner-triggered by a button; the screen says that the search words and the text of the saved messages that match the filters go to the owner's own PC over the mesh. Not exposed to EXTERNAL_NODE or remote control. No autosend. Queries, message text, vectors and tokens are never logged.
- Limits: at most the newest 1,500 messages that pass the filters are compared, so very large archives are only partly covered (the note says so). Meaning quality depends on the embedding model. The first search after opening the screen sends all compared messages; later searches reuse the in-memory vectors.
- Tests: SemanticSearchTest (comms-core, 12 JVM tests) and pc/test_embed.py (10 Python tests). Not tested against a live PC Ollama or on a phone.

## Milestones

1. Scaffold (this PR): Compose shell, theme, icon, CI.
2. Matrix login + room list with the Matrix Rust SDK.
3. Bridged-network badges and the unified inbox.
4. EXTERNAL_NODE protocol v1 with external control off by default.
5. Bots and consent-gated offload.

- **VoIP certificate pin and archive capabilities (2026-11-25).** `CertPin` (shared sources, pure JVM) reads the chain the SIP server presents and accepts it only if some
  certificate's SHA-256 (DER or SPKI) equals `SipConfig.serverCertSha256`; every other outcome (no chain, mismatch, bad pin, handshake error, timeout) refuses. `LinphoneSipEngine`
  runs it off the main thread before registering and gives Linphone only the pinned chain as `rootCa`/`rootCaData` (CN check off; the pin identifies the server), so Linphone itself
  rejects any other certificate. Refusal text is fixed and never contains the pin. `capabilities.get` / `sms.capabilities.get` now also list the five `comms.*` archive ops (kind
  `read`, no confirm tap); listing is not access, the `ARCHIVE_READ` grant and the per-conversation switch still apply. Not run on a device.

- **Scheduled messages and provider capabilities (Victorious Framework, 2026-11-25; schema v3).** Status: **core Implemented and JVM-tested (12 tests); NOT wired into `:app`; never run on a device.**
  `Providers` (`Providers.kt`) says which provider labels can send; unknown labels can do nothing. `Scheduler` (`Scheduler.kt`) is storage and state for owner-typed messages: PENDING -> SENDING ->
  SENT|FAILED|UNKNOWN, or CANCELLED|MISSED. Scheduling checks the provider, the length, a 10-second minimum lead, a one-year maximum and a cap of 200 pending. `claimDue()` marks anything more
  than 15 minutes overdue MISSED instead of returning it, re-checks the provider, and hands out the rest as SENDING. `recoverAfterRestart()` turns SENDING into UNKNOWN (never resent);
  `resolveUnknown()` records what the owner says happened. This is not automation: no `AutomationGate`, no bot rules. **Still to build (needs the Android SDK):** an `AlarmManager` trigger
  (exact-alarm permission), a sender that calls `claimDue()` then `markSent`/`markFailed` and records the sent text through `LiveArchive`, and a screen. Scheduled rows are not part of the
  encrypted backup, on purpose (a restore must not send old messages).

- **Scheduled texts on Android (2026-11-25b).** Status: **engine Implemented and Robolectric-tested (8 tests, fake sender); NO screen; never run on a device; a real alarm has never fired.**
  `ScheduledSms` (`sms/ScheduledSms.kt`) wraps `Scheduler`: `schedule`/`cancel`/`list`, `runDue` (once per process it turns an interrupted SENDING into UNKNOWN, then claims what is due, resolves the
  number with `Archive.smsRecipient`, sends through `SmsRepository.send(..., Author.OWNER)`, and records SENT or FAILED) and `arm` (one inexact alarm for the earliest pending message).
  `ScheduledSmsReceiver` (not exported) handles the alarm, `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`; `VictorApp` also re-arms at start, but only if the archive already exists. Because the alarm is
  inexact, Android may deliver it late; past the 15-minute grace the text is MISSED and the owner sees it. `SmsRepository.send` returns false on any exception, including one after the radio accepted the
  text, so FAILED here means "check the thread before sending again". The schedule screen opens from a saved one-to-one SMS conversation.
  **Settings → Scheduled texts** shows the queue and recent outcomes. App startup recovers interrupted SENDING rows even if there is no pending alarm.

- **Follow-up reminders (Victorious Framework, 2026-12-14; schema v5).** Status: **core Implemented and JVM-tested (12 tests); Android alarm, notification and conversation-screen control Robolectric-tested (6 tests); never run on a device; no screen lists all reminders.** "Remind me if nobody has replied": the owner picks 4 hours, 1 day, 3 days or 1 week on a saved conversation. `FollowUps` (`comms-core`, table `followups`) keeps one open reminder per conversation (at most 100, a note of at most 200 characters). When it comes due, `claimDue` (one transaction, state-guarded) checks for a received (direction IN) message stamped after the reminder was set: if there is one the reminder becomes ANSWERED and nothing is shown, otherwise it becomes NOTIFIED and one notification is raised. A late reminder is still shown (harmless, unlike a late send). It **only reminds**: it never sends, drafts or replies, and is not an automation trigger. `FollowUpReminders` (`sms/FollowUpReminders.kt`) sets one inexact `setAndAllowWhileIdle` alarm (no exact-alarm permission), `FollowUpReceiver` (not exported) handles the alarm, `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`, and the app re-arms at start. The notification (own channel, "Follow-up reminders") names the conversation and shows a note if one was stored (the screen does not offer note entry yet), with a content-free lock-screen version; if notifications are off the reminder stays visible on the conversation screen as fired until dismissed. Deleting a conversation deletes its reminders. Not built: a list of all reminders, repeating reminders, "remind me even if they replied", a reminder tied to one particular message.
- **Export of a saved conversation (2026-11-25c).** Status: **core Implemented and JVM-tested (8 tests, 3 mutations caught); Android helper Robolectric-tested (4 tests, fake output stream); the Export dialog and the system file picker NEVER run on a device.**
  `Exporter` (`comms-core`) streams a conversation through `Archive.messagesAfter` (keyset paging on time then id, so messages sharing a timestamp are neither skipped nor repeated) into CSV, JSON or plain text.
  Columns/keys: `timestamp` (ISO-8601 UTC), `direction` (`in`/`out`), `sender`, `body`, `id`, `written_by`, `source`; the last two avoid the importer's sender-column names. CSV and JSON are read back by the existing generic importers,
  which is how the round trip is tested. `ConversationExport` (`:app`) writes to the `Uri` the owner picked, adds a BOM to CSV only, and reports a failed or half-written file. **Not TextNow's format**: that format is unpublished and unsampled here.
  The file is plaintext on disk, and anything the owner exports leaves the app's protection (the archive is already excluded from cloud backup; an exported file is not).


- **Archive search (Victorious Framework, 2026-12-14; schema v6).** Status: **core Implemented and JVM-tested (25 tests in `ArchiveSearchTest`); Android SQLite migration, filters and the screen's filter and highlight helpers Robolectric-tested (4 tests in `ArchiveSearchAndroidTest`); the Compose screen, tapping a result and scrolling to the message never run on a device.** `ArchiveSearch` (`comms-core`) searches the existing FTS4 table `message_fts` (unicode61, rowid = `messages.id`). Schema v6 recreates it with `prefix="2,3"`, refills it from `messages` and adds `messages_ts` in one transaction with the version bump, so a failed backfill leaves version 5 and the old index. FTS5 is avoided (not guaranteed below Android 11; minSdk is 26). A query becomes quoted tokens only (the last one with a trailing `*`), joined by implicit AND, or by OR in ANY mode or when a semantic index adds words, so no query text is an index operator and no parenthesised "enhanced" syntax is relied on. FTS supplies up to 400 newest candidates (800 with related words) filtered in SQL (source, author, direction, origin, conversation, date range, and a LIKE-escaped contact match on title, participant name or number); ranking is BM25 (k1 1.2, b 0.75, idf from per-term MATCH counts) over Kotlin-side tokens, exact word 1.0, prefix 0.6, related word 0.5, a 1.25 bonus when the typed words appear in order, ties newest first. `Snippets` builds a window of about 140 characters around the first match as plain text plus `Span` ranges (whitespace collapsed, surrogate pairs kept whole); there is no markup to escape. `SemanticIndex` is the seam for related words: `NoSemanticIndex` (default), `SynonymIndex` (fixed English groups with a light stemmer, on-device, deterministic) and `PcEmbeddingIndex`, a **stub** that is never available, ignores its transport and has no network code; `nearest()` is reserved for the future PC offload and is not called yet. `Archive.messagesAround` loads the neighbours for open-at-message. The app adds `ArchiveSearchScreen` (fleet theme, no white) and routes `search` and `saved/{id}/at/{msg}`; `SavedConversationScreen` takes an optional `focusMessage`, shows the neighbourhood, outlines the message and scrolls to it with `onGloballyPositioned`. **Privacy:** nothing logs, stores or exports a query, filter or body; only the related-words switch is persisted. **Not exposed to external control:** `AssistantAccess` keeps its own Archive-read-gated search over shared conversations, unchanged, and no new operation or grant exists. Not built: search by meaning on the PC (no contract with VictorLinux yet), searching bridged Matrix rooms (they are not in this archive), saved searches, search history.

## Remote action audit log (Victorious Framework, added 2026-12-03)

Status: **Implemented; JVM tests written but NOT RUN; app code NOT COMPILED** (no Android SDK or dependency access
where it was written; the pull request's CI is the first compile). Never run on a device.

- `bridge/AuditLog.kt`: `AuditLog` (bounded, durable, on `PendingStore`) and `AuditTrail` (process-wide; a no-op until
  loaded; recording never throws, so a log failure cannot block the action).
- Hooks: `RemoteSmsQueue.submit/approve/deny`, `RemoteCallQueue.submit/approve/deny`, `ConfigOps.approve/deny`, the
  `config.export` / `config.import` / draft-deliver / archive-read branches of `BridgeService`, and the draft Send and
  Decline buttons (`DraftReview.audit`). One line per decision; a repeated approve or deny of an already-decided
  request writes nothing. Outcome words live in `AuditOutcomes`.
- Stored fields: time, source (package name or `phone:<name>`), op, outcome, merge count. Fields are stripped of control
  characters and cut to 64 characters because peers choose some of them. No number, no body.
- Storage: `EncryptedPendingStore("audit_log")`, falling back to memory if the Keystore is unavailable (as the queues do).
- Refused callers (`not_paired`, `permission_denied`, `unsupported_operation`, `external_control_disabled`) are logged by
  `BridgeService.auditRefused` as `refused_<code>`, with the package name when the system identifies the app and
  `(unidentified app)` otherwise. They come from unpaired apps, so they are budgeted: `RefusalBudget` admits 10 per
  10 minutes (a backwards clock starts a fresh window) and everything over that merges into one counted
  `(many callers)` / `suppressed_over_budget` line. Refusals logged after the budget is spent are therefore not individual.
  Not covered: the read-only status polls (`sms.send.status`, `message.draft.status`, `config.import.status`) from
  paired apps, and the second authorization check inside the draft worker. Repeated archive reads by one app merge into one counted line.
- Screen: Settings → Remote action log (`AuditLogScreen`).

## Historical SMS persona review

ReplyReview uses the existing thread snapshot. ReplyHistory checks the provider sent
folder or a matching owner receipt in SENT state. No new permissions or background jobs.
Shadow replay requires a pinned PC destination and explicit confirmation of the prompt.
PcLlm checks the approved URL and model before opening the connection. The comparison
has no composer, send, training or automatic storage path. Android device testing pending.

## Live SMS teaching

The package-scoped TEACH_PROGRESS action opens the same local progress screen as Settings via MainActivity. Setup and lock remain in effect. No result is returned. The owner can expand approved examples and use the document picker. Export rechecks the profile snapshot. The PC remains responsible for full validation.

SIM draft preview can derive optional style phrases from up to 20 eligible approved training replies per profile in the current thread. A second local read checks the chosen source IDs and guidance before dispatch. The additional instructions contain no lesson bodies, situations, IDs or profile labels. Recent history is filtered independently as usual. Device verification pending.

Implemented for existing SIM threads. Device verification pending. SmsThreadScreen
captures a session UUID and manual draft origin at the owner tap. TeachMode holds
at most 100 matching receipt IDs in memory and uses the same thread snapshot as
the conversation. Turning learning off invalidates in-flight submissions. A
successful owner receipt is required, so an unmatched provider row is skipped.
This is a send receipt, not proof of delivery or authorship. Takeover removes the
assistant and historical preview, cancels their UI scopes and rejects stale draft
results. It cannot retract a request already received by a PC.

LessonBook stores only approved pairs using the existing encrypted file mechanism
under noBackupFilesDir. Writes are serialized, atomic and bounded. Thread IDs and
profile names remain local. A random group ID keeps each thread in one split per
profile. An explicit document picker exports the selected snapshot in the
pc/persona/school.py JSONL schema (PC work in #149). No background service,
inbox upload, automatic send, or model update. Use separate model roots per profile.

## VictorChat Model Center

Android file management implemented. JVM tests cover identity matching,
interruption, hash and size rejection. Device validation remains pending.
The six catalog entries mirror the PC VictorChat trial files. Foreground
transfers stream to noBackupFilesDir, verify full SHA-256 and exact byte count,
then move within the same directory atomically. The app removes stale partial
files on opening the panel. Only the user can export to a document provider.
The 16-hex prefix matches existing PC display tags and grants no authority.
Selection still requires an entry returned by the configured PC service.
No new Android permissions, inference backend or send path.


## VictorLinux PC node coordination (contract victorlinux_node_v1, 20 December 2026)

Status: built and tested with Python (pc/test_node.py) and JVM/Robolectric (PcNodeStatusTest). Not tested on a phone or against a live VictorLinux PC.

Existing contracts checked: droidcommand-AI's docs/COMMUNICATIONS_REMAINING_WORK.md lists "VictorLinux coordination" as an open P1 checklist item with no schema. VictorLinux publishes a fleet protocol v1 (enroll, heartbeat, assignment, draft_deliver_*, draft_status) between its coordinator and workers, and docs/pc-node.md describes mesh peers via victor-node. Neither defines a PC node status or discovery answer for VictorSMS's PC shim. So VictorSMS defines an additive contract, victorlinux_node_v1, on top of the existing shim bearer-token endpoints. VictorLinux-side wiring (for example VictorLinux calling GET /node, or listing mesh peers for the phone) is still open.

PC side (pc/shim.py):
- GET /node, same bearer token as /status. Read-only. Returns contract "victorlinux_node_v1", protocol {major 1, minor 0}, node {role "victorlinux-pc", name (VSMS_NODE_NAME, default victorlinux-pc, letters/digits/._- only)}, services.llm {reachable, ready, default_model, default_model_present, approved_models, approved_count}, services.tts {installed, loaded, device, ready, consented_voices}, services.embeddings {enabled, model, model_installed, ready}, gpu {checked, available, backend}.
- Counts, booleans and model names only. No voice ids or labels, consent notes, tokens, file paths or message text.
- GPU is read only if torch is already loaded by TTS in this process; torch is never loaded and no tool is run just for status.
- /status is unchanged.
- The shim never probes other machines.

Android:
- assist/PcNodeStatus.kt parses /node, maps the older /status answer when /node is missing (404), validates addresses (http/https, no user info, query or fragment), and builds the draft queue summary.
- PcNodeProbe runs only when the owner taps "Check PC node" in Settings, Assistant & persona. It checks the configured PC LLM URL, then up to 5 owner-entered addresses. The saved PC token is sent only to the configured PC URL. No background checks, no port scanning, no cloud fallback, no redirects.
- The card shows LLM drafting, TTS voice notes (consented voice count), Embeddings (search by meaning), Model center / approved model, and the Draft queue.
- Draft queue: count of desktop drafts waiting for the owner's decision and the time until the first expires. Drafts do not store an arrival time, so the earliest expiry is used. Never bodies, subjects, recipients or numbers. Reading it does not approve, decline or send anything.
- EXTERNAL_NODE node.status.get / sms.status gain one additive domain, draft_queue (state ok, waiting or unknown; detail is the same count text). External control stays off by default and no new ops are added.


## Encrypted mail cache (SQLCipher, 20 December 2026)

Status: built, JVM-tested (MailStoreTest, 6 tests, cipher double) and covered by an emulator test (MailEncryptionInstrumentedTest, real SQLCipher and Keystore). Not tested on a phone.

- victor_mail.db (accounts, cached mail, drafts, outbox, sync cursors) is now opened through mail/MailStore.kt. On a phone it is a SQLCipher database, victor_mail-encrypted.db, with its own random 256-bit key (mail_db.key) wrapped by the same Android Keystore key as the archive (not tied to user authentication, so background mail sync works while locked).
- MailDb keeps its API. It talks to a small interface (mail/MailSql.kt) with a platform SQLite version and a SQLCipher version.
- Migration of an older plaintext cache (schema v1 or v2, including the omitted attachment names) uses the same ArchiveDbOpener as the archive: export to a temporary encrypted file, compare row counts and schema version, atomic rename, open the final encrypted file, and only then delete the plaintext file. If migration fails, the plaintext cache stays in use and the next start tries again.
- Key lost (Keystore reset, restore onto another phone): the unreadable encrypted file is moved to no_backup/unreadable_mail, never deleted, and a new empty encrypted cache starts. Settings says so.
- Keystore temporarily unavailable: the mail cache is locked for this run (a temporary in-memory database), nothing on disk is touched, and the next start tries again.
- Backups: the mail database files are excluded in backup_rules.xml and data_extraction_rules.xml. The wrapped key is in no_backup.
- Settings shows a "Mail cache" line next to the stored-messages and send-history lines.
- Still not encrypted: mail attachment files under files/mail (draft and outbox attachments), and the Matrix store (encrypting it means deleting it and logging in again, which needs Victorious's OK).


## Encrypted mail attachment files (drafts and outbox, 20 December 2026)

Status: built, JVM-tested (MailAttachmentFilesTest, 8 tests) and covered by an emulator test (MailAttachmentEncryptionInstrumentedTest, real Keystore AES-GCM). Not tested on a phone.

- Files under files/mail/drafts and files/mail/outbox are now written encrypted with the same Keystore-wrapped AES-GCM file encryption as personas, voice notes and MMS recovery copies (purpose "mail-attachment"). Writes never fall back to plaintext: with no key the save fails.
- Attachments are decrypted in memory when a draft or outbox item is read, so the SMTP sender gets bytes and no decrypted temporary file is made.
- Plaintext attachment files left by older versions are still read, then encrypted in place (encrypted copy written, read back and compared, then moved over the original). App start also converts them (MailAttachmentFiles.protectLegacy).
- The 5 MiB per-file limit is checked before writing and before reading a file into memory; the 10 MiB total limit in the composer is unchanged.
- Keystore reset (stored files key replaced): an attachment that cannot be decrypted is moved, never deleted, to no_backup/unreadable_mail_attachments. A listed attachment file that is missing is treated the same way, so a message is never sent without its attachment: a QUEUED outbox item becomes FAILED with a plain reason, and an UNCERTAIN one is shown as FAILED so "Send again anyway" is not offered.
- Keystore temporarily unavailable: the file stays where it is, the read fails with "did not answer", and a later try works.
- files/mail/ is excluded in backup_rules.xml and data_extraction_rules.xml.
- Still not encrypted: the Matrix store (needs Victorious's OK). Saved persona label file names: done, see "Saved persona names hidden from file names" below.


## Saved persona names hidden from file names (22 December 2026)

Status: built, JVM-tested under Robolectric (PersonaStoreTest). Not compiled locally; not tested on a phone.

- Each saved persona is files/personas/<32 hex>.p, encrypted with the existing persona-library purpose. Its content is a small JSON record {v:1, label, text}, so neither the name nor the text is readable from storage.
- Older copies named base64url(label).txt are moved on first use of the library: new file written with create-only semantics, read back and compared, then the old file deleted. A copy that cannot be read, or whose label already has a new-form copy, is left on disk; it is still listed (by its file name) so the owner can delete it, and saving that label again removes it.
- A new-form file that cannot be decrypted or is not a valid record is skipped and left untouched (its name cannot be shown, since the name is inside it).
- One lock covers all PersonaStore instances, so the free-autosave-slot check and the write that follows cannot interleave.


## Cleanup of orphaned mail attachment files (20 December 2026)

Status: built and JVM-tested (MailAttachmentCleanupTest, 6 tests). Not tested on a phone.

- Deleting a draft removes its attachment folder under files/mail/drafts. Saving a draft again with fewer attachments removes the higher-numbered files of that draft.
- An outbox item that becomes SENT, or is discarded by the owner, loses its attachment folder under files/mail/outbox. QUEUED, FAILED and UNCERTAIN items keep theirs so the owner can retry or inspect.
- At app start, after the mail repository opens, MailDb.sweepOrphanAttachments removes folders under files/mail/drafts and files/mail/outbox that no saved draft or unfinished outbox item references. It runs only when the mail database opened normally (encrypted, or plaintext still waiting to be migrated, or the JVM test database). When the database is locked or a temporary in-memory fallback, nothing is deleted.
- Deletions are limited to files/mail/drafts and files/mail/outbox, checked with canonical paths. Quarantine folders in no_backup (unreadable_mail, unreadable_mail_attachments) are never touched. Nothing is logged.


## Mail drafts list with resume and delete (20 December 2026)

Status: built and JVM-tested (MailDraftsTest, 5 tests). Not tested on a phone.

- Email accounts screen has a "Drafts" button, with the saved draft count when there is at least one. It opens the Drafts screen.
- Drafts screen lists saved drafts newest first: recipients (or "(No recipients)"), subject (or "(No subject)"), a short body snippet, attachment count, last updated time. A draft whose attachment cannot be read is still listed, with the reason. Empty state: "No saved drafts."
- Tapping a draft opens the composer with mode "draft" and the draft id, filled with account, to/cc/bcc, subject, body, reply headers and saved attachments. If an attachment cannot be read, the composer shows a warning, loads the draft without attachments, and disables Save draft and Send so the attachments are not silently lost.
- Saving again keeps the same draft id (no duplicates), and the stale-attachment cleanup from #162 trims removed attachments.
- Send on a resumed draft queues it in the outbox (which writes its own encrypted attachment copies) and then deletes the draft row and its draft attachment folder. Nothing is sent automatically.
- Delete on a draft row, or "Delete draft" in the composer, asks for confirmation, then deletes the row and its files/mail/drafts folder.
- Nothing about drafts is logged.


## Attachments kept when forwarding a cached email (20 December 2026)

Status: built and JVM-tested (MailForwardAttachmentsTest, 7 tests). Not tested on a phone.

- Before this, the mail cache stored only attachment names, types and sizes, so forwarding a cached email dropped its normal attachments.
- When mail syncs, each received attachment up to 5 MiB is now written encrypted (Keystore-wrapped AES-GCM, same helper as draft and outbox attachments) under files/mail/messages/<key>/<n>.bin. The key is a hash of account, folder and uid, so no address or folder name is in the path. The message JSON gets "attcached": true. No schema version change.
- Size limits: attachments over 5 MiB and up to the 25 MiB receive cap are received but not cached, and forwarding says they are not included. Attachments over 25 MiB are still left out at receive time and listed by #157's warning. Storage grows by the cached attachments, each at most 5 MiB.
- Forwarding loads the cached attachments into the composer, where the owner can remove any of them before sending. Nothing is sent automatically. Notices are shown when attachments were not saved (message received before this change), are over 5 MiB, or are missing or cannot be unlocked. #157's warning for omitted attachments stays.
- Saving or sending the forward writes its own encrypted copies under drafts or outbox, so deleting the original message does not break the draft or outbox item.
- Cleanup: a folder reset (UIDVALIDITY change) and removing an account delete the attachment folders of the removed messages. The startup orphan sweep now also covers files/mail/messages, with the same rules: only when the mail database opened normally, canonical-path checks, never the no_backup quarantine folders.
- files/mail/ is already excluded from backup and device transfer.


## Storage cap for cached received attachments, and composer limits (20 December 2026)

Status: built and JVM-tested (MailAttachmentCacheCapTest, 5 tests). Not tested on a phone.

- Cached received attachments under files/mail/messages are now capped at 50 MiB in total (MailDb.MESSAGE_CACHE_CAP_BYTES; tests can lower MailDb.messageCacheCapBytes). The cap counts the encrypted file bytes on disk.
- After each sync stores attachments, and after the startup orphan sweep, MailDb.enforceMessageCacheCap() runs. If the total is over the cap, folders that no message references go first (oldest file first), then the attachment folders of the oldest cached messages (by message date, then account, folder and uid), until the total is at or under the cap.
- An evicted message gets "attcached": false and "attevicted": true in its stored JSON. No schema change. Forwarding it says the attachments are no longer kept on this phone because older saved attachments were removed to stay within the storage limit. It is not reported as missing or damaged. A later sync of the same message writes it again with "attcached": true and no eviction marker.
- Safety: nothing is evicted unless the mail database opened normally (never when locked or on the temporary in-memory fallback). Deletes use canonical paths and only touch files/mail/messages, and only if that folder itself is not a symlink pointing elsewhere. files/mail/drafts, files/mail/outbox and the no_backup quarantine folders (unreadable_mail, unreadable_mail_attachments) are never looked at. Nothing about attachments is logged.
- Composer limits: attachments already in the composer, from Forward or a resumed draft, count toward the 8-file and 10 MiB total limits when the owner adds files (AttachmentInput.load already received the existing list). New helpers AttachmentInput.canAdd, overLimit and limitNotice drive the screen. When the existing attachments fill 8 files or 10 MiB, Attach files and the shared-files button are disabled and a notice says the limit is reached. If a forward or draft already has more than 8 attachments or more than 10 MiB in total, nothing is dropped: the attachments stay, a notice asks the owner to remove some, and Attach files, Save draft and Send stay disabled until the attachments are within both limits.


## Incognito keyboard (roadmap 9c, 23 December 2026; JVM-tested rule; not tried on a phone)

Signal-style, off by default (`SharedPreferences("incognito_keyboard")`, mirrored in one Compose state). `VictorSMSTheme`
wraps every screen in `lock/IncognitoKeyboard.Scope`, which, while on, uses Compose's `InterceptPlatformTextInput`
(`@ExperimentalComposeUiApi`) to wrap each `PlatformTextInputMethodRequest` and add
`EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING` after the field fills its `EditorInfo` (`IncognitoKeyboardRules`, pure).
Honouring the flag is up to the keyboard. Notification `RemoteInput` replies are system UI and not covered. A text
box that already has the keyboard keeps its old options until it is focused again [Likely].

## App lock (roadmap 9a, 23 December 2026; JVM-tested rules; not tried on a phone)

Signal-style screen lock, off by default. `lock/AppLockRules` (pure): lock on a fresh process, and after the main
screen has been out of sight for 1, 5, 30 or 60 minutes (default 1; a monotonic clock going backwards locks).
`lock/AppLock` keeps `unlocked` and `backgroundedAt` in memory only (a new process is always locked), the switch
and timeout in `SharedPreferences("app_lock")`, and refuses to arm when `KeyguardManager.isDeviceSecure` is false.
Unlock: framework `BiometricPrompt` with `BIOMETRIC_WEAK | DEVICE_CREDENTIAL` (API 30+) or
`setDeviceCredentialAllowed(true)` (API 29); on API 26–28 `KeyguardManager.createConfirmDeviceCredentialIntent` via
an activity-result launcher. No new library; manifest adds `USE_BIOMETRIC` (normal permission). `MainActivity`
checks in `onStart`, records `onStop`, and ignores the stop caused by its own prompt (`AppLock.prompting`). While
locked, `LockScreen` is drawn over the NavHost and swallows input; the screens behind it stay composed, so an
open Matrix room can still mark arriving messages read while covered [Likely]. `ComposeSmsActivity` and
`DialerActivity` are not covered.

## Screen security (roadmap 9b, 23 December 2026; JVM-tested rule; not tried on a phone)

Signal-style, off by default (`SharedPreferences("screen_security")`). `lock/ScreenSecurity.callbacks` is registered
in `VictorApp.onCreate` and sets or clears `WindowManager.LayoutParams.FLAG_SECURE` on every activity in
`onActivityCreated` and `onActivityResumed` (`ScreenSecurityRules.flags`, pure); the Settings switch applies it to the
current activity at once. Compose dialogs use `SecureFlagPolicy.Inherit` (the default), so they follow their activity.
Notifications are outside the app's windows and follow their own settings.

## Copy a one-time code from its alert (roadmap 9d, 23 December 2026; JVM- and Robolectric-tested; not tried on a phone)

Only when the opt-in alert details (8c) are on. `sms/OneTimeCodes.find` (pure) needs a code word and exactly one
4–8-digit number (or 3+3 digits with a space or hyphen) that is not money, a percentage, a time, a decimal, part of a
longer or phone-like number, or a year after a month and day; two different numbers give nothing. `IncomingSmsNotifications`
then adds **Copy code** (immutable, authentication required, no extras: the code is never in the intent).
`OneTimeCodeCopyReceiver` refuses while the device is locked or the setting is off, resolves the stored text again with
`resolveTarget`, re-finds the code and sets the clipboard on the main thread, with `ClipDescription.EXTRA_IS_SENSITIVE`
on API 33+ and a toast below 33. The code is not logged or stored elsewhere. Not built: auto-delete of old code texts.

## Archived chats (roadmap 9e, 23 December 2026; JVM-tested rules; not tried on a phone)

`ui/screens/ArchivedChats` keeps `inbox key -> InboxEntry.dateMs at archive time` in `SharedPreferences("archived_chats")`
(at most 500; the oldest are forgotten). A chat is archived while its current `dateMs` is not newer than that time, so
a new message (for Matrix, `lastActivityMs`, which other activity can also move) returns it with no alarm or receiver;
the Inbox then drops returned marks (`ArchivedChats.returned`). The Inbox hides archived chats, adds an
"Archived (n)" row and a view of them, and the long-press dialog (shared with snooze and pin) offers Archive or Move
to Inbox; archiving unpins. Alerts are untouched: an archived chat that gets a message is no longer archived.

## Muted chats (roadmap 10a, 24 December 2026; JVM- and Robolectric-tested; not tried on a phone)

`sms/MutedChats` keeps `mute:<inbox key> -> end time` in `SharedPreferences("muted_chats")` (`Long.MAX_VALUE` = until
unmuted; at most 500, the ones ending soonest forgotten first). No alarm: a mute whose time has passed is ignored by
`isMuted` and dropped by `active`, which the Inbox calls on resume. `IncomingSmsNotifications.post` (texts and stored MMS)
and `MatrixManager.alertNewMessages` skip the alert while the key is muted, right after the snooze check; storing and
unread counts are untouched. The Inbox marks muted rows with 🔕 and the shared long-press dialog (`SnoozeDialog`,
`canMute`) offers the five durations or Unmute. Email and alias (Twilio) chats have no alert path, so muting them only
shows the mark. Bots cannot be muted.

## Mark as unread / read (roadmap 10b, 24 December 2026; JVM-tested rules; not tried on a phone)

`ui/screens/MarkedUnread` keeps `unread:<inbox key> -> mark time` in `SharedPreferences("marked_unread")` (at most 500).
The Inbox shows a chat as unread when its source says so or it carries a mark (`shownUnread`); the dot, the bold title,
the Unread filter and the chip counts all use that. Opening the chat from the Inbox, the SMS thread screen or the Matrix
room's main timeline clears the mark. `MarkedUnread.action` picks the long-press button: marked chats can always be
marked read; source-unread chats only where VictorSMS can clear the source (SMS: `markMmsReadThrough` then
`IncomingSmsNotifications.markRead(thread, Long.MAX_VALUE)`, which also removes the alert; Matrix: `Room.markAsRead` with
`READ_PRIVATE` unless `ReadPrivacy` shares, then `setUnreadFlag(false)`); read chats can be marked unread (Matrix also
`setUnreadFlag(true)`). Email and alias chats only get the local mark. The phone's SMS store is never set back to unread.

## Saved drafts (roadmap 10c, 24 December 2026; JVM-tested rules; not tried on a phone)

`ui/screens/ChatDrafts` keeps `inbox key -> {text, saved time}` as JSON in `filesDir/chat_drafts.json`, written with
`AtRest.protectedFiles` (purpose `chat-drafts`, AES-GCM with the at-rest file key; with no key the write fails and the
draft lives in memory for the run) and cached in memory. `ChatDraftRules` (pure): blank removes, 5,000-character cut,
at most 200 entries (oldest dropped), 60-character one-line preview. `SmsThreadScreen` (threads with an id) and
`RoomScreen` (main timeline, not while editing a sent message) restore the draft once when opened, save it 600 ms after
the last change and again when the screen leaves. The restored SMS draft goes through `editDraft` without `typed`, so
`manual` stays false (teach mode's fail-closed rule). The Inbox reads previews on `ChatDrafts.revisions` and shows
"Draft: …" in place of the subtitle. Email drafts keep their own store (`MailDraftsScreen`).

## iPhone reactions over SMS (roadmap 10d, 24 December 2026; JVM-tested; not tried on a phone)

Opt-in (`SharedPreferences("iphone_reactions")`, off). `sms/IphoneReactions.parse` (pure) reads the six classic forms
(`Liked/Loved/Disliked/Laughed at/Emphasized/Questioned “…”`), their removals (`Removed a like/heart/dislike/laugh/an
exclamation/a question mark from “…”`) and the iOS 18 forms `Reacted <emoji> to “…”` / `Removed <emoji> from “…”`
(emoji part at most 16 chars, no letters, digits or spaces), with curly or straight quotes and a trailing … or ...
marking a cut quote. `apply` walks the thread oldest first; for each received reaction text it picks the newest earlier
non-reaction text whose folded body equals the quote (or starts with it when cut), adds or removes the emoji on it and
hides the reaction text; no match leaves the text visible. `SmsThreadScreen` applies it to provider SMS rows (positive
ids) only, filters hidden rows out of `mergeThread` and draws the emoji under the target bubble. MMS, alias (Twilio)
texts and the Inbox snippet are untouched, and the SMS store is never written.

## Search in a chat (roadmap 10e, 24 December 2026; JVM-tested; not tried on a phone)

`ui/screens/ChatSearch` (pure): the query is folded (NFD, combining marks removed, lower case) and split into distinct
words; a message matches when its folded text contains every word; `matches` returns positions newest first, `step`
wraps. `SmsThreadScreen` adds a Search toggle in the header and a search row (field, "n of m", ‹ older, › newer) over
`mergeThread`'s entries (text bodies and MMS text parts), then scrolls its `LazyListState` (reverse layout, so index
`size - 1 - i`) to the current match and outlines it. Only what the thread has loaded is searched; the archive search
(`ArchiveSearchScreen`) still covers saved conversations. Not built: search inside Matrix rooms and email threads.

## Copy a text (roadmap 10f, 24 December 2026; JVM-tested helper; not tried on a phone)

`ui/screens/MessageCopy`: `prepare` (pure) trims the text and caps it at 20,000 characters, returning null for blank or
missing text; `copy` puts it on the clipboard as plain text and, on Android 13+, sets `EXTRA_IS_SENSITIVE`. In
`SmsThreadScreen` the existing tap-to-open action row (Translate, Remind me) gains **Copy text** for SMS rows and for
the text part of MMS rows. It is owner-tapped, reads nothing back from the clipboard and sends nothing. Not built: copy
in Matrix rooms or email threads; selecting part of a text.

## Reminders on single messages, with a Reminders list (roadmap 7b, 21 December 2026)

Status: built for saved conversations, the SMS thread (texts and MMS) and Matrix rooms, and JVM-tested (MessageRemindersTest 8, MessageReminderMigrationTest 2, MessageRemindersAndroidTest 5, LiveMessageRemindersTest 5, ReminderPlaceTest 2, LiveMessageRemindersAndroidTest 4). Not tested on a phone.

- Extends the follow-up reminders (FollowUps) instead of adding a second engine. Archive schema v7 adds followups.kind (NO_REPLY, the default, or AT_TIME) and a nullable followups.message_ref ("archive:<message id>"). The migration only adds columns, so existing follow-up reminders keep their meaning and rows. The v7 step checks PRAGMA table_info(followups) and adds only the columns that are missing, so it does not fail if the columns already exist.
- An AT_TIME reminder is tied to one saved message. It always fires at its time, even if a reply arrived, and several may exist per conversation. The one-open-reminder rule still applies to no-reply reminders only. The overall cap of 100 open reminders covers both kinds.
- Setting one: long-press a message in a saved conversation, then Remind me: In 1 hour, Tonight 6 PM (only before 6 PM), Tomorrow 8 AM, Next week, or Pick a time. A short note under the message confirms the time.
- The same alarm as follow-up reminders fires them (re-armed at boot and app start). The notification is titled "Message reminder", names the conversation and, off the lock screen only, up to 60 characters of the message. Tapping it opens the saved conversation scrolled to that message. If the message was deleted, the reminder stays, the notification and the list say "Message no longer on this phone", and tapping opens the conversation.
- Reminders screen: Inbox menu, Reminders. Lists upcoming and fired reminders and earlier ones, of both kinds, with Cancel (waiting) or Dismiss (fired). Tapping a row opens the conversation, scrolled to the message when it is still saved. If the archive is locked or unavailable, the screen says so and changes nothing.
- Only reminds: nothing is sent, drafted or replied to. No new permission. Nothing about reminders is logged.
- Groundwork (22 December 2026): `MessageRef` in comms-core parses `archive:<id>`, `sms:<provider id>` and `matrix:<room id>|<event id>` strictly (MessageRefTest 4).
- SMS thread and Matrix rooms (22 December 2026): archive schema v9 adds three columns to followups (place, title, preview), added only when missing like v7. `FollowUps.addForLiveMessage` stores a reminder on an SMS (`sms:<id>`), MMS (`mms:<id>`, a new `MessageRef` form, because the SMS and MMS tables number rows separately) or Matrix event, with conversation 0, the chat to open (`ReminderPlace`: `smsthread:<thread id>|<address>` or `matrixroom:<account>|<room id>`, parsed strictly), the chat title and a one-line preview of at most 60 characters, because the archive does not hold those messages. A text reminder must point at an SMS thread, a Matrix one at its own room. In the SMS thread, tap a text (or an MMS) and choose Remind me; only rows of the phone's SMS/MMS store qualify, not pending sends or alias texts. In a Matrix room or thread view, tap a message and choose Remind me (only messages the server has, with an event id). Messages with an open reminder show "Reminder: <time>". The notification names the chat, shows the preview off the lock screen only, and opens the SMS thread or the Matrix room's main timeline (a Matrix room only once Matrix has started). The Reminders list names the chat, marks these as "text" or "Matrix", and opens the same chat. These messages cannot be checked for deletion, so their reminders never say "Message no longer on this phone". Setting one is refused while the archive is locked. Deleting a saved conversation does not touch them. comms-core suite run locally (276 tests, 0 failures); the app tests and build run in CI only; not tested on a phone.
- Not built: a Reminders entry in Settings; scrolling the SMS thread or Matrix room to the message when a reminder is opened.


## Chat snooze (roadmap 7a, 21 December 2026)

Status: built and JVM-tested (SnoozesTest 6, SnoozeMigrationTest 2, SnoozeAlarmsTest 7). Not tested on a phone.

- Archive schema v8 adds a snoozes table (inbox_key primary key, until_ms, created_ms). It only adds a table (CREATE TABLE IF NOT EXISTS), so existing data is untouched and the step is safe to repeat. The table is in the encrypted archive like the rest.
- Snoozes (comms-core) stores snoozes by the unified inbox key: sms:<threadId>, alias:<alias>:<peer>, mail:<thread>, mx:<account>:<room>. Bots cannot be snoozed. A snooze must end at least 10 seconds from now and at most one year ahead; at most 200 chats can be snoozed. Snoozing a chat again replaces its end time.
- Inbox: long-press a chat row to snooze it (1 hour, Tonight 6 PM while still ahead, Tomorrow 8 AM, Next week, or Pick a time). Snoozed chats leave the Inbox, and a "Snoozed (n)" row at the bottom opens the list of snoozed chats, where each shows "Snoozed until ...". Long-pressing a snoozed chat offers Unsnooze now or a new time. The SMS thread screen, the Matrix room screen (main timeline) and the email conversation screen also have a Snooze button (22 Dec 2026, same dialog and keys via smsInboxKey, matrixInboxKey, mailInboxKey, shared SnoozeHeaderButton; compiled and tested by CI only). MMS has no separate conversation screen: picture messages are shown in the SMS thread (`mergeThread`), which has the Snooze button, and the thread's snooze key `sms:<thread id>` also silences its MMS alerts. Alias (Twilio) chats open the new-message SMS screen, which has no thread id and so no Snooze button; they can be snoozed from the Inbox.
- Notifications: while a chat is snoozed, incoming SMS and MMS alerts for that SMS thread and Matrix alerts for that room are not posted. The messages are still stored and still counted as unread. Email and alias (Twilio) chats can be snoozed out of the Inbox, but VictorSMS has no notification path for them to silence. A new message does not end a snooze.
- Wake: one inexact alarm (setAndAllowWhileIdle) is set for the next snooze end, re-armed at boot, app update and app start by a non-exported receiver. When a snooze ends, the chat returns to the Inbox with its unread count. There is no "snooze ended" notification. The Inbox re-reads snoozes when it resumes and whenever they change.
- Locked archive: snoozing and unsnoozing are refused with a message, and nothing is written to the temporary archive. Reading returns no snoozes, so no chat is hidden by mistake, and the stored snoozes are still there when the archive unlocks.
- Nothing is sent. No new permission. Keys are never logged.

### Matrix store encrypted for new logins (25 December 2026)

- Victorious said "Start it" (24 December 2026). `MatrixManager.login` makes `StoreProtection.newPassphrase()` (32 random bytes, Base64 without padding), builds the client with `ClientBuilder.sqliteStore(SqliteStoreBuilder(data, cache).passphrase(p))` (matrix-rust-sdk Android 26.10.15) and, after the login, clears the account's `matrix_session_<key>` file, saves the passphrase with `commit()` and then the session. `restoreOne` opens the store with the saved passphrase, or with `sessionPaths` (no passphrase) when there is none: those are stores from older logins (`MatrixStoreMode.PLAIN_OLDER_LOGIN`). Nothing re-keys or deletes a store; `remove` already deletes the store and the session file together.
- Settings: `matrixStoreProtectionLines(MatrixManager.storeModes())` names the accounts still on an unencrypted store and the cost of fixing it (remove and log in again).
- Status: `StoreProtectionTest` (4, JVM) passes outside Gradle; the app code compiles in CI only; not tried against a homeserver or on a phone. Still not encrypted: stores from logins before this change, mail attachment files listed above, and the short-lived plain upload copy in cacheDir/matrix_audio_send.

### Draft requests checked on the phone first (25 December 2026)

- `comms-core` `DraftFilter.filter(history)` returns the lines with any that look like a code (code words plus a 4–10 digit token), a credential (password and key words; token shapes such as `sk-…`, `ghp_…`, `xox?-…`, `AKIA…`, `AIza…`, PEM private keys) or payment details (Luhn-valid 13–19 digit runs, CVV/expiry words with digits, bank account words with digits, mod-97-valid IBANs) replaced by a fixed placeholder, and masks emails and 7–15 digit phone numbers in the rest. `Drafter.draft` filters the last 20 lines, masks a number-or-address contact label, throws `NothingSafeToSend` when no line is left, and returns `Outcome(text, filterNote)`. `ReplyHistory.replay` filters its six earlier texts and returns null when none is left.
- Status: `DraftFilterTest` (7, JVM) passes outside Gradle; app wiring compiles in CI only; not tried with a real PC model or on a phone. Persona samples and Translate are not filtered.
- 25 December 2026 (later): `check` and `mask` first turn digits of other scripts into ASCII digits; `sk-` keys with 20+ key characters and JWT-shaped tokens count as credentials; single digits spaced apart are joined before the code check. `DraftFilterObfuscationTest` (7, JVM) passes outside Gradle with the two older suites (21). Known misses are listed in `CHANGELOG.md`.

### Draft request review before sending (25 December 2026)

- `Drafter.prepare(context, label, history)` returns `Prepared(destination, messages, filterNote, personaChars)` without sending; `AssistBar` shows it in an AlertDialog; `Drafter.send(context, prepared)` re-reads `PcSettings` and refuses when the URL or the model (pinned or legacy) differs from the reviewed destination, then calls `PcLlm.chat` with `approved` set when a model is pinned. `Drafter.previewText` is the user message as sent; the persona is shown only by length.
- Status: `DraftPrepareTest` (2) runs in CI only; not tried with a real PC model or on a phone.

### AI draft origin on SMS sends (25 December 2026)

- `SmsThreadScreen` keeps `aiDraft`, the text the AssistBar last put in the composer; `editDraft` clears it unless the change is typed into a non-empty box. On Send, `DraftProvenance.author(aiDraft, text)` picks `OWNER`, `BOT_APPROVED` (trimmed text unchanged) or `BOT_EDITED`, and that author goes to `SmsRepository.send`, the send journal and `LiveArchive.recordOutgoing`. The receipt line prefixes `DraftProvenance.label(author)` to the existing `statusLabel`.
- Status: `DraftProvenanceTest` (2) passes outside Gradle; the screen wiring compiles in CI only; not tried on a phone.



## Private AI drafts: Bearer tokens, alias and Matrix draft origin, acceptance tests (25 December 2026)

Status: built and JVM-tested. Not tried with a real PC model, Twilio, a homeserver or a phone.

- `DraftFilter` leaves out a message containing "Bearer <token>" as a credential. "Bearer" alone is ordinary English, so it counts only when the next word is 16+ token characters with at least one digit, or 32+ token characters. Plain sentences such as "The bearer of this letter" are not held back. `DraftFilterBearerTest` (3) pins both sides.
- Since 30 December 2026 `DraftFilter` also holds back a line with a web address carrying a user name and password (`scheme://user:secret@host`), a pasted `Authorization: Basic <base64>` header, or a link whose query carries a secret (`token`, `access_token`, `secret`, `password`, `api_key`, `signature` and similar names, value 8+ characters), as a credential. `DraftFilterLinkSecretTest` (5) pins both sides. Pattern-based; a secret in a link with another parameter name is not caught.
- Twilio alias sends and Matrix sends now record AI-draft origin, following #206. The SMS thread's alias branch and the Matrix room screen remember the text Draft reply put in the composer; on the owner's send, `DraftProvenance.author` picks OWNER, BOT_APPROVED or BOT_EDITED. The origin is stored by `DraftOrigins` in `files/draft_origins.json`, encrypted with the app's file key, excluded from backups. Only a SHA-256 hash of the route and key is stored, with the author and time: no text, number, room or event id. At most 500 entries.
  - Alias: keyed by the Twilio message SID returned by the send. The alias row shows the origin label and delivery words from Twilio's status (`AliasDelivery`): only "delivered"/"read" is Delivered; "sent" is "Sent · Delivery unconfirmed"; a missing or unknown status is "Delivery unconfirmed".
  - Matrix: the SDK send returns no event id, so the record is keyed by room and text and matched by time: each record labels the earliest own message with the same text and a timestamp at or after the send (2 s skew allowed), once. Limitation: if the owner sends the identical text themself within the same moment, the label can land on the wrong one of the two. Messages still sending are not labelled. Matrix shows no delivery words, because the screen does not read receipts.
- Nothing resends: recording a label never sends, and a missing receipt stays unconfirmed.
- Acceptance tests in `DraftDeliveryAcceptanceTest` (7, app JVM): preview and request body carry none of the invented secrets; an unreachable PC fails once with no secret in the error; a sent SMS with no delivery receipt stays "Sent · Delivery unconfirmed" and reopening with the same request key does not create a second send; restart after an unknown handoff never creates a second send; origins are stored hashed and encrypted; Matrix matching; alias delivery words.
- The recording-provider and offline tests run the real `Drafter.send` / `PcLlm.chat` path. Robolectric has no AndroidKeyStore, so a test-only in-memory provider named AndroidKeyStore (`TestAndroidKeyStore.kt`, test sources only) lets the encrypted PC token store open. The tests also scan Robolectric captured logs for the invented secrets. There is no local-only mode in VictorSMS, so "respect local-only mode on retries" still has nothing to apply to; drafting never retries by itself.


## Pilot receipts, logs and Night School: bodies and recipient details (25 December 2026)

Status: audited and fixed, JVM-tested. Not tried on a phone or with a real paired controller.

"Pilot receipts" here means the remote-action audit log (AuditTrail, shown on the Audit log screen) and the status replies the phone returns to a paired controller (message.draft.status, sms.send.status).

Found and fixed:
- A refused request logged the op string chosen by the caller. An unpaired app could put a message body, phone number, email address or name in that field, and up to 64 characters of it were stored in the audit log. AuditTrail.recordRefused now keeps the op only when it is one this node offers (BridgeReads.descriptors, status and capabilities names, plus fixed relay and audit op names); anything else is logged as "unknown".
- message.draft.status returned the stored detail text. For a failed mail draft that detail is the mail server's refusal, which can quote the recipient address (SMTPAddressFailedException stores the address; SendFailedException stores the refused recipients; a server reply can quote it too). ReceiptPrivacy.detail now masks email addresses and phone-like digit runs (7+ digits) in the detail returned to the remote caller. The owner's own review screen still shows the stored detail.

Already clean:
- Audit lines written for allowed requests name only the calling app or paired phone, the op and a fixed outcome word. RemoteSms, DraftReview, ConfigOps and RemoteCalls document and follow this.
- sms.send.status returns request id, status, submission and delivery only.
- The app and comms-core have four Log calls, all about the fleet theme or incoming-call registration; none touches messages, numbers or recipients. No println, Timber or crash logger.
- Night School (pc/persona) writes report.json with version, fingerprints, counts, epochs and losses only. Its dataset errors name the line number, not the text (checked locally with invented text). The model picker service runs with --no-access-log and returns fixed error strings. The phone does not send anything to Night School by itself.
- Teach Mode lessons are a separate owner decision: stored encrypted in noBackupFilesDir, exported only when the owner exports them, and never written to the audit log. Unchanged.

Tests: PilotPrivacyAuditTest (6, Robolectric) seeds an invented body, phone number, email address and recipient name and checks the audit log, draft status receipts and Robolectric's captured logs.


## Search in a Matrix room and an email conversation (roadmap 10e extension, 25 December 2026)

Status: built and compiled; matcher JVM-tested. Not tried on a phone or against a homeserver or mail server.

- The Matrix room screen (including a thread view) and the email conversation screen get the same **Search** / **Close search** button, "Search this chat" box, "n of m" label and older/newer arrows as the SMS thread from #197. They reuse the pure matcher `ChatSearch` (every word, case and accents ignored). The current match is outlined in magenta and marked "Search match", and the list scrolls to it.
- Matrix: searches the text of messages loaded in the room. Deleted messages are not searched. The screen says: "Searches the messages loaded in this room. Use Load older to include earlier messages."
- Email: searches each email's subject, plain-text body (or the HTML with tags, scripts and styles removed when there is no plain text) and attachment file names. Sender and recipient addresses are not searched. Only emails stored on this phone are searched. The list is oldest first, so scrolling uses the match position directly.
- Nothing leaves the phone, nothing is stored, no schema change, no new permission.
- Tests: `ChatSearchExtendedTest` (5).


## Local-only mode (Private AI drafts P1, 25 December 2026)

Status: built. Not run locally because the shared box was overloaded; verification is left to CI. Not tried on a phone.

- Settings, under the privacy switches next to Screen security: **Local-only mode**, off by default. Stored in its own preferences file (`local_only_mode`), like Screen security and App lock. It is not in the config export/import allowlist (`ConfigSchema` lists only the assistant URLs, model and lookup URL), so a config import cannot turn it off.
- While it is on, `LocalOnlyMode`.check throws LocalOnlyException before any connection is opened in: `PcLlm`.chat (Draft reply Send to PC, Shadow Mode, the summarizer bot, translation), `PcLlm`.models (the model list), `PcTts`.synthesize (voice notes), PcEmbeddingClient.open (search by meaning, both /embed and /embed/status), and PcNodeProbe.get (the PC node check, including the older /status fallback). The check reads the setting at request time, so turning it on between the preview and Send to PC, or on a retry, blocks the request.
- The message shown is: "Local-only mode is on. Turn it off in Settings to contact your PC, or draft manually." Search by meaning and the PC node check pass that message through instead of a generic network error, and Shadow Mode shows it instead of "Test failed".
- Manual drafting, on-device archive search and SMS/MMS/Matrix/mail are unchanged. The Draft reply preview is built on the phone and sends nothing, so it still opens.
- Not covered: caller-ID lookup against the owner's PC (CallerLookup) is also blocked while Local-only mode is on, since 26 December 2026. Model downloads from VictorModels come from the internet, not the PC, and are unchanged.
- Tests: LocalOnlyModeTest (5), using a local recording HTTP stand-in.


### Codes written in words, and passwords with a short label (25 December 2026)

- `DraftFilter.check` now also leaves out a line that has a code word (code, OTP, PIN, passcode, verification and the other code words already used) together with four or more number words in a row ("four eight two nine one three", "seven, seven, two, one"). Number words without a code word stay.
- It also leaves out a line with a short label (pw, pass, pwd, login, log in, sign in, wifi, wi-fi, wlan, router) followed by "is", ":" or "=" and a value of 6 to 64 characters that has a letter and either a digit or a symbol. "login is tomorrow" and "wifi is down again" stay.
- Still not caught: a password with no label and no recognisable token shape. The summarizer bot and Translate still send the owner's text as typed; they are not passed through `DraftFilter`.
- Tests: `DraftFilterWordsTest` (5). The comms-core tests ran locally: 351 passed, 0 failed. Not tried on a phone.


### Summarizer and Translate checked before the PC request (26 December 2026)

- `PcPromptFilter` applies `DraftFilter` to the two PC text paths that used to send the owner's text as typed.
- Summarizer / triage: the pasted text is split into lines. Lines that look like a verification code, a password or payment details are replaced by the usual placeholder, and phone numbers and email addresses are masked, before the PC request. If every line is left out, nothing is sent and the bot says so. When something was left out or masked, the reply starts with the same short note Draft reply uses.
- Translate: if any line, or the whole text, looks like a code, a credential or payment details, translation is refused before any connection, with "This text looks like a verification code, a password or payment details, so it was not sent to your PC for translation." Otherwise phone numbers and email addresses are masked before the text goes to the PC, so the translation may show [phone] or [email] instead of the original.
- The text shown on screen is not changed. Persona samples included in draft requests are still not filtered.
- Tests: `PcPromptFilterTest` (5). Not tried on a phone.


### Persona samples checked before PC draft requests (26 December 2026)

- `PcPromptFilter.forPersona` runs `DraftFilter` on the persona text before it is put in a Draft reply or Shadow Mode request. Lines that look like a verification code, a password or payment details are left out, and phone numbers and email addresses are masked.
- The saved persona file is not changed. If every persona line is left out, the request gets the placeholder "[persona lines left out on this phone]" instead, and drafting still works.
- The Draft reply review counts the persona characters that will actually be sent, and its note mentions what was left out of the persona.
- Tests: `PersonaPromptFilterTest` (4). Not tried on a phone.


### Caller lookup on the PC respects Local-only mode (26 December 2026)

- While Local-only mode is on, `CallerLookup` does not contact the owner's PC for a caller name. The check runs before the connection is opened, so the caller's number is not sent. Contacts and the local blocklist still name the caller.
- When Local-only mode is off, PC caller lookup works as before.
- Tests: `CallerLookupLocalOnlyTest` (2), with a local recording stand-in. Not run locally: the app build needs Android Build Tools 36.0.0, which this machine did not resolve. CI runs the tests. Not tried on a phone.


### Voice notes checked before the PC speaks them (26 December 2026)

- `PcTts.synthesize` refuses text that looks like a verification code, a password or payment details, after the Local-only check and before any connection. The message is: "This text looks like a verification code, a password or payment details, so it was not sent to your PC for a voice note."
- Phone numbers and email addresses are not masked here, because the voice note should say what the owner wrote.
- Tests: `VoiceNoteFilterTest` (2). Local `:comms-core:test`: 368 passed, 0 failed. Not tried on a phone.


### Character card preview (27 December 2026)

- Importing a Character Card V2 JSON file, or an older flat card with a name plus personality or examples, opens **Preview character card** before anything is saved.
- Kept as plain persona text: name, description, personality, scenario, first message and example messages. Web links in those fields are replaced with "[link removed]".
- Left out and listed by field name: system prompt, post-history instructions, extensions, and other fields. Those can hold tool instructions, grants, send rules or provider settings.
- Cancel leaves the persona unchanged. Save appends the preview text and keeps the persona from before that save. **Roll back card** restores it.
- Other JSON, text and zip imports work as before. A card inside a zip is still imported as raw text. PNG character cards are not read. There is no export back to the character-card format.
- Tests: `CharacterCardTest` (3). Local comms-core tests passed. The app screen was not compiled locally. Not tried on a phone.


### Search by meaning checks secrets before the PC request (27 December 2026)

- If the search words look like a verification code, a password or payment details, search by meaning does not contact the PC. Keyword results on this phone stay, and the note says the search was not sent.
- Saved messages that look like those secrets are left out of the texts sent to the PC for comparison. They can still appear in keyword results.
- Tests: SemanticSecretFilterTest (3). Not tried on a phone.

## Night School scheduling

The PC idle worker uses logind, a per-root file lock and draft activity markers. It works from a validated in-memory snapshot and publishes candidates without changing selection. CPU fixture tests passed. Desktop timer deployment pending.

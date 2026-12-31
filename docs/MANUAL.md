# VictorSMS User Manual

Open Settings → Teach Mode progress to check each profile. Use separate SIM threads for training and exam replies. Review a profile with both sets before exporting readable JSONL to private storage. Droidcommand can open this screen without receiving any examples or counts.

For optional local model training, see [PC persona training](../pc/persona/README.md). The phone's persona examples stay separate from the reviewed PC dataset.

> Current state: **v0.1.0 dev**. Matrix login, multiple accounts, room list, timeline + send,
> logout, Help, Settings and Connected apps are **built but not yet tested on a device**.
> Everything marked **(planned)** describes intended behavior.

### Choose a texting model on your PC

**Fleet Guide update, 29 December 2026.** Run `sms_advisor shortlist --task train` or `sms_advisor shortlist --task draft` using the setup below. Add `--fictional` to a draft or shadow comparison for a first test without private messages. Read the reason and any skipped models before deciding.

The [local model advisor](../pc/persona/ADVISOR.md) compares drafts, shadow predictions, practice prompts and training trials. It can use a reviewed Teach Mode export. Only models you explicitly enable appear in the authenticated picker.

## What VictorSMS is + fleet role

VictorSMS is an Android messenger (package `com.victorious.sms`). It will handle SMS/MMS on
the phone and show other networks (WhatsApp, Signal, Telegram, …) as Matrix rooms through
bridges (the Matrix client is built; the bridges themselves run on your homeserver).

In the Victorious fleet, VictorSMS is an **EXTERNAL_NODE**. It is controlled by
**droidcommand-AI** (the controller). VictorSMS reports its status and delivers messages; it does
not decide or run fleet actions itself.

## Install & setup

1. Download the debug APK for your phone (`arm64-v8a` for almost all phones) from the CI artifacts of the latest build (or build it yourself with
   `./gradlew assembleDebug`).
2. Allow "Install unknown apps" for your file manager or browser, then open the APK.
3. Open VictorSMS and accept the prompt to make it the default SMS app (built, not yet tried on a phone).
4. Grant the SMS, contacts and notification permissions when asked.
5. On first start a welcome screen offers each part: make VictorSMS your SMS app, spam blocking, a second number, email, and (optional) Matrix. Each button only opens that screen or Android's prompt; **Go to my inbox** finishes it, and it does not come back. Without a Matrix account you go straight to the inbox from then on.
6. Optional: sign in to your Matrix homeserver (sliding sync required) to see bridged networks.

## Features step-by-step

### Sign in to Matrix (built, not device-tested)
1. Open the app. On first start the sign-in screen appears.
2. Enter your homeserver (e.g. `matrix.org` or your own server), username and password.
3. Tap **Sign in**. Your session is stored encrypted on the phone; the password is not stored.
   Your homeserver must support sliding sync (recent Synapse).
   `[screenshot: sign-in]`

### Multiple accounts (built, not device-tested)
1. In the room list, tap the account name in the top bar.
2. Pick another account to switch, or **Add account** to sign in to one more.
3. **Remove / log out** signs out only the account you are viewing.
   `[screenshot: account switcher]`

### Rooms and messages (built, not device-tested)
1. The room list shows the joined rooms of the current account.
2. Tap a room to open its timeline. Tap **Load older** for history.
3. Type in the box and tap **Send**.
   `[screenshot: room list]` `[screenshot: room timeline]`

### Help (built)
1. Tap **Help** (sign-in screen or account menu) to read this manual in the app.

### Connected apps (built, not device-tested)
1. Account menu → **Settings**. Turn on **External control** only if you want fleet apps to connect.
2. Open **Connected apps**. Apps appear after they first try to connect.
3. Check the package name and cert fingerprint, then approve it and tick what it may do:
   **Read-only** (status, capabilities, live SMS threads — message text leaves VictorSMS — persona/voice status as booleans only, and saved persona names — list only), **Switch persona**, or **Send**. Every send still asks you to confirm on the phone.
4. Turn the switch off to revoke, or tap **Forget**.
   `[screenshot: connected apps]`

### Fleet live SMS threads (built, not device-tested)
1. With **External control** on and **Read-only** ticked for a paired app, that app can call `sms.list_threads` and `sms.read_thread` over the on-device bridge.
2. The list is paged (newest first). Reading a thread returns its SMS text to that app. Blocked numbers stay hidden. Nothing is auto-sent.
3. Sends still need the separate **Send** grant and your Approve tap on the phone.
   `[screenshot: connected apps]`
### Fleet persona / voice status (built, not device-tested)
1. With **External control** on and **Read-only** ticked for a paired app, that app can call `assist.status` over the on-device bridge.
2. The reply only says whether a persona is loaded (and its size), how many consented voices you registered (your own vs someone else's), and whether the PC LLM / voice URLs are set. It never sends persona text, voice names, consent notes, or URLs.
3. This does not send a voice note, switch a persona, or weaken the consent gate for adding voices.
   `[screenshot: connected apps]`


### Fleet saved persona list / switch (built, not device-tested)
1. With **External control** on and **Read-only** ticked for a paired app, that app can call `persona.list` over the on-device bridge. To call `persona.switch`, the app also needs **Switch persona** ticked. An app with only Read-only is refused with `permission_denied` if it tries to switch. While External control is off, both are refused. **Switch persona** is off until you tick it.
2. `persona.list` returns only the names of your saved personas. It never sends persona text, chat samples, or file locations.
3. `persona.switch` with `{"name": "<saved name>"}` switches the active persona to that saved copy, the same way the **Switch** button on Assistant & persona does: if the current active text was never saved, it is kept in a new autosave first, without replacing existing saved personas or earlier autosaves.
4. A missing or invalid name, or a name with no saved copy, is refused and the active persona stays as it was.
5. A paired app cannot delete saved personas, import persona content, send messages, or send voice notes this way.
   `[screenshot: connected apps]`

### Approving a remote SMS (built, not device-tested)
1. When an approved fleet app with **Send** permission asks to send an SMS, you get a
   notification "… wants to send an SMS".
2. Tap it. You see the app, the recipient and the full message.
3. Tap **Approve** to send, or **Deny**. If you do nothing, the request expires (default 2 minutes).
   VictorSMS never sends one of these on its own.
   `[screenshot: approve SMS]`

### Text messaging (SMS) (built, not device-tested)
1. In the inbox, tap **Set up** on the banner. Android asks whether VictorSMS should be your
   default SMS app; accept, then allow the SMS (and notification) permissions.
2. Your SMS threads appear in the inbox with a cyan **SMS** badge. Tap one to read it.
3. For a new carrier SMS, tap the alert to open its conversation, or tap **Mark read**.
   Each conversation has one alert. Sender and message text stay inside VictorSMS. Blocked and
   silenced texts do not raise these alerts. Use **Settings → Incoming SMS notifications**
   to change Android's notification settings for these alerts. A received MMS (picture or
   voice note) raises the same alert, with the same words, and shares the conversation's one
   alert. Its **Mark read** marks that MMS and older ones in the conversation read and needs the
   phone unlocked. Opening the alert shows the MMS in the conversation (see below).
4. Type in the box and tap **Send**. VictorSMS only sends SMS when you tap Send (or approve a
   remote request, see below).
5. Links like `sms:` / `smsto:` from other apps open a new message. "Reply with text" on incoming
   calls is supported: it sends straight away, with no screen. If the text is refused, or its outcome is unknown, a
   notice says so (if notifications are on); the text you typed is not kept, and nothing is resent for you.
6. Incoming MMS (pictures) are downloaded and decoded when VictorSMS is the default SMS app (see **MMS** below). On a dual-SIM phone, the download uses the SIM that
   received the message (not yet tried on a phone). You can use SMS without any Matrix account:
   tap **Skip: use SMS only** on the sign-in screen.
   `[screenshot: sms thread]`

### Unified inbox (built, not device-tested)
1. The inbox shows SMS threads (newest first) followed by Matrix rooms from **all** your accounts.
2. Each row has a badge: **SMS**, **Matrix**, or the bridged network (**WhatsApp**, **Telegram**,
   **Signal**, **Messenger**, **Instagram**, **Discord**, **Google Messages**).
3. Bridged networks need mautrix bridges on your homeserver; see `docs/BRIDGES.md`.

### Connect chat networks

**Settings → Connect chat networks (bridges)** walks you through each network once its mautrix bridge
runs on your homeserver (WhatsApp, Telegram and Signal have a Docker Compose starter in `pc/bridges/`).
For each network: **Check bridge** (is the bot there?), **Open chat** (your private chat with the bot),
then tap **login** (WhatsApp: **login phone** for an 8-character code you type in WhatsApp under
Linked devices). The bot answers in that chat. Nothing is sent without a tap. Signal and Google
Messages pair by QR code: the code shows as a picture in the bot chat; tap it to see it full screen and
scan it with the app on another phone, because a phone cannot scan its own screen (built, not tested
against a real homeserver or bridge).

### Alerts for Matrix and bridged chats

New messages in Matrix and bridged chats (WhatsApp, Signal and the rest through your bridges) now raise an
alert: the chat's name and how many messages are new, never the text or the sender. The lock screen shows
only "New chat message", and tapping the alert opens the chat. The chat you are looking at never alerts,
and messages that were already waiting when the app started do not alert either.

Alerts arrive while VictorSMS is running. To get them when the app is closed, turn on **Settings → Keep
chats connected in the background (Matrix)**. It is off by default: it keeps a quiet permanent
notification, uses some battery and data, and starts again after a reboot until you turn it off. Without
it, a closed app catches up the next time you open it (built, not tested against a real homeserver).

### Reactions and replies in Matrix chats

Reactions on a message in a Matrix or bridged chat show under it with a count ("👍 2"); yours are
highlighted. Tap a reaction to add yours or take it back. Tap a message's text (or **React or reply**
under a picture or audio clip) to open a row of quick reactions and **Reply**. **Reply** shows
"Replying to ..." above the text box; **Cancel** drops it, and **Send** sends your text as a reply to
that message. A reply shows the message it answers as a one-line quote. A message that is still sending
can get reactions but not replies. Nothing is sent until you tap. Bridges decide how reactions and
replies appear on WhatsApp, Signal and the rest (built, not tested against a real homeserver).

### Pinned chats (built, not tested on a phone)

Long-press a chat in the Inbox and choose **Pin to top** to keep it above the rest; it shows 📌. Long-press it
again and choose **Unpin** to put it back in date order. You can pin up to 10 chats. Pins stay on this phone.

### Searching inside a chat (built, not tested on a phone)

In a text conversation, tap **Search** at the top and type. Texts that contain all your words are counted ("2 of
5") and the newest is outlined; tap **‹** for older matches and **›** for newer ones. Capitals and accents do not
matter. Tap **Close search** when done. Matrix and email chats do not have this yet; use the Inbox search or
the archive search for those.

**Copy a text.** In a text conversation, tap a text (or a picture message that has text), then **Copy text**. The text goes to your phone's clipboard only, and on Android 13 and later it is marked sensitive so the copy preview is hidden. Very long texts are cut at 20,000 characters. Nothing is sent. Not tried on a phone.

### Reactions from iPhones (built, not tested on a phone)

When someone on an iPhone reacts to your text, their phone sends you a text such as *Liked “see you at 3”*. Turn on
**Settings → Show iPhone reactions as reactions** to see these as an emoji (👍 ❤️ 😂 ‼️ ❓ 👎, or the emoji they
picked) under the text they react to, instead of as a separate text. If VictorSMS cannot find the text being
reacted to, the reaction stays a normal text. Your stored texts are not changed, so turning it off shows them all
again. It is off by default.

### Unsent drafts (built, not tested on a phone)

If you type a text or a Matrix message and leave the chat without sending, it is kept. The Inbox shows **Draft:**
and the start of it under that chat, and the text is back in the box when you open the chat again. Send it or clear
the box to remove it. Drafts are stored encrypted on this phone and never leave it. Email has its own drafts.

### Marking a chat unread or read (built, not tested on a phone)

Long-press a chat in the Inbox and choose **Mark as unread** to come back to it later: it keeps its dot until you
open it. **Mark as read** clears the dot without opening the chat. For texts it also clears the alert. For Matrix
chats it tells the server privately that you have read it (publicly only if you share read receipts in Settings).
An unread email has no Mark as read here; open it instead. The marks stay on this phone.

### Muting a chat (built, not tested on a phone)

Long-press a chat in the Inbox and choose **Mute alerts…**, then 1 hour, 8 hours, 1 day, 1 week or **Until I
unmute**. The chat stays in the Inbox with 🔕 and its messages still arrive and show as unread, but no alert
sounds or appears. Long-press it again and choose **Unmute** to turn alerts back on. Snooze is different: it also
takes the chat out of the Inbox until its time. Mutes stay on this phone.

### Archiving chats (built, not tested on a phone)

Long-press a chat in the Inbox and choose **Archive** to tidy it away. It moves to the **Archived (n)** row at the
bottom of the Inbox; nothing is deleted, and archiving a pinned chat unpins it. When a new message arrives in it,
the chat comes back to the Inbox on its own and alerts as usual. To bring one back yourself, open **Archived**,
long-press it and choose **Move to Inbox**. In Matrix chats, a new reaction or other activity counts as new. The
list stays on this phone.

### Replying from a text's notification (built, not tested on a phone)

By default an alert for a new text says only "New SMS", so nothing private shows. To reply without opening
the app, turn on **Settings → Show sender and text in SMS alerts**. Alerts then name the sender, show the
text and have **Reply**: type your answer in the notification and send it. It goes to that sender, on the SIM
you last used for that number. The lock screen keeps showing only "New SMS", and Reply works only after you
unlock the phone. If the reply could not be sent, a notice says so and the alert comes back; open the
conversation to try again.

### Copying a verification code from its alert (built, not tested on a phone)

With **Show sender and text in SMS alerts** on, an alert for a text that holds one verification code (for
example "Your code is 482913") also has **Copy code**. Tap it, after unlocking, and the code is on the clipboard,
ready to paste. On Android 13 and later the clipboard preview hides it. VictorSMS offers the button only when the
text has a code word (code, OTP, verification, passcode, PIN...) and exactly one 4- to 8-digit number, so it
sometimes misses a code; then open the text and copy it there. With the setting off, alerts stay "New SMS" and
have no Copy code.

### Sending pictures and files in Matrix chats (built, not tested against a homeserver or on a phone)

Tap **Attach** beside the text box and pick a picture or file (up to 5 MB). VictorSMS shows it first, with
its name and size; tap **Send** to send it to everyone in the chat, or **Cancel**. JPEG, PNG, GIF and WebP
pictures show inside the chat; other files, including HEIC photos, arrive as files.

### Opening pictures, videos and files people send you in Matrix chats (built, not tested against a homeserver or on a phone)

A file someone sends shows its name and size ("📎 report.pdf · 1.2 MB"; videos show 🎬) with **Open** and
**Save**. Nothing is downloaded until you tap one. **Open** downloads it (in encrypted chats VictorSMS decrypts
it) and asks which app on your phone should open it; that app can read only this one file. **Save** asks where
to keep it, for example Downloads. Pictures still show inside the chat; tap one to see it full screen, where
**Open** and **Save** are at the bottom. Files over 25 MB cannot be downloaded here. Apps and programs (for
example .apk, .exe or .sh files) can only be saved, never opened from a chat, so nothing installs from a chat
by accident. Web pages and SVG drawings open as plain text, so no script in them runs. The copy handed to the
other app is removed after an hour, and every time VictorSMS starts.

### Editing and deleting your own Matrix messages (built, not tested against a homeserver or on a phone)

Tap one of your own messages. **Edit** (for text messages) puts the text in the box; change it and tap
**Save**, or **Cancel** to leave it as it was. The message then shows "(edited)". **Delete** asks once and
then removes the message for everyone in the chat; it shows as "Message deleted". People may already have
read it, and a bridged app such as WhatsApp or Signal may keep its own copy or not support edits.

### Threads in Matrix chats (built, not tested against a homeserver or on a phone)
A message that started a thread shows **n replies** under it; **· new** means someone replied since you last opened that thread on this phone. Tap it to open the thread, read the replies and answer inside it. To start a thread, tap a message and choose **Reply in thread**. Thread replies are not repeated in the main chat. **Unread threads** in the Inbox menu lists threads with new replies across your Matrix chats (it checks your 30 most recent chats when you open it). Which threads you have opened is kept on this phone only and is not shown to anyone. Chat networks reached through a bridge show threads only where the bridge passes them on (for example Slack); elsewhere replies appear as ordinary messages.

### Unread, read and typing in Matrix chats

Matrix and bridged chats in the inbox now show how many messages are new ("3 new") and count toward the
**Unread** filter. Opening a chat marks it read. By default that is a **private** read receipt: your other
Matrix devices see the chat as read, but nobody in the chat is told, and VictorSMS sends no typing notices.
Turn on **Settings → Show when I read and type (Matrix)** to send normal read receipts and typing notices.
Either way, the chat shows when others are typing. Bridges decide what reaches WhatsApp, Signal and the
rest (built, not tested against a real homeserver).

### Pictures in Matrix chats

Images in Matrix and bridged chats (for example photos from WhatsApp) now show in the chat instead of
a file name. They are downloaded through the Matrix SDK, which also decrypts them in encrypted rooms,
only when the message is on screen; a server thumbnail is used when there is one. Tap a picture to see
it full screen. Pictures over 20 MB, or with more than 50 million pixels, are not shown. Decoded
pictures are kept in memory only, never saved by VictorSMS (built, not tested against a real
homeserver).
   `[screenshot: unified inbox]`

### Bots: assistant, bridge, voice (planned)
1. Open the bot room and chat. Offload to the PC happens only with your consent.
   `[screenshot: bot room]`

### Backup & restore settings (built, not yet tried on a phone)
1. From droidcommand-AI's unified backup, VictorSMS exports its settings. Export is local only
   (not allowed remotely).
2. The export **never** contains your code word, sender whitelist, Matrix tokens, phone numbers or
   message bodies. If any such field is found, the export is refused.
3. On import you can preview first (dry run) and choose what happens on conflicts: skip (default),
   overwrite, or merge by id. Merge by id combines lists (for example bots) item by item using each
   item's id, keeping items that exist only on this phone.
4. VictorSMS asks you to confirm on the phone before applying. An import never turns on remote control.


### Phone-to-phone relay (built, not device-tested)
Use a second phone's SIM from this phone, over the Victorious Mesh.
1. On **both** phones: Settings → **Paired phones** → turn on **Phone relay**.
2. On the phone you want to pair with, tap **Wait for pairing** (open for 5 minutes).
3. On this phone, either tap **Scan QR code** and scan the QR code the other phone now shows, or type the other
   phone's address (shown on its screen, e.g. `100.64.0.7:47320`). Then tap **Pair**. A scan only fills in the address and
   remembers the other phone's key; it does not pair or allow anything by itself. If the phone at that address has a
   different key than the QR code, pairing is refused. A code that is not a VictorSMS pairing code is refused with a short message.
4. Both phones show a 6-digit code. Tap **Codes match** on each phone only if the codes are the
   same. Otherwise tap Cancel.
5. Everything is off after pairing. On the phone with the SIM you want to use, turn on what that
   peer may ask for: **send SMS**, **place calls**, and/or **mirror my incoming texts** to it.
6. To send: under the paired phone, enter a number and text and tap **Send via …**. The other
   phone shows an approval screen; it sends only after someone taps **Approve** there.
7. To call: tap **Call via**. The other phone asks for approval, then opens its dialer with the
   number. The call audio stays on that phone for now (call audio bridging is not built).
8. **Revoke pairing** removes the phone completely.
9. After pairing, this phone only talks to the exact certificate it paired with. If a different
   device answers at that address, the request fails with `peer_cert_mismatch`. To pair a new or
   reset phone at the same address, revoke the old pairing first.
10. Pending approvals survive an app restart until they expire (2 minutes by default). They are
    stored encrypted on the phone.
   `[screenshot: paired phones]` `[screenshot: pairing code]`

### Blocking spam calls and texts (built, not device-tested)
1. Settings → **Blocking & spam** → **Turn on call screening** (Android asks you to confirm).
2. Add a number and choose **Block** (rejected, no ring), **Silence** (rings silently) or
   **Allow** (never filtered).
3. Add spam patterns: a number pattern such as `+1900*`, or tick **Text keyword** to filter texts
   containing a word into the Spam folder.
4. In any SMS thread, tap **Block** to block that sender.
5. Settings → **Spam folder** shows filtered texts. **Not spam** moves the text to your inbox and
   always allows that sender.
   `[screenshot: blocking]` `[screenshot: spam folder]`

### Phone app: keypad, calls, recents (built, not device-tested)
1. Settings → **Phone (keypad + recents)** → **Make VictorSMS your phone app**, then allow the
   Phone, Call log and Contacts permissions.
2. **Keypad:** type a number and tap **Call**. **Recents:** tap an entry to put it on the keypad.
3. During a call: **Mute**, **Speaker**, **Hold**, **Keypad** (for menus) and **End call**.
   Incoming calls show **Answer** / **Decline**, even on the lock screen.
4. The caller's name comes from your contacts first, then from your PC if you set a lookup URL in
   Settings → **Caller lookup**. Online lookup is off and no provider is set up.
   `[screenshot: keypad]` `[screenshot: in-call]`

### Second number: mask your real number (built; not device-tested; Twilio not tested live)
Use a real second number that **you own in your own Twilio account** so people see that number
instead of your SIM number. This is **not** caller-ID or SMS spoofing: the app refuses any
"from" number that is not in the list fetched from your Twilio account.
1. In the Twilio console, create an API key. In VictorSMS: Settings → **Twilio alias number**.
   Enter the Account SID, API key SID and secret, then tap **Save** (stored encrypted).
2. Tap **Load my numbers** and tap **Use as alias** on one or more numbers (several allowed).
3. **Default identity:** choose SIM or one of your aliases. New threads use it.
4. **In any SMS thread** the composer shows **Sending as: SIM** or **Sending as: Alias …1234**.
   Tap **Change** to set the identity for that thread only (or go back to the default).
5. **Alias texts / MMS:** with an alias selected, tap Send. A dialog shows the Twilio price first;
   nothing is sent until you tap **Confirm**. For MMS, paste a public `https://` image URL
   (Twilio fetches media from a URL; US/Canada only).
   If the app says **Outcome unknown**, Twilio may have accepted the text. Check the alias messages before sending it again.
   If you try the same message again within 7 days, the confirm dialog warns you.
   The Twilio screen shows **Sends with no known outcome** when there are any. **Check with Twilio** reads your
   sent list (nothing is sent or charged) and clears the ones Twilio has, which means they reached Twilio; their
   delivery status is in the alias messages. Picture messages, and texts Twilio changed (for example curly quotes),
   cannot be matched: check the alias messages yourself, then use **Clear list**.
6. **Masked call:** enter your real phone under **Masked calls** and tap **Save phone**. In a thread
   using an alias, tap **Masked call** → confirm the per-minute price. Twilio rings **your**
   phone; answer and it connects the other person, who sees your alias number.
7. **Inbox:** texts to your alias numbers appear in the inbox with an **Alias …1234** badge
   (checked every 60 s). Use the **All / SIM / Alias** filter at the top.
8. **Get a new number:** search, tap **Buy…**. A dialog shows the monthly cost; nothing is bought
   unless you tap **Buy**. Nothing is ever bought automatically.
9. **SIP domain (optional):** **Create SIP domain + credentials…** prepares `<name>.sip.twilio.com`
   for a desk phone or softphone. A dialog explains the per-minute/registration billing first;
   nothing is created unless you tap **Create**. VictorSMS itself calls over Twilio Voice (below).

### Alias calls over Twilio Voice (built; not device-tested; Twilio not tested live)

Real VoIP calls from the app with your alias as caller ID. Calls show in the normal in-call
screen (answer, end, mute, speaker, hold, keypad).

1. **On your PC**, run the voice shim (`pc/voice_shim.py`, Python 3, no extra packages). Set
   `TWILIO_ACCOUNT_SID`, `TWILIO_API_KEY_SID`, `TWILIO_API_KEY_SECRET`, `TWILIO_AUTH_TOKEN` and
   `SHIM_PUBLIC_URL` in its environment (never in a file in the repo) and put an **https** tunnel
   or reverse proxy in front of `127.0.0.1:8787`. See `pc/README.md`.
2. In **Twilio alias number → Alias calls**, enter the shim URL and tap **Create TwiML App…**.
   The dialog says it has no monthly fee (calls are per minute); nothing is created until you
   tap **Create**. The SID (AP…) is filled in. Tap **Save** and allow the microphone.
3. **Outgoing:** enter a number, tap **Call from alias…**. The dialog shows the per-minute price;
   tap **Call**. The app fetches your numbers from Twilio right then and refuses any caller ID that
   is not one of them; the PC shim checks again. If Android asks, enable
   **VictorSMS alias (Twilio)** under Settings → Calling accounts.
4. **Incoming (optional):** needs your own Firebase project (free tier) and a Twilio **Push
   Credential** (Console → Voice → Credentials, type FCM) – both created by you in their consoles;
   the app never creates them. Enter the Push Credential SID (CR…) and the Firebase project ID,
   app ID, API key and sender ID, tap **Save**, then **Enable incoming**. Then tap **Route incoming
   calls on +1… to this app…** for each alias (a dialog warns it replaces that number's current
   Voice URL). Calls to the alias then ring in VictorSMS.

**US texting rules (A2P 10DLC):** US carriers require texts sent from a Twilio 10-digit local
number to be registered (Brand + Campaign in the Twilio console, Messaging → Regulatory
Compliance). Unregistered traffic is filtered or blocked and may incur carrier fees. For personal
use, register a Sole Proprietor brand, or use a verified toll-free number instead. Honour STOP/HELP
(Twilio handles STOP opt-outs by default), text only people who expect to hear from you, and
follow local call-recording and consent laws. Costs (numbers, texts, MMS, call minutes on both
legs, registration fees) are billed by Twilio to your account.
   `[screenshot: twilio]`

### Draft replies in your style + voice notes (built, not device-tested)
Needs your PC on the mesh running an Ollama-compatible LLM (and optionally a voice server).
0. On the PC (Ubuntu + AMD GPU), run `pc/setup.sh` once. It prints a **PC token once** and the URLs to use.
   See [`pc/README.md`](../pc/README.md). (Written and tested without a GPU; not yet run on the real PC.)
1. Settings → **Assistant & persona**. Enter the LLM URL (e.g. `http://100.64.0.2:8765` with the PC shim),
   the model, and the **PC token**. With the updated PC service tap **Find PC models** and
   choose an approved installed model for future drafts. Discovery sends no conversation.
   The choice survives restarts and leaves all personas intact. If the model disappears or
   you change servers, select again. **Use legacy server settings** explicitly restores
   the older behavior where the server can override the typed name. See the
   [PC setup instructions](../pc/README.md#choose-a-model-for-personal-drafts) for adding models.
2. Under **Teach my texting style**, paste a reply you wrote and tap **Add to active persona**.
   Remove private details first. Each example applies across contacts. Adding one is local.
   When you request a draft the PC receives up to the last 24,000 persona characters and
   20 conversation entries. This is prompt customization. It does not change model weights.
   Save a named copy before editing if you want to restore your previous style.
   You can also **Import** your `persona.md`, chat exports, or a `.zip` of them. Optionally **Save current as**
   a named persona; you can **Switch** or **Delete** saved personas later. Switching replaces the
   active persona; if the current text was never saved, it is kept in a new autosave first. Existing saved personas and earlier autosaves are not replaced.
3. In a thread, tap **Draft reply**. VictorSMS first shows what it will send and where: the PC model and
   address, what was left out or masked, the size of your persona text, and the conversation as it will be sent.
   Tap **Send to PC** to send exactly that, or **Cancel** to send nothing. If you change the PC address or model in
   the meantime, nothing is sent and you tap Draft reply again. The draft then appears in the message box. **Review
   and edit it; it is never sent automatically.** After you send it, the text's status line starts with "AI draft
   you sent as written" or "AI draft you edited", then shows Sending, Sent, and Delivered or Delivery unconfirmed.
   VictorSMS never resends a text because no delivery report came.
4. **Voice notes:** enter the voice URL (e.g. `http://100.64.0.2:8765/tts`), register the voice on the PC
   with `voicectl.py` (the PC also refuses voices without recorded consent), then add the same voice id here. You must declare it is **your own
   voice** or that the person gave **explicit consent** (who, how and when). No other voices can be used.
5. With a draft in the box, tap **Voice note**, then **Play**. **Share** it yourself if you want. Or send it from the app (see "Send a voice note by MMS or to a Matrix room" below).
   `[screenshot: draft reply]` `[screenshot: voices]`

### Assistant bots (built, not device-tested)
Two bots sit at the top of the inbox.
1. **Summarizer / triage:** needs the PC LLM URL (Settings → Assistant & persona). Paste or
   type messages; it summarizes and lists action items.
2. **Fleet (droidcommand-AI):** turn on External control and approve **droidcommand-AI** in
   Settings → Connected apps. Type a command as `actionRef` and optional JSON args, e.g.
   `lock-tablet {}`. VictorSMS forwards it; **droidcommand-AI decides and may ask you to confirm**.
   If droidcommand-AI is not installed or its bridge is not live, you will see a clear error.
   `[screenshot: bots]`

### SMS remote-command trigger (built, not device-tested)
Let a text message from a trusted phone ask droidcommand-AI to do something. VictorSMS only
forwards; it never runs the command.
1. Turn on External control and approve **droidcommand-AI** in Connected apps.
2. Settings → **SMS remote-command trigger**. Turn it on (it is off by default).
3. Set a secret **code word** and add the allowed sender numbers to the whitelist.
4. An SMS must come from a whitelisted number **and** contain the code word. Then VictorSMS
   forwards it. The code word and whitelist are stored encrypted and are never exported or logged.
   `[screenshot: sms trigger]`

## Permissions and why

| Permission / role | Why | Status |
|---|---|---|
| `SEND_SMS` | Send texts you write, and remote SMS you approve | built |
| `POST_NOTIFICATIONS` | Incoming SMS alerts and remote SMS approval prompts | built |
| Default SMS role | Required by Android to receive and store SMS | built |
| `RECEIVE_SMS`, `READ_SMS` | Receive and show your texts | built |
| `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` | Required for the default SMS role; incoming MMS download and decode | declared |
| Call-screening role | Filters calls using your blocklist | built |
| Dialer role, `CALL_PHONE` | Be your phone app and place calls | built |
| `READ_CALL_LOG` | Recents list | built |
| `READ_CONTACTS` | Caller names (first lookup step) | built |
| `CAMERA` | Scan a phone-pairing QR code (asked only when you tap **Scan QR code**; denying it keeps typing the address working) | built, not device-tested |
| `INTERNET` | Matrix, mesh and phone-relay traffic | built |
| Foreground service (special use) | Keeps the phone-relay listener running while you have it on | built |

You can deny any optional permission; the related feature simply stays off.

## Fleet integration

- **Remote control is OFF by default.** You must enable it in settings and can revoke it any time.
  Remote texts, relay calls, settings export and import, desktop drafts and assistant archive reads
  are written to an audit log (Settings → Remote action log; built, not device-tested). It records
  who asked, what, and the outcome, never numbers, message text or setting values. Requests the
  bridge turns away (an app that is not paired, not allowed, or asks while remote control is off) are
  logged as *refused_<reason>*, at most 10 per 10 minutes; beyond that they merge into one counted
  *suppressed_over_budget* line so a stranger cannot fill the log. The operation name in such a line
  is whatever that app sent, cut to 64 characters.
- **SMS-triggered flow (built, not device-tested):** Settings → SMS remote-command trigger
  (off by default). An incoming SMS is treated as a fleet trigger only when **both** are true:
  1. the sender is on your **sender whitelist**, **and**
  2. the message contains your **secret code word**.
  If both match, VictorSMS **forwards** `sms.remote_command.forward` to droidcommand-AI.
  **VictorSMS never executes actions itself.** The trigger details (sender, matched keyword) are
  informational only and are not used for authorization.
- **Connected apps (built):** each fleet app is identified by its package name and signing
  certificate, checked by Android, not by what the app claims. Unknown apps get "not paired".
  Nothing is allowed until you approve the app and choose its permissions, and all of it sits
  behind the External control switch. The permissions are *Read-only* (status, capabilities, live SMS thread list/read — message text leaves VictorSMS when granted — and `assist.status` persona/voice booleans, and `persona.list` saved persona names), *Switch persona* (`persona.switch`, off until you tick it), *Send* (each send still
  needs your tap), *Drafts*, and **Archive read** (see "Let your assistant read a conversation"
  below). Granting one never grants another.
- **Status (built, not device-tested):** droidcommand-AI can ask VictorSMS for its status (`node.status.get`). The
  answer says whether SMS is ready to deliver and whether the app is healthy. It never contains
  message bodies, phone numbers, your code word or your whitelist.
- **Fleet theme (built, not device-tested):** VictorSMS follows the colours you pick in
  VictorLaunch → Settings → **Fleet theme**. It reads them when the app starts and again whenever
  VictorLaunch changes them, so the app recolours live. VictorSMS only **reads** the theme; it never
  changes it. It only trusts the theme if it really comes from VictorLaunch (`com.victorious.launch`
  signed with its published key). If VictorLaunch is missing, not trusted, or says no, VictorSMS
  keeps its built-in neon theme. A colour VictorLaunch leaves out or sends broken keeps the neon
  default for that one colour.
  - **Note:** VictorLaunch only answers apps it has pinned. VictorSMS (`com.victorious.sms`) is not
    on its theme-consumer list yet, so until it is added there you will see the neon theme.

## Troubleshooting/FAQ

- **Pair says "Could not connect".** Phone relay must be on on the other phone, both phones must
  be on the mesh, and port 47320 must be reachable.
- **A follow-up reminder never appeared.** If somebody replied before its time it stays silent on purpose. Otherwise check that notifications are on for VictorSMS and that battery saver is not delaying alarms; a fired reminder also shows on the conversation screen.
- **Scan QR code says the camera is off.** You denied the Camera permission. Allow it in Android settings, or type the other phone address instead.
- **"not the one in the QR code".** The phone at that address has a different key than the QR code you scanned: scan again on the right phone, or check the address.
- **Pairing refused: not_pairing.** Tap **Wait for pairing** on the other phone first.
- **peer_cert_mismatch.** The device at that address is not the phone you paired with (or it was
  reset). Check the address; if the phone was reset, revoke the pairing and pair again.
- **Install says "app not compatible".** Use the APK for your phone's CPU: almost all modern phones
  use `arm64-v8a`; emulators use `x86_64`.

- **No SMS threads in the inbox.** Tap **Set up** and make VictorSMS the default SMS app, then
  allow the SMS permission.
- **A WhatsApp/Telegram room shows as "Matrix".** Detection relies on the bridges' default user
  name prefixes; see `docs/BRIDGES.md`.

- **Signed in but no rooms appear.** Your homeserver may not support sliding sync. Use a recent
  Synapse or a server with native sliding sync.
- **A fleet app says "not_paired".** Turn on External control, then approve the app under
  Settings → Connected apps.

- **The app only shows a blank/home screen.** Expected: this is the scaffold build.
- **APK won't install.** Uninstall any older build signed with a different key, then retry.
- **Building locally runs out of memory.** Use
  `./gradlew assembleDebug --no-daemon -Dorg.gradle.jvmargs=-Xmx1536m`.
- **Will a random SMS control my phone?** No. Remote control is off by default, and even when on,
  a message needs a whitelisted sender **and** the code word, and is only forwarded to
  droidcommand-AI.

## Privacy & data handling

### Incognito keyboard (built, not tried on a phone)

Settings, **Incognito keyboard** (off by default). On: every VictorSMS text box asks your keyboard not to learn
from or remember what you type, so words from your chats are not suggested elsewhere. The keyboard decides whether
to honour this; most major keyboards do, and VictorSMS cannot check. Replies typed inside a notification are drawn
by Android, not VictorSMS, and are not covered. Close and reopen a text box after switching it for it to take effect.

### Lock VictorSMS (built, not tried on a phone)

Settings, **Lock VictorSMS** (off by default). On: VictorSMS asks for your phone's own screen lock (fingerprint,
face, PIN, pattern or password) when it opens and after it has been out of sight for the time you pick under
**Lock after**: 1 minute (the default), 5 minutes, 30 minutes or 1 hour. VictorSMS never sees or stores any of
these; the phone checks them and only tells VictorSMS yes or no. If your phone has no screen lock, the switch is
turned off and says to set one first. If you cancel, VictorSMS stays covered and shows **Unlock**. The lock covers
the main app. Notifications follow their own settings, and the share-to-text screen and the phone keypad, which
open on their own, are not locked. Leaving VictorSMS to pick or open a file counts as time away, which is why the
shortest choice is 1 minute.

### Screen security (built, not tried on a phone)

Settings, **Screen security** (off by default). On: screenshots and screen recordings of VictorSMS come out black,
and the Recent apps view shows a blank card instead of your chats. It covers every VictorSMS screen, including the
phone keypad, call screen and approval screens. Some phones also block casting VictorSMS to a TV while it is on.

- The SMS trigger code word and sender whitelist are stored encrypted, never logged, and refused
  by config export.

- Draft reply sends the persona text and the last 20 messages of that thread to **your PC URL
  only**, and only when you tap it. Before that, VictorSMS checks those messages on the phone: a message that looks
  like a verification code, a password or key, or payment details (a card number, CVV, bank account or IBAN) is left
  out, and phone numbers and email addresses in the rest are masked. The message under the draft says what was left
  out. If every message is left out, nothing is sent and you write the reply yourself. The check is pattern-based:
  it errs toward leaving a message out, but it can't catch every secret (a code written out in words, for example).
  Your saved conversation is not changed. Shadow Mode's earlier texts get the same check. Voice notes send only the draft text and the voice id.

- Twilio credentials (if you add them) are stored encrypted on the phone and used only to talk to
  Twilio over HTTPS. Alias texts and masked calls go through Twilio's servers. The app never
  logs phone numbers, message bodies or tokens.

- **Stored messages are encrypted on this phone.** The conversation archive (saved messages, search index, reminders, scheduled texts) is an encrypted database. Its key is kept in the Android Keystore and never leaves the phone: it is not shown, exported or backed up, and there is no recovery. The persona text, saved personas, voice consent list and import originals are encrypted the same way. Settings shows the state on its first line. Not yet encrypted: email, the SMS/MMS send journals, the Matrix message store of accounts that logged in before 25 December 2026 (see the next point), attachments, generated voice notes and plain settings.
- Matrix session tokens are stored per account, encrypted with a key in the Android Keystore (a login made from 25 December 2026 on also encrypts its Matrix message store: rooms, saved history and encryption keys. An account that logged in earlier keeps an unencrypted store, and Settings names it under "Matrix chats". To encrypt it, remove the account and log in again; that deletes its saved history and this phone's Matrix keys, so encrypted-room messages can stay unreadable unless you have key backup or another verified session). Tokens
  are never written to logs.
- Messages, contacts and the blocklist stay on the device. Nothing goes to third-party clouds by
  default.
- Offload to Victorious's PC goes only over the encrypted mesh, only for features you turned on.
- Online caller lookup is opt-in.
- Phone relay traffic is end-to-end encrypted (mutual TLS 1.3, pinned keys that never leave each
  phone's Keystore). Mirroring texts to another phone is off unless you turn it on for that phone.
- **Voice-clone / persona consent gate:** voice cloning and persona features may only use
  **Victorious's own voice** or voices of people who gave explicit consent. The app will refuse to create
  a voice or persona from anyone else's recordings. (planned)
- Status reports to the fleet never include message bodies, phone numbers, the code word or the
  whitelist.

## Config export/import over the bridge
- `config.export` returns only allowlisted, non-secret settings (assistant LLM/TTS URLs and model, PC lookup URL). The code word, whitelist, tokens, numbers and message bodies are never exported.
- `config.import` needs a nonce, timestampMs and ttlMs, and is a dry run unless `dryRun:false` is set. A real import is held as pending until you approve it on this phone. Poll it with `config.import.status`. An import can never enable external control or remote commands.
- Used nonces are now saved encrypted until they expire, so a restart doesn't reopen the replay window.
- Bridge badges come from the mautrix `m.bridge`/`uk.half-shot.bridge` state first, then from the bridge bot being in the room, and only then from the member-ID prefix.

## Email (new)

* **Add an account:** Settings → Email accounts → manual IMAP/SMTP. TLS is required (implicit TLS or STARTTLS; plaintext is never offered). Certificates are validated; for a private server you may pin its certificate SHA-256. Passwords are stored encrypted (Android Keystore) and never leave the phone. Sign-in with Google/Microsoft needs this project's own OAuth registration and is **not available** in this build: use an app password.
* **Inbox:** texts, email, Matrix and alias chats appear together with a channel badge and the SIM/account under the title. Filters: All, SMS, Email, Matrix, Alias, Unread. Each filter shows how many unread conversations it holds, for example "SMS (3)", and Unread shows the total; search covers names, addresses, accounts and text. Two contacts with the same name stay separate rows; the same person over SMS and email has two rows, and each reply goes out on its own channel and identity. A failed send never switches channel.
* **Compose / Reply / Reply all / Forward / Cc / Bcc / attachments / drafts:** replies use the account the mail arrived on and honour Reply-To; threading headers are kept. Incoming attachments over 25 MiB are not downloaded into the app (the message text and its other attachments still arrive); the message now shows a notice naming the attachment(s) left out, and forwarding such a message shows a warning that they are not included (added 19 December 2026). Built, not tested on a real mail account.
* **Outbox:** sends are queued on the phone. If the connection drops after the server may have accepted a message the state is **UNCERTAIN**: it is never re-sent automatically; choose "Send again anyway" (same Message-ID) or "It arrived". "Discard" drops a message that has not been sent and removes it from the Outbox.
* **Remote images are blocked** in HTML mail by default (per-message "show"); scripts, forms and frames are always removed.
* Email-only use needs neither the default-SMS role nor Matrix; SMS-only use needs no email login.

## Drafts from your PC (VictorLinux)

A paired DroidCommand can hand an SMS/email **draft** to VictorSMS (pair it under Settings → Connected apps and tick *Drafts*, separate from *Send*). VictorSMS shows recipients, the sending identity you choose and the contents. **Only your Send button submits it**; Decline sends nothing; a repeated hand-off of the same draft only shows its current state.

## MMS

VictorSMS parses the MMS WAP push and starts the carrier download (`SmsManager.downloadMultimediaMessage`). When the download finishes, it decodes the message (sender, recipients, subject, date, text and attachment parts) and inserts it into the phone's MMS store, so it shows up like any other MMS. If decoding or the insert fails, the raw message is kept on the phone for a later retry and is never guessed at (at most 20 copies / 32 MiB, oldest dropped first). If the download itself fails (the carrier or phone reports an error, nothing arrives, or the message is larger than VictorSMS can open), you get one notice, "A picture message could not be downloaded", with a short reason. It never shows the sender or any content. A download that failed with a carrier error or came back empty, could not start, or got no answer within 30 minutes is listed at the top of **SMS activity** under *Picture messages that did not download*, with the time it arrived and how often it was tried. Tap **Try again** to download it once more on the SIM that received it, or **Dismiss** to forget it. Nothing is retried unless you tap. The list keeps an entry for 7 days (at most 20); carriers often delete an undelivered picture message sooner, so a retry can still fail and the sender may need to send it again. Messages too large to open, or that could not be saved, are not listed because a retry would not help (built, not device-tested). MMS from a number or keyword set to *Block* go to the spam folder instead (text only); *Silence* stores them as read with no alert.

**Sending carrier MMS** (pictures and voice notes, from the conversation's MMS composer or an approved assistant draft): just before handing the MMS to Android, VictorSMS saves it in the phone's MMS store as *outbox*, with its caption, attachments, recipient and the SIM it goes out on. Android does not do this for the default SMS app. When Android reports the result, the message moves to *sent* or *failed* once. If the phone already has a row for the same message, VictorSMS reuses it instead of adding a second copy. "Sent" means the carrier accepted it, not that it was delivered.

Needs a SIM with MMS service to verify on a real phone. None of this has run on one yet.

**MMS in the conversation:** received and sent MMS appear inline, mixed with texts in date order. Pictures show as small thumbnails (tap for a larger view); voice notes and audio have a play button that stops when you leave the screen; captions show as text; anything else shows as "[Unsupported attachment]" and is never opened. Your own MMS show *sending*, *sent* or *failed* and the SIM used. MMS from a blocked number are hidden. Files are read only when shown, with size limits (pictures 4 MiB, audio 1 MiB, text 5,000 characters). Needs a real phone to verify.

## Background mail sync

While at least one email account is set up, Android checks INBOX for new mail about every 15 minutes whenever there is a network (JobScheduler; Android decides the exact time and may delay it in Doze). Background sync only fetches. Queued outgoing mail is sent only while you are in the app. Removing the last account stops background sync. Nothing about your mail is written to logs.

## Your own SIP/VoIP (in progress)

Server: `VictorLinux/voip` (`victor-voip`), see its README. Phone: VictorSMS can parse the provisioning JSON that `victor-voip add-device` prints (TLS + required SRTP + pinned server certificate only; anything weaker is refused). In the **voip edition** the Linphone call engine now **pins the server certificate**: before registering, VictorSMS connects to your server, reads the certificate it presents, and registers only if its SHA-256 matches the pin from `add-device` (either the certificate fingerprint or the public-key fingerprint). A self-signed server is accepted only when it matches the pin; on a mismatch, an unreachable server or a bad pin, nothing is registered and the status line says why (it never shows the pin, password or certificate). Linphone is then given only that pinned certificate as its trusted root, and the phone's normal certificate store is not used. The edition compiles, but the engine, Telecom integration (`SipConnectionService`, own phone account) and the Settings → SIP / VoIP screen are **untested on a device and against a real server**. A server certificate issued by a CA whose certificate the server does not send may be refused (it fails closed). The standard edition has no SIP engine and says so. Linphone is GPLv3: enabling it requires relicensing VictorSMS (you chose this) and conflicts with the proprietary Twilio Voice SDK already linked, which needs a decision before release.

### Setting up the SIP account (voip edition)

Settings → **SIP / VoIP** → **Set up (scan QR or paste)** opens a guided setup screen (voip edition only; the standard edition keeps the plain paste box):

1. On your server run `victor-voip add-device`. Either **Scan QR code** (the camera opens; VictorSMS asks for camera permission only then) or paste the JSON it printed. A `victor-voip:` prefix or a Markdown code fence around the JSON is accepted; anything over 4 KB, or anything that is not TLS + required SRTP + a valid SHA-256 pin, is refused with a short reason that never repeats what you pasted.
2. Review the **server** (`host:port`), the **account**, and the **certificate pin** shown as `AB:CD:…` (the format `openssl x509 -fingerprint -sha256` prints). The password is never shown.
3. Optional but recommended: **Test connection**. VictorSMS connects over TLS, reads the certificate the server presents and checks it against the pin (`CertPin`, the same check the call engine uses). It reports "Connected" or "Refused: <reason>"; no data is sent and nothing is trusted on a mismatch.
4. Tick **This pin matches what victor-voip printed** and tap **Confirm and save**. The account is stored encrypted (Android Keystore, `EncryptedSharedPreferences`), then the phone account is registered and the engine starts.

The screen blocks screenshots, and neither the password nor the pin is ever logged. Status: built and unit-tested on the JVM (parsing and validation); the screen, the scanner and the test connection have **not** been run on a device or against a real server.

## Conversation archive and import (built; not yet tried on a phone)

*Victorious Framework. Status: the screens and engine are built and tested on a computer (JVM, an Android-SQLite simulation and a Compose
simulation in CI). **No one has used them on a real phone yet**; expect rough edges. Saving new texts as they arrive is **off** unless you switch it on (see below).*

**Import a conversation:** Settings → *Saved conversations (import)* → *Import a conversation* → choose the export file. You can also share a file
to VictorSMS from another app (for example WhatsApp → *Export chat* → VictorSMS). You then see a **preview before anything is saved**: the people
found, how many messages, the date range, how many are new and how many are already saved, any problems, and warnings (assumed time zone,
ambiguous day/month order). If the file does not say which side is you, you are asked which sender you are; nothing is guessed. Tap *Save
conversation*. The original file is kept untouched.

**Update a conversation later:** open it under *Saved conversations* → *Update conversation* → choose the newer export. Messages already saved are
recognised and not duplicated; two identical texts ("ok", "ok") are kept as two; messages missing from the newer file are **never deleted**. If the
times in the new file look uniformly shifted (a time-zone or daylight-saving difference), you are offered a shift to tick; it is never applied for you.
If the same message appears with different text, it is listed as a **conflict** and nothing is overwritten: choose *Keep saved*, *Use new* or *Keep both*.

### Schedule a text

Open a saved, one-to-one SMS conversation and tap **Schedule a text**. Write the message, choose the date and time, and confirm the recipient and contents.
Choose an active SIM or use Android's default at send time. Open **Settings → Scheduled texts** to check the queue and cancel pending texts. Android can delay the alarm.
Texts more than 15 minutes overdue are marked **Missed**. A text interrupted during submission shows **Unknown outcome** and stays out of the send queue.
If the saved number changes or a chosen SIM becomes inactive, the scheduled text fails before dispatch.

### Follow-up reminders (built, not device-tested)
On a saved conversation, under **Follow-up reminder**, tap **4 hours**, **1 day**, **3 days** or **1 week**. When that time comes, VictorSMS looks at the conversation: if nobody has written to you since you set the reminder, you get a notification ("No reply yet from …", plus nothing else); if a reply has arrived, you hear nothing. It only reminds you: it never sends or drafts anything. One reminder per conversation; **Cancel reminder** removes it, and **Dismiss** clears one that already fired. The notification text is hidden on the lock screen. If notifications are off for VictorSMS, the fired reminder still shows on that conversation's screen. Android may delay the alarm a little, and a reminder that comes due late (phone off) is still shown.

### Stored messages encrypted on this phone (built, not device-tested)

The first line of **Settings** says how your saved messages are stored:

- **Stored messages: encrypted on this phone.** Normal state.
- **Not encrypted yet.** The one-time move from the old plain archive did not finish. Your messages are still there and work as before; it tries again the next time the app starts. Nothing was deleted.
- **Locked right now.** The phone's key store did not answer. Nothing was deleted. Live saving pauses and reminders wait; restart the app (or the phone) to try again.

If the phone's key store loses the key (this can happen after some resets), the app cannot read the old encrypted archive. It moves that file aside, keeps it, starts a new empty archive, and tells you in Settings. There is no way to recover the key, on purpose. Import your backups again if you need the old messages.

### Send history, spam and voice notes encrypted (built, not device-tested)

Below the stored-messages line, **Settings** also shows **Send history (texts and picture messages)**. Normal state: *encrypted on this phone*. *Not encrypted yet* means the one-time move did not finish; sending works as before and it tries again at the next start. *Locked right now* means the phone's key store did not answer: texts still send, but the history of what you send during that run is not kept; restart the app to get the saved history back. If the key is lost, the old journal is set aside (not deleted) and a new one starts, and Settings says so. The spam folder and generated voice notes are encrypted too. When you play or share a voice note, the app makes a temporary readable copy for that moment; it is removed the next time the app starts.

### Send a voice note by MMS or to a Matrix room, and play Matrix audio (built, not device-tested)

- **In a text conversation:** after you make a voice note, tap **Send as MMS**. The MMS composer opens with the note attached. Nothing is sent until you tap **Review** and then **Send MMS**. An MMS can only carry MP3, M4A or AMR audio; if your PC voice service returns WAV, the app says so instead of attaching it. The app asks your PC for MP3.
- **In a Matrix room (including bridged WhatsApp, Telegram and Signal rooms):** tap **Send to room**. A box asks "Send this voice note?" and names the room; it is uploaded only when you tap **Send**. In a bridged room it reaches the chat on the other side too.
- **Playing audio you receive in a Matrix room:** voice and audio messages show **Play** with the length. They are downloaded only when you tap Play, played from memory and never saved on the phone. Files over 20 MB are not played.
- Phone call audio is still not bridged: a call placed through another paired phone happens on that phone.
- Voice notes still need a voice you registered as your own or one whose owner agreed. Nothing here sends by itself, and a remote app cannot send a voice note.

### Translate a message or a draft (built, not device-tested)

Translation runs on your own PC, through the same PC LLM URL that drafting uses (Settings, Assistant & persona). There is no online translation service.

- **A received or sent text:** tap the text bubble, then tap **Translate**. In an MMS, tap **Translate** under the bubble. In a Matrix room, tap the message and then **Translate** in the row that opens.
- **The box that opens:** choose a language (or type another under **Other language** and tap **Use**), then tap **Translate**. Nothing leaves the phone until you tap Translate. The translation appears with a **Copy** button. The language you used becomes the default for next time (English at first).
- **Your draft:** with text in the compose box, tap **Translate** in the assistant row above it. After the translation appears, tap **Use in composer** to put it in the compose box. It is not sent; you review it and tap Send as usual.
- Translations are kept only while the box is open and are not saved.
- If no PC is set up, or the PC cannot be reached, the box says so. Texts longer than 4,000 characters are not translated.

### Search by meaning on your PC (built, not device-tested)

On **Search saved messages**, turn on **Search by meaning on PC (beta)** (off at first). Type your words, then tap **Search by meaning now**. Your search words and the text of saved messages that match the filters you set go to your own PC over the mesh, which compares what they mean. Messages with a similar meaning are added to the keyword results, and a message found both ways is listed first. Nothing is sent while you type, and nothing goes to an online service. If the PC is not set up or cannot be reached, you keep the keyword results and a note says why. Your PC needs the VictorSMS PC service with VSMS_EMBED_MODEL set to an embedding model that is already installed (for example nomic-embed-text). At most the newest 1,500 matching messages are compared. Results are kept only while the screen is open.

### Search saved messages (built, not device-tested)
Settings → **Search saved messages** (or *Saved conversations* → **Search all**). Type at least two letters; results appear as you type, best match first, each with the conversation, who wrote it, the date and a short piece of the message with your words highlighted. Tap a result to open that conversation at that message, outlined in cyan. The last word you type also matches the start of longer words ("dinn" finds "dinner"); capitals and accents do not matter.

Narrow the results with the chips: **source** (sms, telegram, ...), **who** (anyone, sent by me, from them, bot drafts), and **date** (7 days, 30 days, 1 year, or *Custom* with dates like 2026-03-07). The **Contact** box limits results to conversations whose name or number contains what you type. By default every word must appear; the first switch lets any word match. The second switch adds related words from a small built-in English list ("cancel" also finds "postponed"); it is off by default, runs on the phone only, and the screen lists the extra words it used. Smarter search on your PC is not available yet.

Nothing you type here is stored, logged or sent anywhere, and no other app can use this search. Results cover only conversations saved on this phone (imported or saved live). If a result's message was deleted since, the conversation opens at its latest messages with a note.

### Send a text and check its status

Tap **New text** in the inbox. Enter a number and tap **Choose SIM** to list active SIMs or eSIMs. Android asks for phone permission when you open the SIM picker.
VictorSMS remembers the choice for that number. You can select a different SIM for a scheduled text or when approving a draft or a paired app's request.
Under the text box, a line appears once a text gets long: how many characters are left in a one-part SMS, or how many parts it will be sent as. One special character or emoji makes every part shorter (70 characters instead of 160). From a Twilio alias each part is billed. Above 10 parts it warns that some carriers turn long texts into MMS or refuse them. Nothing is cut or blocked; the count is an estimate (built, not device-tested).

Check the thread or **Settings → SMS activity** for the result. **Sent** confirms Android reported successful submission for every part. **Delivered** requires
a positive carrier report for every part. **Partially sent** means some parts succeeded and some failed. If Android returns no conclusive result within two
minutes, the text shows **Outcome unknown**. A late callback can update it. VictorSMS never automatically resends these messages.

**Undo and delete:** each import has *Undo this import* (removes only the messages that import alone added). *Delete…* removes the messages and the
search index, and lets you choose whether approved facts, summaries and the original files go too. Both ask first.

**Supported files:** CSV, JSON, SMS Backup & Restore XML, WhatsApp "Export chat" text, Telegram Desktop chat exports, Signal chats exported as text, Facebook Messenger and Instagram message files (JSON), Google Voice text threads from Google Takeout (.html), pasted text with dates, and ZIPs of those. HTML is not
supported. **Slack:** a Slack workspace export (Admin: Export data; free plans only export public channels) has one JSON file per channel per day; import a day file or the ZIP. VictorSMS reads names, text and times (whole seconds), turns Slack link markup into plain text and lists file names; join, leave and topic entries and bot notices are skipped. The wizard asks which sender is you. Where the file has no profile name you see Slack user IDs. **LINE:** in a chat choose the menu, *Other*, *Export chat history* (the wording varies by version), send yourself the .txt and import it (or a ZIP). VictorSMS reads names, text and times (to the minute; no time zone is in the file, so your chosen zone is assumed); photos, stickers and files are noted by type only; joins, calls and unsent notices are skipped. The wizard asks which sender is you. **Skype:** Skype's "Export your data" gives a messages.json with every conversation in it. VictorSMS imports one conversation at a time, so cut the file down to a single entry in "conversations" first; a file with several is refused. It reads names, text (formatting and quoted replies removed) and times; pictures and files are noted by type only; calls and member changes are skipped. The wizard asks which sender is you. **Discord:** Discord has no export in the app; the third-party DiscordChatExporter tool can write one channel as **JSON**, which VictorSMS reads (text, times, attachment names; embeds keep only their text; join and pin entries are skipped). The wizard asks which sender is you. **Telegram:** in Telegram Desktop open one chat, choose *Export chat history*, set the format to **JSON** (HTML, the default, also works: import messages.html, or the ZIP of the export folder; JSON is the more exact), then import result.json or the zip. Telegram does not say which messages are yours, so the wizard asks who you are. Photos, voice notes and files are not imported, only a note that one was there; formatted links keep their visible text but not their address; join/call/pin entries are skipped. An export of the whole account (several chats in one file) is refused: export one chat at a time. **Signal:** Signal does not offer a plain export itself, and its own backup file is encrypted, so VictorSMS does not read it. On a computer, a tool such as signalbackup-tools (using your 30-digit backup passphrase) can write each chat as text (--exporttxt), or the signal-export tool can write Markdown from Signal Desktop. Import those .txt or .md files, or a ZIP of them. The text format does not say which person is you, so the wizard asks (the Markdown format marks you as "Me"). Times have no time zone, so your chosen zone is assumed. Attachments are listed by name only. **Facebook Messenger / Instagram:** in Accounts Center choose *Download your information*, pick messages, format **JSON**, then import the message_1.json files (or the ZIP). Facebook also asks who you are, repairs its broken accent and emoji encoding where it can, and skips calls, unsent messages and reactions. **Google Voice:** in Google Takeout choose only *Voice*, then import the "... - Text - ....html" files (or the ZIP). Your own messages are marked "Me" and are read as sent by you; times keep their own offset. Only the text is imported, not pictures, voicemail or call records; picture-only messages are left out and the preview says how many. **TextNow:** its help centre ([How to Export Your Conversations — Android](https://help.textnow.com/hc/en-us/articles/360053936194-How-to-Export-Your-Conversations-Android))
says the feature is Android-only; the file format is not published, so there is no dedicated TextNow reader. If the export is CSV, JSON or text with
dates, the wizard can read it (you may need to name the columns). Importing it saves *history*; it does **not** give VictorSMS access to your TextNow
number and never sends from TextNow.

**Imported history never causes replies.** Old messages are never treated as new ones. Automatic replies are not connected to anything yet.

**Save new texts too (off by default):** under *Saved conversations*, switch on **Also save new texts here as they arrive and are sent**. From then on each
text you receive or send is also copied into a saved conversation for that number. This never sends or answers anything, and the conversation is **not** visible to
any assistant app until you switch that one conversation on. Spam you block is not copied; a text that contains your fleet code word is never copied. Texts you
send that a bot drafted (a draft from your PC, or a remote request you approved) are kept but marked as not yours, so they never shape your writing style.
Texts already on your phone are not copied in retroactively; import an *SMS Backup & Restore* file for older history, and it joins the same conversation without
duplicates. Be aware that one-time codes from banks and shops will be saved too once this is on.

### Let your assistant read a conversation (built; never tried on a phone)

*Victorious Framework. Status: built and tested on a computer only. droidcommand-AI's side is built too, but the two apps have **not** been run against each other.*

This lets droidcommand-AI (and, through it, your bots) **read** a saved conversation so it can summarise it or draft a reply for you to review. It cannot send,
change or delete anything through this, and it can only ever see conversations you switch on one by one. Everything is **off** until you turn it on.

1. **External control** must be on (Settings), and droidcommand-AI must be approved under **Connected apps**.
2. Under Connected apps, tick **Archive read** for droidcommand-AI. This is separate from *Read-only* on purpose, because message text leaves VictorSMS.
3. Open the conversation under *Saved conversations* and switch on **Let my assistant (droidcommand-AI) read this conversation**. Switch it off at any time; it
   takes effect at once. Conversations you never switch on look, to the other app, as if they do not exist.
4. On the conversation screen you see the **latest requests** from apps: which app, what it asked, when, how many items. Never the text it read.

Upgrading VictorSMS, or restoring an older backup, leaves every conversation switched **off**. Deleting a conversation also removes its request log.
Anything the assistant reads goes wherever your droidcommand-AI inference policy sends it (this device, your PC, or a cloud model you confirmed); check that
policy in droidcommand-AI before switching a private conversation on.

### Review an assistant draft

Pair DroidCommand-AI under **Connected apps** and grant both **Archive read** and **Drafts**. Enable assistant access on the
saved SMS conversation. An updated DroidCommand-AI can hand off a draft from that conversation. Open the notification or
choose **Settings → Drafts to review**. Check the phone number and text, edit the message if needed, then select **Send** or
**Decline**. Choose the sending SIM before approval. A change to the stored recipient or removal of a grant blocks submission.

## Licences of included libraries

- **SQLCipher for Android** 4.21.0 (net.zetetic:sqlcipher-android), used to encrypt the archive. Community Edition licence:

  Copyright (c) 2008-2023, ZETETIC LLC. All rights reserved.

  Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:
  * Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.
  * Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.
  * Neither the name of the ZETETIC LLC nor the names of its contributors may be used to endorse or promote products derived from this software without specific prior written permission.

  THIS SOFTWARE IS PROVIDED BY ZETETIC LLC ''AS IS'' AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL ZETETIC LLC BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

  SQLCipher includes **OpenSSL** (Apache License 2.0) and **SQLite** (public domain).
- **AndroidX SQLite** 2.7.0 (Apache License 2.0).
- **ZXing** and zxing-android-embedded (Apache License 2.0), for QR codes.

## Review sent SMS and try Shadow Mode

Open an existing SMS conversation and choose **Review sent replies**. Select a reply
you wrote yourself. The sent folder can include messages generated by other apps.
Remove sensitive details in **Example to keep** and choose **Add edited example**.
This updates the active persona locally. It applies across contacts. Future drafts may
share the example with your PC. Named snapshots and the original SMS stay unchanged.

To test first, pin a model in Assistant & persona. Choose **Preview test** before adding
the example. Check the destination, active persona and earlier conversation text,
including the other person's messages. **Run on selected PC** shares the displayed
prompt with that server. Only proceed if sharing the entire preview is appropriate.
Cancel the preview to keep it local. The comparison stays on screen only.
The original answer and later rows are excluded from the transcript. A repeated answer
in earlier texts or persona examples may block the test. This is a qualitative comparison,
not a guarantee that a model has never seen the answer. No SMS is sent.

### Compare two PC models

In Assistant & persona, tap **Find PC models**, then **Open comparison** under "Compare two PC models". Pick two
different models and write a made-up task, such as a friend asking about dinner. Text with long numbers, email
addresses or links is refused, so real messages stay out. **Ask both models** sends only that task and a short
drafting instruction to your PC, not your persona or any saved message.

The replies show as Reply A and Reply B in a random order. Rate each one: how many edits it needs, whether it broke
the task's rules, and whether it is unsafe. The model names appear after both are rated. Reply time is shown but
never decides: a faster model never beats a better-rated one, and equal ratings give no pick. An unsafe or failed
reply rules that model out. The result is only a suggestion. To use a model for drafts, select it in the list
above. Nothing is saved and nothing is sent.

### Teach Mode in a SIM conversation

In an existing SIM thread, approve at least two training replies in Teach Mode under one profile. When a pattern appears, tap **Draft reply** and choose that profile in the PC preview. Only the displayed style hints are added for this request. The usual persona and filtered chat still go to your PC if you confirm. Exam lessons are excluded. Tap the selected profile again to remove it. The option starts off for each new draft. It neither changes the saved persona nor trains model weights.

1. Open an existing SMS thread. **Take over** hides the drafting, voice and replay controls. **Resume AI** restores them. You still tap Send yourself.
2. Tap **Teach off**, turn on **Review my new replies**, choose a training profile name and close the panel. This works independently of takeover. The profile keeps examples separate from your active draft persona.
3. Type and send a reply. Tap **Teach on** to see eligible replies after carrier submission succeeds. Tap a reply to edit, or **Skip**. Prefilled, copied-from-receipt and assistant drafts remain excluded until you clear the composer. Some phones may not match a send receipt to a thread. Pasted text can appear as typed, so approve only your own words.
4. For immediate style guidance choose **Use reply in drafts only**. This adds the edited text to the active persona across contacts. Future drafts can share it with the PC.
5. For model training, describe the situation in your own words, remove identifying details and approve the pair. Common codes, links and long numbers are filtered, but you must check both fields. Reserve different threads for the exam. A thread keeps its original split while examples remain in that profile. Keep exam replies out of all model prompts and training.
6. Review the saved examples. **Export** writes readable JSONL for one profile. Choose a private local folder, transfer it privately to your PC and use the local persona trainer. Include both training and exam threads. Use one complete export at a time. No training starts on the phone.

Turning learning off, leaving the screen or recreating it clears pending reviews.
The last 100 tracked sends are eligible per session. Deleting saved examples has
no effect on the original SMS, independent style examples, exports or existing adapters.

## VictorChat Model Center

Open **Assistant & persona → VictorChat Model Center**. Pick a size and edition.
Start with Qwen3.5 0.8B for smaller transfers. Standard uses Unsloth's GGUF.
Open uses a community modification distributed by mradermacher. Either edition
may invent details or misunderstand plans. Review each draft.

- **Download** shows the size before connecting to Hugging Face. Leave the
  screen open. A cancelled or interrupted download must restart from the beginning.
- **Import** accepts the exact Q4_K_M file shown. A different quantization or
  revision fails verification. Space for a temporary copy and 64 MiB of headroom
  is required. File size does not predict runtime memory use.
- **Export** writes to the destination you choose. Pick local storage for offline
  use. A cloud-backed provider may upload the copy. Discard incomplete exports.
- **Remove** deletes only the app's private copy. Other apps can import an
  exported file if their GGUF runtime supports its architecture and template.

Phone storage and PC drafting are independent. Use **Find PC models** with the
configured VictorSMS service to list approved models. If a local tag has the
matching fingerprint prefix, you can select that PC entry from the catalog.
Selecting a PC model changes future drafts. A phone download alone never
changes drafting, enables on-device inference, trains an adapter or sends SMS.


## PC node status (Settings, Assistant & persona)

Tap **Check PC node** to see whether your PC can draft (LLM), make voice notes (TTS, with the number of consented voices), search by meaning (embeddings) and which approved models it has. It also shows how many drafts from your PC are waiting for your review.

- It checks the PC LLM URL you set, plus any other addresses you type under "Other PC addresses to check". It only checks when you tap the button. It never scans your network and never checks in the background.
- Your PC token is sent only to the PC LLM URL you set. Another address that asks for a token is shown as needing its token.
- An older PC service without the new status answer is read through its older status, with less detail.
- This only reads status. It never sends, approves or declines a draft.
- Needs the updated pc/shim.py on the PC for full detail.


## Encrypted mail cache

The mail cache (accounts, cached mail, drafts, outbox) is encrypted on this phone. An older unencrypted cache is converted the first time this version opens it, and the old file is removed only after the encrypted copy has been checked.

Settings shows "Mail cache: ..." next to the stored messages and send history lines. If the phone's key store was reset, an earlier copy that cannot be unlocked is kept on the phone, not deleted. If the key store does not answer, mail is kept only in memory until VictorSMS restarts, and nothing is deleted.

Mail attachment files saved for drafts and the outbox are not encrypted yet.


## Encrypted mail attachments

Attachments saved with mail drafts and outbox messages are encrypted on this phone. Attachments saved by older versions are converted when the app starts or when the draft is opened.

If the phone's key store was reset, an attachment that can no longer be unlocked is kept on the phone, moved aside, not deleted. The message is not sent without it: a waiting outbox message is marked failed with a note, and you can discard it. If the key store does not answer for a moment, nothing is changed and you can try again later.


## Cleaning up mail attachments

Attachment files saved with mail drafts and outbox messages are removed when the draft is deleted, when a draft is saved again with fewer attachments, and when an outbox message is sent or discarded. Messages still waiting, failed or uncertain keep their attachments. When the app starts it also removes leftover attachment files that no draft or outbox message uses any more. If the mail store cannot be unlocked at that moment, nothing is removed.


## Saved mail drafts

Open Settings, Email accounts, then Drafts. The list shows your saved drafts, newest first. Tap one to continue editing it. Save draft updates the same draft. Send moves it to the Outbox and removes it from Drafts. Delete (on a draft, or Delete draft in the composer) asks first, then removes the draft and its attachments.

If an attachment of a draft cannot be unlocked, the draft shows a note and Save and Send are turned off for it, so its attachments are not lost.


## Forwarding email with attachments

When you forward a received email, its attachments are now included, and you can remove any of them before sending. Attachments up to 5 MiB are saved on this phone, encrypted. Larger attachments (up to 25 MiB) are not saved, and the forward screen says they are not included. Emails received before this feature was added have no saved attachments; the forward screen says so.

While the saved attachments are loading, Send, Save draft and Attach files are turned off, and the screen says the attachments are loading.


## Limits for saved attachments and for attachments in the email composer

Saved attachments of received emails use at most 50 MiB on this phone. When that is full, the saved attachments of the oldest emails are removed first. If you forward one of those older emails, the forward screen says its attachments are no longer kept on this phone, so they are not included.

The email composer allows up to 8 attachments and 10 MiB in total. Attachments that come from a forwarded email or a resumed draft count toward these limits. When the limit is reached, Attach files is turned off. If a forwarded email or draft already has more than 8 attachments or more than 10 MiB, nothing is removed for you: remove attachments until it is within the limit, then you can save or send.


## Reminders on messages

Long-press a message in a saved conversation and choose Remind me. Pick In 1 hour, Tonight 6 PM, Tomorrow 8 AM, Next week, or a time of your own. At that time VictorSMS shows a reminder. Unlike a follow-up reminder, a message reminder always appears, even if someone replied.

You can do the same in a text conversation (tap a text or a picture message, then Remind me) and in a Matrix chat (tap a message, then Remind me). The message then shows "Reminder:" and the time. Tapping the reminder opens that conversation or Matrix chat. Messages still being sent cannot have a reminder. While the saved conversations are locked, new reminders cannot be set.

To see all reminders, open the Inbox menu (Accounts) and choose Reminders. The list shows upcoming and fired reminders, both message reminders and follow-up reminders. Use Cancel to stop a waiting reminder, or Dismiss for one that already fired. Tap a reminder to open its conversation at that message. If the message was deleted, the reminder says "Message no longer on this phone".

Reminders only remind you. Nothing is sent.


## Snoozing a chat

Long-press a chat in the Inbox and choose when it should come back: 1 hour, Tonight 6 PM, Tomorrow 8 AM, Next week, or a time you pick. The chat leaves the Inbox and stays quiet until then. Texts, picture messages and Matrix chats from a snoozed chat do not show notifications while it is snoozed. The messages still arrive and are still marked unread.

Inside an SMS conversation, a Matrix room or an email conversation, tap Snooze at the top to choose the same times (it reads "Snoozed" while snoozed; tap it to unsnooze or change the time). Picture messages are part of the SMS conversation, so the same button covers them.

Snoozed chats are listed under "Snoozed (n)" at the bottom of the Inbox. Long-press one there to unsnooze it now or change the time. When the time comes, the chat returns to the Inbox by itself. A new message does not end a snooze.

If the saved data is locked, snoozing is refused with a message and nothing is changed.


## AI draft labels on alias and Matrix messages

A text you send from a Twilio alias or a Matrix room after Draft reply is labelled "AI draft you sent as written" or "AI draft you edited", like texts from your SIM. Alias messages also show Twilio's delivery status; if Twilio has not confirmed delivery, they say "Delivery unconfirmed". Nothing is resent because a confirmation is missing.

Draft reply also leaves out a message that contains a "Bearer" token before anything goes to your PC. Ordinary sentences that use the word "bearer" are not affected.

Draft reply also leaves out a message with a password in a web address (`https://name:password@site`), a pasted "Authorization: Basic" header, or a link that carries a token, key or password in its address (`?token=...`). Ordinary links are not affected.


## Privacy of the audit log and draft status

The Audit log shows which app asked, what it asked for and what happened. If an app that is not allowed asks with an unknown request name, the log shows "unknown" instead of whatever that app sent.

When a paired computer checks the status of a mail draft that failed, the reply no longer includes email addresses or phone numbers that the mail server's error mentioned. You still see the full detail on the review screen on this phone.


## Search in a Matrix room or email conversation

Open a Matrix room or an email conversation and tap **Search**. Type words; every word must appear. The label shows "1 of 3", and the arrows move to older or newer matches. The current match is outlined.

In a Matrix room, only messages already loaded are searched. Tap **Load older** to include earlier messages. In email, the subject, the message text and attachment names are searched.


## Local-only mode

Settings has a **Local-only mode** switch, off by default. When it is on, VictorSMS does not contact your PC for Draft reply, Shadow Mode, the summarizer, translation, search by meaning, voice notes or the PC check. You see: "Local-only mode is on. Turn it off in Settings to contact your PC, or draft manually."

You can still write replies yourself. Search on this phone keeps working. Turning the switch off lets PC requests work again. Importing settings from another app cannot turn Local-only mode off.


## Draft reply leaves out more secrets

Before a Draft reply or Shadow Mode request goes to your PC, VictorSMS leaves out messages that look like secrets. It now also leaves out a verification code written in words ("your code is four eight two nine") and a password given with a short label such as "pw: hunter2" or "wifi is Bluebird42". A password with no label can still slip through, so check the preview before you tap Send to PC.


## Summarizer and Translate leave out secrets

The Summarizer / triage bot now checks what you paste before it goes to your PC. Messages that look like verification codes, passwords or payment details are left out, and phone numbers and email addresses are masked. If everything was left out, nothing is sent.

Translate does not send a message to your PC when it looks like a code, a password or payment details. Other messages have phone numbers and email addresses masked first, so the translation can show [phone] or [email].


## Persona text is checked before it goes to your PC

Draft reply and Shadow Mode send your persona text to your PC along with the conversation. VictorSMS now leaves out persona lines that look like verification codes, passwords or payment details, and masks phone numbers and email addresses in it. Your saved persona on the phone is not changed.


## Local-only mode and caller lookup

When Local-only mode is on, VictorSMS also does not ask your PC who is calling. Contacts and the blocklist on the phone still show a name when they know one.


## Voice notes and secrets

If the draft looks like a verification code, a password or payment details, VictorSMS does not send it to your PC to make a voice note. You see that it was not sent. Ordinary drafts, including ones with a phone number, are still spoken as written.


## Preview a character card before saving

In Assistant & persona, Import a character card: a JSON file, a PNG card picture, or a zip or `.charx` card. VictorSMS shows the style and examples it would add, and names the fields it leaves out, such as instructions and extensions. Web links are removed. Tap Save to add it, or Cancel to leave your persona as it is. After a save, Roll back card puts back the persona from before that card. A picture or `.charx` file that holds no card imports nothing. **Export card** saves the active persona as a plain Character Card V2 file you pick; it holds the persona as its description and nothing else.


## Search by meaning and secrets

If your search words look like a verification code, a password or payment details, VictorSMS does not send them to your PC. Keyword results on this phone still show. Saved messages that look like secrets are not sent to the PC for search by meaning.

## Night School scheduling

Use the [optional idle trainer](../pc/persona/README.md#optional-ubuntu-idle-training) on a private PC with a reviewed export. Review each candidate before promotion.

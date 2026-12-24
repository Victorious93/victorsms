# Provider audit — what VictorSMS does today

Roadmap item 1 (first pass, 13 December 2026, `main` at `ed4871a`). Read from the source code only.
Nothing here was run on a phone or against a carrier, mail server or Twilio account, and carrier,
Android platform and Twilio limits were **not** checked against their published documentation.

## Channels

`comms-core/.../Providers.kt` is the one table of what a conversation label can send.

The Matrix and email ceilings are the table's values, applied by the scheduler; this pass did not check that
direct sends apply them.

| Channel | Send | Text ceiling | Delivery receipt | Retry after an unknown outcome |
|---|---|---|---|---|
| Carrier SMS | yes | 1,600 chars in scheduled and handed-off drafts; `CarrierSms.submit` itself accepts up to 100,000 | yes, per part | never automatic |
| Carrier MMS | yes | see MMS limits | no | never automatic |
| Email (IMAP/SMTP) | yes | 100,000 chars | no | only the owner's "Send again anyway" |
| Matrix (and bridges) | yes | 30,000 chars | no | not covered by this pass |
| Twilio alias | yes | no check in `sendMessage` | no status callback | not automatic (`TwilioClient.call` makes one request) |
| WhatsApp, Telegram (export file), TextNow, paste, zip | no, import only | — | — | — |

## Carrier SMS

- Splitting and sending: `divideMessage`, then `sendMultipartTextMessage` with a sent and a delivery callback per part.
- SIM: the requested subscription, else the default SMS SIM, else the only active one; otherwise refused. A chosen SIM that is inactive is refused, never swapped.
- Journal: one row per request key before dispatch; the same key never dispatches twice.
- States: sending, sent, failed, partial, unknown. No callback within 120 s shows as unknown.
- Delivery: "Delivered" only when every part has a successful status report (3GPP and 3GPP2 decoded); otherwise "unconfirmed" or "failed".

## MMS

- Requires carrier configuration to say MMS is enabled and to give a size limit; the send limit is the smaller of that and 5 MiB. It is checked again at submit.
- At most 8 attachments, 16 KiB of text, 40 MiB of staged payloads.
- One claim per key; never retried. No delivery report is requested or read.
- Download: WAP push, then `downloadMultimediaMessage`; decode limit 8 MiB and 64 parts. A PDU that downloads but cannot be decoded or stored is kept as a recovery copy (20 files, 32 MiB).

## Email

- Implicit TLS or required STARTTLS; system trust with hostname check, or one owner-pinned certificate. 20 s connect, read and write timeouts.
- Outbox: `SENDING` is saved before the network is used. Not attempted stays queued; a server rejection is failed; anything that may have left is uncertain and is not retried. Same `Message-ID` on an owner resend.
- Sync reads at most 500 messages per folder per call and does not mark them seen.

## Gaps found

Each comes from reading the code; none has been reproduced on a device.

1. **Fixed in code (14 and 15 December 2026), not device-tested: a failed MMS download was dropped silently.** A failed, empty, oversized or unsaved download raises one generic notice (no sender, link or content). Since 15 December the carrier link is kept on the phone (app-private, outside backup, 7 days, at most 20) for downloads a retry can fix, and SMS activity lists them with **Try again** (owner tap only) and **Dismiss**. A download that could not start or got no answer within 30 minutes is listed too. Not checked: how long real carriers keep an undelivered MMS.
2. **Fixed in code (13 December 2026), not device-tested: MMS download ignored the receiving SIM.** The subscription on the WAP push intent now selects the `SmsManager`.
3. **Fixed in code (13 December 2026), not device-tested: incoming SMS and MMS did not record the SIM.** Both now write the subscription id when the delivery intent names one.
4. **Partly fixed in code (13 December 2026), not tested against Twilio: Twilio send had no unknown state.** A lost or ambiguous answer after the POST is now shown as "outcome unknown". Since 14 December the unanswered send is recorded (hash and time) and the confirm dialog warns before the same message is sent again; it is a warning, not a block. Since 15 December the Twilio screen counts the unknown sends, **Check with Twilio** clears those that Twilio lists as created (text-only, exact match), and **Clear list** empties the rest after the owner checks. Still not tested against a real Twilio account.
5. **Shown, not enforced (15 December 2026), not device-tested: the 1,600-character ceiling is not applied by `CarrierSms.submit`.** Long manual texts still become many parts, which is kept on purpose (a hard cap would cut off what the owner typed). The compose screen now shows how many SMS parts a text will be (`SmsSegments`: GSM 7-bit 160/153, Unicode 70/67), that Twilio bills each part, and warns above 10 parts that some carriers turn long texts into MMS or refuse them. Carrier national language tables are not modelled, so the count is an estimate.

6. **Fixed in code (14 December 2026), not device-tested: a refused quick reply was dropped silently.** The "reply with text" service ignored the send result. It now raises a generic notice; the typed text is still not kept, and a failure the carrier reports later appears only in SMS activity.

7. **Fixed in code (17 December 2026), not tested against a real provider: incoming email attachments had no size limit.** `ImapClient` buffered each attachment whole. It now omits any attachment over 25 MiB (`MAX_ATTACHMENT_BYTES`, a chosen ceiling) and records its name in `MailMessage.omittedAttachments`. Since 19 December 2026 the names are stored with the cached message, the reader shows a notice listing them (`OmittedAttachments.readerNotice`, `MailScreens.kt`), and forwarding such a message warns that they will not be included (CHANGELOG, "omitted email attachments shown"; #157). JVM-tested against GreenMail only; the notice itself was not tested on a phone.

## Not covered

Matrix send and retry behaviour, group MMS, attachment limits for Matrix and for outgoing email at the provider, the relay's
remote sends, and real carrier, device and provider behaviour.

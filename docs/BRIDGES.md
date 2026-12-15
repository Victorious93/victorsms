# Self-hosting the mautrix bridges

VictorSMS shows WhatsApp, Telegram, Signal, Messenger, Instagram, Discord and Google Messages
chats as Matrix rooms. The bridging happens **on your homeserver**, not in the app.

## Licenses

| Bridge | Repo | License |
|---|---|---|
| mautrix-whatsapp | github.com/mautrix/whatsapp | AGPL-3.0 |
| mautrix-telegram | github.com/mautrix/telegram | AGPL-3.0 |
| mautrix-signal | github.com/mautrix/signal | AGPL-3.0 |
| mautrix-meta (Messenger + Instagram) | github.com/mautrix/meta | AGPL-3.0 |
| mautrix-discord | github.com/mautrix/discord | AGPL-3.0 |
| mautrix-gmessages | github.com/mautrix/gmessages | AGPL-3.0 |

The bridges are **AGPL-3.0**. They run **server-side only** as separate services and are **not
linked into or shipped with the app**. VictorSMS (Apache-2.0) talks to them only through the
standard Matrix client-server API. If you modify a bridge and let others use it over the network,
AGPL requires you to offer them your modified source.

## Requirements

- A Matrix homeserver you control (Synapse recommended) with **native sliding sync** support
  (needed by VictorSMS's Rust SDK client).
- PostgreSQL (recommended for bridges; SQLite works for testing).
- Docker or the bridges' prebuilt binaries.

## Quick path with Docker Compose (WhatsApp, Telegram, Signal)

`pc/bridges/` has a starter `docker-compose.yml` (the three bridges plus one PostgreSQL) and
`init-dbs.sql` (one database per bridge). Run it on the machine that hosts your homeserver, or one
that can reach it.

1. `cp -r pc/bridges ~/bridges && cd ~/bridges`, then put `BRIDGES_DB_PASSWORD=<a long random value>`
   in `.env` (the folder's `.gitignore` keeps it out of Git).
2. Generate each config: `docker compose run --rm whatsapp` (and `telegram`, `signal`). Each writes
   `config.yaml` into its folder and stops.
3. In each `config.yaml` set `homeserver.address` and `homeserver.domain`, the database URI
   `postgres://mautrix:<password>@bridges-db/mautrix_<bridge>?sslmode=disable`, and permissions with your
   own Matrix id as `admin`. Telegram also needs an `api_id` and `api_hash` from my.telegram.org
   (your Telegram account, your decision).
4. Run step 2 again to write `registration.yaml`, add each one to Synapse's
   `app_service_config_files`, restart Synapse, then `docker compose up -d`.
5. In VictorSMS open **Settings → Connect chat networks (bridges)** and follow the next section.

The template has not been run end to end against a homeserver from this repository; check each
bridge's own docs (docs.mau.fi) when a config key differs.

## Connect from the app

**Settings → Connect chat networks (bridges)** lists WhatsApp, Telegram, Signal, Google Messages,
Discord, Instagram and Messenger. For each one:

- **Check bridge** asks your homeserver whether the bridge bot exists (`GET /profile/@<bot>:<server>`).
  "No bot with this id" means the bridge is not registered, or your config uses another bot name: type
  it in the *Bridge bot* field.
- **Open chat** opens your direct chat with the bot, reusing the one in your `m.direct` list, or
  creating a private one with only the bot invited.
- The command buttons (`help`, `login`, and for WhatsApp `login phone`) send that one command and open
  the chat, where the bot answers. Nothing is sent without a tap, and only these commands can be sent
  from the setup screen; type anything else in the chat itself.
- WhatsApp (`login phone`, an 8-character code) and Telegram (phone number and code) can sign in with
  text alone. Signal and Google Messages pair by QR code: it shows as a picture in the bot chat; tap it
  to enlarge it and scan it with that app on another phone (a phone cannot scan its own screen).

## Steps (per bridge; WhatsApp shown)

1. Generate a config:
   ```sh
   mkdir -p ~/bridges/whatsapp && cd ~/bridges/whatsapp
   docker run --rm -v "$PWD:/data" dock.mau.dev/mautrix/whatsapp:latest
   ```
2. Edit `config.yaml`:
   - `homeserver.address`: your homeserver's internal URL; `homeserver.domain`: your server name.
   - `database`: your PostgreSQL URI.
   - `bridge.permissions`: give your own Matrix id `admin`, everyone else nothing.
   - Keep encryption enabled (`encryption.allow: true`, `default: true`) if you want end-to-bridge E2EE.
3. Run the container once more to create `registration.yaml`.
4. Register it with Synapse: add the file path to `app_service_config_files` in `homeserver.yaml`
   and restart Synapse.
5. Start the bridge: `docker run -d --restart unless-stopped -v "$PWD:/data" dock.mau.dev/mautrix/whatsapp:latest`.
6. In VictorSMS (or any Matrix client), start a chat with the bridge bot (e.g.
   `@whatsappbot:your.server`) and send `login`. Follow the QR-code / phone-number steps.
7. Your chats appear as rooms. VictorSMS badges them by source.

Repeat for each bridge (images: `dock.mau.dev/mautrix/telegram`, `/signal`, `/meta`, `/discord`,
`/gmessages`). mautrix-meta runs once per network: set `network.mode` to `messenger` or `instagram`.

## How VictorSMS detects bridged rooms

The `m.bridge` / `uk.half-shot.bridge` room state is read first. If it is missing, VictorSMS falls
back to a heuristic: if a room's heroes (main members) include a user whose localpart starts with
the bridge's default prefix (`whatsapp_`, `telegram_`, `signal_`, `instagram_`, `messenger_`,
`facebook_`, `discord_`, `gmessages_`) or is the bridge bot (`whatsappbot`, …), the room gets that
badge. If you change `username_template` in a bridge config, detection will show the room as plain
Matrix.

# Nook back end

Ktor (Kotlin) server for the Nook chat app: phone number accounts with usernames, friends, direct and group chat,
read receipts, file uploads, call history and a WebSocket for realtime events and the signaling of 1-1 and group calls.
It implements the API contract in [docs/HANDOFF.md](../docs/HANDOFF.md).

## Stack

- Ktor 3 (Netty), kotlinx.serialization
- PostgreSQL, Exposed (DSL), Flyway migrations (`src/main/resources/db/migration`)
- BCrypt passwords, JWT access + refresh tokens
- Ktor WebSockets on `/ws`
- Files: MinIO / S3 with presigned PUT URLs, or the server's own disk (`STORAGE=local`)
- Tests: Ktor `testApplication` + Testcontainers PostgreSQL

## Running locally

Requirements: JDK 17 or newer and Docker.

```bash
docker compose up -d      # PostgreSQL on 5432, MinIO on 9000 (console on 9001)
./gradlew run             # server on http://localhost:8080, demo data is seeded
```

- Demo account: `0901 234 567` / `123456`. Every seeded account uses `123456`.
  To demo sending a friend request, look up `0888 999 000` or the username `hongoctram`. Phan Nhật Nam has already sent one to the demo account.
- From the Android emulator the server is `http://10.0.2.2:8080`. On LDPlayer or a real phone, use the computer's LAN IP,
  or run `adb reverse tcp:8080 tcp:8080` and use `http://localhost:8080`.
- If port 5432 is taken or reserved (Windows with Hyper-V reserves some ranges), pick another one:
  `POSTGRES_PORT=15432 docker compose up -d`, then `DATABASE_URL=jdbc:postgresql://localhost:15432/nook ./gradlew run`.
- To run the server in Docker too: `docker compose --profile server up -d --build`.

## Configuration

All settings are environment variables.

| Variable | Default | Meaning |
|---|---|---|
| `PORT` | `8080` | HTTP port |
| `DATABASE_URL` | `jdbc:postgresql://localhost:5432/nook` | JDBC URL, or a `postgres://user:pass@host/db` URL from a host such as Render |
| `DATABASE_USER` / `DATABASE_PASSWORD` | `nook` / `nook` | Used with a JDBC URL |
| `JWT_SECRET` | dev value | Secret for signing tokens. **Set it in production.** |
| `STORAGE` | `local` | `local` (server disk) or `s3` (MinIO / S3) |
| `UPLOAD_DIR` | `uploads` | Folder for `STORAGE=local` |
| `S3_ENDPOINT` | `http://localhost:9000` | Endpoint the server uses to reach MinIO |
| `S3_PUBLIC_ENDPOINT` | `S3_ENDPOINT` | Endpoint the phone uses; presigned URLs are signed for it |
| `S3_ACCESS_KEY` / `S3_SECRET_KEY` / `S3_BUCKET` | `nook` / `nook-secret` / `nook` | MinIO credentials and bucket (created on start) |
| `PUBLIC_BASE_URL` | taken from each request | Base of file URLs with `STORAGE=local` |
| `SEED_DEMO` | `false` (`true` for `./gradlew run`) | Create the demo accounts if they do not exist |

## Tests

```bash
./gradlew test
```

Docker must be running: the tests start a PostgreSQL container once and empty the tables before each test.
They cover auth, profile, usernames and their migration, lookup and search, friend requests, direct and group conversations, adding and
removing members, group name and photo, editing, recalling and hiding messages, paging, read receipts, uploads, WebSocket push, typing, presence, and 1-1 and group call signaling with the call history.

## Testing calls without a second phone

`tools/callpeer.py` is a headless second phone. It signs in as another demo user, speaks the `call.*` signaling over `/ws`
and runs a real WebRTC peer ([aiortc](https://github.com/aiortc/aiortc)) that sends a test tone and moving color bars.
It prints when the call connects and how many audio and video frames it received from the phone.

```bash
python -m venv .venv && .venv/Scripts/pip install -r tools/requirements.txt   # macOS/Linux: .venv/bin/pip
.venv/Scripts/python tools/callpeer.py answer 0912345678 123456 20            # wait for the phone to call, talk 20 s
.venv/Scripts/python tools/callpeer.py call 0912345678 123456 <conversationId> video 15

# Group calls: run several at once, one account each
.venv/Scripts/python tools/callpeer.py group-answer 0933221100 123456 30      # wait for a group call, join it, leave after 30 s
.venv/Scripts/python tools/callpeer.py group 0912345678 123456 <conversationId> video 30   # start one, or join the running one
```

## Design notes

- **Phone numbers** are normalized to E.164 with the same rules as `android/.../data/PhoneNumbers.kt`.
- **Usernames** are unique and lowercase. `V3__usernames.sql` gives accounts from before usernames one made from their name.
- **Friends**: a friendship is two rows in `contacts`, one per direction, made when a request in `friend_requests` is accepted.
  `V8__friend_requests.sql` turned the old one-way contacts into friends (both had added each other, or both had written in their chat)
  or into requests. `POST /contacts`, which older apps use to add someone, now sends a request.
- **Phone privacy**: a username is meant to be shared, a phone number is not. `contacts.knows_phone` records who found whom by
  number; everyone else gets an empty `phone`. Contacts from before `V5__contact_knows_phone.sql` could only be made by number, so they keep it.
- **Username search** matches any part of a username, so a signed-in user can find accounts they do not know. It never reveals a phone
  number that lookup would not, and returns at most 10 people. The scan is fine for thousands of accounts; beyond that, add a `pg_trgm` index.
- **Groups** have one owner (`V6__group_owner_and_photo.sql`). Someone who leaves keeps their name in the old messages, but no longer
  gets anything from the group, and is taken out of a running call.
- **Recalling** erases the content from the database and deletes the attachment if the sender uploaded it. **Hiding** only adds a
  `hidden_messages` row for one user. Apps from before `V7__edit_and_recall_messages.sql` show a recalled message as an empty text.
- **Direct chats** have a unique `direct_key` (the two user ids sorted), so `POST /conversations/direct` is idempotent.
- **Messages** use a growing numeric id for ordering. `clientId` is unique per sender, so retrying a send returns the stored copy.
- **Read receipts** are a read pointer per member (`message_reads`). A message is `seen` once another member's pointer passes it.
- **Calls**: the server relays `call.*` frames between the members of the conversation and records
  `call_logs` (offer, answer, end). `GET /calls` derives incoming / outgoing / missed for the requesting user.
- **Group calls** (`GroupCalls.kt`): the server keeps who is in each running call in memory and passes signals between two
  participants; the phones send media directly to each other. A media server (SFU) would allow bigger groups, but it is one more
  service to run and pay for, and 6 people are enough for this app. `call_participants` stores who joined or declined for the
  history. The list is not shared between server instances, so run one instance.
- **Non-members** get 404 for a conversation, so ids cannot be probed.

### Additions to contract v0

| Method | Path | Purpose |
|---|---|---|
| GET | `/health` | Health check for hosting |
| GET | `/users/known` | Everyone the user shares a conversation with or is friends with (names for group members) |
| GET | `/conversations/{id}` | One conversation (used when a message arrives for a conversation the app has not loaded) |
| POST | `/conversations/{id}/pin` | `{pinned}`: per-member pin |
| GET | `/app/latest` | The newest Android app: `{versionCode, versionName, path, sha256, sizeBytes}`, or 204. No sign-in needed |
| GET | `/app/releases/{file}` | The APK that `path` points to |
| WS | `presence` | `{userId, online}`: pushed to known users when someone connects or disconnects |

Error responses are `{"error": "<code>"}`, for example `invalid_phone`, `phone_taken`, `wrong_credentials`, `too_few_members`.

## Deploying the demo server

`render.yaml` at the repository root is a Render blueprint: a Docker web service plus a free PostgreSQL database,
with `STORAGE=local` and demo data. In Render, choose **New > Blueprint**, select this repository, and wait for the deploy.
Then put the URL here and in the app's `NOOK_SERVER_URL` (see `android/README.md`).

Demo URL: _not deployed yet_

### On a VPS

`docker-compose.vps.yml` runs PostgreSQL and the server with restart policies, files on a Docker volume
(`STORAGE=local`) and PostgreSQL kept off the host's ports. It needs Docker on the VPS and about 1 GB of RAM.

```bash
git clone <repository> nook && cd nook/backend
cp vps.env.example vps.env        # set POSTGRES_PASSWORD and JWT_SECRET (openssl rand -base64 48)
docker compose -f docker-compose.vps.yml --env-file vps.env up -d --build
curl http://localhost:8080/health
```

The server is then on `http://<vps-ip>:8080` (open the port in the firewall).

Calls need the TURN relay (coturn, also started by this file): set `TURN_SECRET` and `TURN_URLS` in `vps.env`
and open 3478/udp, 3478/tcp and 49160-49200/udp. The app asks `GET /calls/ice-servers` before each call and gets
STUN plus TURN credentials that expire after `TURN_TTL_SECONDS` (default 24 h). Without TURN, calls only connect
when the two phones can reach each other directly. On a phone, `adb logcat -s NookCall` shows the ICE servers,
the candidate types (`host`, `srflx`, `relay`) and the connection state.
Build the app with `-Pnook.backend=remote -Pnook.serverUrl=http://<vps-ip>:8080`.

For HTTPS, point a domain's DNS A record at the VPS, set `DOMAIN` in `vps.env`, open ports 80 and 443, and add
`--profile https` to the command above. Caddy gets the certificate and proxies HTTP and WebSocket traffic, so the app
uses `https://<domain>`. You can then drop the `8080` port from the firewall.

To update: `git pull`, then run the same `up -d --build` command. Data lives in the `pgdata` and `uploads` volumes;
back them up before removing anything with `down -v`.

### Publishing an app update

The server offers the APK in its release folder (`RELEASE_DIR`, `./releases` next to the compose file on a VPS) to the
apps that use it. Build the release APK with a higher `versionCode` (see `android/README.md`), then:

```bash
tools/publish-release.sh ../android/app/build/outputs/apk/release releases
scp releases/nook-<versionCode>.apk <vps>:nook/backend/releases/    # the APK first
scp releases/latest.json <vps>:nook/backend/releases/
```

No restart is needed. Never publish two different files with the same `versionCode`: a proxy such as Cloudflare may still
hold the old one, and the app refuses a file whose checksum does not match. To withdraw a release, delete `latest.json`.

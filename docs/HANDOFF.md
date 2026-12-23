# Handoff: remaining work

Read [CONTRIBUTING.md](../CONTRIBUTING.md) first. Every rule there applies to the work below.

## Where the project stands

- **Done:** the Android front end in `android/`. It covers every screen in the rubric:
  - welcome, sign in and sign up
  - inbox with search, direct and group chat
  - add a user by phone number, create a group
  - contacts, call history, the call screen
  - profile with VI/EN switching
  - two-pane layout in landscape
  - 22 passing unit tests
- **Not done:** everything runs on in-memory mock data (`FakeChatRepository`). There is no back end, media is simulated, and calls only simulate the UI.
- **The seam:** the UI only depends on the `ChatRepository` interface (`android/app/src/main/java/vn/ltdd/nook/data/ChatRepository.kt`). Replacing the fake with a real implementation must not require UI changes.

## Who does what

| Member | Area | Branch prefix |
|---|---|---|
| Member 1: TranKhanh206 | Back end (Ktor, PostgreSQL, WebSocket, uploads) | `feat/backend-*` |
| Member 2: nguyenbanam272-cyber | Android data layer and real media | `feat/android-data-*` |
| Member 3: anhminh298 | Calls (WebRTC), CI, release build, screenshots, report draft | `feat/call-*`, `build/*` |
| Team lead: h26v | Reviews and merges PRs, integration, AI usage declaration in the report, final zip | none |

## Member 1 (TranKhanh206): back end

**Stack:**
- Ktor (Kotlin), PostgreSQL, Exposed, Flyway migrations
- BCrypt for passwords, JWT (access + refresh)
- Ktor WebSockets for realtime
- MinIO (S3-compatible) for files
- Docker Compose for local development

**Tasks:**
1. Create `backend/` with Gradle, Ktor, `docker-compose.yml` (PostgreSQL + MinIO) and a `README.md`.
2. Write the Flyway migrations for the schema:
   - `users`, `contacts`
   - `conversations`, `conversation_members`
   - `messages` (with type and attachment fields), `message_reads`
   - `call_logs`
3. Auth: sign up and sign in by phone number and password, plus token refresh.
   - Normalize phone numbers to E.164 exactly like `android/.../data/PhoneNumbers.kt`.
4. Users and contacts: get and update the current profile, look up a user by phone number, add a contact.
5. Conversations: list them, open a direct chat (idempotent), create a group (name plus at least 2 members).
6. Messages: paged history, send, mark as read.
7. WebSocket `/ws`: push new messages, typing, read receipts, and relay call signaling for Member 3.
8. Uploads: create a presigned upload URL, then attach the file to a message.
9. Tests: `testApplication` for routes, Testcontainers for PostgreSQL. All tests pass in CI.
10. Deploy a demo server (VPS, Render or Railway) so the APK works during the presentation.

**Done when:**
- `docker compose up` plus `./gradlew run` serves every endpoint in the contract below.
- Tests pass.
- The demo URL is in `backend/README.md`.

## Member 2 (nguyenbanam272-cyber): Android data layer and media

**Stack:** Retrofit + OkHttp + kotlinx.serialization, OkHttp WebSocket, DataStore for tokens, Coil for images, Media3 ExoPlayer for voice playback.

**Tasks:**
1. Add `RemoteChatRepository : ChatRepository`, built against the contract below.
   - Until Member 1's server is ready, test it with OkHttp `MockWebServer`.
2. Store tokens in DataStore and refresh them automatically on 401.
3. Keep `FakeChatRepository` for offline demos and tests. Choose the implementation in `NookApplication` with a `BuildConfig` flag.
4. Map WebSocket events into the existing flows:
   - `conversations`
   - `messages(conversationId)`
   - `typingUserId`
   - message `status`
5. Real attachments: Photo Picker for images, SAF for files, `MediaRecorder` for voice notes (request `RECORD_AUDIO`), then upload through the presigned URL.
6. Show real images with Coil where `GradientArt` is used today, and play voice notes with ExoPlayer.
7. Optional: FCM push notifications for new messages.
8. Unit tests for request and response mapping and for error handling.

**Done when:** the app runs end to end against the real server, and the fake still works with the flag.

If `ChatRepository` needs new methods (paging, upload progress), agree on them with the team lead in a PR first, because the UI depends on that interface.

## Member 3 (anhminh298): calls, CI and delivery

**Tasks:**
1. **CI first:** a GitHub Actions workflow that runs Android unit tests (and back end tests once they exist) on every PR.
2. **Calls:** 1-1 voice and video with WebRTC (`stream-webrtc-android`).
   - Signaling goes over Member 1's WebSocket with the `call.*` events below. Use a public Google STUN server.
   - Replace the simulated `CallViewModel` while keeping the current `CallScreen` UI.
   - Request `CAMERA` and `RECORD_AUDIO`.
3. **Release APK:** sign it with a `keystore.properties` file that stays out of git. Document the steps in `android/README.md`.
4. **QA pass on LDPlayer and one real phone:**
   - rotation in every screen
   - VI/EN switching
   - every rubric feature
5. File bugs as GitHub issues.
6. **Screenshots:** every feature, in both languages and both orientations. Save them in `docs/screenshots/`.
7. **Report draft (`.docx`):** overview, architecture, database and API, screens, testing.
   - The team lead writes the AI usage section.

**Done when:**
- CI is green on `main`.
- Two devices can call each other.
- The signed APK and the screenshots are ready.

## API contract (v0)

Member 1 implements this and Member 2 consumes it. Change it only through a PR that both approve.

- All endpoints except auth and `/app` require `Authorization: Bearer <accessToken>`.
- JSON fields are camelCase.
- Phone numbers are always E.164 (`+84901234567`).
- Times are epoch milliseconds.

| Method | Path | Body / query | Response |
|---|---|---|---|
| POST | `/auth/signup` | `{name, phone, password, username?}` | `{accessToken, refreshToken, user}` |
| POST | `/auth/signin` | `{phone, password}` | `{accessToken, refreshToken, user}` |
| POST | `/auth/refresh` | `{refreshToken}` | `{accessToken, refreshToken}` |
| GET | `/me` | none | `User` |
| PATCH | `/me` | `{name?, bio?, username?}` | `User` |
| GET | `/users/lookup` | `?phone=+84...` or `?username=minhanh` | `User`, or 404 |
| GET | `/users/search` | `?q=tram` | `[User]`, at most 10 |
| GET | `/contacts` | none | `[User]`: the caller's friends |
| DELETE | `/contacts/{userId}` | none; ends the friendship for both | 204 |
| GET | `/friend-requests` | none | `[Friend]`, waiting for an answer, newest first |
| POST | `/friend-requests` | `{userId, phone?}` | `Friend`; `relation` is `friend` when they had already asked |
| POST | `/friend-requests/{userId}/accept` | none | `Friend`, or 404 `request_not_found` |
| DELETE | `/friend-requests/{userId}` | none; declines theirs or takes back yours | 204 |
| GET | `/conversations` | none | `[Conversation]` |
| POST | `/conversations/direct` | `{userId, phone?}` | `Conversation` (existing or new) |
| POST | `/conversations/group` | `{title, memberIds}` | `Conversation` |
| POST | `/conversations/{id}/members` | `{memberIds}` | `Conversation` with the new members |
| PATCH | `/conversations/{id}` | `{title?, avatarUrl?}`, groups only; `avatarUrl: ""` removes the photo | `Conversation` |
| DELETE | `/conversations/{id}/members/{userId}` | none; your own id leaves the group | 204 |
| GET | `/conversations/{id}/messages` | `?before=<millis>&limit=50` | `[Message]`, newest last |
| POST | `/conversations/{id}/messages` | `{clientId, body}` | `Message` |
| PATCH | `/conversations/{id}/messages/{messageId}` | `{text}` | `Message` |
| POST | `/conversations/{id}/messages/{messageId}/recall` | none; removes it for everyone | `Message` |
| DELETE | `/conversations/{id}/messages/{messageId}` | none; hides it for the caller only | 204 |
| POST | `/conversations/{id}/read` | `{upToMessageId}` | 204 |
| POST | `/uploads` | `{fileName, mimeType, sizeBytes}` | `{uploadUrl, fileUrl}` |
| GET | `/calls` | none | `[CallLog]` |
| GET | `/app/latest` | none, no sign-in needed | `{versionCode, versionName, path, sha256, sizeBytes}`, or 204 when nothing is published |

Shapes mirror `android/.../data/Models.kt`:

- **User:** `{id, name, username, phone, bio, avatarUrl?, online}`
  - `username` is unique: 3 to 20 characters, lowercase `a-z`, digits and `_`, starting with a letter. Clients may send
    it with a leading `@` or in upper case. Signing up without one creates one from the name. Errors: `invalid_username` (400), `username_taken` (409).
  - `phone` is `""` unless it is the reader's own number or one they already know. Someone found by username stays
    without a number. After finding someone by phone, send that number as `phone` with `/friend-requests` or `/conversations/direct` to keep seeing it.
  - `/users/search` takes part of a username (at least 2 characters, accents and a leading `@` are ignored). Exact and
    prefix matches come first, the caller is left out. Anything too short or impossible returns an empty list.
- **Friend:** `{user, relation, at}`, where `relation` is `friend`, `incoming` (they asked the reader), `outgoing` (the reader asked
  them) or `none`. Only friends can start a direct chat or add each other to a group (403 `not_friends`). Chats and groups that
  exist go on after a friendship ends.
- **Conversation:** `{id, isGroup, title, memberIds, pinned, unread, lastMessage?, avatarUrl?, ownerId?}`
- **CallLog:** `{id, conversationId, direction, video, at, durationSec, answered}`, where `direction` is `incoming`, `outgoing`,
  `missed` or `declined` for the reader. An outgoing call with `answered: false` is one nobody picked up.
- **Message:** `{id, clientId, conversationId, senderId, sentAt, status, body, editedAt?, recalled}`. A recalled message has an empty text as its body.
- **Message body:** one of these:
  - `{type: "text", text}`
  - `{type: "photo", url, width, height, caption}`
  - `{type: "file", url, fileName, sizeBytes}`
  - `{type: "voice", url, seconds}`
- Any member can add their friends to a group. New members see the whole history, but only messages sent after they joined
  count as unread. Errors: `not_a_group` (400), `member_not_found` (404).
- Any member can rename a group and change its photo. Only the owner (`ownerId`, at first whoever created it) can remove others. When the
  owner leaves, the member who has been there longest takes over. Errors: `invalid_title` (400), `not_owner` (403).
- Only the sender can edit (text only) or recall a message; anyone can hide one for themselves. Errors: `not_editable` (400),
  `not_sender` (403), `message_recalled` (409).
- `clientId` is generated on the device so an optimistic message can be matched with the server copy.

**WebSocket `/ws?token=<accessToken>`:** each frame is `{type, data}`.

| Direction | `type` | `data` |
|---|---|---|
| server to client | `message.new` | `Message` |
| server to client | `message.status` | `{messageId, conversationId, status}` |
| server to client | `conversation.updated` | `Conversation`: a group was created or changed (members, name, photo, owner) |
| server to client | `conversation.removed` | `{conversationId}`: the user left the group or was removed from it |
| server to client | `friend.updated` | `Friend`: a request was sent, answered or taken back, or a friendship ended; sent to both sides |
| server to client | `message.updated` | `Message`: it was edited or recalled |
| server to client | `message.hidden` | `{messageId, conversationId}`: another phone of the same user hid it |
| both | `typing` | `{conversationId, userId}` |
| client to server | `read` | `{conversationId, upToMessageId}` |
| both | `call.offer` / `call.answer` | `{callId, conversationId, video, sdp}` |
| both | `call.ice` | `{callId, candidate}` |
| both | `call.end` | `{callId, reason}` |

**Group calls.** Every phone connects to every other one (a mesh), so a call holds at most 6 people. The server keeps the
list of who is in the call. `call.offer`, `call.answer` and `call.ice` are the same frames as above plus `toUserId`, and
reach only that participant, with `fromUserId` filled in by the server.

| Direction | `type` | `data` |
|---|---|---|
| client to server | `call.join` | `{callId, conversationId, video, rejoin}`: start the group's call, or join the one that is running |
| client to server | `call.leave` / `call.decline` | `{callId}` |
| server to client | `call.ring` | `{callId, conversationId, video, fromUserId}`: sent to the other members when a call starts |
| server to client | `call.participants` | `{callId, requestId, conversationId, video, userIds}`: the answer to `call.join` |
| server to client | `call.joined` / `call.left` | `{callId, userId}` |
| server to client | `call.end` | `{callId, reason}`: `hangup`, `cancelled`, `declined`, `full`, `ended` or `removed` (from the group) |

1. The client joins with a new `callId`. If the group is already in a call, `call.participants` answers with the `callId` and
   `video` of that call; `requestId` is the id the client sent.
2. The newcomer sends an offer to everyone in `userIds`. The people already in the call only wait for it.
3. `call.joined` also goes to the joiner's other phones: a ringing one stops, one that was in the call hands it over.
4. After losing the connection, a phone has 15 seconds to send `call.join` again with `rejoin: true`. It then gets a fresh
   list and offers to those it is not connected to. If the call is over by then, the answer is `call.end` with `ended`.
5. The call ends when the last participant leaves, or when everyone has declined.

## Suggested order

1. Member 1 delivers auth and `/me` first, then conversations and messages, then the WebSocket.
2. Member 2 builds against `MockWebServer` from day one, then switches to the real server as endpoints land.
3. Member 3 sets up CI on day one. WebRTC starts once the `call.*` WebSocket relay exists.
4. Team lead reviews every PR, keeps `main` green and merges in that order.

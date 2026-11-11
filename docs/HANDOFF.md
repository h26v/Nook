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

- All endpoints except auth require `Authorization: Bearer <accessToken>`.
- JSON fields are camelCase.
- Phone numbers are always E.164 (`+84901234567`).
- Times are epoch milliseconds.

| Method | Path | Body / query | Response |
|---|---|---|---|
| POST | `/auth/signup` | `{name, phone, password}` | `{accessToken, refreshToken, user}` |
| POST | `/auth/signin` | `{phone, password}` | `{accessToken, refreshToken, user}` |
| POST | `/auth/refresh` | `{refreshToken}` | `{accessToken, refreshToken}` |
| GET | `/me` | none | `User` |
| PATCH | `/me` | `{name?, bio?}` | `User` |
| GET | `/users/lookup` | `?phone=+84...` | `User`, or 404 |
| GET | `/contacts` | none | `[User]` |
| POST | `/contacts` | `{userId}` | 204 |
| GET | `/conversations` | none | `[Conversation]` |
| POST | `/conversations/direct` | `{userId}` | `Conversation` (existing or new) |
| POST | `/conversations/group` | `{title, memberIds}` | `Conversation` |
| GET | `/conversations/{id}/messages` | `?before=<millis>&limit=50` | `[Message]`, newest last |
| POST | `/conversations/{id}/messages` | `{clientId, body}` | `Message` |
| POST | `/conversations/{id}/read` | `{upToMessageId}` | 204 |
| POST | `/uploads` | `{fileName, mimeType, sizeBytes}` | `{uploadUrl, fileUrl}` |
| GET | `/calls` | none | `[CallLog]` |

Shapes mirror `android/.../data/Models.kt`:

- **User:** `{id, name, phone, bio, avatarUrl?, online}`
- **Conversation:** `{id, isGroup, title, memberIds, pinned, unread, lastMessage?}`
- **Message:** `{id, clientId, conversationId, senderId, sentAt, status, body}`
- **Message body:** one of these:
  - `{type: "text", text}`
  - `{type: "photo", url, width, height, caption}`
  - `{type: "file", url, fileName, sizeBytes}`
  - `{type: "voice", url, seconds}`
- `clientId` is generated on the device so an optimistic message can be matched with the server copy.

**WebSocket `/ws?token=<accessToken>`:** each frame is `{type, data}`.

| Direction | `type` | `data` |
|---|---|---|
| server to client | `message.new` | `Message` |
| server to client | `message.status` | `{messageId, conversationId, status}` |
| both | `typing` | `{conversationId, userId}` |
| client to server | `read` | `{conversationId, upToMessageId}` |
| both | `call.offer` / `call.answer` | `{callId, conversationId, video, sdp}` |
| both | `call.ice` | `{callId, candidate}` |
| both | `call.end` | `{callId, reason}` |

## Suggested order

1. Member 1 delivers auth and `/me` first, then conversations and messages, then the WebSocket.
2. Member 2 builds against `MockWebServer` from day one, then switches to the real server as endpoints land.
3. Member 3 sets up CI on day one. WebRTC starts once the `call.*` WebSocket relay exists.
4. Team lead reviews every PR, keeps `main` green and merges in that order.

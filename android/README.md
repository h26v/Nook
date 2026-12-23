# Nook (Android chat app)

Android client for the final project of the Android Mobile Programming course (Kotlin, Jetpack Compose).
It runs against the Ktor back end in [`../backend`](../backend/README.md), or fully offline on in-memory demo data.

## Running it

- Requirements: JDK 17 or newer and Android SDK 36. Put the SDK path in `local.properties` (this file is not committed).
- Build and test:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

- The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
- Demo account: `0901 234 567` / `123456`. To demo a friend request, look up `0888 999 000` or the username `hongoctram`.

### Choosing the back end

The back end is picked at build time with two Gradle properties. Put them in `local.properties`, in `gradle.properties`, or pass them with `-P`.

| Property | Values | Default |
|---|---|---|
| `nook.backend` | `fake` (in-memory demo data, works offline) or `remote` (the Ktor server) | `fake` |
| `nook.serverUrl` | Base URL of the server | `http://10.0.2.2:8080` (the host machine, seen from the Android emulator) |

```bash
# Android Studio emulator, server running on the same computer
./gradlew :app:assembleDebug -Pnook.backend=remote

# LDPlayer or a USB phone: forward the ports, then use localhost
adb reverse tcp:8080 tcp:8080
adb reverse tcp:9000 tcp:9000   # only when the server stores files in MinIO
./gradlew :app:assembleDebug -Pnook.backend=remote -Pnook.serverUrl=http://localhost:8080

# A phone on the same Wi-Fi, or the deployed demo server
./gradlew :app:assembleDebug -Pnook.backend=remote -Pnook.serverUrl=http://192.168.1.20:8080
```

The version in the Profile tab tells the builds apart: `0.3.0dev` uses the demo data or a server on this computer or the local network,
`0.3.0` a real server.

The fake back end keeps every screen working without a server, and the unit tests use it.
In fake mode attachments are shown from the device and calls are simulated.

### Release APK

Release builds are signed with a key described in `android/keystore.properties`. **Never commit the keystore or this file** (both are in `.gitignore`).

1. Create a key once (keep the `.jks` file and its password safe; every update must be signed with the same key):

   ```bash
   keytool -genkeypair -v -keystore nook-release.jks -alias nook -keyalg RSA -keysize 2048 -validity 10000
   ```

2. Create `android/keystore.properties`:

   ```properties
   storeFile=nook-release.jks
   storePassword=<the store password>
   keyAlias=nook
   keyPassword=<the key password>
   ```

3. Build (add `-Pnook.backend=remote -Pnook.serverUrl=...` for an APK that talks to the server):

   ```bash
   ./gradlew :app:assembleRelease
   ```

The signed APK is `app/build/outputs/apk/release/app-release.apk`. Without `keystore.properties`, release builds fall back to the debug key so CI still builds.
The APK is about 55 MB because WebRTC ships native libraries for four CPU types.

### App updates

Release builds update themselves from the server they talk to (`GET /app/latest`). The app looks for a new version when it opens
and every 6 hours, and downloads it on Wi-Fi; on mobile data it asks first. Then:

- **Android 12 and newer:** once the user has allowed Nook to "install unknown apps", updates install by themselves after the app
  has been in the background for 2 minutes, never during a call.
- **Older versions, or without that permission:** the app shows a dialog, and Android asks to confirm.

To publish a version, raise `versionCode` and `versionName` in `app/build.gradle.kts`, build the release APK, and follow
"Publishing an app update" in [`../backend/README.md`](../backend/README.md). Android only accepts an update signed with the same key.
Debug builds do not update themselves; `-Pnook.selfUpdate=true` turns it on for testing, `false` turns it off in a release build.

## Rubric mapping

| Criterion | Where in the code |
|---|---|
| Direct and group chat | `ui/screens/ChatScreen.kt`, `ChatViewModel.kt`; realtime in `data/remote/RemoteChatRepository.kt` |
| Edit, recall or delete a message | Long-press it in the chat (`MessageMenu` in `ChatScreen.kt`) |
| Search (diacritic-insensitive) | `InboxViewModel.kt` (`SearchText`) |
| Friends | `ui/screens/Friends.kt`: the Friends tab with requests to answer and requests sent, and unfriending. Only friends can start a chat or be added to a group |
| Find people by phone number or username | `data/PhoneNumbers.kt`, `data/Usernames.kt`, `ui/screens/PeopleScreens.kt`, server `GET /users/lookup`. Typing part of a username suggests people (`GET /users/search`) |
| Manage a group | `ui/screens/GroupMembersScreen.kt` (tap the group name in the chat): name, photo, adding and removing people, leaving |
| Call history | `ui/screens/CallHistory.kt`: the Calls tab with filters (missed, incoming, outgoing), and past calls between the messages of a chat |
| Emoji | `ui/components/EmojiPanel.kt`, on top of `androidx.emoji2:emoji2-emojipicker` |
| Account management | Sign in and sign up (`AuthScreen.kt`), edit profile, sign out (`Tabs.kt`, `PeopleScreens.kt`); tokens in DataStore (`data/remote/TokenStore.kt`) |
| Multiple languages | `res/values` (EN), `res/values-vi` (VI), switchable in-app via `components/Language.kt` |
| Multimedia and files | Photo picker, camera, documents and voice notes (`media/Media.kt`), uploaded with presigned URLs, shown with Coil and played with ExoPlayer (`ChatScreen.kt`) |
| Screen rotation | State lives in ViewModels. Screens wider than 720dp switch to a two-pane layout (`HomeScreen.kt`); calls and recordings survive rotation |
| Creative feature: calls | 1-1 and group voice and video calls over WebRTC (`call/WebRtcCallEngine.kt`), front and back camera, signaling over the WebSocket, incoming call screen (`CallScreen.kt`, `CallViewModel.kt`, `GroupCallViewModel.kt`, `call/CallManager.kt`) |
| Updates itself | `update/UpdateManager.kt`: finds, downloads and installs new versions from the Nook server; the row in Profile shows the state |
| Unit tests | `app/src/test`: 127 tests for PhoneNumbers, both repositories (MockWebServer), mappers, the ViewModels (including calls) and the updater |

## Architecture

- **UI:** Jetpack Compose + Material 3, following MVVM.
  - Each screen has a ViewModel that exposes state as `StateFlow`.
- **Data:** the `ChatRepository` interface, with two implementations chosen in `NookApplication`:
  - `FakeChatRepository`: in-memory demo data.
  - `RemoteChatRepository`: Retrofit for REST, an OkHttp WebSocket for pushed events (`message.new`, `message.status`, `message.updated`, `message.hidden`, `conversation.updated`, `conversation.removed`, `typing`, `presence`, `call.*`).
    Sends are optimistic: a message appears at once and is replaced by the server copy, matched on `clientId`.
    A 401 triggers one token refresh (`TokenAuthenticator`), and the socket reconnects with backoff and catches up.
- **Starting up:** `ChatRepository.sessionReady` turns true once the stored session has been read. Until then `NookRoot` shows an
  empty screen in the app's color, then goes straight to the inbox or to the welcome page. The profile is stored next to the
  tokens, so this does not wait for the network.
- **Media:** `AttachmentSource` reads picked files (photos are resized to 1600 px and EXIF-rotated) and records voice notes with `MediaRecorder`.
  `VoicePlayer` is one shared ExoPlayer.
- **Calls:** `CallManager` watches signaling app-wide (incoming calls, "busy", early ICE candidates).
  `CallViewModel` drives a 1-1 call through a `CallEngine`; `WebRtcCallEngine` uses `stream-webrtc-android` with the STUN and TURN servers from the back end.
  `GroupCallViewModel` drives a group call: up to 6 people, each phone connected to every other one. The back end says who is in the call,
  the newcomer sends the offers, and a lost connection is offered again, by the smaller user id first. Each person gets their own copy of our
  video, so it is smaller than in a 1-1 call (480x360, 350 kbit/s).
- **Navigation:** the screen stack lives in `AppViewModel`.
  - The open chat is separate state (`openChatId`), so the same state renders as either a single-pane or a two-pane layout.
- **Updates:** `UpdateManager` decides what to do and when. `RemoteUpdateSource` talks to the server and `ApkInstaller` to Android's
  `PackageInstaller`. Installing stops the app, so `AppUpdatedReceiver` starts the background connection of the new version.
  Some phones (vivo, for one) do not let an app start by itself, and it would miss messages until it is opened. So an update only installs
  unattended when the installed version was itself started by `AppUpdatedReceiver`; otherwise the app asks. The timer is `UpdateAlarm`,
  because a coroutine `delay` stands still while the phone sleeps or the app is frozen, and would then install the moment the user
  opens the app. If the time passes without an install (vivo also drops the alarms of an app it freezes), the app asks when it is opened.
- **Font:** Be Vietnam Pro (SIL OFL), downloaded from github.com/google/fonts. It fully supports Vietnamese diacritics.

## Testing on LDPlayer

LDPlayer works through its bundled `adb.exe` (or the SDK's `adb`). Notes from the QA pass:

- `adb reverse` works, so the app can use `http://localhost:8080`.
- Before Android 13 the app uses the regular content picker for photos: the Photo Picker backport needs a Google Play services update that stalls on LDPlayer.
- LDPlayer ignores `settings put system user_rotation`. To test landscape, run `adb shell wm size 1080x1920` and undo it with `adb shell wm size reset`.
- The camera of LDPlayer is the webcam of the computer: a video call really turns it on.
- To test calls with a single emulator, use `backend/tools/callpeer.py`: a headless second phone that signs in as another demo user and answers or places a real WebRTC call. Several of them fill a group call (see `backend/README.md`).

Screenshots of every feature, in both languages and both orientations, are in [`docs/screenshots`](../docs/screenshots/README.md).

## AI usage disclosure

As required by the assignment, the team discloses the following:

- All UI code in this directory (design system, screens, `FakeChatRepository`, unit tests) was written with help from the AI assistant **Claude (Anthropic)** during a working session on 2026-11-10.
- The remote data layer (`data/remote`), media (`media/`), calls (`call/`, `CallViewModel.kt`), the back end (`../backend`), the CI workflow and the related tests were written with help from **Claude (Anthropic)** during a working session on 2026-11-11.
- Usernames, adding people to a group, group calls, the emoji panel, switching the camera and the fixed start screen, with their server side and tests, were written with help from **Claude (Anthropic)** during working sessions up to 2026-12-22.
- The call history filters, username suggestions, group management, editing, recalling and deleting messages, sending several photos at once, updating the app from the server, and friend requests, with their server side and tests, were written with help from **Claude (Anthropic)** on 2026-12-23.
- Whoever merges each part must understand it and be able to explain it during the oral defense. The team fills in the table below when assigning work:

| Part | Member responsible for explaining it |
|---|---|
| Design system (`ui/theme`, `ui/components`) | _name_ |
| Sign in, sign up, profile | _name_ |
| Inbox, search, friends | _name_ |
| Chat screen, attachments | _name_ |
| Calls, landscape layout | _name_ |
| Unit tests | _name_ |
| Back end (`../backend`) | _name_ |
| Remote data layer and media (`data/remote`, `media/`) | _name_ |
| WebRTC calls (`call/`) and CI | _name_ |

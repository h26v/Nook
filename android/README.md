# Nook (Android chat app)

Front end for the final project of the Android Mobile Programming course. This build runs on **in-memory mock data** (`FakeChatRepository`) and is not connected to a back end yet.

## Running it

- Requirements: JDK 17 or newer and Android SDK 36. Put the SDK path in `local.properties` (this file is not committed).
- Build and test:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

- The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
- Demo account: `0901 234 567` / `123456`. To demo "add a user by phone number", search for `0888 999 000`.

## Rubric mapping

| Criterion | Where in the code |
|---|---|
| Direct and group chat | `ui/screens/ChatScreen.kt`, `ChatViewModel.kt` |
| Search (diacritic-insensitive) | `InboxViewModel.kt` (`SearchText`) |
| Add users by phone number | `data/PhoneNumbers.kt`, `ui/screens/PeopleScreens.kt` |
| Account management | Sign in and sign up (`AuthScreen.kt`), edit profile, sign out (`Tabs.kt`, `PeopleScreens.kt`) |
| Multiple languages | `res/values` (EN), `res/values-vi` (VI), switchable in-app via `components/Language.kt` |
| Multimedia and files | Photo, file and voice messages in `ChatScreen.kt` (simulated until the back end handles uploads) |
| Screen rotation | State lives in ViewModels. Screens wider than 720dp switch to a two-pane layout (`HomeScreen.kt`) |
| Creative feature: calls | `CallScreen.kt` (voice and video call UI; the real connection is planned on WebRTC) |
| Unit tests | `app/src/test`: 22 tests for PhoneNumbers, the repository and the ViewModels |

## Architecture

- **UI:** Jetpack Compose + Material 3, following MVVM.
  - Each screen has a ViewModel that exposes state as `StateFlow`.
- **Data:** the `ChatRepository` interface.
  - The current implementation is `FakeChatRepository`.
  - Once the back end exists, add an implementation that calls REST + WebSocket and swap it in `NookApplication`.
- **Navigation:** the screen stack lives in `AppViewModel`.
  - The open chat is separate state (`openChatId`), so the same state renders as either a single-pane or a two-pane layout.
- **Font:** Be Vietnam Pro (SIL OFL), downloaded from github.com/google/fonts. It fully supports Vietnamese diacritics.

## AI usage disclosure

As required by the assignment, the team discloses the following:

- All UI code in this directory (design system, screens, `FakeChatRepository`, unit tests) was written with help from the AI assistant **Claude (Anthropic)** during a working session on 2026-11-10.
- Whoever merges each part must understand it and be able to explain it during the oral defense. The team fills in the table below when assigning work:

| Part | Member responsible for explaining it |
|---|---|
| Design system (`ui/theme`, `ui/components`) | _name_ |
| Sign in, sign up, profile | _name_ |
| Inbox, search, contacts | _name_ |
| Chat screen, attachments | _name_ |
| Calls, landscape layout | _name_ |
| Unit tests | _name_ |

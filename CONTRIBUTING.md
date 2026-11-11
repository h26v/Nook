# Contributing

Rules for everyone working on this repository. Read this before your first commit.

## 1. Git and commits

1. **Use your own GitHub account.** Before committing, set your identity once in your clone:

   ```bash
   git config user.name "Your Name"
   git config user.email "you@example.com"
   ```

   The contribution coefficient (0.9 to 1.1) is graded from each member's commits and pull requests. A member with no real contribution gets 0, so every commit must come from the person who did the work.
2. **Follow [Conventional Commits](https://www.conventionalcommits.org):** `type(scope): subject`.

   | Type | Use for |
   |---|---|
   | `feat` | A new feature or screen |
   | `fix` | A bug fix |
   | `refactor` | Restructuring code without changing behavior |
   | `test` | Adding or changing tests |
   | `docs` | Documentation only |
   | `build` | Gradle, dependencies, CI |
   | `chore` | Repo housekeeping (ignore files, config) |

   Scopes used so far: `android`, `app`, `ui`, `data`, `nav`, `i18n`, `auth`, `inbox`, `chat`, `contacts`, `call`, `home`, `onboarding`. Add `backend` and similar as needed.
3. **Commit in small, focused pieces.** One logical change per commit, never "update code" or a whole feature plus unrelated fixes in one commit.
4. **Write commit messages in English.** Imperative subject under about 72 characters (for example `feat(chat): add voice recording`), then a body explaining what and why.
5. **No `Co-Authored-By` or any AI attribution in commits.** AI usage is declared in the project report, not in git (see section 4).
6. **Work on a branch, merge through a pull request.** Name branches `type/short-topic` (for example `feat/backend-auth`, `fix/chat-scroll`). Do not push directly to `main`. Every PR needs one review from another member.

## 2. Documentation and code style

1. **All documentation is in English:** README files, docs, code comments, KDoc and test names.
2. Vietnamese is allowed only in user-facing content: `res/values-vi/strings.xml` and demo data such as sample names and messages.
3. **No hard-coded UI text.** Add every string to both `res/values/strings.xml` (English) and `res/values-vi/strings.xml` (Vietnamese).
4. **Keep the architecture.**
   - Screens talk to a ViewModel. ViewModels talk to the `ChatRepository` interface.
   - Never call the network or the database from a composable.
   - State that must survive rotation lives in the ViewModel or `rememberSaveable`.
5. **Reuse the design system** (`ui/theme`, `ui/components`): `Nook` colors, Be Vietnam Pro, `NookButton`, `NookField`, `IconCircle`, `NookIcons`.
   - Do not add the Inter font or `material-icons-extended`.
   - Do not use emojis in code or UI.
   - Light buttons use dark text and dark buttons use light text.
   - No filler labels such as "SECTION 01".

## 3. Build, test and files

1. Requirements: JDK 17 or newer, Android SDK 36. Put your SDK path in `android/local.properties`. This file is ignored by git.
2. **Run tests before every push.** The rubric requires that all unit tests pass.

   ```bash
   cd android
   ./gradlew :app:testDebugUnitTest
   ```

3. Every new ViewModel or data class with logic needs unit tests. The back end needs its own tests.
4. **Never commit:** `build/`, `node_modules/`, `.gradle/`, `local.properties`, keystores (`*.jks`, `*.keystore`), `keystore.properties`, API keys or `google-services.json` with real credentials.
5. Testing on an emulator: LDPlayer works through its bundled `adb.exe`. `adb shell input text` cannot type Vietnamese characters; type ASCII or use the emulator keyboard.

## 4. Academic integrity (from the assignment)

1. Never copy or share source code, database schema or API design with other groups. Sharing code counts as sharing the solution, and the whole group gets 0.
2. AI tools are allowed.
   - Tell the team lead which parts you wrote with AI, so they can be declared in the report.
   - Whoever merges a piece of code must understand it and be able to explain it in the oral defense. Undeclared AI code, or code you cannot explain, is treated as an integrity violation.
3. Plagiarism or submitting someone else's work: the whole group gets 0.

## 5. Submission checklist

- [ ] One `.zip` named `GroupXX_MSSV1_MSSV2_MSSV3_MSSV4.zip`
- [ ] Source code of the Android app and the back end, **including the `.git` folder**
- [ ] No `build/`, `node_modules/`, keystore or `keystore.properties` in the zip
- [ ] Word report (`.docx`), including the AI usage declaration
- [ ] Screenshots of every feature
- [ ] APK file

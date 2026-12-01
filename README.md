# buh. for Android (native)

Native Kotlin + Jetpack Compose port of the [buh.](https://github.com/WongCongRi/buh.) PWA, built for the
Galaxy Z Fold (cover screen = narrow layout, inner screen = two-pane layout). The full port plan is in
`buh-android-port-plan.md`.

## Building the APK on GitHub (no local tools needed)

1. Create an empty GitHub repository (e.g. `buh-android`) and upload the contents of this folder,
   including the hidden `.github/` folder.
2. Every push runs **Actions → Android build**: the core logic unit tests, then `assembleDebug`.
3. Open the finished run and download the **buh-debug-apk** artifact (a zip containing the `.apk`).
4. On the phone, open the APK and allow "Install unknown apps" for your browser or file manager.

The debug build installs as **buh. dev** (`studio.ai.buh_studio.twa.dev`), so it sits alongside the Play
Store version instead of replacing it. Debug builds start with demo data matching `public/screenshots`;
release builds start empty, like the web app.

### Signed release builds (optional)

Release builds use the same package as the existing Play listing (`studio.ai.buh_studio.twa`), so they
install as an upgrade over the PWABuilder/TWA app. That only works when they are signed with the same
key. Add these repository secrets under Settings → Secrets and variables → Actions:

| Secret | Value |
|---|---|
| `BUH_KEYSTORE_BASE64` | `signing.keystore` encoded as base64 (PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("signing.keystore"))`) |
| `BUH_KEYSTORE_PASSWORD` | keystore password |
| `BUH_KEY_ALIAS` | key alias |
| `BUH_KEY_PASSWORD` | key password |

With the secrets set, CI also produces a signed `.aab` (for Play) and a signed `.apk` as the
**buh-release** artifact. Never commit the keystore or passwords; `.gitignore` blocks the common names.

## Project layout

| Module | Contents |
|---|---|
| `core/model` | Data classes mirroring `src/types/taskflow.ts`, with the same field names and JSON values |
| `core/logic` | Pure Kotlin ports of `src/utils/*` (dates, time formatting, recurrence, sorting, accent colours, quick add), plus JVM unit tests |
| `app` | Compose UI: adaptive shell, Overview, Tasks, task detail pane and sheet, search, quick capture |

## Milestone 1 status

**Ported:**
- Adaptive Fold shell. Below 560dp wide (cover screen): bottom bar, floating `+` button, task bottom sheet. At 560dp and wider (unfolded): 66dp nav rail, two-pane screens. Folding re-lays out in place without restarting the activity.
- Overview:
  - Week strip with swipe and pull-down, plus a month view.
  - Schedule blocks: add, delete, convert to task.
  - The day's tasks, including projected recurring tasks, and pinned notes.
- Tasks:
  - Filter chips and list filter.
  - Task detail: day, time, repeat (presets and custom), notify, list, priority, notes, subtasks.
- Completion animation: checkbox pop, ripple, strike sweep, 380ms hold.
- Global search; quick capture (without natural-language parsing yet); launcher shortcuts; two-step back-to-exit.
- Theme tokens: Minimal, Samsung and Professional styles; accent maths; light and dark; Plus Jakarta Sans, DM Sans and JetBrains Mono.
- Adaptive icon: white "b." on a transparent background, with a monochrome layer.

**Not ported yet:**
- Data:
  - Persistence (Room): data is in-memory, so it resets when the app is killed.
  - Firestore sync.
  - Google Tasks and Calendar.
- Reminders: AlarmManager and FCM.
- Screens:
  - Notes editor (the notes list is read-only).
  - Lookup.
  - Most of Settings (only Appearance works).
- Natural-language quick-add parser, live-markdown notes, and golden-fixture parity tests against the TS code.

## Building locally (optional)

This repository has no Gradle wrapper yet; CI installs Gradle 8.11.1. To build locally, install
JDK 17 and Android Studio, open this folder, and let Android Studio create the wrapper. Or run
`gradle wrapper --gradle-version 8.11.1` once.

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

**Milestone 2 (added):**
- On-device saving: the whole app state is a JSON snapshot in private storage, the native counterpart of the web's `localStorage` snapshot. It is written 450ms after changes and immediately when the app goes to the background.
- Notes editor: folders, Shift reorder (arrows), headings, checklists, lists, paragraphs, pin, delete.
- Natural-language quick add (`quickAddParser.ts` port) with live token highlighting, list/repeat pickers, reminder/repeat preview, and the Settings switch.
- Parity tests: CI runs the web's TypeScript parser with Bun (`parity/`) and fails if the Kotlin port differs on any field or highlight token.

**Milestones 3–4 (added):** reminders with AlarmManager (Snooze/Done actions, re-armed after reboot); buh. Cloud sync with Firestore.

**Milestone 5 (added): Google Calendar & Tasks**
- Connect once in Settings. That's the explicit opt-in. After that, sync runs by itself. Android refreshes Google access silently, so there is no manual reconnect or push step; the web app needs those only because it is a PWA. The access token is kept in memory only.
- Google Tasks, two-way: create, edit, complete, move between lists, and delete. Edits that haven't been sent yet are merged with the web's offline-priority 3-way merge. The ⏰ Time / ↻ Repeat / 🔔 Notify lines in a task's notes match the web app.
- Google Calendar: the primary calendar is mirrored (30 days back, 90 ahead). Schedule blocks can be created in Google and deleted from it.
- "Save new items to Google" (on by default): new tasks and blocks go straight to Google. There is a "Google" button on each buh. task, and "Move existing tasks" in Settings.
- When syncing runs:
  - immediately after each change;
  - every 60s while the app is open;
  - every ~15 min in the background (WorkManager), even with the app closed, so tasks added in the Google Tasks app get their buh. reminders;
  - as soon as the network returns after offline edits.
- Deleting a Google item asks for confirmation. There is one banner, shown only if Google needs the user to approve access again.

**Notes in Google Drive (added):**
- Off by default. Turn it on in Settings → Google Calendar & Tasks. Your existing Google sign-in is reused; Google asks once for Drive access.
- Each note becomes a Google Doc in `buh. Notes/<folder>`. buh. uses the `drive.file` scope, so it can only see the folders and Docs it created, never the rest of your Drive.
- Inside each Doc, one line per block: `# Heading`, `• Bullet`, `☐`/`☑` for checklist items, and paragraphs as typed. Edits made in Google Docs come back into buh.
- Deleting a note moves its Doc to Drive's trash, where it can be restored. A note with an unsent edit here wins over a Docs edit.
- The note open in the editor is uploaded when you leave it.
- Needs the **Google Drive API** enabled in the Google Cloud project.
- A note goes into the Drive folder the app shows it in. A note whose folder no longer exists is shown under the first folder, so its Doc goes there too.

**Task lists & note folders (added):** Settings → Organization works like the web app: add, rename, reorder with arrows, and delete. You can't delete the last one. Renaming a list renames its Google Task list in place, and renaming a folder renames its Drive folder in place, so nothing is duplicated or uploaded again.

**Lookup:** live web answers come from the buh. web server, `https://buh-studio.ai.studio`
(`POST /api/agent/check`). To point a build elsewhere, set the `BUH_SERVER_URL` repository variable or
use `-PbuhServerUrl=...`. With no network, Lookup searches saved tasks, notes and schedule offline. History (last 30) syncs to `users/{uid}/lookupEntries`.

**Markdown in notes:** with a note's Markdown toggle on, text is formatted as you type, and the `**`, `#` and `-`
symbols show only next to the cursor (port of `markdownLive.ts`). List and search previews show the
formatted first line.

**Native push (FCM):** when signed in to buh. Cloud, the phone registers with the buh. server, so
reminders set on other devices arrive while buh. is closed. Snooze and Done are reported back like the
web Service Worker. This needs a small `server.ts` patch, the FCM API, and one IAM role; see
[docs/native-fcm-setup.md](docs/native-fcm-setup.md). Settings → Notifications → "Reminders from other
devices" shows the status. **Test** asks the server to push to this phone. Tap the row for the push log:
this phone's last registration result, the last push it received, the server's upcoming reminders for
your account, and a merged notification log (server + this phone + app) with All / Issues / Server /
Device / App filters and Clear. When a reminder is snoozed or done on one device, the server tells your
other phones to remove the same notification (`type: "dismiss"` push). This needs the updated
`server.ts` (`notifyNativeDismiss`) to be deployed.

**Reminder alert cards:** while buh. is open, a fired reminder also shows as a card at the top of the
app (up to 3) with Snooze 10m / Done; tap the card to open the task.

**Banner slot:** one banner at a time: "Offline · Saved locally" first, then the Google reconnect banner.

**Search highlight:** a task or note opened from search scrolls into view and is tinted for 4.5s.

**Accent colour:** presets, a custom `#RRGGBB` field, and your last 5 custom colours.

**Create a note from elsewhere:** Assistant "create a note" (`CREATE_NOTE`) and Share → buh. (plain
text) open a new note holding the text.

**In-app updates:** builds installed from Google Play download updates in the background (flexible
flow) and install the next time buh. leaves the screen. Sideloaded CI builds skip this.

**Completed-task history & TickTick export (added):** Settings → Capture & Display → "Completed tasks
history" hides completed tasks older than the chosen limit (1m / 3m / 6m / 1y / All, or any years +
months) from lists, search and Lookup, like the web app. The setting syncs. Settings → Sync & Backup →
"TickTick CSV export" saves `buh-ticktick-export.csv` in the web's format.

**Hinge-aligned split (added):** when unfolded with "Hinge-aware split" on, two-pane screens (Overview,
Tasks, Notes, Lookup, Settings) put the gap on the physical hinge (`androidx.window` FoldingFeature), so
no pane content sits across the fold. With it off, the panes are equal.

## Building locally (optional)

This repository has no Gradle wrapper yet; CI installs Gradle 8.11.1. To build locally, install
JDK 17 and Android Studio, open this folder, and let Android Studio create the wrapper. Or run
`gradle wrapper --gradle-version 8.11.1` once.

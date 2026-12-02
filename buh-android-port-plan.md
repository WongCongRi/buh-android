# buh. → native Android (Kotlin + Jetpack Compose) port plan

## Context
buh. is a local-first React/TS PWA for tasks, schedule blocks, notes and AI Lookup. It runs today as a PWA/TWA, tuned for the Galaxy Z Fold. The goal is a **native Android app** that matches the web app's behaviour and the screenshots in `public/screenshots/*-{wide,narrow}.png`. It must work on the Galaxy Z Fold 8 wide: the inner display gives the wide two-pane layout and the cover display gives the narrow one. Both apps share the same Firebase project, so the web app and the Android app stay in sync.

Decisions made:
- **Reminders:** local exact alarms, plus FCM through `server.ts` so actions reach every device.
- **Studio-only prefs** (visual style, 4-tab nav, quick-capture bar, Inbox home): honoured when synced, but no new Settings UI.
- **Repo:** a **separate repo**, `buh-android`. Golden fixtures are generated in the buh. repo and copied across.

Source of truth for behaviour, all paths in the buh. repo:
- UI: `src/App.tsx`, `src/components/FoldDeviceFrame.tsx`, `src/components/screens/*`.
- Logic: `src/utils/*`.
- Sync: `src/services/*`, `src/utils/taskReconciliation.ts`, `src/utils/offlineSync.ts`.
- Backend and rules: `server.ts`, `firestore.rules`.
- The TS code has **no tests**. Parity is checked with golden fixtures generated from the TS (Phase 0).

## Requirements adherence (`buh. requirements.txt`, 2026-11-30)
Each requirement is mapped to its native equivalent. Phases 2–6 below implement these and must not contradict them.

| # | Requirement | Native implementation |
|---|---|---|
| 1.1 | Reminders fire with the app closed; Snooze 10m / Done actions; **no Google Calendar alarms** | `AlarmManager.setExactAndAllowWhileIdle` + a `BroadcastReceiver` posts the notification with Snooze 10m / Done actions, with no running process needed. Nothing is written to Google Calendar for reminders. Events tagged `buhReminderSync=1` are still skipped on read, so old data stays hidden. |
| 1.2 | No client polling of the server | The client **never** calls `/api/push/tick` or `/api/push/cron`, and has no 5s in-app poll (the web app's 5s check is replaced by alarms). The server is called only on change: schedule/snooze/dismiss/subscribe, debounced 150ms. The optional WorkManager safety pass only re-arms alarms from Room and never touches the network. |
| 1.2 | Server dispatch via an external 1-min cron → `/api/push/cron` | Unchanged. FCM sending is added **inside the existing cron pass** in `server.ts`, next to Web Push. No new timers. |
| 1.3 | Free-tier queue in `/serverPushState/*`, hydrate once per cold start, 0 reads on warm ticks, no min-instances | FCM tokens are stored in the same in-memory state that is saved to `serverPushState/queue`. They are hydrated once on cold start and written only when reminders change, fire or expire. FCM itself is free. |
| 1.4 | Constant-time `PUSH_CRON_SECRET`; cron ticks and deliveries visible in Settings → Notifications | Unchanged on the server. Android shows the same server log feed (`/api/push/logs`) plus device logs (alarm armed/fired, FCM received/deduped, action taken) in the existing debug-log filters. |
| 2.1 | White "b." on transparent; never black on white | Adaptive icon: foreground = white "b." vector (from `public/icon.svg`), background = `@android:color/transparent`, plus a legacy `mipmap` PNG from `pwa-512x512.png`. No dark or white backplate unless the user later opts in. |
| 2.2 | Monochrome badge | Notification small icon and the adaptive-icon `<monochrome>` layer (Android 13+ themed icons) = the white "b." silhouette from `badge-96x96.png`, as a vector. |
| 2.3 | Never touch `favicon.ico` | The Android work lives in a separate repo, and the only buh. repo changes are to `server.ts`, `firestore.rules` and `scripts/gen-golden.ts`. The favicon and other icon files are left alone. |
| 2.4 | One UI may still add a backplate | If One UI still draws a backplate behind the transparent adaptive icon, the documented fallback stays Good Lock → Theme Park. This is checked on the Fold during QA. |
| 3.1 | Standalone + auto-update + offline | Native app with Room storage, so it works fully offline. Play in-app updates API (flexible flow) replaces the auto-updating service worker. Same name and short name, `buh.`. |
| 3.2 | Three launcher shortcuts with dedicated icons | Static `shortcuts.xml`: New Task / New Note / New Event, using `shortcut-{task,note,event}-192.png`. They route to the same handlers as `?shortcut=new-task\|new-note\|new-event`. |
| 3.3 | Showcase screenshots of all 5 screens, narrow + wide | Play listing uses phone screenshots = `*-narrow.png` (824×1688) and tablet/large-screen screenshots = `*-wide.png` (1280×800), retaken from the native build. Screenshots are not bundled in the APK. |
| — | Existing Play listing | **Reuse `applicationId studio.ai.buh_studio.twa`** and the same upload key (the PWABuilder `signing.keystore`, or Play App Signing's upload key), so the native app installs as an upgrade over the TWA. Raise `versionCode` above v0.0.4's. The keystore and passwords are never committed; they are read from local `keystore.properties` / CI secrets. |
| 4.1 | New items go to buh. Cloud first; Google only by explicit opt-in | New tasks and blocks are written to Room and Firestore. A "Google" push button on the task detail and the block row is the only way to create in Google Tasks/Calendar. |
| 4.2 | Quiet mirroring; cached items show on cold start; at most one dismissible reconnect banner | Google items cached in Room render immediately. Background mirroring of linked items runs in the foreground only (60s / on resume, throttled as on the web). The token is obtained silently through `AuthorizationClient` (equivalent to `prompt:none` with a login hint). At most **one** dismissible "Reconnect Google" banner, shown only when silent refresh fails **and** a Google sync is actually needed. |
| 4.3 | Confirm only Google deletes | `GoogleTaskConfirmModal` equivalent only for deleting Google tasks/events. Create, toggle, edit and sync never show a modal. |
| 4.4 | Offline cache everywhere; flush on hide; retry when back online | Firestore Android persistent cache is on (no multi-tab on native) and Room is the source of truth. On `ProcessLifecycleOwner` `ON_STOP` and in `Activity.onStop`, pending debounced writes (450ms notes, 150ms reminders, task journal) are flushed at once. Writes not yet sent are handed to an expedited `WorkManager` job (network-constrained), so they survive the process being killed and retry when the network comes back. |
| 4.5 | Lookup history syncs across devices | `users/{uid}/lookupEntries/{id}` with `orderMs`, keeping the last 30 and the same doc shape (prompt, answer, sources, media, saved links). |
| 5.x | 5 screens, one-handed Cover, hinge-aware Inner, calm Minimal theme | Phases 4–5. A **single unified banner slot** with priority (offline/sync > reconnect > notices), never stacked. All errors map to friendly strings; raw errors appear only in debug logs. |
| 6.1 | Owner-only rules, no PII | Rules stay authoritative and are only extended for the FCM device shape, keeping their key allowlists and size limits. The device `label` is the model only (e.g. "Galaxy Z Fold8"), never email or name. Credential Manager profile data is never written to Firestore. |
| 6.2 | `serverPushState` locked; server checks ownership | Unchanged (`allow read, write: if false`). New FCM routes verify the Firebase ID token, and only send to or remove tokens bound to that uid. |
| 6.3 | No secrets in the client; least-privilege IAM; Google OAuth client-side, in memory | No Gemini key, cron secret or VAPID private key in the APK. `google-services.json` API key restricted to the package and SHA-1. The Google access token is kept **in memory only**; Play services holds the grant, so it is re-fetched silently. IAM: keep `roles/datastore.user`, and add only `roles/firebasecloudmessaging.admin` (needed for the Admin SDK `messaging().send`) to the server service account. **This is the one IAM addition and needs your OK.** |

## Architecture
- **Stack:** Kotlin 2.x, Compose + Material 3 (heavily themed so it doesn't look like stock M3), `minSdk 31`, `targetSdk 36`.
- **Libraries:**
  - Hilt for dependency injection; Room for storage; DataStore for preferences.
  - Firebase BoM: Auth, Firestore, Messaging.
  - Credential Manager (Google ID) and AuthorizationClient for the Tasks/Calendar scopes; Ktor/Retrofit for the Google REST APIs.
  - WorkManager; AlarmManager.
  - `androidx.window` for fold posture and the hinge.
  - kotlinx.serialization; Coil for Lookup media.
- **Modules:**
  - `:core:model`: entities mirroring `src/types/taskflow.ts` exactly. Same field names; `timeLabel` stays `"07:15 AM"` / `"No time set"` / `"Full"`; dateKey stays a `YYYY-MM-DD` string.
  - `:core:logic`: pure Kotlin ports of `src/utils/*` (no Android dependencies, so it can be unit-tested on the JVM).
  - `:core:data`: Room, repositories, the task journal, the Google offline queue, Firestore sync, Google clients.
  - `:core:notify`: alarm scheduling, notification channel and actions, FCM service, fired-key store.
  - `:core:ui`: theme tokens, accent maths, shared components (TaskRow, TaskCheckbox, TaskMetaRow, chips, cards, sheets, toasts).
  - `:feature:overview`, `:tasks`, `:notes`, `:lookup`, `:settings`, `:search`.
  - `:app`: the shell (nav rail / bottom bar, FAB, back layers, banners, shortcuts).

## Phase 0: Parity harness (in the buh. repo, then copied)
1. Add `scripts/gen-golden.ts`, run with `bun` and pinned `TZ` plus a fixed clock. It writes JSON fixtures for:
   - `parseQuickTaskInput` and `tokenizeQuickTaskInput`: about 150 inputs × 4 "now" values (midweek, Sunday, Dec 31, the night before a leap day), all in Asia/Singapore time.
   - Recurrence: the next-occurrence chain, `doesRuleOccurOnDate`, labels, RRULE round-trip.
   - Reminders: trigger times, labels, `isReminderBlockedByFired`.
   - Sort comparators.
   - Date and time formatting: `formatRelativeTaskDate`, `formatTimeDisplay`.
   - `projectMarkdownLive` at several caret positions, and `applyVisibleEditToRaw`.
   - The `LookupMarkdown` block parser.
   - `mergeTaskItemOfflinePriority` and Google merge cases.
   - The offline-queue collapse rules.
   - `mergeNotificationLogs` / `sanitizeLogEntry`.
   - `colorUtils` (contrast, hover, soft colours).
2. Copy the fixtures into `buh-android/core/logic/src/test/resources/golden/`. A JUnit parameterized test asserts the Kotlin output equals the TS output, with ids masked.
3. Capture reference screenshots for every screen at both widths from the running web app (the existing `public/screenshots` set plus detail sheets, dark mode and the month calendar). These become the baseline for Compose screenshot tests (Roborazzi/Paparazzi).

## Phase 1: Core logic port (`:core:logic`), 1:1 with the TS
Port these files function by function, keeping their quirks; the golden tests are what decides correctness:
- `quickAddParser.ts`:
  - Extraction order and regexes. Use ASCII word boundaries (`(?<![A-Za-z0-9_])` lookarounds), not Java `\b`.
  - Day/month-first dates with the swap rule; year rollover.
  - Bare weekday = 1–7 days ahead; `this` / `next` weekday.
  - Priority words (including the "low battery" false positive); bare list names.
  - Do **not** port the `tomorrow`/`today` fallbacks, which can never run.
- `recurrence.ts`:
  - Task next occurrence is counted from the due date, with month-end drift (Jan 31 → Feb 28 → Mar 28).
  - Events are counted from the anchor date (no drift); multi-day events are checked 60 days back.
  - Normalise rules and keep the RRULE import/export quirks.
- `taskReminders.ts` (pure part):
  - Trigger maths (untimed task = 09:00 local, Inbox = none); snooze = now + 10 min.
  - Fired-key format and 48h pruning; ascending sort, capped at 100.
  - Notification body format.
- `taskSort.ts`: use `java.text.Collator` to stand in for `localeCompare`; verify accents and case with the golden tests.
- Formatting: `dateLabels.ts`, `timeFormat.ts` (24h default), `colorUtils.ts`, `themeTokens.ts`, `notifLogs.ts`.
- Markdown: `markdownLive.ts` (live projection and position mapping) and the `LookupMarkdown` block/inline parser.
- Sync merges: `taskReconciliation.ts` (3-way field merge with offline priority, subtask merge, monotonic `firedAt`) and `offlineSync.ts` (op-collapse rules).
- Time APIs: `LocalDate` for date keys, `LocalDateTime.atZone(systemDefault)` for triggers, `ChronoUnit.DAYS` for day differences.

## Phase 2: Data and sync (`:core:data`)
- **Room tables:**
  - tasks, events, notes (blocks stored as JSON), lookup entries (keep the last 30);
  - `task_journal` (upserts with `baseTask` and `editedAt`, plus delete tombstones);
  - google cache and `pending_sync_queue`;
  - notif logs (cap 400).
- **DataStore:** lists, folders, collapsed folders, settings, decisions, recent colours (5 shown, 12 synced), dark mode, `activeScreen`, and `buh.lookup.includeAgenda`.
- **First-run seed** = `src/data/initialData.ts`: lists and folders Work/Projects/Personal, accent `#C7DFF1`, 24h time.
- **Auth:**
  - Credential Manager Google sign-in → Firebase Auth. The Firestore rules require `email_verified`, and Google accounts satisfy that.
  - Request the Tasks + Calendar scopes with `AuthorizationClient`.
  - Unlike the web app (55-minute token with no refresh), refresh the access token silently. A "reconnect" state is shown only when consent is revoked.
  - Refresh the ID token for `/api/push/*` calls.
- **Firestore sync**, matching the web app's paths and doc shapes exactly (see the doc mapping in `src/services/cloudWorkspaceSync.ts` and `cloudNotesSync.ts`):
  - Paths: `users/{uid}` anchor (`ensureUserWorkspace` first), `preferences/{notes|workspace|notifLogs|pushDevices}`, `tasks/{id}`, `events/{id}`, `notes/{id}`, `lookupEntries/{id}`.
  - `serverTimestamp()` for `createdAt`/`updatedAt`; `deleteField()` to clear optional fields.
  - Client-side sanitising to the rules' limits and id regex (port `sanitizeCloudId`).
  - Tasks: snapshot listener + journal 3-way merge + fingerprint diff push, with the same flow as `App.tsx:1840-2044`.
  - Notes and events: cloud wins, except items with a pending 450ms debounced save, or local-only items, are kept.
  - Preferences: cloud wins unless a local save is pending.
  - Google-sourced tasks and events are never written to Firestore.
- **Google Tasks** (port `googleTasks.ts`):
  - Read up to 50 lists × 100 tasks; child tasks become subtasks with `gsub-` ids; local id `gtask-{list}-{task}`.
  - The notes-field metadata lines (`⏰ Time:`, `↻ Repeat: … [RRULE:]`, `🔔 Notify:`) are written and stripped exactly as the web app does, so both apps read the same Google data.
  - New dated tasks get a default "at time" reminder.
- **Google Calendar** (port `googleCalendar.ts`):
  - Primary calendar, 30 days back to 90 days ahead, `singleEvents`, up to 120 items.
  - All-day events map to `Full`, with the exclusive end date made inclusive.
  - Skip events carrying `buhReminderSync=1`.
  - Create with TZ and RRULE; delete. There is no update.
- **Cloud first:** new tasks and blocks are saved to Room and Firestore. Google create happens only through the explicit "Google" push action. Only deletes of Google items ask for confirmation.
- **Flush on hide:** on `ON_STOP`, flush every pending debounce at once, and hand writes not yet sent to an expedited network-constrained WorkManager job.
- **Google token:** in memory only, re-fetched silently via `AuthorizationClient`. A single dismissible reconnect banner appears only if that fails while a Google sync is needed.
- **Offline queue:** WorkManager runs the flush when the network is connected. A quiet refresh runs every 60s while in the foreground (at most every 150s) and on resume (at most every 45s).
- **Lookup:** POST `/api/agent/check` on the existing server (keeps the Gemini key off the device). Send the same request body: prompt, history, and `taskContext` agenda ≤1500 chars. Offline fallback = local search over tasks, notes and the schedule.

## Phase 3: Reminders and notifications (`:core:notify`)
- **Local alarms** (primary delivery; must work with the app closed):
  - `AlarmManager.setExactAndAllowWhileIdle` for every upcoming reminder (same sort and cap of 100).
  - Request `SCHEDULE_EXACT_ALARM`, or `USE_EXACT_ALARM` if the app qualifies as reminder-category.
  - Reschedule after every task change (150ms debounce), on `BOOT_COMPLETED`, `TIME_SET` and `TIMEZONE_CHANGED`, and from a local-only 15-minute WorkManager safety pass that makes no network calls.
  - There is no polling of the server, and no in-app 5s reminder loop.
- **Notification:**
  - Channel "Task reminders" (high importance, vibration `[180,90,180]`, silent variant when the chime is off).
  - Tag `buh-reminder-{task}-{rem}`.
  - Actions **Snooze 10m** and **Done**. Tapping opens `openTask={id}`; swiping away dismisses.
  - Fired keys are kept in DataStore so a reminder never fires twice.
  - Launcher badge comes from the active notifications.
- **FCM (cross-device), `server.ts` changes (in the buh. repo):**
  - Add an `fcmToken` device type to `preferences/pushDevices` and the `/api/push/subscribe` flow, alongside Web Push.
  - The **existing cron pass** (triggered by the external 1-min scheduler hitting `/api/push/cron`) sends FCM **data** messages via the Admin SDK `messaging()` to FCM devices, next to Web Push. It adds no new timers and no extra Firestore reads on warm ticks. FCM tokens live in `serverPushState/queue`, hydrated once per cold start. Dedup keys (`token::taskId:reminderId:triggerSec`) and pair locks stay. Tokens that are unregistered or invalid are purged like 404/410 endpoints.
  - `/api/push/snooze` and `/api/push/dismiss` broadcast to FCM devices as well.
  - Android de-duplicates: if the local alarm already fired a key, a matching FCM message is ignored. A dismiss/snooze from another device cancels the local notification and alarm.
  - Update `firestore.rules` to allow the new device shape.
- **Settings → Notifications** includes: system permission (POST_NOTIFICATIONS), Send test (`/api/push/send-test`), the Android setup guide (exact alarms, battery optimisation, Samsung "sleeping apps"), and debug logs filterable All / Issues / Server / SW (renamed "Device") / App.

## Phase 4: UI shell and adaptive layout (`:app`, `:core:ui`)
- **Breakpoint:**
  - Rule: `windowWidthDp >= 560` gives the **Inner** layout, otherwise **Cover**. It comes from `INNER_POSTURE_BREAKPOINT` at `src/App.tsx:462`.
  - Read the width from `currentWindowAdaptiveInfo()` / `WindowMetricsCalculator`, so folding or unfolding re-lays out instantly with no stale width. That makes the web app's 50–1200ms re-measure hack unnecessary.
  - Check the Fold 8 wide cover width in dp. If it is ≥560dp, the cover screen will get the wide layout, as it would on the web; flag it if that looks wrong.
- **Hinge:**
  - Use `WindowInfoTracker` `FoldingFeature`. When it is a vertical hinge and `hingeAwareSplit` is on, the two-pane split goes on the hinge and the gap equals the hinge width (min 20–24dp). Otherwise the columns are equal with a 12–16dp gap.
  - Half-opened (tabletop) posture keeps the Inner layout, matching the installed PWA, which never uses Flex.
- **Inner layout:**
  - 66dp left nav rail with 54dp items; active item = soft accent background + accent text; the Lookup item is an icon only (26dp).
  - A 40dp circular FAB at the bottom of the rail.
  - Header: the "buh." wordmark (Plus Jakarta Sans, 19sp bold) and a search button.
  - Two-pane screens:
    - Tasks: list | detail, with the first task auto-selected.
    - Overview: schedule | tasks + pinned notes. The right pane becomes the task detail when a task is selected.
    - Notes: list | editor.
    - Lookup: feed | live sources + instant checks.
    - Settings: two columns (left: Organization, Tasks & Capture, Appearance; right: Notifications, Sync & Backup).
- **Cover layout:**
  - 58dp bottom bar with five columns and 11sp labels; Lookup is a 30dp unlabelled icon. The bar hides while the IME is open (use `WindowInsets.ime`).
  - A 52dp FAB, 16dp from the right and bottom edges, hidden on Lookup, in the note editor and while the task sheet is open.
  - Task detail is a bottom sheet at 94% height. The note editor is full-screen with a back arrow.
- **Theme:**
  - Fonts bundled: Plus Jakarta Sans (display), DM Sans (body), JetBrains Mono with tabular numbers.
  - Root text 17sp on Cover, 16.5sp on Inner.
  - `VisualStyle` token sets Minimal / Samsung / Professional, from `themeTokens.ts`. Minimal is the default (surface `#FAFAF8` / `#111312`, card radius 16dp, button radius 12dp, row padding 14×10dp).
  - Accent maths from `colorUtils.ts`: text colour by luminance 0.34, soft colour at 15/18%, border at 48%, accent text clamped to luminance 0.17 (light) / 0.45 (dark), plus the 6 preset accents.
  - Dark mode is a manual toggle only (default light). It does **not** follow the system theme, matching the web app.
- **Back navigation:**
  - Port `useAndroidBackNavigation.ts` as a `BackLayerStack` (priority, then newest first) on `PredictiveBackHandler`, using the same priorities (lightbox 25 … sheet/editor 0).
  - With no layers open: show the "Press back again to exit" toast for 2200ms; a second Back exits.
  - Back never switches tabs.
- **Motion** (respects the system "remove animations" setting):
  - Task complete:
    - checkbox pop .82 → 1.16 → 1 over 260ms, `cubic-bezier(.16,1,.3,1)`;
    - check draws in over 220ms;
    - ripple .85 → 1.9 over 380ms;
    - strikethrough 280ms after a 45ms delay;
    - the row holds 380ms, then settles in 230ms.
  - Sheet: 220ms in/out; scrim fade 150ms.
  - Calendar: paging 180ms over 20dp.
  - Toasts: undo 6000ms, sync 2600ms.
- **Icon:**
  - Adaptive icon with a white "b." vector foreground on a transparent background, plus a monochrome layer (white silhouette).
  - The notification small icon is the same silhouette.
  - No black-on-white and no added backplate.
- **Banners:** a single banner slot with priority, never stacked. Errors are shown as friendly copy; raw details go to debug logs only.
- **App entry points:**
  - Static launcher shortcuts New Task / New Note / New Event (reuse `public/shortcut-*-192.png`).
  - `singleTask` launch mode.
  - A `CREATE_NOTE` intent (notes role).
  - Deep link `openTask`.

## Phase 5: Screens (match each screenshot pixel for pixel at both widths)
- **Overview** (`HomeScreen.tsx`):
  - Week strip, Monday first: Today chip with an accent dot, task dots.
  - Gestures: pull down ≥22dp opens the month view, with rubber band min(18, dy·.45); swipe ≥30dp pages weeks; swipe ≥34dp pages months; swipe up collapses.
  - Year picker and 4×3 month grid.
  - Schedule card: "· buh. Cloud" label, Connect button, "+ Block" form with duration presets, per-block convert-to-task and delete.
  - Tasks card with the "N remaining" count; faded projected recurrences.
  - Pinned notes.
  - Inbox-home variant, used when synced.
- **Tasks** (`TasksScreen.tsx`, `TaskDetailPane.tsx`, `TaskDetailSheet.tsx`):
  - List screen: Connect, "All lists" dropdown, filter chips All/Today/Inbox/Priority/Done with a count. Chips wrap on Inner and scroll sideways on Cover.
  - Detail rows:
    - Day: Today / Tmrw / date picker / clear.
    - Time: picker / 9am / 2pm / 6pm / clear.
    - Repeat: Off / Daily / Weekdays / Weekly / Monthly / Yearly / Custom.
    - Notify: At time / 10m / 1h / 1d / Exact, shown as removable reminder chips.
  - List chips; priority High (amber-600) / Normal / Low.
  - Markdown notes field (min 116dp); subtasks with progress.
  - Sheet swipe-down: engages when dy > 8 and |dy| > 1.15·|dx|; closes at > 56dp, or > 26dp within 240ms.
- **Notes** (`NotesScreen.tsx`):
  - Collapsible folder cards with counts and a per-folder +. "Shift" reorder mode: drag ghost, edge auto-scroll within 52dp, drop across folders, arrow buttons.
  - Editor: folder dropdown, word count, Pin, delete; title plus heading / paragraph / checklist / bullet blocks.
  - Bottom toolbar: Heading / Checklist / List / Markdown.
  - Auto-delete empty notes; "Untitled Note" fallback title.
  - Live markdown: a custom `VisualTransformation` + `OffsetMapping` built on the ported `projectMarkdownLive`. Markers show only when the caret overlaps them.
- **Lookup** (`QuickCheckScreen.tsx`):
  - Feed cards: prompt, mono timestamp, `LookupMarkdown` answer, media with a lightbox, sources, Add task / Save note / delete.
  - "Agenda on" toggle; clear-all.
  - Instant live checks built from the agenda.
  - Composer "Ask anything on the live web…", with the offline placeholder variant.
  - Scroll-to-bottom button.
  - Sources: inline on Cover; their own pane on Inner.
- **Settings** (`SettingsScreen.tsx`):
  - Every section, in the order the agent mapped.
  - Lists/folders CRUD with drag reorder.
  - NLP toggle; completed-tasks history (Years 0–10, Months 0–11, presets 1m/3m/6m/1y/All).
  - Theme; 24h/12h; accent hex, picker and recents; hinge-aware split.
  - Cloud / Calendar / Tasks toggles; Google sign-in.
  - TickTick CSV export through the system share sheet / SAF, same CSV as the web app.
- **Global search** (`GlobalSearchModal.tsx`):
  - Top card over a 40% scrim.
  - Substring match on tasks (title, notes, subtasks) and notes (title, blocks); tasks listed first.
  - Opening a result switches tab, selects it, scrolls to it and highlights the match for 4.5s.
- **Shared overlays:**
  - Offline/sync banner, with the states from `OfflineIndicator.tsx`.
  - In-app reminder alert cards (up to 3).
  - Undo toast: 70dp from the bottom on Cover, 16dp on Inner.
  - Quick-capture sheet with live NLP token highlighting (from the `tokenizeQuickTaskInput` port) and a parsed summary.
  - Google delete confirmation.

## Phase 6: Verification
1. **Logic parity:** `./gradlew :core:logic:test`. Every golden fixture must pass, under several `TZ` and `Locale` combinations.
2. **Sync parity:**
   - Firestore emulator with the real `firestore.rules`.
   - Turn `firestore.rules.test.ts` DIRTY_DOZEN_CASES into real emulator tests.
   - Instrumented tests write from Android and read back with the web app's mappers, and the other way round.
   - Manual round-trip: edit on web ↔ Android, offline edits on both, then reconnect, then check the merge.
3. **Screenshot parity:**
   - Roborazzi tests render each screen at a Cover size (~412×915dp-class) and an Inner size (Fold 8 wide inner, ~880×700dp-class).
   - Compare against the Phase 0 web captures and `public/screenshots/*`, in light and dark.
4. **Device:**
   - Galaxy Z Fold 8 wide (or Android Studio's resizable/foldable emulator plus Samsung Remote Test Lab).
   - Fold/unfold on every screen while a sheet or editor is open: state is kept, and the sheet becomes a pane and back again.
   - Flex/tabletop posture.
   - The IME hides the bottom bar.
   - Predictive back through every back layer.
   - Launcher shortcuts.
5. **Reminders:**
   - Alarms fire under Doze (`adb shell dumpsys deviceidle force-idle`), and survive a reboot and a time-zone change.
   - Snooze/Done from the notification.
   - A web dismiss cancels the Android notification through FCM, and the reverse.
   - No double-fire when both the FCM message and the local alarm arrive.
   - Network inspector / `adb shell dumpsys netstats` over an idle hour shows **zero** background calls to the buh. server.
   - The cron tick and the FCM delivery show up in Settings → Notifications logs.
6. **Requirements checklist:**
   - Every row of the requirements table is ticked off on the device before the Play upload.
   - Icon on the One UI launcher and the themed-icon mode.
   - Upgrade install over the TWA (same package and key) keeps working.
   - The Play listing has narrow and wide screenshots of all 5 screens.

## Build order / milestones
1. Phase 0 + Phase 1 (logic, with golden tests passing).
2. Phase 2 local-only (Room + UI shell + Tasks/Overview working offline).
3. Rest of Phase 4/5 screens, with the screenshot tests.
4. Firestore sync + auth.
5. Google Tasks/Calendar.
6. Reminders (local), then the FCM changes in `server.ts`.
7. Lookup.
8. Fold device QA and Play internal track.

## Known divergences (intentional, documented)
- The installed PWA has no "Flex" layout, so tabletop posture also uses Inner, as on the web.
- The Google token is refreshed silently. This is a UX improvement; the data behaviour is unchanged.
- The service-worker caching, the PWA install button, `AndroidKeyboardSimulator`, `StudioPreviewShell` and `DesignDecisionsPanel` are not ported, because they belong to the web/studio only.
- `oneHandedCoverReach` and `morningDigestTime` are stored and synced but have no effect, exactly as on the web.

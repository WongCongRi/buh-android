package studio.ai.buh.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import studio.ai.buh.logic.Lookup
import studio.ai.buh.lookup.LookupApi
import studio.ai.buh.model.LookupEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import studio.ai.buh.google.GoogleAuth
import studio.ai.buh.google.GoogleHost
import studio.ai.buh.google.GoogleSnapshot
import studio.ai.buh.google.GoogleStatus
import studio.ai.buh.google.GoogleSync
import studio.ai.buh.google.GoogleSyncWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import studio.ai.buh.BuildConfig
import studio.ai.buh.logic.AccentColors
import studio.ai.buh.logic.DateKeys
import studio.ai.buh.logic.DateLabels
import studio.ai.buh.logic.DriveNotes
import studio.ai.buh.logic.ReminderSchedule
import studio.ai.buh.notify.DeviceLog
import studio.ai.buh.notify.Notifications
import studio.ai.buh.notify.ReminderBus
import studio.ai.buh.notify.ReminderEvent
import studio.ai.buh.notify.ReminderScheduler
import studio.ai.buh.logic.Ids
import studio.ai.buh.logic.InitialData
import studio.ai.buh.logic.QuickAdd
import studio.ai.buh.logic.Recurrence
import studio.ai.buh.logic.TimeFormats
import studio.ai.buh.model.AppSettings
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.DefaultHome
import studio.ai.buh.model.DesignDecisions
import studio.ai.buh.model.FULL_DAY
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.ScreenId
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TimeFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime

data class UiState(
    val tasks: List<TaskItem>,
    val events: List<CalendarEvent>,
    val notes: List<NoteItem>,
    val taskLists: List<String>,
    val noteFolders: List<String>,
    val settings: AppSettings,
    val decisions: DesignDecisions,
    val isDark: Boolean,
    val activeScreen: ScreenId,
    val selectedTaskId: String?,
    /** Overview's selected calendar day */
    val selectedDateKey: String,
    val todayKey: String,
    val calendarExpanded: Boolean = false,
    val quickAddOpen: Boolean = false,
    val searchOpen: Boolean = false,
    val toast: String? = null,
    /** Incremented by the "New Event" shortcut to open the add-block form on Overview. */
    val addBlockRequest: Int = 0,
    // ---- Notes (NotesScreen.tsx / FoldDeviceFrame note state) ----
    val selectedNoteId: String? = null,
    /** Cover screen: full-screen editor open (coverEditing). */
    val noteEditing: Boolean = false,
    /** Screen to return to when the editor was opened from elsewhere (e.g. a pinned note on Overview). */
    val noteReturnScreen: ScreenId? = null,
    val collapsedFolders: Set<String> = emptySet(),
    val noteShiftMode: Boolean = false,
    /** A freshly created note whose title should take focus. */
    val focusTitleNoteId: String? = null,
    /** Incremented to ask the activity for the POST_NOTIFICATIONS permission. */
    val notificationPermissionRequest: Int = 0,
    /** Incremented when permission / alarm state may have changed, so Settings re-reads it. */
    val systemStatusVersion: Int = 0,
    /** Recently used accent colours (synced in preferences/workspace; Settings shows the last 5). */
    val recentColors: List<String> = InitialData.RECENT_COLORS,
    val cloud: CloudStatus = CloudStatus(),
    // ---- Google Calendar & Tasks ----
    val google: GoogleStatus = GoogleStatus(),
    /** Incremented to ask the activity to show Google's consent screen. */
    val googleConsentRequest: Int = 0,
    /** Deleting a Google item asks first (the only confirmation prompt in the app). */
    val pendingGoogleDelete: PendingGoogleDelete? = null,
    /** The "Reconnect Google" banner was dismissed (until the next time it's needed). */
    val googleBannerDismissed: Boolean = false,
    // ---- Lookup (QuickCheckScreen.tsx) ----
    val lookupEntries: List<LookupEntry> = emptyList(),
    /** "Agenda on/off" (web: localStorage buh.lookup.includeAgenda.v1, default on). */
    val lookupIncludeAgenda: Boolean = true,
    val lookupLoading: Boolean = false,
    val lookupError: String? = null,
    /** The entry the sources pane shows (Inner); null = the latest. */
    val lookupSelectedId: String? = null,
    /** "Saved to Notes" feedback shown at the top of the feed for 2.2s. */
    val lookupFeedback: String? = null,
    /** Text to put back in the Lookup box after a failed check. */
    val lookupRetryPrompt: String? = null,
    val online: Boolean = true,
    /** The toast offers Undo (deleted/cleared Lookup chats). */
    val toastUndo: Boolean = false,
    /** In-app reminder cards (FoldDeviceFrame activeReminderAlerts), newest first, at most 3. */
    val reminderAlerts: List<ReminderAlert> = emptyList(),
    /** Global search result to highlight (4.5s) in its list. */
    val highlightId: String? = null,
) {
    /**
     * App.tsx visibleTasks: tasks minus completed ones older than the completed-history limit. Lists,
     * search and Lookup use this; edits and lookups by id use [tasks]. Computed once per state.
     */
    private val history by lazy {
        studio.ai.buh.logic.CompletedHistory.filter(
            tasks, settings.completedTaskHistoryYears, settings.completedTaskHistoryMonths,
            runCatching { java.time.LocalDate.parse(todayKey) }.getOrElse { java.time.LocalDate.now() },
            java.time.ZoneId.systemDefault(),
        )
    }
    val visibleTasks: List<TaskItem> get() = history.visible
    val hiddenCompletedCount: Int get() = history.hiddenCount
}

data class ReminderAlert(val id: String, val taskId: String, val reminderId: String, val title: String, val label: String)

enum class GoogleItemKind { Task, Event }

data class PendingGoogleDelete(val kind: GoogleItemKind, val id: String, val title: String)

/** NotesScreen: `notes.find(selected) || notes[0]` */
private val BLANK_LINES = Regex("\\n{2,}")
private const val MIGRATIONS_PREFS = "buh-migrations"
private const val BLANK_LINE_CLEANUP = "blankLineCleanupV1"

val UiState.activeNote: NoteItem?
    get() = notes.firstOrNull { it.id == selectedNoteId } ?: notes.firstOrNull()

/**
 * App state. Persisted on-device as a JSON snapshot (see [AppStore]); Firestore sync is a
 * later milestone and will sit behind this same API.
 */
@OptIn(FlowPreview::class)
class BuhViewModel(app: Application) : AndroidViewModel(app) {
    private val initialToday = DateKeys.today()
    private val store = AppStore(File(app.filesDir, "buh_state_v2.json"))

    private val _state = MutableStateFlow(initialState(Snapshot.openApp(store)))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var exitArmedUntil = 0L

    /** Saved snapshot if present; otherwise a fresh install (debug builds add the screenshot demo data). */
    private fun initialState(saved: PersistedState?): UiState {
        val todayKey = DateKeys.toKey(initialToday)
        val seed = saved == null && BuildConfig.DEBUG
        return UiState(
            tasks = saved?.tasks ?: if (seed) DemoSeed.tasks(initialToday) else emptyList(),
            events = saved?.events ?: if (seed) DemoSeed.events(initialToday) else emptyList(),
            notes = saved?.notes ?: if (seed) DemoSeed.notes() else emptyList(),
            taskLists = saved?.taskLists ?: InitialData.LISTS,
            noteFolders = saved?.noteFolders ?: InitialData.NOTE_FOLDERS,
            settings = saved?.settings ?: InitialData.SETTINGS,
            decisions = saved?.decisions ?: InitialData.DECISIONS,
            isDark = saved?.isDark ?: false,
            activeScreen = saved?.activeScreen ?: ScreenId.Home,
            selectedTaskId = null,
            selectedDateKey = todayKey,
            todayKey = todayKey,
            collapsedFolders = saved?.collapsedFolders?.toSet() ?: emptySet(),
            recentColors = saved?.recentColors ?: InitialData.RECENT_COLORS,
            lookupEntries = saved?.lookupEntries.orEmpty(),
            lookupIncludeAgenda = saved?.lookupIncludeAgenda ?: true,
        )
    }

    private val cloud = CloudSync(app, viewModelScope, _state) { cleanUpBlankLinesOnce() }

    /**
     * One-time repair of blank lines multiplied by the old Drive read-back: at most one blank line in a
     * row in every note. Runs after the cloud copies have arrived (or at start when signed out), so the
     * first snapshot can't put the old text back; the cleaned notes then sync out as ordinary edits.
     * The note open in the editor is left for the next launch.
     */
    private fun cleanUpBlankLinesOnce() {
        val prefs = getApplication<Application>().getSharedPreferences(MIGRATIONS_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(BLANK_LINE_CLEANUP, false)) return
        var skipped = false
        var cleaned = 0
        _state.update { s ->
            val editing = if (s.activeScreen == ScreenId.Notes) s.activeNote?.id else null
            skipped = false
            cleaned = 0
            s.copy(
                notes = s.notes.map { n ->
                    val blocks = DriveNotes.collapseBlankLines(n.blocks)
                    when {
                        blocks === n.blocks -> n
                        n.id == editing -> n.also { skipped = true }
                        else -> n.copy(blocks = blocks).also { cleaned++ }
                    }
                },
            )
        }
        if (cleaned > 0) logNoteChange("Blank lines cleaned up", "$cleaned notes" + if (skipped) " (open note left for later)" else "")
        if (!skipped) prefs.edit().putBoolean(BLANK_LINE_CLEANUP, true).apply()
    }

    /** Write the snapshot now and send pending cloud writes (called when the app goes to the background). */
    fun flushNow() {
        store.save(_state.value.toPersisted())
        cloud.flush()
    }

    // ---- buh. Cloud ---------------------------------------------------------------------------

    /**
     * One Google sign-in for everything: buh. Cloud first, then Calendar + Tasks access for the
     * same account (a single consent screen the first time, silent after that). Runs in the
     * screen's scope, so the Activity it needs for the account picker isn't kept after it's gone.
     */
    suspend fun signInWithGoogle(activity: Context) {
        val email = cloud.signIn(activity) ?: return
        if (!GoogleSync.isConnected) connectGoogle(email)
    }

    /** Signing out of Google signs out of buh. Cloud and stops Calendar + Tasks sync together. */
    fun signOut() {
        cloud.signOut()
        if (GoogleSync.isConnected) disconnectGoogle()
    }

    private fun updateSettings(change: (AppSettings) -> AppSettings) = _state.update { it.copy(settings = change(it.settings)) }

    fun setCloudSyncEnabled(on: Boolean) = updateSettings { it.copy(buhCloudSync = on) }

    // ---- Google Calendar & Tasks ----------------------------------------------------------------

    /** Google sync reads and writes the live state while the app is running. */
    private val googleHost = object : GoogleHost {
        override fun read(): GoogleSnapshot = snapshotOf(_state.value)

        override fun write(transform: (GoogleSnapshot) -> GoogleSnapshot) = _state.update { s ->
            val next = transform(snapshotOf(s))
            if (next.tasks == s.tasks && next.events == s.events && next.notes == s.notes && next.noteFolders == s.noteFolders) s
            else s.copy(tasks = next.tasks, events = next.events, notes = next.notes, noteFolders = next.noteFolders)
        }
    }

    /** True while the app is on screen (the open note is then left alone by Drive sync). */
    @Volatile private var appVisible = false

    private fun snapshotOf(s: UiState) = GoogleSnapshot(
        tasks = s.tasks,
        events = s.events,
        settings = s.settings,
        notes = s.notes,
        noteFolders = s.noteFolders,
        editingNoteId = if (appVisible && s.activeScreen == ScreenId.Notes) s.activeNote?.id else null,
    )
    private var pendingConsent: PendingIntent? = null
    private var googleTicker: Job? = null
    private var lastGoogleFullSync = 0L

    private fun googleSyncNow(minGapMs: Long = 0) {
        if (!GoogleSync.isConnected) return
        val now = System.currentTimeMillis()
        if (now - lastGoogleFullSync < minGapMs) return
        lastGoogleFullSync = now
        viewModelScope.launch {
            val outcome = GoogleSync.sync(googleHost, pull = true)
            if (outcome == GoogleSync.Outcome.Offline && GoogleSync.hasPendingPush(googleHost.read())) {
                GoogleSyncWorker.flushSoon(getApplication())
            }
        }
    }

    /** Send local Google edits ~550ms after they happen (web: debounced auto-sync of Google edits). */
    private fun googlePushSoon() {
        if (!GoogleSync.isConnected || !GoogleSync.hasPendingPush(googleHost.read())) return
        viewModelScope.launch {
            when (GoogleSync.sync(googleHost, pull = false)) {
                GoogleSync.Outcome.Offline, GoogleSync.Outcome.Failed -> GoogleSyncWorker.flushSoon(getApplication())
                else -> Unit
            }
        }
    }

    /** App visible: sync now (at most every 45s) and every 60s while open (at most every 150s), like the web. */
    fun onForeground() {
        appVisible = true
        googleSyncNow(minGapMs = 45_000)
        googleTicker?.cancel()
        googleTicker = viewModelScope.launch {
            while (true) {
                delay(60_000)
                googleSyncNow(minGapMs = 150_000)
            }
        }
    }

    /** App hidden: stop the foreground ticker; unsent Google changes go out via WorkManager. */
    fun onBackground() {
        appVisible = false // the open note is uploaded too once the app is hidden
        googleTicker?.cancel()
        googleTicker = null
        if (GoogleSync.hasPendingPush(googleHost.read())) GoogleSyncWorker.flushSoon(getApplication())
    }

    /** Settings → Connect (explicit opt-in) and the banner's Reconnect. */
    fun connectGoogle(accountEmail: String? = null) {
        viewModelScope.launch {
            GoogleAuth.accountEmail = accountEmail ?: _state.value.cloud.email ?: GoogleSync.status.value.email
            GoogleSync.setConnecting(true)
            when (val outcome = GoogleAuth.authorize(getApplication())) {
                is GoogleAuth.Outcome.Granted -> onGoogleGranted(outcome.email)
                is GoogleAuth.Outcome.NeedsConsent -> {
                    pendingConsent = outcome.intent
                    _state.update { it.copy(googleConsentRequest = it.googleConsentRequest + 1) }
                }
                is GoogleAuth.Outcome.Failed -> {
                    GoogleSync.setConnecting(false, "Couldn't reach Google. Check your connection and try again.")
                    revertDriveIfPending()
                }
            }
        }
    }

    fun takeGoogleConsentIntent(): PendingIntent? = pendingConsent.also { pendingConsent = null }

    fun onGoogleConsentResult(ok: Boolean, data: Intent?) {
        if (!ok) {
            GoogleSync.setConnecting(false)
            revertDriveIfPending()
            return
        }
        when (val outcome = GoogleAuth.fromConsent(getApplication(), data)) {
            is GoogleAuth.Outcome.Granted -> viewModelScope.launch { onGoogleGranted(outcome.email) }
            else -> {
                GoogleSync.setConnecting(false, "Google access wasn't granted. Try connecting again.")
                revertDriveIfPending()
            }
        }
    }

    /** Notes → Drive waiting for its one-time approval. */
    private var drivePending = false

    private fun revertDriveIfPending() {
        if (!drivePending) return
        drivePending = false
        viewModelScope.launch { GoogleSync.setDriveNotes(false) }
    }

    /** Settings → "Notes in Google Drive". Turning it on asks Google once for Drive access. */
    fun setDriveNotes(on: Boolean) {
        viewModelScope.launch {
            GoogleSync.setDriveNotes(on)
            if (on) {
                drivePending = true
                connectGoogle()
            }
        }
    }

    private suspend fun onGoogleGranted(email: String?) {
        val firstConnect = !GoogleSync.isConnected
        drivePending = false
        GoogleSync.markConnected(email ?: _state.value.cloud.email)
        _state.update {
            if (firstConnect) {
                it.copy(settings = it.settings.copy(googleCalendarSync = true, googleTasksSync = true), googleBannerDismissed = false)
            } else {
                it.copy(googleBannerDismissed = false)
            }
        }
        GoogleSyncWorker.schedulePeriodic(getApplication())
        lastGoogleFullSync = System.currentTimeMillis()
        if (GoogleSync.sync(googleHost, pull = true) == GoogleSync.Outcome.Ok) flashToast("Google Calendar & Tasks synced")
    }

    fun disconnectGoogle() {
        viewModelScope.launch {
            GoogleSyncWorker.cancelAll(getApplication())
            GoogleSync.forget(googleHost, tasks = true, events = true, disconnect = true)
        }
    }

    fun syncGoogleNow() = googleSyncNow()

    fun setGoogleAutoPush(on: Boolean) { viewModelScope.launch { GoogleSync.setAutoPush(on) } }

    fun setGoogleTasksSync(on: Boolean) = setGoogleService(tasks = true, on) { it.copy(googleTasksSync = on) }

    fun setGoogleCalendarSync(on: Boolean) = setGoogleService(tasks = false, on) { it.copy(googleCalendarSync = on) }

    /** Turning a service off removes its mirrored items from this device only. */
    private fun setGoogleService(tasks: Boolean, on: Boolean, change: (AppSettings) -> AppSettings) {
        updateSettings(change)
        viewModelScope.launch {
            if (on) googleSyncNow() else GoogleSync.forget(googleHost, tasks = tasks, events = !tasks, disconnect = false)
        }
    }

    fun dismissGoogleBanner() = _state.update { it.copy(googleBannerDismissed = true) }

    private fun sendsTasksToGoogle(s: UiState) = GoogleSync.autoPush && s.settings.googleTasksSync

    /** Task detail → "Send to Google Tasks": the task moves to Google Tasks (web: requestPushLocalTaskToGoogle). */
    fun sendTaskToGoogle(id: String) {
        var title: String? = null
        _state.update { s ->
            val t = s.tasks.firstOrNull { it.id == id && it.source != ItemSource.Google } ?: return@update s
            val g = GoogleSync.asGoogleTask(t)
            title = t.title
            s.copy(
                tasks = s.tasks.map { if (it.id == id) g else it },
                selectedTaskId = if (s.selectedTaskId == id) g.id else s.selectedTaskId,
            )
        }
        title?.let { flashToast("Moved \"$it\" to Google Tasks") }
    }

    /** Settings → move every open buh. task to Google Tasks at once. */
    fun moveOpenTasksToGoogle() {
        var moved = 0
        _state.update { s ->
            moved = 0
            val ids = HashMap<String, String>()
            val tasks = s.tasks.map { t ->
                if (t.source == ItemSource.Google || t.completed) t
                else GoogleSync.asGoogleTask(t).also { ids[t.id] = it.id; moved++ }
            }
            s.copy(tasks = tasks, selectedTaskId = s.selectedTaskId?.let { ids[it] ?: it })
        }
        if (moved > 0) flashToast(if (moved == 1) "Moved 1 task to Google Tasks" else "Moved $moved tasks to Google Tasks")
    }

    fun confirmGoogleDelete() {
        val pending = _state.value.pendingGoogleDelete ?: return
        when (pending.kind) {
            GoogleItemKind.Task -> removeTask(pending.id)
            GoogleItemKind.Event -> _state.update { s -> s.copy(events = s.events.filterNot { it.id == pending.id }) }
        }
        _state.update { it.copy(pendingGoogleDelete = null) }
        val where = if (pending.kind == GoogleItemKind.Task) "Google Tasks" else "Google Calendar"
        flashToast("Removed \"${pending.title}\" from $where")
    }

    fun cancelGoogleDelete() = _state.update { it.copy(pendingGoogleDelete = null) }

    override fun onCleared() {
        if (GoogleSync.liveHost === googleHost) GoogleSync.liveHost = null
        Snapshot.closeApp { store.save(_state.value.toPersisted()) }
        cloud.close()
        runCatching { getApplication<Application>().getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(network) }
        super.onCleared()
    }

    init {
        // Re-arm reminder alarms 150ms after task/settings changes (web: SYNC_LOCAL_REMINDERS debounce).
        viewModelScope.launch {
            _state.map { it.tasks to it.settings }
                .distinctUntilChanged()
                .debounce(150)
                .collect { (tasks, settings) -> withContext(Dispatchers.IO) { ReminderScheduler.reschedule(app, tasks, settings) } }
        }
        // Alarm fired / Snooze / Done while the app is running.
        viewModelScope.launch {
            ReminderBus.events.collect { onReminderEvent(it) }
        }
        // buh. Cloud: sign-in state, live listeners, and pushing local edits (100ms coalescing).
        cloud.start()
        if (!cloud.hasUser()) cleanUpBlankLinesOnce()
        viewModelScope.launch {
            _state.debounce(100).collect { cloud.onStateChanged(it) }
        }
        // Google Calendar & Tasks: status for Settings/banner, and sending local edits as they happen.
        GoogleSync.init(app)
        GoogleSync.liveHost = googleHost
        // Background sync / notification actions while the app is open change the live state.
        Snapshot.attach { change ->
            _state.update { s ->
                val p = change(s.toPersisted())
                s.copy(tasks = p.tasks, events = p.events, notes = p.notes, noteFolders = p.noteFolders)
            }
        }
        if (GoogleSync.isConnected) GoogleSyncWorker.schedulePeriodic(app)
        viewModelScope.launch {
            GoogleSync.status.collect { st ->
                _state.update { it.copy(google = st, googleBannerDismissed = st.needsReconnect && it.googleBannerDismissed) }
            }
        }
        viewModelScope.launch {
            // Includes the notes and the open screen/note, so a note is uploaded once you leave it.
            _state.map { listOf(it.tasks, it.events, it.notes, it.activeScreen, it.selectedNoteId) }
                .distinctUntilChanged()
                .drop(1)
                .debounce(550)
                .collect { googlePushSoon() }
        }
        // Debounced save (450ms, like the web's debounced cloud writes) whenever persisted fields change.
        viewModelScope.launch {
            _state.map { it.toPersisted() }
                .distinctUntilChanged()
                .drop(1)
                .debounce(450)
                .collect { snapshot -> withContext(Dispatchers.IO) { store.save(snapshot) } }
        }

        // useTodayDateKey: refresh at local midnight + 1s.
        viewModelScope.launch {
            while (true) {
                val now = LocalDateTime.now()
                val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay().plusSeconds(1)
                delay(Duration.between(now, nextMidnight).toMillis().coerceAtLeast(1_000L))
                refreshToday()
            }
        }
    }

    // ---- Reminders ----------------------------------------------------------------------------

    private fun onReminderEvent(event: ReminderEvent) {
        when (event) {
            is ReminderEvent.Fired -> _state.update { s ->
                // activeReminderAlerts: an in-app card (newest first, at most 3) while the app is open.
                val task = s.tasks.firstOrNull { it.id == event.taskId }
                val alerts = if (task == null) s.reminderAlerts else {
                    val time = TimeFormats.formatTimeDisplay(task.timeLabel, s.settings.timeFormat ?: TimeFormat.H24)
                    val alert = ReminderAlert(
                        id = "${event.taskId}:${event.reminderId}",
                        taskId = task.id, reminderId = event.reminderId, title = task.title.ifEmpty { "Task reminder" },
                        label = listOf(time, task.category).filter { it.isNotBlank() }.joinToString(" · "),
                    )
                    (listOf(alert) + s.reminderAlerts.filterNot { it.id == alert.id }).take(3)
                }
                s.copy(tasks = ReminderSchedule.markFired(s.tasks, event.taskId, event.reminderId, event.atMs), reminderAlerts = alerts)
            }
            is ReminderEvent.Snooze -> {
                val title = _state.value.tasks.firstOrNull { it.id == event.taskId }?.title
                _state.update { s ->
                    s.copy(
                        reminderAlerts = s.reminderAlerts.filterNot { it.taskId == event.taskId },
                        tasks = ReminderSchedule.snooze(
                            s.tasks, event.taskId, event.reminderId, event.atMs, ReminderSchedule.snoozedReminder(event.atMs),
                        ),
                    )
                }
                if (title != null) flashToast("Snoozed \"$title\" for ${ReminderSchedule.SNOOZE_MINUTES}m")
            }
            is ReminderEvent.Done -> {
                var message: String? = null
                _state.update { s ->
                    val result = ReminderSchedule.done(s.tasks, event.taskId, event.atMs, Instant.ofEpochMilli(event.atMs).toString())
                    val title = result.title
                    val next = result.next
                    if (title != null) {
                        message = if (next != null) {
                            val label = DateLabels.formatRelativeTaskDate(next.dateKey, includeMonthDayForRelative = true).label
                            "Done · next \"${title.ifEmpty { "Task" }}\" on $label"
                        } else {
                            "Marked \"${title.ifEmpty { "Task" }}\" done"
                        }
                    }
                    s.copy(tasks = result.tasks, reminderAlerts = s.reminderAlerts.filterNot { it.taskId == event.taskId })
                }
                message?.let { flashToast(it) }
            }
        }
    }

    private fun flashToast(message: String, millis: Long = 2600) {
        showToast(message)
        viewModelScope.launch {
            delay(millis)
            _state.update { if (it.toast == message) it.copy(toast = null) else it }
        }
    }

    fun dismissReminderAlert(id: String) = _state.update { s -> s.copy(reminderAlerts = s.reminderAlerts.filterNot { it.id == id }) }

    /** Snooze 10m / Done on an in-app card: the same path as the notification's actions (incl. other devices). */
    fun reminderAlertAction(alert: ReminderAlert, done: Boolean) {
        dismissReminderAlert(alert.id)
        val app = getApplication<Application>()
        app.sendBroadcast(
            android.content.Intent(app, studio.ai.buh.notify.ReminderReceiver::class.java)
                .setAction(if (done) studio.ai.buh.notify.ACTION_DONE else studio.ai.buh.notify.ACTION_SNOOZE)
                .putExtra(studio.ai.buh.notify.EXTRA_TASK, alert.taskId)
                .putExtra(studio.ai.buh.notify.EXTRA_REMINDER, alert.reminderId)
                .putExtra(studio.ai.buh.notify.EXTRA_TAG, ReminderSchedule.tag(alert.taskId, alert.reminderId))
                .putExtra(studio.ai.buh.notify.EXTRA_TITLE, alert.title),
        )
    }

    fun openReminderAlert(alert: ReminderAlert) {
        dismissReminderAlert(alert.id)
        openTask(alert.taskId)
    }

    /** Notification tap → open the task. */
    fun openTask(id: String) = _state.update {
        it.copy(activeScreen = ScreenId.Tasks, selectedTaskId = id, searchOpen = false, quickAddOpen = false)
    }

    fun requestNotificationPermission() = _state.update { it.copy(notificationPermissionRequest = it.notificationPermissionRequest + 1) }

    fun onSystemStatusMaybeChanged() {
        _state.update { it.copy(systemStatusVersion = it.systemStatusVersion + 1) }
        val s = _state.value
        viewModelScope.launch(Dispatchers.IO) { ReminderScheduler.reschedule(getApplication(), s.tasks, s.settings) }
    }

    fun sendTestNotification() = Notifications.postTest(getApplication(), silent = !_state.value.settings.reminderSound)

    fun setTaskRemindersEnabled(on: Boolean) = updateSettings { it.copy(taskRemindersEnabled = on) }

    fun setReminderSound(on: Boolean) = updateSettings { it.copy(reminderSound = on) }

    fun refreshToday() {
        val key = DateKeys.todayKey()
        _state.update { s ->
            if (s.todayKey == key) s
            else s.copy(todayKey = key, selectedDateKey = if (s.selectedDateKey == s.todayKey) key else s.selectedDateKey)
        }
    }

    // ---- Navigation -------------------------------------------------------------------

    /**
     * Tab tap: closes quick-add, clears the selected task (FoldDeviceFrame tab onClick).
     * Tapping Notes while on Notes, or leaving Notes, closes the editor and finalizes the note.
     */
    fun selectScreen(screen: ScreenId) = _state.update { s ->
        val leavingOrRetappingNotes = s.activeScreen == ScreenId.Notes
        val base = if (leavingOrRetappingNotes) finalizeNote(s, s.activeNote?.id) else s
        base.copy(
            activeScreen = screen,
            quickAddOpen = false,
            selectedTaskId = null,
            noteEditing = if (leavingOrRetappingNotes) false else base.noteEditing,
            noteReturnScreen = null,
            noteShiftMode = false,
        )
    }

    fun selectTask(id: String?) = _state.update { it.copy(selectedTaskId = id) }

    fun setSelectedDate(dateKey: String) = _state.update { it.copy(selectedDateKey = dateKey) }

    fun setCalendarExpanded(expanded: Boolean) = _state.update { it.copy(calendarExpanded = expanded) }

    fun setQuickAddOpen(open: Boolean) = _state.update { it.copy(quickAddOpen = open) }

    fun setSearchOpen(open: Boolean) = _state.update { it.copy(searchOpen = open) }

    fun showToast(message: String?) = _state.update { it.copy(toast = message, toastUndo = false) }

    /**
     * Back-layer stack (useAndroidBackNavigation.ts), highest priority first:
     * 20 search · 15 quick-add · 5 expanded month · 0 task sheet (Cover only).
     * Returns true when a layer consumed the back press.
     */
    fun handleBack(isInner: Boolean): Boolean {
        val s = _state.value
        when {
            s.pendingGoogleDelete != null -> cancelGoogleDelete()
            s.searchOpen -> setSearchOpen(false)
            s.quickAddOpen -> setQuickAddOpen(false)
            s.noteShiftMode && s.activeScreen == ScreenId.Notes -> setNoteShiftMode(false)
            s.calendarExpanded && s.activeScreen == ScreenId.Home -> setCalendarExpanded(false)
            !isInner && s.selectedTaskId != null -> selectTask(null)
            // Note editor layer (priority 0): Cover editing, or opened from another screen.
            s.activeScreen == ScreenId.Notes && ((!isInner && s.noteEditing) || s.noteReturnScreen != null) -> closeNoteEditor()
            else -> return false
        }
        return true
    }

    /** Two-step exit: first Back shows the toast for 2200ms, a second Back inside that window exits. */
    fun onUnhandledBack(now: Long = System.currentTimeMillis()): Boolean {
        if (now < exitArmedUntil) return true
        exitArmedUntil = now + 2200
        flashToast("Press back again to exit", 2200)
        return false
    }

    // ---- Tasks ------------------------------------------------------------------------

    fun toggleTask(id: String) = _state.update { s ->
        val task = s.tasks.firstOrNull { it.id == id } ?: return@update s
        if (task.completed) {
            s.copy(tasks = s.tasks.map { if (it.id == id) it.copy(completed = false, completedAt = null) else it })
        } else {
            val done = task.copy(completed = true, completedAt = Instant.now().toString())
            val next = Recurrence.buildNextRecurringTaskInstance(done)
            val updated = s.tasks.map { if (it.id == id) done else it }
            s.copy(tasks = if (next != null) updated + next else updated)
        }
    }

    fun updateTask(task: TaskItem) = _state.update { s ->
        val old = s.tasks.firstOrNull { it.id == task.id }
        // A new day or time re-arms reminders that follow the task ("At time", "15m before"…), so a lapsed
        // task moved to later reminds again at its new time.
        val rescheduled = old != null && (old.dateKey != task.dateKey || old.timeLabel != task.timeLabel || old.isInbox != task.isInbox)
        val next = if (rescheduled) {
            task.copy(reminders = task.reminders?.map { r -> if (r.mode == ReminderMode.Relative) r.copy(firedAt = null) else r })
        } else task
        s.copy(tasks = s.tasks.map { if (it.id == task.id) next else it })
    }

    /** Google Tasks ask for confirmation first (requirement: prompts only for Google deletes). */
    fun deleteTask(id: String) {
        val task = _state.value.tasks.firstOrNull { it.id == id } ?: return
        if (task.source == ItemSource.Google) {
            _state.update { it.copy(pendingGoogleDelete = PendingGoogleDelete(GoogleItemKind.Task, id, task.title)) }
        } else {
            removeTask(id)
        }
    }

    private fun removeTask(id: String) = _state.update { s ->
        s.copy(tasks = s.tasks.filterNot { it.id == id }, selectedTaskId = if (s.selectedTaskId == id) null else s.selectedTaskId)
    }

    fun addQuickTask(raw: String, explicitList: String?, explicitRepeat: Recurrence.Preset?): Boolean {
        val s = _state.value
        val task = QuickAdd.buildTask(
            raw = raw,
            defaultInbox = s.decisions.defaultHome == DefaultHome.Inbox,
            availableLists = s.taskLists,
            explicitList = explicitList,
            explicitRepeat = explicitRepeat,
            nlpEnabled = s.settings.nlpQuickParse,
        ) ?: return false
        val saved = if (sendsTasksToGoogle(s)) GoogleSync.asGoogleTask(task) else task
        _state.update { it.copy(tasks = it.tasks + saved, quickAddOpen = false) }
        // Web: ask for notification permission when a quick-added task carries reminders.
        if (!task.reminders.isNullOrEmpty() && !Notifications.canPost(getApplication())) requestNotificationPermission()
        return true
    }

    // ---- Schedule blocks ----------------------------------------------------------------

    fun addBlock(title: String, dateKey: String, startTime24: String, durationMinutes: Int, calendarName: String, recurrence: RecurrenceRule?) {
        val start = LocalTime.parse(startTime24)
        val startDt = DateKeys.parse(dateKey).atTime(start)
        val endDt = startDt.plusMinutes(durationMinutes.toLong())
        val endKey = DateKeys.toKey(endDt.toLocalDate())
        val event = CalendarEvent(
            id = Ids.generic("ev"),
            title = title.trim(),
            dateKey = dateKey,
            endDateKey = if (endKey != dateKey) endKey else null,
            startTime = startTime24,
            endTime = "%02d:%02d".format(java.util.Locale.ROOT, endDt.hour, endDt.minute),
            durationMinutes = durationMinutes,
            calendarName = calendarName,
            recurrence = recurrence,
            source = ItemSource.Local,
        )
        val toGoogle = GoogleSync.autoPush && _state.value.settings.googleCalendarSync
        val saved = if (toGoogle) GoogleSync.asGoogleEvent(event) else event
        _state.update { it.copy(events = it.events + saved) }
    }

    /** Edit a block. [startTime24] null = all-day: keep its span, move it to [dateKey]. Google events are patched in Google. */
    fun updateEvent(id: String, title: String, dateKey: String, startTime24: String?, durationMinutes: Int, calendarName: String) {
        val old = _state.value.events.firstOrNull { it.id == id } ?: return
        val updated = if (startTime24 == null || old.startTime == FULL_DAY) {
            val shift = java.time.temporal.ChronoUnit.DAYS.between(DateKeys.parse(old.dateKey), DateKeys.parse(dateKey))
            old.copy(
                title = title.trim(), dateKey = dateKey, calendarName = calendarName,
                endDateKey = old.endDateKey?.let { DateKeys.toKey(DateKeys.parse(it).plusDays(shift)) },
            )
        } else {
            val startDt = DateKeys.parse(dateKey).atTime(LocalTime.parse(startTime24))
            val endDt = startDt.plusMinutes(durationMinutes.toLong())
            val endKey = DateKeys.toKey(endDt.toLocalDate())
            old.copy(
                title = title.trim(), dateKey = dateKey, endDateKey = if (endKey != dateKey) endKey else null,
                startTime = startTime24, endTime = "%02d:%02d".format(java.util.Locale.ROOT, endDt.hour, endDt.minute),
                durationMinutes = durationMinutes, calendarName = calendarName,
            )
        }
        _state.update { s -> s.copy(events = s.events.map { if (it.id == id) updated else it }) }
        if (old.source == ItemSource.Google) {
            viewModelScope.launch {
                GoogleSync.markEventEdited(id)
                googleSyncNow()
            }
        }
    }

    fun deleteEvent(id: String) {
        val ev = _state.value.events.firstOrNull { it.id == id } ?: return
        if (ev.source == ItemSource.Google) {
            _state.update { it.copy(pendingGoogleDelete = PendingGoogleDelete(GoogleItemKind.Event, id, ev.title)) }
        } else {
            _state.update { s -> s.copy(events = s.events.filterNot { it.id == id }) }
        }
    }

    /** Calendar-plus action on a block: create a task on the block's date/time. */
    fun convertEventToTask(ev: CalendarEvent) {
        val s = _state.value
        val time = TimeFormats.parseTo24hParts(ev.startTime)
        val task = TaskItem(
            id = Ids.quickTaskId(),
            title = ev.title,
            timeLabel = if (ev.startTime == FULL_DAY || time == null) NO_TIME_SET else TimeFormats.toStoredLabel(time.hours, time.minutes),
            dateKey = ev.dateKey,
            category = if (ev.calendarName in s.taskLists) ev.calendarName else s.taskLists.firstOrNull() ?: "Personal",
            source = ItemSource.Local,
        )
        val saved = if (sendsTasksToGoogle(s)) GoogleSync.asGoogleTask(task) else task
        _state.update { it.copy(tasks = it.tasks + saved) }
        flashToast("Added as task")
    }

    // ---- Appearance (synced prefs in milestone 2) ---------------------------------------

    fun setDark(dark: Boolean) = _state.update { it.copy(isDark = dark) }

    fun setTimeFormat(format: TimeFormat) = updateSettings { it.copy(timeFormat = format) }

    fun setAccent(hex: String) = _state.update {
        val color = AccentColors.normalizeHex(hex)
        it.copy(
            decisions = it.decisions.copy(accentColor = color),
            recentColors = (listOf(color) + it.recentColors).distinct().take(12),
        )
    }

    fun setHingeAwareSplit(on: Boolean) = updateSettings { it.copy(hingeAwareSplit = on) }

    fun setNlpQuickParse(on: Boolean) = updateSettings { it.copy(nlpQuickParse = on) }

    /** Settings → Completed tasks history (0 years + 0 months = show all). */
    fun setCompletedHistory(years: Int, months: Int) = updateSettings {
        it.copy(completedTaskHistoryYears = years.coerceIn(0, 10), completedTaskHistoryMonths = months.coerceIn(0, 11))
    }

    // ---- Launcher shortcuts (?shortcut=new-task|new-note|new-event) ----------------------

    fun handleShortcut(id: String?) {
        when (id) {
            "new-task" -> _state.update { it.copy(quickAddOpen = true, searchOpen = false) }
            "new-note" -> createNote(null)
            "new-event" -> _state.update {
                it.copy(
                    activeScreen = ScreenId.Home, quickAddOpen = false, searchOpen = false, selectedTaskId = null,
                    addBlockRequest = it.addBlockRequest + 1,
                )
            }
        }
    }

    // ---- Search -------------------------------------------------------------------------

    fun openTaskFromSearch(id: String) {
        _state.update { it.copy(activeScreen = ScreenId.Tasks, selectedTaskId = id, searchOpen = false, quickAddOpen = false) }
        highlight(id)
    }

    fun openNoteFromSearch(id: String) {
        openNote(id, returnTo = null)
        _state.update { it.copy(searchOpen = false, quickAddOpen = false) }
        highlight(id)
    }

    /** GlobalSearchModal: the opened result is scrolled into view and highlighted for 4.5s. */
    private fun highlight(id: String) {
        _state.update { it.copy(highlightId = id) }
        viewModelScope.launch {
            delay(4500)
            _state.update { if (it.highlightId == id) it.copy(highlightId = null) else it }
        }
    }

    // ---- Notes ------------------------------------------------------------------------------

    /** finalizeNote: empty notes are deleted; notes with content but no title become "Untitled Note". */
    private fun finalizeNote(s: UiState, id: String?): UiState {
        val note = s.notes.firstOrNull { it.id == id } ?: return s
        val hasTitle = note.title.isNotBlank()
        val hasContent = note.blocks.any { it.text.isNotBlank() }
        return when {
            !hasTitle && !hasContent -> s.copy(
                notes = s.notes.filterNot { it.id == note.id },
                selectedNoteId = if (s.selectedNoteId == note.id) null else s.selectedNoteId,
            )
            !hasTitle -> s.copy(notes = s.notes.map { if (it.id == note.id) it.copy(title = "Untitled Note") else it })
            else -> s
        }
    }

    /** Open a note in the editor (list tap, search result, or pinned note on Overview). */
    fun openNote(id: String, returnTo: ScreenId?) {
        var joined: String? = null
        _state.update { s -> openNoteIn(s, id, returnTo) { joined = it } }
        joined?.let { logNoteChange("Note paragraphs joined on open", it) }
    }

    /** A line in the device log about a note's text changing without typing (finding where blank lines come from). */
    fun logNoteChange(message: String, detail: String) =
        DeviceLog.add(getApplication(), message, detail, source = "app")

    private fun openNoteIn(s: UiState, id: String, returnTo: ScreenId?, onJoined: (String) -> Unit): UiState {
        val prev = s.activeNote?.id
        val finalized = if (prev != null && prev != id) finalizeNote(s, prev) else s
        // Notes split into one block per line by an older Drive import: join neighbouring paragraphs back.
        val base = finalized.copy(
            notes = finalized.notes.map { n ->
                if (n.id != id) n else {
                    val merged = DriveNotes.mergeAdjacentParagraphs(n.blocks)
                    if (merged.size == n.blocks.size) n else n.copy(blocks = merged).also {
                        onJoined("${n.title.ifBlank { "Untitled" }.take(40)} · blocks ${n.blocks.size} → ${merged.size} · blank ${DriveNotes.blankLines(n)} → ${DriveNotes.blankLines(it)}")
                    }
                }
            },
        )
        return base.copy(
            activeScreen = ScreenId.Notes,
            selectedNoteId = id,
            noteEditing = true,
            noteReturnScreen = returnTo,
            noteShiftMode = false,
            selectedTaskId = null,
        )
    }

    /** Assistant "create a note" / share-to-buh. (CREATE_NOTE, SEND text/plain): a new note holding the text. */
    fun createNoteFromText(title: String?, text: String?) {
        createNote(null)
        val t = title?.trim().orEmpty().take(200)
        val body = text?.trim().orEmpty()
        if (t.isEmpty() && body.isEmpty()) return
        _state.update { s ->
            val id = s.selectedNoteId ?: return@update s
            val stamp = System.currentTimeMillis()
            val blocks = body.split(BLANK_LINES).filter { it.isNotBlank() }.mapIndexed { i, p ->
                NoteBlock("b-$stamp-${i + 1}", NoteBlockType.Paragraph, p.trim())
            }.ifEmpty { listOf(NoteBlock("b-$stamp-1", NoteBlockType.Paragraph, "")) }
            s.copy(
                notes = s.notes.map { if (it.id == id) it.copy(title = t, blocks = blocks) else it },
                focusTitleNoteId = if (t.isEmpty()) id else null,
            )
        }
    }

    /** handleCreateNote: `n-${Date.now()}`, prepended, sortOrder below the current minimum, one empty paragraph. */
    fun createNote(folder: String?) = _state.update { s0 ->
        val s = finalizeNote(s0, s0.activeNote?.id)
        val now = System.currentTimeMillis()
        val folders = s.noteFolders.ifEmpty { listOf("Work") }
        val target = if (folder != null && folder in folders) folder else folders.first()
        val minOrder = s.notes.mapNotNull { it.sortOrder }.minOrNull()
        val created = NoteItem(
            id = "n-$now",
            title = "",
            folder = target,
            updatedAt = "Created just now",
            pinned = false,
            sortOrder = if (minOrder != null) minOrder - 1000 else 1000,
            blocks = listOf(NoteBlock("b-$now-1", NoteBlockType.Paragraph, "")),
        )
        s.copy(
            notes = listOf(created) + s.notes,
            activeScreen = ScreenId.Notes,
            selectedNoteId = created.id,
            noteEditing = true,
            noteReturnScreen = null,
            noteShiftMode = false,
            collapsedFolders = s.collapsedFolders - target,
            focusTitleNoteId = created.id,
            quickAddOpen = false,
            searchOpen = false,
            selectedTaskId = null,
        )
    }

    fun updateNote(note: NoteItem) = _state.update { s ->
        s.copy(notes = s.notes.map { if (it.id == note.id) note else it })
    }

    /** Delete from the editor, then leave the editor (and return to the opening screen, if any). */
    fun deleteNote(id: String) = _state.update { s ->
        s.copy(
            notes = s.notes.filterNot { it.id == id },
            selectedNoteId = if (s.selectedNoteId == id) null else s.selectedNoteId,
            noteEditing = false,
            activeScreen = s.noteReturnScreen ?: s.activeScreen,
            noteReturnScreen = null,
        )
    }

    fun closeNoteEditor() = _state.update { s ->
        finalizeNote(s, s.activeNote?.id).copy(
            noteEditing = false,
            activeScreen = s.noteReturnScreen ?: s.activeScreen,
            noteReturnScreen = null,
        )
    }

    fun toggleFolderCollapsed(folder: String) = _state.update { s ->
        s.copy(collapsedFolders = if (folder in s.collapsedFolders) s.collapsedFolders - folder else s.collapsedFolders + folder)
    }

    fun setNoteShiftMode(on: Boolean) = _state.update { it.copy(noteShiftMode = on) }

    fun consumeFocusTitle() = _state.update { it.copy(focusTitleNoteId = null) }

    fun consumeAddBlockRequest() = _state.update { it.copy(addBlockRequest = 0) }

    /**
     * handleReorderNote: move a note to [targetIndex] within [targetFolder] (list order is the
     * notes array order). sortOrder is renumbered in 1000 steps afterwards — same resulting
     * order as the web app; the web keeps sparse gaps instead of renumbering.
     */
    fun reorderNote(noteId: String, targetFolder: String, targetIndex: Int) = _state.update { s ->
        val folders = s.noteFolders.ifEmpty { listOf("Work") }
        fun resolve(n: NoteItem) = if (n.folder in folders) n.folder else folders.first()
        val dragged = s.notes.firstOrNull { it.id == noteId } ?: return@update s
        val folder = if (targetFolder in folders) targetFolder else folders.first()

        if (resolve(dragged) == folder) {
            val inFolder = s.notes.filter { resolve(it) == folder }
            val cur = inFolder.indexOfFirst { it.id == noteId }
            if (cur == targetIndex.coerceIn(0, inFolder.lastIndex)) return@update s
        }

        val remaining = s.notes.filterNot { it.id == noteId }
        val folderIdx = remaining.indices.filter { resolve(remaining[it]) == folder }
        val clamped = targetIndex.coerceIn(0, folderIdx.size)
        val insertPos = when {
            folderIdx.isEmpty() -> 0
            clamped < folderIdx.size -> folderIdx[clamped]
            else -> folderIdx.last() + 1
        }
        val next = remaining.toMutableList().apply { add(insertPos, dragged.copy(folder = folder)) }
        s.copy(
            notes = next.mapIndexed { i, n -> n.copy(sortOrder = (i + 1) * 1000) },
            collapsedFolders = s.collapsedFolders - folder,
        )
    }

    // ---- Settings → Organization: task lists and note folders (App.tsx handlers) -------------

    private fun <T> List<T>.moved(from: Int, to: Int): List<T>? {
        if (from == to || from !in indices || to !in indices) return null
        return toMutableList().apply { add(to, removeAt(from)) }
    }

    /** handleAddList: trimmed, not "Inbox", no case-insensitive duplicate. */
    fun addList(name: String) = _state.update { s ->
        val clean = name.trim()
        if (clean.isEmpty() || clean.equals("inbox", ignoreCase = true)) return@update s
        if (s.taskLists.any { it.equals(clean, ignoreCase = true) }) s else s.copy(taskLists = s.taskLists + clean)
    }

    /**
     * handleRenameList: tasks in the list and events with that calendar name follow the new name.
     * A synced Google Task list is renamed in place (not re-created).
     */
    fun renameList(oldName: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty() || clean.equals("inbox", ignoreCase = true) || clean == oldName) return
        val s0 = _state.value
        if (oldName !in s0.taskLists || s0.taskLists.any { it.equals(clean, ignoreCase = true) && it != oldName }) return
        viewModelScope.launch {
            GoogleSync.renameTaskList(oldName, clean) {
                _state.update { s ->
                    s.copy(
                        taskLists = s.taskLists.map { if (it == oldName) clean else it },
                        tasks = s.tasks.map { t ->
                            if (t.category != oldName) t
                            else t.copy(category = clean, googleTaskListTitle = if (t.source == ItemSource.Google) clean else t.googleTaskListTitle)
                        },
                        events = s.events.map { if (it.calendarName == oldName) it.copy(calendarName = clean) else it },
                    )
                }
            }
        }
    }

    /** handleDeleteList: its tasks go to Inbox, its events to the first remaining list. Never the last list. */
    fun deleteList(name: String) = _state.update { s ->
        val remaining = s.taskLists.filter { it != name }
        if (remaining.isEmpty() || remaining.size == s.taskLists.size) return@update s
        s.copy(
            taskLists = remaining,
            tasks = s.tasks.map { if (it.category == name) it.copy(category = "Inbox") else it },
            events = s.events.map { if (it.calendarName == name) it.copy(calendarName = remaining.first()) else it },
        )
    }

    fun reorderList(from: Int, to: Int) = _state.update { s ->
        s.taskLists.moved(from, to)?.let { s.copy(taskLists = it) } ?: s
    }

    /** handleAddNoteFolder: trimmed, no case-insensitive duplicate. */
    fun addNoteFolder(name: String) = _state.update { s ->
        val clean = name.trim()
        if (clean.isEmpty() || s.noteFolders.any { it.equals(clean, ignoreCase = true) }) s
        else s.copy(noteFolders = s.noteFolders + clean)
    }

    /** handleRenameNoteFolder: its notes and collapsed state follow; the Drive folder is renamed in place. */
    fun renameNoteFolder(oldName: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty() || clean == oldName) return
        val s0 = _state.value
        if (oldName !in s0.noteFolders || s0.noteFolders.any { it.equals(clean, ignoreCase = true) && it != oldName }) return
        viewModelScope.launch {
            GoogleSync.renameNoteFolder(oldName, clean) {
                _state.update { s ->
                    s.copy(
                        noteFolders = s.noteFolders.map { if (it == oldName) clean else it },
                        notes = s.notes.map { if (it.folder == oldName) it.copy(folder = clean) else it },
                        collapsedFolders = s.collapsedFolders.map { if (it == oldName) clean else it }.toSet(),
                    )
                }
            }
        }
    }

    /** handleDeleteNoteFolder: its notes move to the first remaining folder. Never the last folder. */
    fun deleteNoteFolder(name: String) = _state.update { s ->
        val remaining = s.noteFolders.filter { it != name }
        if (remaining.isEmpty() || remaining.size == s.noteFolders.size) return@update s
        s.copy(
            noteFolders = remaining,
            notes = s.notes.map { if (it.folder == name) it.copy(folder = remaining.first()) else it },
            collapsedFolders = s.collapsedFolders - name,
        )
    }

    fun reorderNoteFolder(from: Int, to: Int) = _state.update { s ->
        s.noteFolders.moved(from, to)?.let { s.copy(noteFolders = it) } ?: s
    }

    // ---- Undo toast (FoldDeviceFrame showUndoToast) ---------------------------------------------

    private var undoAction: (() -> Unit)? = null

    private fun flashUndo(message: String, undo: () -> Unit) {
        undoAction = undo
        _state.update { it.copy(toast = message, toastUndo = true) }
        viewModelScope.launch {
            delay(4000)
            _state.update { if (it.toast == message) it.copy(toast = null, toastUndo = false) else it }
            if (_state.value.toast == null) undoAction = null
        }
    }

    fun undoToast() {
        val undo = undoAction ?: return
        undoAction = null
        _state.update { it.copy(toast = null, toastUndo = false) }
        undo()
    }

    // ---- Lookup (QuickCheckScreen.tsx + FoldDeviceFrame handlers) -------------------------------

    private fun connectedNow(): Boolean {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java) ?: return true
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    /** Online/offline for the UI and buh. Cloud (a change re-runs the cloud diff, retrying queued writes). */
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { _state.update { it.copy(online = true) } }
        override fun onLost(network: Network) { _state.update { it.copy(online = connectedNow()) } }
    }

    init {
        app.getSystemService(ConnectivityManager::class.java)?.let { cm ->
            _state.update { it.copy(online = connectedNow()) }
            cm.registerDefaultNetworkCallback(network)
        }
    }

    private fun clockNow(): String = TimeFormats.formatClock(LocalTime.now(), _state.value.settings.timeFormat ?: TimeFormat.H24)

    private fun addLookupEntry(entry: LookupEntry) = _state.update { s ->
        s.copy(lookupEntries = (s.lookupEntries + entry).takeLast(Lookup.MAX_ENTRIES), lookupSelectedId = entry.id)
    }

    /** runOfflineWorkspaceLookup: answer from saved tasks, schedule and notes. */
    private fun runOfflineLookup(query: String) {
        val s = _state.value
        addLookupEntry(
            LookupEntry(
                id = "qc-offline-${System.currentTimeMillis()}",
                prompt = query,
                answer = Lookup.offlineAnswer(query, s.visibleTasks, s.events, s.notes),
                timestamp = "${clockNow()} · Offline",
                usedAgenda = true,
            ),
        )
    }

    /** runQuickCheck: live answer from the buh. server, or the offline workspace search. */
    fun runLookup(raw: String) {
        val query = raw.trim()
        val s0 = _state.value
        if (query.isEmpty() || s0.lookupLoading) return
        _state.update { it.copy(lookupError = null, lookupRetryPrompt = null) }
        if (!s0.online || !connectedNow()) {
            runOfflineLookup(query)
            return
        }
        _state.update { it.copy(lookupLoading = true) }
        val agenda = if (s0.lookupIncludeAgenda) Lookup.agendaContext(s0.visibleTasks, s0.events, s0.todayKey) else null
        val body = Lookup.requestBody(query, s0.lookupEntries, agenda)
        viewModelScope.launch {
            try {
                val r = LookupApi.check(body)
                addLookupEntry(
                    LookupEntry(
                        id = "qc-${System.currentTimeMillis()}",
                        prompt = query,
                        answer = r.answer,
                        sources = r.sources,
                        media = r.media,
                        webSearchQueries = r.webSearchQueries,
                        timestamp = clockNow(),
                        usedAgenda = s0.lookupIncludeAgenda,
                    ),
                )
            } catch (e: LookupApi.LookupFailed) {
                _state.update { it.copy(lookupError = e.message, lookupRetryPrompt = query) }
            } catch (e: java.io.IOException) {
                if (!connectedNow()) runOfflineLookup(query)
                else _state.update { it.copy(lookupError = "Unable to reach quick-check service.", lookupRetryPrompt = query) }
            } finally {
                _state.update { it.copy(lookupLoading = false) }
            }
        }
    }

    fun consumeLookupRetryPrompt() = _state.update { it.copy(lookupRetryPrompt = null) }

    fun setLookupIncludeAgenda(on: Boolean) = _state.update { it.copy(lookupIncludeAgenda = on) }

    fun selectLookupEntry(id: String?) = _state.update { it.copy(lookupSelectedId = id) }

    /** handleDeleteLookupEntry, with Undo. */
    fun deleteLookupEntry(id: String) {
        val entries = _state.value.lookupEntries
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0) return
        val deleted = entries[index]
        _state.update { s ->
            s.copy(lookupEntries = s.lookupEntries.filterNot { it.id == id }, lookupSelectedId = s.lookupSelectedId.takeIf { it != id })
        }
        flashUndo("Deleted \"${deleted.prompt}\"") {
            _state.update { s ->
                if (s.lookupEntries.any { it.id == deleted.id }) s
                else s.copy(lookupEntries = s.lookupEntries.toMutableList().apply { add(index.coerceAtMost(size), deleted) })
            }
        }
    }

    /** handleClearLookupEntries, with Undo. */
    fun clearLookupEntries() {
        val snapshot = _state.value.lookupEntries
        if (snapshot.isEmpty()) return
        _state.update { it.copy(lookupEntries = emptyList(), lookupSelectedId = null, lookupError = null) }
        flashUndo(if (snapshot.size == 1) "Cleared 1 Lookup chat" else "Cleared ${snapshot.size} Lookup chats") {
            // Keep chats asked during the undo window (newest last).
            _state.update { s ->
                val restored = snapshot.mapTo(HashSet()) { it.id }
                s.copy(lookupEntries = (snapshot + s.lookupEntries.filterNot { it.id in restored }).takeLast(Lookup.MAX_ENTRIES))
            }
        }
    }

    private fun markLookupSaved(entryId: String, task: Boolean, savedId: String) = _state.update { s ->
        s.copy(
            lookupEntries = s.lookupEntries.map { e ->
                when {
                    e.id != entryId -> e
                    task -> e.copy(savedTask = true, savedTaskId = savedId)
                    else -> e.copy(savedNote = true, savedNoteId = savedId)
                }
            },
        )
    }

    /** "Add task": an Inbox task with the answer as its notes. */
    fun saveLookupAsTask(entryId: String) {
        val s = _state.value
        val entry = s.lookupEntries.firstOrNull { it.id == entryId } ?: return
        val task = TaskItem(
            id = "t-qc-${System.currentTimeMillis()}",
            title = entry.prompt,
            timeLabel = NO_TIME_SET,
            dateKey = "",
            category = "Inbox",
            isInbox = true,
            notes = entry.answer,
            source = ItemSource.Local,
        )
        val saved = if (sendsTasksToGoogle(s)) GoogleSync.asGoogleTask(task) else task
        _state.update { it.copy(tasks = it.tasks + saved) }
        markLookupSaved(entryId, task = true, savedId = saved.id)
    }

    /** Tap "Added task" again: delete that task (Google tasks still ask first). */
    fun removeLookupTask(entryId: String, taskId: String) {
        deleteTask(taskId)
        _state.update { s ->
            s.copy(lookupEntries = s.lookupEntries.map { if (it.id == entryId && it.savedTaskId == null) it.copy(savedTask = false) else it })
        }
    }

    /** "Save note": handleCreateNote(prompt, answer) in the first folder. */
    fun saveLookupAsNote(entryId: String) {
        val entry = _state.value.lookupEntries.firstOrNull { it.id == entryId } ?: return
        val now = System.currentTimeMillis()
        val id = "n-$now"
        val body = entry.answer.trim()
        _state.update { s ->
            val minOrder = s.notes.mapNotNull { it.sortOrder }.minOrNull()
            val note = NoteItem(
                id = id,
                title = entry.prompt.trim().ifEmpty { if (body.isNotEmpty()) "Untitled Note" else "" },
                folder = s.noteFolders.firstOrNull() ?: "Work",
                updatedAt = "Created just now",
                pinned = false,
                sortOrder = if (minOrder != null) minOrder - 1000 else 1000,
                // Lookup answers are Markdown, so show them formatted instead of with raw # and *.
                markdownEnabled = true,
                blocks = listOf(NoteBlock("b-$now-1", NoteBlockType.Paragraph, body)),
            )
            s.copy(notes = listOf(note) + s.notes, selectedNoteId = id, lookupFeedback = "Saved to Notes")
        }
        markLookupSaved(entryId, task = false, savedId = id)
        viewModelScope.launch {
            delay(2200)
            _state.update { if (it.lookupFeedback == "Saved to Notes") it.copy(lookupFeedback = null) else it }
        }
    }

    /** Tap "Saved note" again: delete that note. */
    fun removeLookupNote(entryId: String, noteId: String) = _state.update { s ->
        s.copy(
            notes = s.notes.filterNot { it.id == noteId },
            selectedNoteId = s.selectedNoteId.takeIf { it != noteId },
            lookupEntries = s.lookupEntries.map { if (it.id == entryId && it.savedNoteId == null) it.copy(savedNote = false) else it },
        )
    }
}

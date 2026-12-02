package studio.ai.buh.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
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
import studio.ai.buh.logic.ReminderSchedule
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
)

/** NotesScreen: `notes.find(selected) || notes[0]` */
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

    private val _state = MutableStateFlow(initialState(store.load()))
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
        )
    }

    private val cloud = CloudSync(app, viewModelScope, _state)

    /** Write the snapshot now and send pending cloud writes (called when the app goes to the background). */
    fun flushNow() {
        store.save(_state.value.toPersisted())
        cloud.flush()
    }

    // ---- buh. Cloud ---------------------------------------------------------------------------

    fun signInWithGoogle(activity: android.content.Context) {
        viewModelScope.launch { cloud.signIn(activity) }
    }

    fun signOut() = cloud.signOut()

    fun setCloudSyncEnabled(on: Boolean) = _state.update { it.copy(settings = it.settings.copy(buhCloudSync = on)) }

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
        viewModelScope.launch {
            _state.debounce(100).collect { cloud.onStateChanged(it) }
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
                s.copy(tasks = ReminderSchedule.markFired(s.tasks, event.taskId, event.reminderId, event.atMs))
            }
            is ReminderEvent.Snooze -> {
                val title = _state.value.tasks.firstOrNull { it.id == event.taskId }?.title
                _state.update { s ->
                    s.copy(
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
                    s.copy(tasks = result.tasks)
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

    fun setTaskRemindersEnabled(on: Boolean) = _state.update { it.copy(settings = it.settings.copy(taskRemindersEnabled = on)) }

    fun setReminderSound(on: Boolean) = _state.update { it.copy(settings = it.settings.copy(reminderSound = on)) }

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

    fun showToast(message: String?) = _state.update { it.copy(toast = message) }

    /**
     * Back-layer stack (useAndroidBackNavigation.ts), highest priority first:
     * 20 search · 15 quick-add · 5 expanded month · 0 task sheet (Cover only).
     * Returns true when a layer consumed the back press.
     */
    fun handleBack(isInner: Boolean): Boolean {
        val s = _state.value
        when {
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
        showToast("Press back again to exit")
        viewModelScope.launch {
            delay(2200)
            _state.update { if (it.toast == "Press back again to exit") it.copy(toast = null) else it }
        }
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
        s.copy(tasks = s.tasks.map { if (it.id == task.id) task else it })
    }

    fun deleteTask(id: String) = _state.update { s ->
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
        _state.update { it.copy(tasks = it.tasks + task, quickAddOpen = false) }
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
        _state.update { it.copy(events = it.events + event) }
    }

    fun deleteEvent(id: String) = _state.update { s -> s.copy(events = s.events.filterNot { it.id == id }) }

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
        _state.update { it.copy(tasks = it.tasks + task) }
        showToast("Added as task")
        viewModelScope.launch {
            delay(2600)
            _state.update { if (it.toast == "Added as task") it.copy(toast = null) else it }
        }
    }

    // ---- Appearance (synced prefs in milestone 2) ---------------------------------------

    fun setDark(dark: Boolean) = _state.update { it.copy(isDark = dark) }

    fun setTimeFormat(format: TimeFormat) = _state.update { it.copy(settings = it.settings.copy(timeFormat = format)) }

    fun setAccent(hex: String) = _state.update {
        val color = AccentColors.normalizeHex(hex)
        it.copy(
            decisions = it.decisions.copy(accentColor = color),
            recentColors = (listOf(color) + it.recentColors).distinct().take(12),
        )
    }

    fun setHingeAwareSplit(on: Boolean) = _state.update { it.copy(settings = it.settings.copy(hingeAwareSplit = on)) }

    fun setNlpQuickParse(on: Boolean) = _state.update { it.copy(settings = it.settings.copy(nlpQuickParse = on)) }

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

    fun openTaskFromSearch(id: String) = _state.update {
        it.copy(activeScreen = ScreenId.Tasks, selectedTaskId = id, searchOpen = false, quickAddOpen = false)
    }

    fun openNoteFromSearch(id: String) {
        openNote(id, returnTo = null)
        _state.update { it.copy(searchOpen = false, quickAddOpen = false) }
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
    fun openNote(id: String, returnTo: ScreenId?) = _state.update { s ->
        val prev = s.activeNote?.id
        val base = if (prev != null && prev != id) finalizeNote(s, prev) else s
        base.copy(
            activeScreen = ScreenId.Notes,
            selectedNoteId = id,
            noteEditing = true,
            noteReturnScreen = returnTo,
            noteShiftMode = false,
            selectedTaskId = null,
        )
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
}

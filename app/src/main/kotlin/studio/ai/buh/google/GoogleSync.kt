package studio.ai.buh.google

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import studio.ai.buh.logic.DateKeys
import studio.ai.buh.logic.GoogleMapping
import studio.ai.buh.logic.GoogleMapping.str
import studio.ai.buh.logic.Ids
import studio.ai.buh.logic.TaskMerge
import studio.ai.buh.model.AppSettings
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.logic.DriveNotes
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TimeFormat
import studio.ai.buh.notify.DeviceLog
import studio.ai.buh.state.writeAtomic
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

/** What Settings → Google Calendar & Tasks shows. */
data class GoogleStatus(
    val connected: Boolean = false,
    val email: String? = null,
    val connecting: Boolean = false,
    val syncing: Boolean = false,
    val lastSyncedAtMs: Long? = null,
    val needsReconnect: Boolean = false,
    val autoPush: Boolean = true,
    val driveNotes: Boolean = false,
    val error: String? = null,
)

/**
 * The parts of the app state Google sync reads and writes. [editingNoteId] is the note open in
 * the editor while the app is on screen: it isn't uploaded or overwritten mid-typing.
 */
data class GoogleSnapshot(
    val tasks: List<TaskItem>,
    val events: List<CalendarEvent>,
    val settings: AppSettings,
    val notes: List<NoteItem>,
    val noteFolders: List<String>,
    val editingNoteId: String?,
)

/**
 * Where the engine reads and writes items: the running app's state, or the saved snapshot when
 * the sync runs in the background with the app closed.
 */
interface GoogleHost {
    fun read(): GoogleSnapshot

    /** Atomically replace tasks/events. [transform] may run more than once (compare-and-set). */
    fun write(transform: (GoogleSnapshot) -> GoogleSnapshot)

    /** Called once after a sync run (the background host saves the snapshot and re-arms reminders). */
    fun commit() {}
}

/**
 * Device-local sync bookkeeping (no tokens): connection, the last-synced copy of each Google
 * item (for change detection and the 3-way merge), and items already created in Google.
 */
@Serializable
data class GoogleSyncMeta(
    val connected: Boolean = false,
    val email: String? = null,
    val autoPush: Boolean = true,
    val needsReconnect: Boolean = false,
    val lastSyncedAtMs: Long? = null,
    val taskLists: List<GoogleMapping.TaskList> = emptyList(),
    /** local task id → task as last synced with Google */
    val taskBase: Map<String, TaskItem> = emptyMap(),
    /** local task id → created Google ids (guards against creating twice) */
    val createdTasks: Map<String, CreatedTask> = emptyMap(),
    /** local event id → Google event id */
    val eventBase: Map<String, String> = emptyMap(),
    val createdEvents: Map<String, String> = emptyMap(),
    /** local ids of Google events edited here, patched in Google on the next run */
    val pendingEventEdits: List<String> = emptyList(),
    // ---- notes → Google Docs in "buh. Notes" on Drive ----
    val driveNotes: Boolean = false,
    val driveRootId: String? = null,
    /** note folder name → Drive folder id (inside the root folder) */
    val driveFolders: Map<String, String> = emptyMap(),
    /** note id → its Doc as last synced */
    val noteBase: Map<String, NoteRemote> = emptyMap(),
    /** notes deleted here (their Docs were trashed); never re-imported */
    val deletedNotes: List<String> = emptyList(),
    /** Google Task list id → new title (a buh. list renamed here; sent on the next run) */
    val pendingListRenames: Map<String, String> = emptyMap(),
    /** Drive folder id → new name (a note folder renamed here; sent on the next run) */
    val pendingFolderRenames: Map<String, String> = emptyMap(),
)

@Serializable
data class CreatedTask(val taskId: String, val listId: String, val listTitle: String)

/**
 * [echo]: our last upload as Docs exports it (normalized), null until the first export after an
 * upload. Docs may store blank lines and spacing differently from what we sent; an export equal to
 * the echo is still our own text, not an edit made in Docs.
 */
@Serializable
data class NoteRemote(val fileId: String, val folderId: String, val key: String, val modifiedTime: String, val echo: String? = null)

/**
 * Two-way Google Tasks + Calendar sync (port of the Google flows in the web App.tsx, made
 * automatic): local edits are found by diffing against the last-synced copy, so offline edits
 * simply wait until the next run — nothing needs to be queued by hand or reconnected.
 *
 *  - Tasks: create / update / move between lists / delete; pulls merge with the web's
 *    offline-priority 3-way merge when a local edit hasn't been sent yet.
 *  - Calendar: create / delete schedule blocks; pulls mirror the primary calendar
 *    (30 days back, 90 days ahead, like the web).
 *
 * One run at a time per process (the app and the background worker share it).
 */
object GoogleSync {
    private const val META_FILE = "buh_google_sync_v1.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val mutex = Mutex()

    private lateinit var appContext: Context
    @Volatile private var meta = GoogleSyncMeta()

    private val _status = MutableStateFlow(GoogleStatus())
    val status: StateFlow<GoogleStatus> = _status.asStateFlow()

    /** The running app's state, when the app is open. */
    @Volatile var liveHost: GoogleHost? = null

    enum class Outcome { Ok, NotConnected, Offline, NeedsReconnect, Failed }

    @Synchronized
    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        meta = runCatching {
            val f = File(appContext.filesDir, META_FILE)
            if (f.exists()) json.decodeFromString(GoogleSyncMeta.serializer(), f.readText()) else null
        }.getOrNull() ?: GoogleSyncMeta()
        if (GoogleAuth.accountEmail == null) GoogleAuth.accountEmail = meta.email
        GoogleAuth.includeDrive = meta.driveNotes
        publish()
    }

    val isConnected: Boolean get() = meta.connected
    val autoPush: Boolean get() = meta.connected && meta.autoPush

    /** A Google event was edited in buh.: send it on the next run (and keep the local copy until then). */
    suspend fun markEventEdited(localId: String) = mutex.withLock {
        if (!::appContext.isInitialized || localId in meta.pendingEventEdits) return@withLock
        meta = meta.copy(pendingEventEdits = meta.pendingEventEdits + localId)
        saveMeta()
    }

    private fun saveMeta() {
        runCatching { File(appContext.filesDir, META_FILE).writeAtomic(json.encodeToString(GoogleSyncMeta.serializer(), meta)) }
    }

    private fun publish(transform: (GoogleStatus) -> GoogleStatus = { it }) = _status.update {
        transform(
            it.copy(
                connected = meta.connected,
                email = meta.email,
                lastSyncedAtMs = meta.lastSyncedAtMs,
                needsReconnect = meta.connected && meta.needsReconnect,
                autoPush = meta.autoPush,
                driveNotes = meta.driveNotes,
            ),
        )
    }

    fun setConnecting(on: Boolean, error: String? = null) = publish { it.copy(connecting = on, error = error) }

    // ---- connection -----------------------------------------------------------------------------

    suspend fun markConnected(email: String?) = mutex.withLock {
        meta = meta.copy(connected = true, needsReconnect = false, email = email ?: meta.email)
        if (meta.email != null) GoogleAuth.accountEmail = meta.email
        saveMeta()
        publish { it.copy(connecting = false, error = null) }
    }

    private fun GoogleSyncMeta.clearDrive() = copy(
        driveNotes = false, driveRootId = null, driveFolders = emptyMap(), noteBase = emptyMap(),
        deletedNotes = emptyList(), pendingFolderRenames = emptyMap(),
    )

    /**
     * A buh. task list was renamed. [applyLocal] renames it in the app; it runs under the sync
     * lock together with the bookkeeping, so no run sees the new name as "moved to a new list".
     * The matching Google Task list is renamed in place on the next run.
     */
    suspend fun renameTaskList(old: String, new: String, applyLocal: () -> Unit) = mutex.withLock {
        if (meta.connected) {
            val list = meta.taskLists.firstOrNull { it.title.equals(old, ignoreCase = true) }
            fun TaskItem.renamed() = if (category.equals(old, ignoreCase = true)) {
                copy(category = new, googleTaskListTitle = if (source == ItemSource.Google) new else googleTaskListTitle)
            } else this
            meta = meta.copy(
                taskLists = meta.taskLists.map { if (it == list) it.copy(title = new) else it },
                taskBase = meta.taskBase.mapValues { it.value.renamed() },
                createdTasks = meta.createdTasks.mapValues { (_, c) ->
                    if (c.listTitle.equals(old, ignoreCase = true)) c.copy(listTitle = new) else c
                },
                pendingListRenames = if (list != null) meta.pendingListRenames + (list.id to new) else meta.pendingListRenames,
            )
            saveMeta()
        }
        applyLocal()
    }

    /**
     * A note folder was renamed. Its Drive folder is renamed in place on the next run; the
     * notes in it aren't uploaded again.
     */
    suspend fun renameNoteFolder(old: String, new: String, applyLocal: () -> Unit) = mutex.withLock {
        if (meta.driveNotes) {
            val folderId = meta.driveFolders[old]
            meta = meta.copy(
                driveFolders = if (folderId != null) meta.driveFolders - old + (new to folderId) else meta.driveFolders,
                noteBase = meta.noteBase.mapValues { (_, b) -> b.copy(key = DriveNotes.renameFolderInKey(b.key, old, new)) },
                pendingFolderRenames = if (folderId != null) meta.pendingFolderRenames + (folderId to new) else meta.pendingFolderRenames,
            )
            saveMeta()
        }
        applyLocal()
    }

    /**
     * Notes → Google Drive on/off. Turning it on adds the drive.file scope (one approval);
     * turning it off just stops syncing — notes stay in buh. and the Docs stay in Drive.
     */
    suspend fun setDriveNotes(on: Boolean) = mutex.withLock {
        meta = if (on) meta.copy(driveNotes = true) else meta.clearDrive()
        GoogleAuth.includeDrive = on
        GoogleAuth.invalidate()
        saveMeta()
        publish()
    }

    suspend fun setAutoPush(on: Boolean) = mutex.withLock {
        meta = meta.copy(autoPush = on)
        saveMeta()
        publish()
    }

    /**
     * Stop syncing one or both services and drop their mirrored items from this device only
     * (nothing is deleted in Google). Runs under the sync lock so no run sees them as "deleted".
     */
    suspend fun forget(host: GoogleHost, tasks: Boolean, events: Boolean, disconnect: Boolean) = mutex.withLock {
        meta = meta.copy(
            connected = if (disconnect) false else meta.connected,
            email = if (disconnect) null else meta.email,
            needsReconnect = if (disconnect) false else meta.needsReconnect,
            lastSyncedAtMs = if (disconnect) null else meta.lastSyncedAtMs,
            taskLists = if (tasks) emptyList() else meta.taskLists,
            taskBase = if (tasks) emptyMap() else meta.taskBase,
            createdTasks = if (tasks) emptyMap() else meta.createdTasks,
            eventBase = if (events) emptyMap() else meta.eventBase,
            createdEvents = if (events) emptyMap() else meta.createdEvents,
        )
        if (disconnect) meta = meta.clearDrive()
        GoogleAuth.includeDrive = meta.driveNotes
        saveMeta()
        host.write { s ->
            s.copy(
                tasks = if (tasks) s.tasks.filterNot { it.source == ItemSource.Google } else s.tasks,
                events = if (events) s.events.filterNot { it.source == ItemSource.Google } else s.events,
            )
        }
        host.commit()
        if (disconnect) withContext(Dispatchers.IO) { GoogleAuth.forget(appContext) }
        publish { it.copy(error = null, syncing = false) }
    }

    // ---- local conversions (new items go straight to Google when auto-send is on) -------------

    private fun offlineStamp() = "${System.currentTimeMillis()}-${Ids.generic("x").takeLast(4)}"

    /** A buh. task re-homed as a Google Task (created in Google on the next run). */
    fun asGoogleTask(task: TaskItem): TaskItem {
        val stamp = offlineStamp()
        val list = meta.taskLists.firstOrNull { it.title.equals(task.category, ignoreCase = true) }
        val id = "gtask-offline-$stamp"
        val gid = GoogleMapping.OFFLINE_PREFIX + stamp
        return task.copy(
            id = id,
            source = ItemSource.Google,
            googleTaskId = gid,
            googleTaskListId = list?.id,
            googleTaskListTitle = list?.title ?: task.category,
            reminders = GoogleMapping.defaultReminders(
                id, gid, task.completed, task.isInbox, task.dateKey, task.recurrence, task.reminders, DateKeys.todayKey(), task.timeLabel,
            ),
        )
    }

    /** A schedule block re-homed as a Google Calendar event (created in Google on the next run). */
    fun asGoogleEvent(ev: CalendarEvent): CalendarEvent {
        val stamp = offlineStamp()
        return ev.copy(id = "gcal-offline-$stamp", source = ItemSource.Google, googleEventId = GoogleMapping.OFFLINE_PREFIX + stamp)
    }

    /** True when some local Google item hasn't been sent yet (used to decide on a background flush). */
    fun hasPendingPush(s: GoogleSnapshot): Boolean {
        if (!meta.connected) return false
        val tasks = s.tasks.filter { it.source == ItemSource.Google }
        val events = s.events.filter { it.source == ItemSource.Google }
        if (s.settings.googleTasksSync) {
            if (meta.pendingListRenames.isNotEmpty()) return true
            if (tasks.any { GoogleMapping.isOffline(it.googleTaskId) }) return true
            if (tasks.any { t -> meta.taskBase[t.id]?.let { GoogleMapping.pushKey(it) != GoogleMapping.pushKey(t) } == true }) return true
            val ids = tasks.mapTo(HashSet()) { it.id }
            if (meta.taskBase.keys.any { it !in ids }) return true
        }
        if (s.settings.googleCalendarSync) {
            if (events.any { GoogleMapping.isOffline(it.googleEventId) }) return true
            if (meta.pendingEventEdits.isNotEmpty()) return true
            val ids = events.mapTo(HashSet()) { it.id }
            if (meta.eventBase.keys.any { it !in ids }) return true
        }
        if (meta.driveNotes) {
            if (meta.pendingFolderRenames.isNotEmpty()) return true
            for (n in s.notes) {
                if (n.id == s.editingNoteId || DriveNotes.isEmpty(n)) continue
                val base = meta.noteBase[n.id] ?: return true
                if (base.key != DriveNotes.pushKey(n, s.noteFolders)) return true
            }
            val ids = s.notes.mapTo(HashSet()) { it.id }
            if (meta.noteBase.keys.any { it !in ids }) return true
        }
        return false
    }

    // ---- the sync run -----------------------------------------------------------------------------

    /**
     * Send local changes, then (when [pull]) bring Google's changes in.
     * Network errors leave everything in place for the next run.
     */
    suspend fun sync(host: GoogleHost, pull: Boolean): Outcome {
        if (!meta.connected) return Outcome.NotConnected
        return mutex.withLock {
            if (!meta.connected) return@withLock Outcome.NotConnected
            publish { it.copy(syncing = true) }
            var errorText: String? = null
            val outcome = try {
                val api = GoogleApi { force -> GoogleAuth.token(appContext, force) }
                val settings = host.read().settings
                val format = settings.timeFormat ?: TimeFormat.H24
                if (settings.googleTasksSync) {
                    normalizeTaskIds(host)
                    pushTasks(api, host, format)
                }
                if (settings.googleCalendarSync) pushEvents(api, host)
                if (meta.driveNotes) syncNotes(api, host, pull)
                if (pull) {
                    if (settings.googleTasksSync) pullTasks(api, host)
                    if (settings.googleCalendarSync) pullEvents(api, host)
                    meta = meta.copy(lastSyncedAtMs = System.currentTimeMillis())
                }
                meta = meta.copy(needsReconnect = false)
                Outcome.Ok
            } catch (e: GoogleAuthRequired) {
                meta = meta.copy(needsReconnect = true)
                Outcome.NeedsReconnect
            } catch (e: IOException) {
                Outcome.Offline
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = "Couldn't sync with Google right now. buh. will try again automatically."
                Outcome.Failed
            } finally {
                saveMeta()
                runCatching { host.commit() }
            }
            publish { it.copy(syncing = false, error = errorText) }
            outcome
        }
    }

    /**
     * Completing a repeating Google task makes the next occurrence by copying the task, which
     * copies its Google id too. Any copy of an id that already belongs to another task becomes
     * a new task to create.
     */
    private fun normalizeTaskIds(host: GoogleHost) {
        val ownerByGid = meta.taskBase.entries.associate { it.value.googleTaskId to it.key }
        host.write { s ->
            val liveIds = s.tasks.mapTo(HashSet()) { it.id }
            val seen = HashSet<String>()
            var n = 0
            s.copy(
                tasks = s.tasks.map { t ->
                    val gid = t.googleTaskId
                    if (t.source != ItemSource.Google || GoogleMapping.isOffline(gid)) return@map t
                    val owner = ownerByGid[gid]
                    val duplicate = (owner != null && owner != t.id && owner in liveIds) || !seen.add(gid!!)
                    if (duplicate) t.copy(googleTaskId = GoogleMapping.OFFLINE_PREFIX + System.currentTimeMillis() + "-" + (n++)) else t
                },
            )
        }
    }

    private fun replaceTask(host: GoogleHost, id: String, transform: (TaskItem) -> TaskItem) =
        host.write { s -> s.copy(tasks = s.tasks.map { if (it.id == id) transform(it) else it }) }

    private suspend fun pushTasks(api: GoogleApi, host: GoogleHost, format: TimeFormat) {
        // Lists renamed in buh. → rename the Google Task list itself (tasks stay where they are).
        for ((listId, title) in meta.pendingListRenames) {
            try {
                api.renameTaskList(listId, title)
            } catch (e: GoogleApiException) {
                if (e.status !in 400..499) continue // retried next run
            }
            meta = meta.copy(pendingListRenames = meta.pendingListRenames - listId)
            saveMeta()
        }
        var lists = meta.taskLists

        suspend fun resolveList(title: String?): GoogleMapping.TaskList {
            if (lists.isEmpty()) {
                lists = api.taskLists()
                meta = meta.copy(taskLists = lists)
            }
            val wanted = title?.trim().orEmpty()
            lists.firstOrNull { it.title.equals(wanted, ignoreCase = true) }?.let { return it }
            if (wanted.isEmpty()) return lists.firstOrNull() ?: GoogleMapping.TaskList(GoogleMapping.DEFAULT_LIST_ID, GoogleMapping.DEFAULT_LIST_TITLE)
            // Keep buh. lists as Google Task lists, so tasks stay in the same list on both sides.
            val created = api.createTaskList(wanted)
            lists = lists + created
            meta = meta.copy(taskLists = lists)
            return created
        }

        suspend fun create(t: TaskItem, listTitle: String?) {
            val list = resolveList(listTitle)
            val created = api.insertTask(list.id, GoogleMapping.taskBody(t, format, forCreate = true))
            val gid = created.str("id") ?: throw GoogleApiException(500, "Google Tasks returned no id")
            meta = meta.copy(
                createdTasks = meta.createdTasks + (t.id to CreatedTask(gid, list.id, list.title)),
                taskBase = meta.taskBase + (t.id to t.copy(googleTaskId = gid, googleTaskListId = list.id, googleTaskListTitle = list.title, category = list.title)),
            )
            replaceTask(host, t.id) { it.copy(googleTaskId = gid, googleTaskListId = list.id, googleTaskListTitle = list.title, category = list.title) }
            saveMeta()
        }

        for (t in host.read().tasks.filter { it.source == ItemSource.Google }) {
            try {
                val base = meta.taskBase[t.id]
                when {
                    GoogleMapping.isOffline(t.googleTaskId) -> {
                        val done = meta.createdTasks[t.id]
                        if (done != null) {
                            replaceTask(host, t.id) { it.copy(googleTaskId = done.taskId, googleTaskListId = done.listId, googleTaskListTitle = done.listTitle) }
                        } else {
                            create(t, t.googleTaskListTitle ?: t.category)
                        }
                    }
                    base == null -> meta = meta.copy(taskBase = meta.taskBase + (t.id to t)) // adopt (e.g. after a reinstall)
                    GoogleMapping.pushKey(t) != GoogleMapping.pushKey(base) -> {
                        val listId = t.googleTaskListId ?: GoogleMapping.DEFAULT_LIST_ID
                        val target = if (!t.category.equals(base.category, ignoreCase = true)) resolveList(t.category) else null
                        if (target != null && target.id != listId) {
                            // Moved to another list: create there, then remove the old one.
                            meta = meta.copy(createdTasks = meta.createdTasks - t.id)
                            create(t, target.title)
                            api.deleteTask(listId, t.googleTaskId!!)
                        } else {
                            val updated = api.patchTask(listId, t.googleTaskId!!, GoogleMapping.taskBody(t, format, forCreate = false))
                            if (updated == null) {
                                // Deleted in Google while edited here: the edit wins, so re-create it.
                                meta = meta.copy(createdTasks = meta.createdTasks - t.id)
                                create(t, t.category)
                            } else {
                                meta = meta.copy(taskBase = meta.taskBase + (t.id to t))
                            }
                        }
                    }
                }
            } catch (e: GoogleApiException) {
                // One bad item shouldn't block the rest; it is retried on the next run.
            }
        }

        // Deleted here (after the confirmation prompt) → delete in Google.
        val liveIds = host.read().tasks.filter { it.source == ItemSource.Google }.mapTo(HashSet()) { it.id }
        val gone = meta.taskBase.filterKeys { it !in liveIds }
        // Safety: never mirror a wholesale wipe (e.g. an unreadable snapshot) as deletions.
        if (gone.size > 3 && gone.size == meta.taskBase.size) return
        for ((localId, base) in gone) {
            val gid = base.googleTaskId
            try {
                if (!GoogleMapping.isOffline(gid)) api.deleteTask(base.googleTaskListId ?: GoogleMapping.DEFAULT_LIST_ID, gid!!)
                meta = meta.copy(taskBase = meta.taskBase - localId, createdTasks = meta.createdTasks - localId)
            } catch (e: GoogleApiException) {
                // retried next run
            }
        }
    }

    private suspend fun pushEvents(api: GoogleApi, host: GoogleHost) {
        val zone = ZoneId.systemDefault()
        for (ev in host.read().events.filter { it.source == ItemSource.Google && GoogleMapping.isOffline(it.googleEventId) }) {
            try {
                val gid = meta.createdEvents[ev.id] ?: run {
                    val created = api.insertEvent(GoogleMapping.eventBody(ev, zone))
                    val id = created.str("id") ?: throw GoogleApiException(500, "Google Calendar returned no id")
                    meta = meta.copy(createdEvents = meta.createdEvents + (ev.id to id))
                    saveMeta()
                    id
                }
                meta = meta.copy(eventBase = meta.eventBase + (ev.id to gid))
                host.write { s ->
                    s.copy(events = s.events.map { if (it.id == ev.id) it.copy(googleEventId = gid) else it })
                }
            } catch (e: GoogleApiException) {
                // retried next run
            }
        }

        // Edits made in buh. to existing Google events.
        for (localId in meta.pendingEventEdits.toList()) {
            val ev = host.read().events.firstOrNull { it.id == localId }
            val gid = ev?.googleEventId
            if (ev == null || ev.source != ItemSource.Google || gid == null || GoogleMapping.isOffline(gid)) {
                // Gone, or not created yet (it's created with its current content).
                meta = meta.copy(pendingEventEdits = meta.pendingEventEdits - localId)
                continue
            }
            try {
                val full = GoogleMapping.eventBody(ev, zone)
                // Keep the event's own description; an instance of a series can't carry a recurrence rule.
                val patch = JsonObject(
                    full.filterKeys { it != "description" && (ev.recurringEventId == null || it != "recurrence") },
                )
                api.patchEvent(gid, patch)
                meta = meta.copy(pendingEventEdits = meta.pendingEventEdits - localId)
            } catch (e: GoogleApiException) {
                // retried next run
            }
        }
        saveMeta()

        val liveIds = host.read().events.filter { it.source == ItemSource.Google }.mapTo(HashSet()) { it.id }
        val gone = meta.eventBase.filterKeys { it !in liveIds }
        if (gone.size > 3 && gone.size == meta.eventBase.size) return
        for ((localId, gid) in gone) {
            try {
                api.deleteEvent(gid)
                meta = meta.copy(eventBase = meta.eventBase - localId, createdEvents = meta.createdEvents - localId)
            } catch (e: GoogleApiException) {
                // retried next run
            }
        }
    }

    private suspend fun pullTasks(api: GoogleApi, host: GoogleHost) {
        val zone = ZoneId.systemDefault()
        val todayKey = DateKeys.todayKey()
        val lists = api.taskLists()
        val remote = lists.flatMap { list -> GoogleMapping.mapTaskList(api.tasks(list.id), list, zone, todayKey) }
        meta = meta.copy(taskLists = lists)

        val oldBase = meta.taskBase
        var newBase: Map<String, TaskItem> = oldBase
        host.write { s ->
            val base = oldBase.toMutableMap()
            val liveIds = s.tasks.mapTo(HashSet()) { it.id }
            // Deleted here but not yet in Google: don't bring them back.
            val pendingDeletes = oldBase.filterKeys { it !in liveIds }.values.mapNotNullTo(HashSet()) { it.googleTaskId }
            val remoteByGid = remote.associateBy { it.task.googleTaskId }
            val seen = HashSet<String>()
            val out = ArrayList<TaskItem>(s.tasks.size + remote.size)
            for (t in s.tasks) {
                val gid = t.googleTaskId
                if (t.source != ItemSource.Google || GoogleMapping.isOffline(gid) || !seen.add(gid!!)) {
                    out += t
                    continue
                }
                val prevBase = oldBase[t.id]
                val dirty = prevBase != null && GoogleMapping.pushKey(t) != GoogleMapping.pushKey(prevBase)
                val r = remoteByGid[gid]
                if (r == null) {
                    // Gone from Google: drop it, unless it has an unsent edit (then the edit re-creates it).
                    if (dirty) out += t else base.remove(t.id)
                    continue
                }
                val clean = GoogleMapping.refreshFromRemote(t, r)
                out += if (dirty) TaskMerge.merge(t, clean, prevBase) else clean
                base[t.id] = clean
            }
            for (r in remote) {
                val gid = r.task.googleTaskId ?: continue
                if (gid in seen || gid in pendingDeletes) continue
                seen += gid
                out += r.task
                base[r.task.id] = r.task
            }
            newBase = base
            s.copy(tasks = out)
        }
        meta = meta.copy(taskBase = newBase)
    }

    private suspend fun pullEvents(api: GoogleApi, host: GoogleHost) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val timeMin = today.minusDays(30).atStartOfDay(zone).toInstant()
        val timeMax = today.plusDays(90).atStartOfDay(zone).toInstant()
        val remote = api.events(timeMin, timeMax).mapNotNull { GoogleMapping.mapEvent(it, zone) }

        val oldBase = meta.eventBase
        var newBase: Map<String, String> = oldBase
        host.write { s ->
            val liveIds = s.events.mapTo(HashSet()) { it.id }
            val pendingDeletes = oldBase.filterKeys { it !in liveIds }
            val pendingDeleteGids = pendingDeletes.values.toHashSet()
            val localByGid = s.events
                .filter { it.source == ItemSource.Google && !GoogleMapping.isOffline(it.googleEventId) }
                .associateBy { it.googleEventId }
            val mirrored = remote
                .filter { it.googleEventId !in pendingDeleteGids }
                .map { r ->
                    localByGid[r.googleEventId]?.let { local ->
                        // An edit here that hasn't reached Google yet wins over the remote copy.
                        if (local.id in meta.pendingEventEdits) local else r.copy(id = local.id)
                    } ?: r
                }
            val unsent = s.events.filter { it.source == ItemSource.Google && GoogleMapping.isOffline(it.googleEventId) }
            val local = s.events.filter { it.source != ItemSource.Google }
            newBase = mirrored.associate { it.id to it.googleEventId!! } + pendingDeletes
            s.copy(events = local + unsent + mirrored)
        }
        val keep = newBase.keys
        meta = meta.copy(eventBase = newBase, createdEvents = meta.createdEvents.filterKeys { it in keep })
    }

    // ---- notes ↔ Google Docs ("buh. Notes" folder in Drive) --------------------------------------

    private fun JsonObject.appProp(key: String): String? = (this["appProperties"] as? JsonObject)?.str(key)

    private fun JsonObject.parentId(): String? =
        ((this["parents"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull

    private fun blockId(i: Int) = "b-${System.currentTimeMillis()}-$i"
    private fun lineCount(text: String) = if (text.isEmpty()) 0 else text.split("\n").size
    private fun blankCount(text: String) = text.split("\n").count { it.isBlank() }

    /**
     * Each note is a Google Doc in "buh. Notes/<folder>", kept apart from everything else in
     * Drive. Uploads new/edited notes, trashes Docs of deleted notes (recoverable from Drive's
     * trash), and on full runs brings in edits made in Google Docs. A note with an unsent edit
     * here wins over a Docs edit, like tasks.
     */
    private suspend fun syncNotes(api: GoogleApi, host: GoogleHost, pull: Boolean) {
        // 0) Folders renamed in buh. → rename the Drive folder itself (its Docs stay inside).
        for ((folderId, name) in meta.pendingFolderRenames) {
            try {
                api.renameFile(folderId, name)
            } catch (e: GoogleApiException) {
                if (e.status !in 400..499) continue // retried next run
            }
            meta = meta.copy(pendingFolderRenames = meta.pendingFolderRenames - folderId)
            saveMeta()
        }

        // 1) What buh. already has in Drive (drive.file: only buh.'s own folders and Docs).
        val folders = api.driveFiles(DriveNotes.FOLDER_MIME)
        val rootId = folders.firstOrNull { it.appProp(DriveNotes.PROP_ROOT) == "1" }?.str("id")
            ?: api.createFolder(DriveNotes.ROOT_FOLDER_NAME, null, mapOf(DriveNotes.PROP_ROOT to "1")).str("id")
            ?: throw GoogleApiException(500, "Drive returned no folder id")
        val folderIds = HashMap<String, String>()
        for (f in folders) {
            val name = f.str("name")
            val id = f.str("id")
            if (f.parentId() == rootId && name != null && id != null) folderIds.putIfAbsent(name, id)
        }
        val folderNames = folderIds.entries.associate { it.value to it.key }
        meta = meta.copy(driveRootId = rootId, driveFolders = HashMap(folderIds))
        val docs = api.driveFiles(DriveNotes.DOC_MIME).filter { it.appProp(DriveNotes.PROP_NOTE_ID) != null && it.str("id") != null }
        val docByNote = docs.associateBy { it.appProp(DriveNotes.PROP_NOTE_ID)!! }

        suspend fun folderId(name: String): String {
            val wanted = name.trim().ifEmpty { "Notes" }
            folderIds[wanted]?.let { return it }
            val id = api.createFolder(wanted, rootId, emptyMap()).str("id") ?: throw GoogleApiException(500, "Drive returned no folder id")
            folderIds[wanted] = id
            meta = meta.copy(driveFolders = HashMap(folderIds))
            return id
        }

        val snap = host.read()
        // A note's Drive folder is the folder the app shows it in (a note whose folder no longer
        // exists is shown under the first folder, so its Doc goes there too).
        val noteFolders = snap.noteFolders
        // 2) A note that already has a Doc (made on another device) is linked, not duplicated.
        for (n in snap.notes) {
            if (meta.noteBase.containsKey(n.id)) continue
            val doc = docByNote[n.id] ?: continue
            // Linked with the Doc's actual folder, so a Doc in the wrong folder is moved.
            val docFolder = doc.parentId()?.let { folderNames[it] }.orEmpty()
            val key = DriveNotes.renameFolderInKey(DriveNotes.pushKey(n, noteFolders), DriveNotes.resolveFolder(n.folder, noteFolders), docFolder)
            val link = NoteRemote(doc.str("id")!!, doc.parentId() ?: rootId, key, doc.str("modifiedTime").orEmpty())
            meta = meta.copy(noteBase = meta.noteBase + (n.id to link))
        }

        // 3) Upload new and edited notes (never the one open in the editor, nor empty drafts).
        val pushed = HashSet<String>()
        for (n in snap.notes) {
            if (n.id == snap.editingNoteId || DriveNotes.isEmpty(n)) continue
            val key = DriveNotes.pushKey(n, noteFolders)
            val base = meta.noteBase[n.id]
            if (base != null && base.key == key) continue
            try {
                val fid = folderId(DriveNotes.resolveFolder(n.folder, noteFolders))
                val title = DriveNotes.docTitle(n)
                val text = DriveNotes.toPlainText(n)
                val updated = base?.let {
                    api.updateDoc(it.fileId, title, fid.takeIf { f -> f != it.folderId }, it.folderId.takeIf { f -> f != fid }, text)
                }
                val file = updated ?: api.createDoc(title, fid, mapOf(DriveNotes.PROP_NOTE_ID to n.id), text)
                val fileId = file.str("id") ?: base?.fileId ?: continue
                meta = meta.copy(noteBase = meta.noteBase + (n.id to NoteRemote(fileId, fid, key, file.str("modifiedTime").orEmpty())))
                pushed += n.id
                saveMeta()
            } catch (e: GoogleApiException) {
                // retried next run
            }
        }

        // 4) Notes deleted here → their Docs go to Drive's trash.
        val liveIds = host.read().notes.mapTo(HashSet()) { it.id }
        val gone = meta.noteBase.filterKeys { it !in liveIds }
        if (!(gone.size > 3 && gone.size == meta.noteBase.size)) {
            for ((id, base) in gone) {
                try {
                    api.trashFile(base.fileId)
                    meta = meta.copy(noteBase = meta.noteBase - id, deletedNotes = (meta.deletedNotes + id).takeLast(500))
                } catch (e: GoogleApiException) {
                    // retried next run
                }
            }
        }
        if (!pull) return

        // 5) Edits made in Google Docs, Docs moved between folders, Docs deleted in Drive.
        val current = host.read()
        val byId = current.notes.associateBy { it.id }
        val updates = HashMap<String, NoteItem>()
        val imports = mutableListOf<NoteItem>()
        val removals = HashSet<String>()
        for (doc in docs) {
            val noteId = doc.appProp(DriveNotes.PROP_NOTE_ID)!!
            if (noteId in pushed) continue
            val fileId = doc.str("id")!!
            val modified = doc.str("modifiedTime").orEmpty()
            val folderName = doc.parentId()?.let { folderNames[it] }
            val local = byId[noteId]
            val base = meta.noteBase[noteId]
            if (base == null) {
                // A buh. Doc with no note here: restored from Drive's trash, or made on another device.
                if (local != null || noteId in meta.deletedNotes) continue
                val text = api.exportText(fileId) ?: continue
                val note = NoteItem(
                    id = noteId,
                    title = doc.str("name") ?: "Untitled Note",
                    folder = folderName ?: current.noteFolders.firstOrNull() ?: "Work",
                    updatedAt = "Edited in Google Docs",
                    blocks = DriveNotes.fromPlainText(DriveNotes.undoDocsBlankLines(text, null, ""), emptyList(), ::blockId),
                )
                imports += note
                val foldersAfter = if (note.folder in current.noteFolders) current.noteFolders else current.noteFolders + note.folder
                val link = NoteRemote(fileId, doc.parentId() ?: rootId, DriveNotes.pushKey(note, foldersAfter), modified, DriveNotes.normalizeExport(text))
                meta = meta.copy(noteBase = meta.noteBase + (noteId to link))
                continue
            }
            if (base.fileId != fileId || modified == base.modifiedTime || local == null) continue
            // An unsent edit here (or the note open in the editor) wins over the Docs edit.
            if (local.id == current.editingNoteId || DriveNotes.pushKey(local, current.noteFolders) != base.key) continue
            val text = api.exportText(fileId) ?: continue
            val exported = DriveNotes.normalizeExport(text)
            val sameTitle = (doc.str("name") ?: local.title) == DriveNotes.docTitle(local)
            // Docs bumps modifiedTime after our own upload too. Its copy of our text (blank lines and spacing
            // may differ) is remembered as the echo and changes nothing here; re-reading it as an edit is what
            // made blank lines multiply. Later exports equal to the echo are still our text.
            val ownText = if (base.echo == null) DriveNotes.sameBody(text, local) || DriveNotes.looselySame(text, local) else exported == base.echo
            if (ownText && sameTitle) {
                meta = meta.copy(noteBase = meta.noteBase + (noteId to base.copy(modifiedTime = modified, echo = base.echo ?: exported)))
                continue
            }
            val ours = DriveNotes.toPlainText(local)
            val blocks = if (ownText) local.blocks
            else DriveNotes.fromPlainText(DriveNotes.undoDocsBlankLines(text, base.echo, ours), local.blocks, ::blockId)
            val note = local.copy(
                title = doc.str("name") ?: local.title,
                // A Doc moved to another buh. folder in Drive moves the note; anything else keeps its folder.
                folder = folderName?.takeIf { it in current.noteFolders && it != DriveNotes.resolveFolder(local.folder, current.noteFolders) }
                    ?: local.folder,
                updatedAt = "Edited in Google Docs",
                blocks = blocks,
            )
            if (!ownText) {
                val after = DriveNotes.toPlainText(note)
                DeviceLog.add(
                    appContext, "Note updated from Google Docs",
                    "${DriveNotes.docTitle(note)} · lines ${lineCount(ours)} → ${lineCount(after)} · blank ${blankCount(ours)} → ${blankCount(after)}",
                    source = "app",
                )
            }
            updates[noteId] = note
            val newKey = DriveNotes.pushKey(note, current.noteFolders)
            // Still in a folder that isn't a buh. folder: keep the old key so it's moved back next run.
            val keptKey = if (folderName == DriveNotes.resolveFolder(note.folder, current.noteFolders)) newKey else base.key
            meta = meta.copy(
                noteBase = meta.noteBase + (
                    noteId to base.copy(folderId = doc.parentId() ?: base.folderId, key = keptKey, modifiedTime = modified, echo = exported)
                    ),
            )
        }
        val remoteFileIds = docs.mapNotNullTo(HashSet()) { it.str("id") }
        val missing = meta.noteBase.filter { (id, b) -> id !in pushed && id in byId && b.fileId !in remoteFileIds }
        if (!(missing.size > 3 && missing.size >= meta.noteBase.size)) {
            for ((id, b) in missing) {
                meta = meta.copy(noteBase = meta.noteBase - id)
                val local = byId[id] ?: continue
                // Deleted in Drive: delete here too, unless edited here (then it's uploaded again).
                if (id != current.editingNoteId && DriveNotes.pushKey(local, current.noteFolders) == b.key) removals += id
            }
        }

        if (updates.isEmpty() && imports.isEmpty() && removals.isEmpty()) return
        host.write { s ->
            val known = s.notes.mapTo(HashSet()) { it.id }
            // Only touch notes that haven't changed since they were read (no lost typing).
            val notes = s.notes
                .filterNot { it.id in removals && it.id != s.editingNoteId && it == byId[it.id] }
                .map { n -> updates[n.id]?.takeIf { n.id != s.editingNoteId && n == byId[n.id] } ?: n } +
                imports.filter { it.id !in known }
            val newFolders = (updates.values + imports).map { it.folder }.filter { it !in s.noteFolders }.distinct()
            s.copy(notes = notes, noteFolders = s.noteFolders + newFolders)
        }
    }
}

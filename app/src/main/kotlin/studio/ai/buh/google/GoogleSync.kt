package studio.ai.buh.google

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import studio.ai.buh.logic.DateKeys
import studio.ai.buh.logic.GoogleMapping
import studio.ai.buh.logic.GoogleMapping.str
import studio.ai.buh.logic.Ids
import studio.ai.buh.logic.TaskMerge
import studio.ai.buh.model.AppSettings
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TimeFormat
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
    val error: String? = null,
)

/** The parts of the app state Google sync reads and writes. */
data class GoogleSnapshot(val tasks: List<TaskItem>, val events: List<CalendarEvent>, val settings: AppSettings)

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
)

@Serializable
data class CreatedTask(val taskId: String, val listId: String, val listTitle: String)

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
    private var meta = GoogleSyncMeta()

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
        publish()
    }

    val isConnected: Boolean get() = meta.connected
    val autoPush: Boolean get() = meta.connected && meta.autoPush
    val lastSyncedAtMs: Long? get() = meta.lastSyncedAtMs

    private fun saveMeta() {
        runCatching {
            val f = File(appContext.filesDir, META_FILE)
            val tmp = File(appContext.filesDir, "$META_FILE.tmp")
            tmp.writeText(json.encodeToString(GoogleSyncMeta.serializer(), meta))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    private fun publish(transform: (GoogleStatus) -> GoogleStatus = { it }) = _status.update {
        transform(
            it.copy(
                connected = meta.connected,
                email = meta.email,
                lastSyncedAtMs = meta.lastSyncedAtMs,
                needsReconnect = meta.connected && meta.needsReconnect,
                autoPush = meta.autoPush,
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

    fun setAutoPush(on: Boolean) {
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
                id, gid, task.completed, task.isInbox, task.dateKey, task.recurrence, task.reminders, DateKeys.todayKey(),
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
            if (tasks.any { GoogleMapping.isOffline(it.googleTaskId) }) return true
            if (tasks.any { t -> meta.taskBase[t.id]?.let { GoogleMapping.pushKey(it) != GoogleMapping.pushKey(t) } == true }) return true
            val ids = tasks.mapTo(HashSet()) { it.id }
            if (meta.taskBase.keys.any { it !in ids }) return true
        }
        if (s.settings.googleCalendarSync) {
            if (events.any { GoogleMapping.isOffline(it.googleEventId) }) return true
            val ids = events.mapTo(HashSet()) { it.id }
            if (meta.eventBase.keys.any { it !in ids }) return true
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
                .map { r -> localByGid[r.googleEventId]?.let { r.copy(id = it.id) } ?: r }
            val unsent = s.events.filter { it.source == ItemSource.Google && GoogleMapping.isOffline(it.googleEventId) }
            val local = s.events.filter { it.source != ItemSource.Google }
            newBase = mirrored.associate { it.id to it.googleEventId!! } + pendingDeletes
            s.copy(events = local + unsent + mirrored)
        }
        val keep = newBase.keys
        meta = meta.copy(eventBase = newBase, createdEvents = meta.createdEvents.filterKeys { it in keep })
    }
}

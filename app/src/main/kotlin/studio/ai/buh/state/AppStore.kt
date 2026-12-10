package studio.ai.buh.state

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import studio.ai.buh.logic.InitialData
import studio.ai.buh.model.AppSettings
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.DesignDecisions
import studio.ai.buh.model.LookupEntry
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.ScreenId
import studio.ai.buh.model.TaskItem
import java.io.File

/**
 * On-device snapshot of the app state — the native counterpart of the web app's
 * localStorage key `buh_fold8_review_v2` (tasks, events, notes, lists, folders, settings,
 * decisions, isDark, activeScreen). Field names match the web JSON.
 */
@Serializable
data class PersistedState(
    val version: Int = 2,
    val tasks: List<TaskItem> = emptyList(),
    val events: List<CalendarEvent> = emptyList(),
    val notes: List<NoteItem> = emptyList(),
    val taskLists: List<String> = InitialData.LISTS,
    val noteFolders: List<String> = InitialData.NOTE_FOLDERS,
    val settings: AppSettings = InitialData.SETTINGS,
    val decisions: DesignDecisions = InitialData.DECISIONS,
    val isDark: Boolean = false,
    val activeScreen: ScreenId = ScreenId.Home,
    val collapsedFolders: List<String> = emptyList(),
    val recentColors: List<String> = InitialData.RECENT_COLORS,
    /** Lookup chats (web: loadCachedLookupEntries; the last 30). */
    val lookupEntries: List<LookupEntry> = emptyList(),
    val lookupIncludeAgenda: Boolean = true,
)

fun UiState.toPersisted() = PersistedState(
    tasks = tasks,
    events = events,
    notes = notes,
    taskLists = taskLists,
    noteFolders = noteFolders,
    settings = settings,
    decisions = decisions,
    isDark = isDark,
    activeScreen = activeScreen,
    collapsedFolders = collapsedFolders.toList(),
    recentColors = recentColors,
    lookupEntries = lookupEntries,
    lookupIncludeAgenda = lookupIncludeAgenda,
)

/**
 * Every load → change → save of the snapshot goes through here, so the open app, background
 * Google sync and notification actions never overwrite each other. Once the app has loaded the
 * snapshot, changes go into the live app (queued until it's ready) instead of the file it will
 * later save over.
 */
object Snapshot {
    private val lock = Any()
    private var appOpen = false
    private var live: ((PersistedState) -> PersistedState) -> Unit = {}
    private var attached = false
    private val queued = ArrayList<(PersistedState) -> PersistedState>()

    fun openApp(store: AppStore): PersistedState? = synchronized(lock) { appOpen = true; store.load() }

    fun attach(apply: ((PersistedState) -> PersistedState) -> Unit) = synchronized(lock) {
        live = apply; attached = true
        queued.forEach(apply); queued.clear()
    }

    /** The app is going away: [finalSave] runs under the lock, then changes go to the file again. */
    fun closeApp(finalSave: () -> Unit) = synchronized(lock) {
        finalSave()
        appOpen = false; attached = false; live = {}
    }

    /** Returns the saved state when the file was changed; null when the change went to the open app (or there's no file). */
    fun update(store: AppStore, change: (PersistedState) -> PersistedState): PersistedState? = synchronized(lock) {
        when {
            attached -> { live(change); null }
            appOpen -> { queued += change; null }
            else -> store.load()?.let(change)?.also(store::save)
        }
    }
}

/** Atomic JSON file store in the app's private files directory. */
class AppStore(private val file: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false // like the web: absent optional fields, not nulls
        coerceInputValues = true
    }

    fun load(): PersistedState? = runCatching {
        if (!file.exists()) null else json.decodeFromString(PersistedState.serializer(), file.readText())
    }.getOrNull()

    /** Write to a temp file, then rename over the snapshot, so a crash never leaves half a file. */
    @Synchronized
    fun save(state: PersistedState) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(PersistedState.serializer(), state))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}

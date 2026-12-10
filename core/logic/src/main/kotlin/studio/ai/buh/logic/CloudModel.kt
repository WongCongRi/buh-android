package studio.ai.buh.logic

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import studio.ai.buh.model.AppSettings
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.DefaultHome
import studio.ai.buh.model.DesignDecisions
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.NavMode
import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.QuickCaptureMode
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.SubTask
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TaskReminder
import studio.ai.buh.model.TimeFormat
import studio.ai.buh.model.VisualStyle
import kotlin.math.roundToInt

/**
 * Firestore document shapes for buh. Cloud — port of src/services/cloudWorkspaceSync.ts and
 * cloudNotesSync.ts. Payloads are plain maps (Firestore-ready, minus server timestamps) and are
 * sanitised to the same limits firestore.rules enforces, so Android writes pass the web's rules.
 * Fingerprints are JSON strings of the sanitised payload without ownerId, as on the web.
 */
object CloudModel {
    // Blueprint-synchronized constants (firestore.rules)
    private val ID_PATTERN = Regex("^[a-zA-Z0-9_\\-]+$")
    private val ID_INVALID = Regex("[^a-zA-Z0-9_\\-]")
    private val HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")
    private const val MAX_ID_LEN = 128
    private const val MAX_TITLE_LEN = 300
    private const val MAX_FOLDER_LEN = 100
    private const val MAX_UPDATED_LABEL_LEN = 60
    private const val MAX_BLOCKS = 250
    private const val MAX_BLOCK_TEXT_LEN = 20000
    private const val MAX_FOLDERS = 50
    private const val MAX_TIME_LABEL_LEN = 40
    private const val MAX_DATE_KEY_LEN = 20
    private const val MAX_CATEGORY_LEN = 100
    private const val MAX_NOTES_LEN = 10000
    private const val MAX_SUBTASKS = 100
    private const val MAX_REMINDERS = 20
    private const val MAX_RECENT_COLORS = 12
    private const val MAX_LOCATION_LEN = 300
    private const val MAX_CLOCK_LEN = 10

    // ---- shared helpers --------------------------------------------------------------------

    fun sanitizeCloudId(raw: String, fallbackPrefix: String, nowMs: Long = System.currentTimeMillis()): String {
        val cleaned = raw.replace(ID_INVALID, "-").take(MAX_ID_LEN)
        if (cleaned.isNotEmpty() && ID_PATTERN.matches(cleaned)) return cleaned
        return "$fallbackPrefix-$nowMs".take(MAX_ID_LEN)
    }

    fun sanitizeFolders(folders: List<String>): List<String> {
        val unique = folders.map { it.trim().take(MAX_FOLDER_LEN) }.filter { it.isNotEmpty() }.distinct().take(MAX_FOLDERS)
        return unique.ifEmpty { listOf("Work") }
    }

    fun sanitizeCollapsedFolders(collapsed: Collection<String>, validFolders: List<String>): List<String> {
        val valid = validFolders.toSet()
        return collapsed.map { it.trim().take(MAX_FOLDER_LEN) }.filter { it.isNotEmpty() && it in valid }.distinct().take(MAX_FOLDERS)
    }

    private fun str(v: Any?): String? = v as? String
    private fun bool(v: Any?): Boolean = v as? Boolean ?: false
    private fun num(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() }
    private fun list(v: Any?): List<Any?> = v as? List<*> ?: emptyList()
    @Suppress("UNCHECKED_CAST")
    private fun map(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>

    /** JS Math.round (half up). */
    private fun jsRound(d: Double): Long = Math.round(d)

    // ---- recurrence / subtasks / reminders ---------------------------------------------------

    private fun frequencyId(f: RecurrenceFrequency) = f.name.lowercase()
    private fun frequencyOf(s: String?) = RecurrenceFrequency.entries.firstOrNull { it.name.lowercase() == s }

    /** sanitizeRecurrenceForCloud */
    fun sanitizeRecurrence(raw: RecurrenceRule?): RecurrenceRule? {
        raw ?: return null
        val interval = raw.interval.coerceIn(1, 365)
        val days = raw.daysOfWeek?.filter { it in 0..6 }?.distinct()?.sorted()?.take(7)?.takeIf { it.isNotEmpty() }
        val end = raw.endDateKey?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_DATE_KEY_LEN)
        return RecurrenceRule(raw.frequency, interval, days, end)
    }

    private fun recurrenceToMap(r: RecurrenceRule): Map<String, Any?> = linkedMapOf<String, Any?>(
        "frequency" to frequencyId(r.frequency),
        "interval" to r.interval,
    ).apply {
        r.daysOfWeek?.let { put("daysOfWeek", it) }
        r.endDateKey?.let { put("endDateKey", it) }
    }

    private fun recurrenceFromCloud(v: Any?): RecurrenceRule? {
        val m = map(v) ?: return null
        val freq = frequencyOf(str(m["frequency"])) ?: RecurrenceFrequency.Daily
        val interval = num(m["interval"])?.let { jsRound(it).toInt().coerceIn(1, 365) } ?: 1
        val days = list(m["daysOfWeek"]).mapNotNull { (it as? Number)?.toDouble() }
            .filter { it == Math.floor(it) && it in 0.0..6.0 }.map { it.toInt() }
        return sanitizeRecurrence(RecurrenceRule(freq, interval, days.ifEmpty { null }, str(m["endDateKey"])))
    }

    private fun subtaskClean(st: SubTask, idx: Int) = SubTask(
        id = sanitizeCloudId(st.id.ifEmpty { "st-${idx + 1}" }, "st-${idx + 1}"),
        title = st.title.take(MAX_TITLE_LEN),
        done = st.done,
    )

    private fun reminderClean(r: TaskReminder, idx: Int) = TaskReminder(
        id = sanitizeCloudId(r.id.ifEmpty { "rem-${idx + 1}" }, "rem-${idx + 1}"),
        mode = r.mode,
        offsetMinutes = r.offsetMinutes?.coerceIn(0, 525600),
        dateKey = r.dateKey?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_DATE_KEY_LEN),
        time24 = r.time24?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_CLOCK_LEN),
        firedAt = r.firedAt,
    )

    private fun reminderToMap(r: TaskReminder): Map<String, Any?> = linkedMapOf<String, Any?>(
        "id" to r.id,
        "mode" to if (r.mode == ReminderMode.Exact) "exact" else "relative",
    ).apply {
        r.offsetMinutes?.let { put("offsetMinutes", it) }
        r.dateKey?.let { put("dateKey", it) }
        r.time24?.let { put("time24", it) }
        r.firedAt?.let { put("firedAt", it) }
    }

    private fun reminderFromCloud(v: Any?, idx: Int): TaskReminder {
        val m = map(v) ?: emptyMap()
        return reminderClean(
            TaskReminder(
                id = str(m["id"]) ?: "",
                mode = if (str(m["mode"]) == "exact") ReminderMode.Exact else ReminderMode.Relative,
                offsetMinutes = num(m["offsetMinutes"])?.let { jsRound(it).toInt() },
                dateKey = str(m["dateKey"]),
                time24 = str(m["time24"]),
                firedAt = num(m["firedAt"])?.toLong(),
            ),
            idx,
        )
    }

    // ---- tasks -------------------------------------------------------------------------------

    /** sanitizeTaskPayload (without server timestamps). */
    fun taskPayload(task: TaskItem, ownerId: String): Map<String, Any?> {
        val category = task.category.trim().take(MAX_CATEGORY_LEN).ifEmpty { "Personal" }
        val m = linkedMapOf<String, Any?>(
            "id" to sanitizeCloudId(task.id, "t"),
            "ownerId" to ownerId,
            "title" to task.title.take(MAX_TITLE_LEN),
            "timeLabel" to task.timeLabel.take(MAX_TIME_LABEL_LEN),
            "dateKey" to task.dateKey.trim().take(MAX_DATE_KEY_LEN),
            "category" to category,
            "priority" to task.priority.name,
            "completed" to task.completed,
            "isInbox" to task.isInbox,
            "notes" to task.notes.take(MAX_NOTES_LEN),
            "subtasks" to task.subtasks.take(MAX_SUBTASKS).mapIndexed { i, s -> subtaskClean(s, i) }
                .map { linkedMapOf("id" to it.id, "title" to it.title, "done" to it.done) },
            "reminders" to task.reminders.orEmpty().take(MAX_REMINDERS).mapIndexed { i, r -> reminderToMap(reminderClean(r, i)) },
        )
        task.completedAt?.trim()?.takeIf { it.isNotEmpty() }?.let { m["completedAt"] = it.take(40) }
        sanitizeRecurrence(task.recurrence)?.let { m["recurrence"] = recurrenceToMap(it) }
        task.recurrenceSeriesId?.trim()?.takeIf { it.isNotEmpty() }?.let { m["recurrenceSeriesId"] = sanitizeCloudId(it, "series") }
        return m
    }

    fun fingerprintTask(task: TaskItem): String = toJson(taskPayload(task, "u") - "ownerId")

    /** mapCloudDocToTaskItem */
    fun taskFromCloud(data: Map<String, Any?>, docId: String): TaskItem? {
        val id = str(data["id"])?.takeIf { it.isNotBlank() } ?: docId
        if (id.isEmpty()) return null
        return TaskItem(
            id = id,
            title = str(data["title"]) ?: "",
            timeLabel = str(data["timeLabel"]) ?: NO_TIME_SET,
            dateKey = str(data["dateKey"]) ?: "",
            category = str(data["category"])?.trim()?.takeIf { it.isNotEmpty() } ?: "Personal",
            priority = TaskPriority.entries.firstOrNull { it.name == str(data["priority"]) } ?: TaskPriority.Normal,
            completed = bool(data["completed"]),
            completedAt = str(data["completedAt"])?.trim()?.takeIf { it.isNotEmpty() },
            isInbox = bool(data["isInbox"]),
            notes = str(data["notes"]) ?: "",
            subtasks = list(data["subtasks"]).mapIndexed { i, v ->
                val m = map(v) ?: emptyMap()
                subtaskClean(SubTask(str(m["id"]) ?: "", str(m["title"]) ?: "", bool(m["done"])), i)
            },
            reminders = list(data["reminders"]).mapIndexed { i, v -> reminderFromCloud(v, i) },
            recurrence = recurrenceFromCloud(data["recurrence"]),
            recurrenceSeriesId = str(data["recurrenceSeriesId"])?.trim()?.takeIf { it.isNotEmpty() },
            source = ItemSource.Local,
        )
    }

    // ---- schedule blocks ---------------------------------------------------------------------

    fun eventPayload(ev: CalendarEvent, ownerId: String): Map<String, Any?> {
        val m = linkedMapOf<String, Any?>(
            "id" to sanitizeCloudId(ev.id, "ev"),
            "ownerId" to ownerId,
            "title" to ev.title.take(MAX_TITLE_LEN),
            "dateKey" to ev.dateKey.trim().take(MAX_DATE_KEY_LEN),
            "startTime" to ev.startTime.trim().take(MAX_CLOCK_LEN),
            "endTime" to ev.endTime.trim().take(MAX_CLOCK_LEN),
            "durationMinutes" to ev.durationMinutes.coerceIn(1, 10080),
            "calendarName" to ev.calendarName.trim().take(MAX_CATEGORY_LEN).ifEmpty { "Work" },
        )
        ev.endDateKey?.trim()?.takeIf { it.isNotEmpty() }?.let { m["endDateKey"] = it.take(MAX_DATE_KEY_LEN) }
        ev.location?.trim()?.takeIf { it.isNotEmpty() }?.let { m["location"] = it.take(MAX_LOCATION_LEN) }
        ev.linkedTaskId?.trim()?.takeIf { it.isNotEmpty() }?.let { m["linkedTaskId"] = sanitizeCloudId(it, "t") }
        sanitizeRecurrence(ev.recurrence)?.let { m["recurrence"] = recurrenceToMap(it) }
        return m
    }

    fun fingerprintEvent(ev: CalendarEvent): String = toJson(eventPayload(ev, "u") - "ownerId")

    fun eventFromCloud(data: Map<String, Any?>, docId: String): CalendarEvent? {
        val id = str(data["id"])?.takeIf { it.isNotBlank() } ?: docId
        if (id.isEmpty()) return null
        return CalendarEvent(
            id = id,
            title = str(data["title"]) ?: "",
            dateKey = str(data["dateKey"]) ?: "",
            endDateKey = str(data["endDateKey"])?.trim()?.takeIf { it.isNotEmpty() },
            startTime = str(data["startTime"]) ?: "09:00",
            endTime = str(data["endTime"]) ?: "10:00",
            durationMinutes = num(data["durationMinutes"])?.let { jsRound(it).toInt().coerceIn(1, 10080) } ?: 60,
            calendarName = str(data["calendarName"])?.trim()?.takeIf { it.isNotEmpty() } ?: "Work",
            location = str(data["location"])?.trim()?.takeIf { it.isNotEmpty() },
            linkedTaskId = str(data["linkedTaskId"])?.trim()?.takeIf { it.isNotEmpty() },
            recurrence = recurrenceFromCloud(data["recurrence"]),
            source = ItemSource.Local,
        )
    }

    // ---- notes -------------------------------------------------------------------------------

    fun isNoteNonEmpty(note: NoteItem) = note.title.isNotBlank() || note.blocks.any { it.text.isNotBlank() }

    private fun blockClean(b: NoteBlock, i: Int): NoteBlock {
        val id = sanitizeCloudId(b.id.ifEmpty { "b-${i + 1}" }, "b-${i + 1}")
        val text = b.text.take(MAX_BLOCK_TEXT_LEN)
        return if (b.type == NoteBlockType.Checklist || b.checked != null) NoteBlock(id, b.type, text, b.checked ?: false)
        else NoteBlock(id, b.type, text)
    }

    private fun blockToMap(b: NoteBlock): Map<String, Any?> = linkedMapOf<String, Any?>(
        "id" to b.id, "type" to b.type.name.lowercase(), "text" to b.text,
    ).apply { b.checked?.let { put("checked", it) } }

    fun notePayload(note: NoteItem, ownerId: String, fallbackFolder: String): Map<String, Any?> {
        val m = linkedMapOf<String, Any?>(
            "id" to sanitizeCloudId(note.id, "n"),
            "ownerId" to ownerId,
            "title" to note.title.take(MAX_TITLE_LEN),
            "folder" to note.folder.ifEmpty { fallbackFolder.ifEmpty { "Work" } }.trim().take(MAX_FOLDER_LEN).ifEmpty { "Work" },
            "updatedAtLabel" to note.updatedAt.ifEmpty { "Edited just now" }.trim().take(MAX_UPDATED_LABEL_LEN).ifEmpty { "Edited just now" },
            "pinned" to note.pinned,
            "markdownEnabled" to (note.markdownEnabled == true),
            "blocks" to note.blocks.take(MAX_BLOCKS).mapIndexed { i, b -> blockToMap(blockClean(b, i)) },
        )
        note.sortOrder?.let { m["sortOrder"] = it }
        return m
    }

    fun fingerprintNote(note: NoteItem): String = toJson(notePayload(note, "u", "Work") - "ownerId")

    /**
     * A note from a cloud snapshot vs the copy here. The local copy is kept while it has changes that
     * haven't been sent ([pending], or it no longer matches [lastKnownFp], the last version uploaded or
     * received): a snapshot of an older write would otherwise undo the newest typing. Otherwise the cloud
     * copy wins, with paragraphs split one block per line joined back (one blank line stays one).
     */
    fun mergeIncomingNote(local: NoteItem?, cloud: NoteItem, lastKnownFp: String?, pending: Boolean): NoteItem {
        if (local != null && (pending || (lastKnownFp != null && fingerprintNote(local) != lastKnownFp))) return local
        val joined = DriveNotes.mergeAdjacentParagraphs(cloud.blocks)
        return if (joined.size == cloud.blocks.size) cloud else cloud.copy(blocks = joined)
    }

    fun noteFromCloud(data: Map<String, Any?>, docId: String): NoteItem? {
        val id = str(data["id"])?.takeIf { it.isNotBlank() } ?: docId
        if (id.isEmpty()) return null
        val raw = list(data["blocks"])
        val blocks = if (raw.isNotEmpty()) {
            raw.mapIndexed { i, v ->
                val m = map(v) ?: emptyMap()
                val type = NoteBlockType.entries.firstOrNull { it.name.lowercase() == str(m["type"]) } ?: NoteBlockType.Paragraph
                blockClean(NoteBlock(str(m["id"]) ?: "", type, str(m["text"]) ?: "", m["checked"] as? Boolean), i)
            }
        } else {
            listOf(NoteBlock("b-$id-1", NoteBlockType.Paragraph, ""))
        }
        return NoteItem(
            id = id,
            title = str(data["title"]) ?: "",
            folder = str(data["folder"])?.trim()?.takeIf { it.isNotEmpty() } ?: "Work",
            updatedAt = str(data["updatedAtLabel"])?.takeIf { it.isNotBlank() } ?: "Synced",
            pinned = bool(data["pinned"]),
            markdownEnabled = bool(data["markdownEnabled"]),
            sortOrder = num(data["sortOrder"])?.toInt(),
            blocks = blocks,
        )
    }

    /** sortCloudNoteRecords: by sortOrder (when present) ascending, then most recently updated first. */
    fun sortNotes(records: List<Pair<NoteItem, Long>>): List<NoteItem> =
        records.sortedWith { a, b ->
            val ao = a.first.sortOrder
            val bo = b.first.sortOrder
            when {
                ao != null && bo != null && ao != bo -> ao.compareTo(bo)
                (ao != null) != (bo != null) -> if (ao != null) -1 else 1
                else -> b.second.compareTo(a.second)
            }
        }.map { it.first }

    // ---- preferences -------------------------------------------------------------------------

    data class WorkspacePrefs(
        val taskLists: List<String>,
        val settings: AppSettings,
        val decisions: DesignDecisions,
        val recentColors: List<String>,
        val darkMode: Boolean,
    )

    private fun timeFormatId(f: TimeFormat?) = if (f == TimeFormat.H12) "12h" else "24h"

    /** sanitizeWorkspacePreferencesForCloud */
    fun sanitizeWorkspace(p: WorkspacePrefs): WorkspacePrefs {
        val s = p.settings
        return WorkspacePrefs(
            taskLists = sanitizeFolders(p.taskLists),
            settings = AppSettings(
                hingeAwareSplit = s.hingeAwareSplit,
                oneHandedCoverReach = s.oneHandedCoverReach,
                googleCalendarSync = s.googleCalendarSync,
                googleTasksSync = s.googleTasksSync,
                buhCloudSync = s.buhCloudSync != false,
                nlpQuickParse = s.nlpQuickParse,
                morningDigestTime = s.morningDigestTime.trim().take(20),
                taskRemindersEnabled = s.taskRemindersEnabled,
                reminderSound = s.reminderSound,
                completedTaskHistoryYears = (s.completedTaskHistoryYears ?: 0).coerceIn(0, 100),
                completedTaskHistoryMonths = (s.completedTaskHistoryMonths ?: 0).coerceIn(0, 11),
                timeFormat = if (s.timeFormat == TimeFormat.H12) TimeFormat.H12 else TimeFormat.H24,
            ),
            decisions = p.decisions.copy(
                accentColor = p.decisions.accentColor.trim().takeIf { HEX_COLOR.matches(it) }?.uppercase() ?: "#C7DFF1",
            ),
            recentColors = p.recentColors.map { it.trim().uppercase() }.filter { HEX_COLOR.matches(it) }.distinct().take(MAX_RECENT_COLORS),
            darkMode = p.darkMode,
        )
    }

    fun workspaceToMap(p: WorkspacePrefs): Map<String, Any?> {
        val w = sanitizeWorkspace(p)
        val s = w.settings
        return linkedMapOf(
            "taskLists" to w.taskLists,
            "settings" to linkedMapOf(
                "hingeAwareSplit" to s.hingeAwareSplit,
                "oneHandedCoverReach" to s.oneHandedCoverReach,
                "googleCalendarSync" to s.googleCalendarSync,
                "googleTasksSync" to s.googleTasksSync,
                "buhCloudSync" to (s.buhCloudSync != false),
                "nlpQuickParse" to s.nlpQuickParse,
                "morningDigestTime" to s.morningDigestTime,
                "taskRemindersEnabled" to s.taskRemindersEnabled,
                "reminderSound" to s.reminderSound,
                "completedTaskHistoryYears" to (s.completedTaskHistoryYears ?: 0),
                "completedTaskHistoryMonths" to (s.completedTaskHistoryMonths ?: 0),
                "timeFormat" to timeFormatId(s.timeFormat),
            ),
            "decisions" to linkedMapOf(
                "visualStyle" to w.decisions.visualStyle.name.lowercase(),
                "navMode" to w.decisions.navMode.name.lowercase(),
                "quickCapture" to w.decisions.quickCapture.name.lowercase(),
                "defaultHome" to w.decisions.defaultHome.name.lowercase(),
                "accentColor" to w.decisions.accentColor,
            ),
            "recentColors" to w.recentColors,
            "darkMode" to w.darkMode,
        )
    }

    fun fingerprintWorkspace(p: WorkspacePrefs): String = toJson(workspaceToMap(p))

    /** subscribeCloudWorkspacePreferences → normalized prefs. Missing settings fields fall back like JS Boolean(undefined). */
    fun workspaceFromCloud(data: Map<String, Any?>): WorkspacePrefs {
        val s = map(data["settings"]) ?: emptyMap()
        val d = map(data["decisions"]) ?: emptyMap()
        fun <T : Enum<T>> enumOf(values: Array<T>, v: Any?, fallback: T): T = values.firstOrNull { it.name.lowercase() == str(v) } ?: fallback
        return sanitizeWorkspace(
            WorkspacePrefs(
                taskLists = list(data["taskLists"]).mapNotNull { str(it) },
                settings = AppSettings(
                    hingeAwareSplit = bool(s["hingeAwareSplit"]),
                    oneHandedCoverReach = bool(s["oneHandedCoverReach"]),
                    googleCalendarSync = bool(s["googleCalendarSync"]),
                    googleTasksSync = bool(s["googleTasksSync"]),
                    buhCloudSync = s["buhCloudSync"] != false,
                    nlpQuickParse = bool(s["nlpQuickParse"]),
                    morningDigestTime = str(s["morningDigestTime"]) ?: "08:00 AM",
                    taskRemindersEnabled = bool(s["taskRemindersEnabled"]),
                    reminderSound = bool(s["reminderSound"]),
                    completedTaskHistoryYears = num(s["completedTaskHistoryYears"])?.let { jsRound(it).toInt() } ?: 0,
                    completedTaskHistoryMonths = num(s["completedTaskHistoryMonths"])?.let { jsRound(it).toInt() } ?: 0,
                    timeFormat = if (str(s["timeFormat"]) == "12h") TimeFormat.H12 else TimeFormat.H24,
                ),
                decisions = DesignDecisions(
                    visualStyle = enumOf(VisualStyle.entries.toTypedArray(), d["visualStyle"], VisualStyle.Minimal),
                    navMode = enumOf(NavMode.entries.toTypedArray(), d["navMode"], NavMode.Five),
                    quickCapture = enumOf(QuickCaptureMode.entries.toTypedArray(), d["quickCapture"], QuickCaptureMode.Fab),
                    defaultHome = enumOf(DefaultHome.entries.toTypedArray(), d["defaultHome"], DefaultHome.Dashboard),
                    accentColor = str(d["accentColor"]) ?: "#C7DFF1",
                ),
                recentColors = list(data["recentColors"]).mapNotNull { str(it) },
                darkMode = bool(data["darkMode"]),
            ),
        )
    }

    // ---- JSON for fingerprints ---------------------------------------------------------------

    private fun toJsonElement(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject(v.entries.associate { (k, value) -> k.toString() to toJsonElement(value) })
        is List<*> -> JsonArray(v.map { toJsonElement(it) })
        else -> JsonPrimitive(v.toString())
    }

    fun toJson(v: Any?): String = toJsonElement(v).toString()
}

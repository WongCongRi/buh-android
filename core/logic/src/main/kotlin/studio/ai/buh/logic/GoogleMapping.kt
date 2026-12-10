package studio.ai.buh.logic

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.FULL_DAY
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.SubTask
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TaskReminder
import studio.ai.buh.model.TimeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * Port of src/services/googleTasks.ts and src/services/googleCalendar.ts (the parts that don't
 * talk to the network): mapping Google Tasks / Calendar JSON to buh. items and back, including
 * the "⏰ Time / ↻ Repeat / 🔔 Notify" metadata lines the web app keeps in a Google Task's notes.
 */
object GoogleMapping {
    const val SCOPE_TASKS = "https://www.googleapis.com/auth/tasks"
    const val SCOPE_CALENDAR_EVENTS = "https://www.googleapis.com/auth/calendar.events"
    const val DEFAULT_LIST_ID = "@default"
    const val DEFAULT_LIST_TITLE = "My Tasks"
    const val OFFLINE_PREFIX = "offline-"

    @Serializable
    data class TaskList(val id: String, val title: String)

    /** A mapped Google Task plus whether its notes carried an explicit "🔔 Notify:" line. */
    data class RemoteTask(val task: TaskItem, val explicitReminders: Boolean)

    fun isOffline(id: String?): Boolean = id == null || id.startsWith(OFFLINE_PREFIX)

    // ---- JSON helpers ------------------------------------------------------------------------

    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.contentOrNull == "true"
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.strings(key: String): List<String>? =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    // ---- times -------------------------------------------------------------------------------

    private fun label12(h24: Int, minutes: Int) = TimeFormats.toStoredLabel(h24, minutes)

    private val DUE_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}")
    private val DUE_MIDNIGHT = Regex("T00:00:00(?:\\.000)?Z$", RegexOption.IGNORE_CASE)

    /** Google Tasks normally zeroes the due time to T00:00:00.000Z; only a non-midnight time is used. */
    fun extractTimeFromGoogleDue(due: String?, zone: ZoneId): String? {
        if (due.isNullOrEmpty()) return null
        if (DUE_MIDNIGHT.containsMatchIn(due.trim())) return null
        val t = parseInstant(due)?.atZone(zone) ?: return null
        return label12(t.hour, t.minute)
    }

    private fun parseInstant(raw: String): Instant? =
        runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()
            ?: runCatching { Instant.parse(raw) }.getOrNull()

    private val INLINE_12H = Regex(
        "(?:^|[\\s(@-])(?:at\\s+)?(1[0-2]|0?[1-9])(?::([0-5]\\d))?\\s*(am|pm)(?=$|[\\s).,!?-])",
        RegexOption.IGNORE_CASE,
    )
    private val INLINE_24H = Regex(
        "(?:^|[\\s(@-])(?:(?:at\\s+|@)([01]?\\d|2[0-3]):([0-5]\\d)|(0\\d|1[3-9]|2[0-3]):([0-5]\\d))(?=$|[\\s).,!?-])",
        RegexOption.IGNORE_CASE,
    )

    fun extractClockTimeFromText(text: String?): String? {
        if (text.isNullOrEmpty()) return null
        INLINE_12H.find(text)?.let { m ->
            var hours = m.groupValues[1].toInt()
            val minutes = m.groups[2]?.value?.toInt() ?: 0
            val mer = m.groupValues[3].uppercase()
            if (mer == "PM" && hours < 12) hours += 12
            if (mer == "AM" && hours == 12) hours = 0
            return label12(hours, minutes)
        }
        INLINE_24H.find(text)?.let { m ->
            val h = m.groups[1]?.value ?: m.groups[3]?.value
            val min = m.groups[2]?.value ?: m.groups[4]?.value
            if (h != null && min != null) return label12(h.toInt(), min.toInt())
        }
        return null
    }

    private val NORM_12H = Regex("^(\\d{1,2}):(\\d{2})\\s*(AM|PM)$", RegexOption.IGNORE_CASE)
    private val NORM_24H = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")

    /** normalizeParsedTimeLabel: "09:30 AM" | "Full" | null */
    fun normalizeParsedTimeLabel(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || s.equals(NO_TIME_SET, ignoreCase = true)) return null
        if (s.equals(FULL_DAY, ignoreCase = true)) return FULL_DAY
        NORM_12H.find(s)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            if (h in 1..12 && min in 0..59) {
                return "%02d:%02d %s".format(java.util.Locale.ROOT, h, min, m.groupValues[3].uppercase())
            }
        }
        NORM_24H.find(s)?.let { m -> return label12(m.groupValues[1].toInt(), m.groupValues[2].toInt()) }
        return null
    }

    // ---- reminders ---------------------------------------------------------------------------

    /**
     * buildDefaultGoogleTaskReminders: an "at time" reminder for open, dated (today or later) tasks that
     * have a time. A task with no time set gets none (it would count as 09:00 and alert straight away).
     */
    fun defaultReminders(
        id: String,
        googleTaskId: String?,
        completed: Boolean,
        isInbox: Boolean,
        dateKey: String,
        recurrence: RecurrenceRule?,
        reminders: List<TaskReminder>?,
        todayKey: String,
        timeLabel: String?,
    ): List<TaskReminder>? {
        if (reminders != null) return reminders
        if (completed) return null
        if (isInbox && recurrence == null) return null
        if (dateKey.isEmpty() || dateKey < todayKey) return null
        if (timeLabel == null || timeLabel == NO_TIME_SET || timeLabel.isBlank()) return null
        return listOf(TaskReminder(id = "gtask-due-${googleTaskId ?: id}", mode = ReminderMode.Relative, offsetMinutes = 0))
    }

    fun reminderToken(rem: TaskReminder): String? {
        if (rem.mode == ReminderMode.Exact) {
            val d = rem.dateKey
            val t = rem.time24
            if (d.isNullOrEmpty() || t.isNullOrEmpty()) return null
            return "$d $t"
        }
        val offset = maxOf(0, rem.offsetMinutes ?: 0)
        return when {
            offset <= 0 -> "At time"
            offset % 10080 == 0 -> "${offset / 10080}w before"
            offset % 1440 == 0 -> "${offset / 1440}d before"
            offset % 60 == 0 -> "${offset / 60}h before"
            else -> "${offset}m before"
        }
    }

    private val NONE_OFF = Regex("^(?:none|off)$", RegexOption.IGNORE_CASE)
    private val AT_TIME = Regex("^at\\s+time$", RegexOption.IGNORE_CASE)
    private val REL_TOKEN = Regex("^(\\d+)\\s*(m|h|d|w)\\s*before$", RegexOption.IGNORE_CASE)
    private val EXACT_TOKEN = Regex("^(\\d{4}-\\d{2}-\\d{2})\\s+([01]?\\d|2[0-3]):([0-5]\\d)$")
    private val ID_UNSAFE = Regex("[^a-zA-Z0-9_-]")

    fun parseRemindersLine(raw: String, googleTaskId: String?): List<TaskReminder>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (NONE_OFF.matches(trimmed)) return emptyList()
        val tokens = trimmed.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val prefix = (googleTaskId ?: "task").replace(ID_UNSAFE, "_").take(48)
        val seen = HashSet<String>()
        val parsed = mutableListOf<TaskReminder>()
        for (token in tokens) {
            if (AT_TIME.matches(token)) {
                if (seen.add("rel:0")) parsed += TaskReminder("gtask-due-$prefix", ReminderMode.Relative, offsetMinutes = 0)
                continue
            }
            val rel = REL_TOKEN.find(token)
            if (rel != null) {
                val amt = rel.groupValues[1].toLongOrNull() ?: 0L
                val mult = when (rel.groupValues[2].lowercase()) { "w" -> 10080L; "d" -> 1440L; "h" -> 60L; else -> 1L }
                val offset = (amt * mult).coerceIn(0L, 525600L).toInt()
                if (seen.add("rel:$offset")) parsed += TaskReminder("gtask-rem-$prefix-rel-$offset", ReminderMode.Relative, offsetMinutes = offset)
                continue
            }
            val exact = EXACT_TOKEN.find(token)
            if (exact != null) {
                val dateKey = exact.groupValues[1]
                val time24 = "${exact.groupValues[2].padStart(2, '0')}:${exact.groupValues[3]}"
                if (seen.add("exact:$dateKey:$time24")) {
                    parsed += TaskReminder(
                        "gtask-rem-$prefix-ex-${dateKey.replace("-", "")}-${time24.replace(":", "")}",
                        ReminderMode.Exact, dateKey = dateKey, time24 = time24,
                    )
                }
            }
        }
        return parsed.ifEmpty { null }
    }

    // ---- notes metadata ----------------------------------------------------------------------

    private val META_TIME = Regex("^(?:⏰\\s*)?(?:Due\\s+)?Time:\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val META_REPEAT = Regex("^(?:↻\\s*)?Repeat:\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val META_NOTIFY = Regex("^(?:🔔\\s*)?Notify:\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val RRULE_BRACKET = Regex("\\[(RRULE:[^\\]]+)]", RegexOption.IGNORE_CASE)

    data class NotesMeta(
        val cleanNotes: String,
        val timeLabel: String? = null,
        val recurrence: RecurrenceRule? = null,
        val reminders: List<TaskReminder>? = null,
    )

    fun extractMeta(rawNotes: String?, googleTaskId: String? = null): NotesMeta {
        if (rawNotes.isNullOrEmpty()) return NotesMeta("")
        var timeLabel: String? = null
        var recurrence: RecurrenceRule? = null
        var reminders: List<TaskReminder>? = null
        val kept = mutableListOf<String>()
        for (line in rawNotes.replace("\r\n", "\n").split("\n")) {
            val trimmed = line.trim()
            val timeMatch = META_TIME.find(trimmed)
            if (timeMatch != null) {
                val parsed = normalizeParsedTimeLabel(timeMatch.groupValues[1])
                if (parsed != null) {
                    timeLabel = parsed
                    continue
                }
            }
            val repeatMatch = META_REPEAT.find(trimmed)
            if (repeatMatch != null) {
                val bracket = RRULE_BRACKET.find(repeatMatch.groupValues[1])
                val rule = bracket?.let { Recurrence.parseGoogleRRule(listOf(it.groupValues[1])) }
                if (rule != null) {
                    recurrence = rule
                    continue
                }
            }
            val notifyMatch = META_NOTIFY.find(trimmed)
            if (notifyMatch != null) {
                val parsed = parseRemindersLine(notifyMatch.groupValues[1], googleTaskId)
                if (parsed != null) {
                    reminders = parsed
                    continue
                }
            }
            kept += line
        }
        return NotesMeta(kept.joinToString("\n").trim(), timeLabel, recurrence, reminders)
    }

    fun composeNotes(
        userNotes: String?,
        timeLabel: String?,
        recurrence: RecurrenceRule?,
        reminders: List<TaskReminder>?,
        timeFormat: TimeFormat,
    ): String {
        val clean = extractMeta(userNotes).cleanNotes
        val meta = mutableListOf<String>()
        val time = timeLabel?.let { normalizeParsedTimeLabel(it) }
        if (time != null && time != FULL_DAY) meta += "⏰ Time: ${TimeFormats.formatTimeDisplay(time, timeFormat)}"
        if (recurrence != null) {
            Recurrence.toGoogleRRule(recurrence)?.let { meta += "↻ Repeat: ${Recurrence.formatLabel(recurrence)} [$it]" }
        }
        if (reminders != null) {
            if (reminders.isNotEmpty()) {
                val tokens = reminders.mapNotNull { reminderToken(it) }.distinct()
                if (tokens.isNotEmpty()) meta += "🔔 Notify: ${tokens.joinToString(", ")}"
            } else {
                // Persist an explicit "no reminders" so background sync doesn't re-add the default.
                meta += "🔔 Notify: None"
            }
        }
        if (meta.isEmpty()) return clean
        if (clean.isEmpty()) return meta.joinToString("\n")
        return clean + "\n\n" + meta.joinToString("\n")
    }

    // ---- Google Tasks ------------------------------------------------------------------------

    /** mapSingleGoogleTask */
    fun mapTask(item: JsonObject, list: TaskList, subtasks: List<SubTask>, zone: ZoneId, todayKey: String): RemoteTask? {
        val gid = item.str("id") ?: return null
        if (item.bool("deleted")) return null
        val due = item.str("due")
        val hasDue = due != null && DUE_DATE.containsMatchIn(due)
        val meta = extractMeta(item.str("notes"), gid)
        val title = item.str("title")?.trim()?.ifEmpty { null } ?: "(Untitled task)"
        val inferredTime = meta.timeLabel
            ?: extractTimeFromGoogleDue(due, zone)
            ?: extractClockTimeFromText(title)
            ?: extractClockTimeFromText(meta.cleanNotes)
        val id = "gtask-${list.id}-$gid"
        val completed = item.str("status") == "completed"
        val isInbox = !hasDue && meta.recurrence == null
        val dateKey = when {
            hasDue -> due!!.substring(0, 10)
            meta.recurrence != null -> todayKey
            else -> ""
        }
        val reminders = meta.reminders
            ?: defaultReminders(id, gid, completed, isInbox, dateKey, meta.recurrence, null, todayKey, inferredTime)
        return RemoteTask(
            TaskItem(
                id = id,
                title = title,
                timeLabel = inferredTime ?: NO_TIME_SET,
                dateKey = dateKey,
                category = list.title,
                priority = TaskPriority.Normal,
                completed = completed,
                completedAt = if (completed) item.str("completed")?.ifEmpty { null } else null,
                isInbox = isInbox,
                notes = meta.cleanNotes,
                subtasks = subtasks,
                reminders = reminders,
                recurrence = meta.recurrence,
                source = ItemSource.Google,
                googleTaskId = gid,
                googleTaskListId = list.id,
                googleTaskListTitle = list.title,
            ),
            explicitReminders = meta.reminders != null,
        )
    }

    /** fetchGoogleTasks (one list): child items become read-only subtasks of their parent. */
    fun mapTaskList(items: List<JsonObject>, list: TaskList, zone: ZoneId, todayKey: String): List<RemoteTask> {
        val raw = items.filter { it.str("id") != null && !it.bool("deleted") }
        val children = LinkedHashMap<String, MutableList<SubTask>>()
        for (item in raw) {
            val parent = item.str("parent") ?: continue
            children.getOrPut(parent) { mutableListOf() } += SubTask(
                id = "gsub-${item.str("id")}",
                title = item.str("title")?.trim()?.ifEmpty { null } ?: "(Untitled subtask)",
                done = item.str("status") == "completed",
            )
        }
        return raw.filter { it.str("parent") == null }
            .mapNotNull { mapTask(it, list, children[it.str("id")].orEmpty(), zone, todayKey) }
    }

    /** Request body for create (POST) and update (PATCH) — createGoogleTask / updateGoogleTask. */
    fun taskBody(task: TaskItem, timeFormat: TimeFormat, forCreate: Boolean, nowIso: () -> String = { Instant.now().toString() }): JsonObject {
        val notes = composeNotes(task.notes, task.timeLabel, task.recurrence, task.reminders, timeFormat)
        val due = if (!task.isInbox && DateKeys.isValidKey(task.dateKey)) "${task.dateKey}T00:00:00.000Z" else null
        return buildJsonObject {
            put("title", task.title.trim().ifEmpty { "(Untitled task)" })
            if (!forCreate || notes.isNotEmpty()) put("notes", notes)
            put("status", if (task.completed) "completed" else "needsAction")
            if (task.completed) put("completed", task.completedAt?.ifEmpty { null } ?: nowIso())
            else if (!forCreate) put("completed", JsonNull)
            if (due != null) put("due", due) else if (!forCreate) put("due", JsonNull)
        }
    }

    /**
     * Everything that is written to Google for a task, independent of the display time format.
     * Two tasks with the same key need no update between them.
     */
    fun pushKey(task: TaskItem): String = listOf(
        task.title.trim(),
        extractMeta(task.notes).cleanNotes,
        normalizeParsedTimeLabel(task.timeLabel)?.takeIf { it != FULL_DAY } ?: "",
        task.recurrence?.let { Recurrence.toGoogleRRule(it) } ?: "",
        task.reminders?.let { list -> if (list.isEmpty()) "none" else list.mapNotNull { reminderToken(it) }.distinct().joinToString(",") } ?: "-",
        task.completed.toString(),
        if (!task.isInbox && DateKeys.isValidKey(task.dateKey)) task.dateKey else "",
        task.category.trim().lowercase(),
    ).joinToString("\u0001")

    private fun reminderSemantic(r: TaskReminder) =
        if (r.mode == ReminderMode.Exact) "exact:${r.dateKey}:${r.time24}" else "rel:${r.offsetMinutes ?: 0}"

    /**
     * Merge a freshly fetched Google Task into the copy on this device when there is no unsynced
     * local edit (web: syncGoogleTasksList). Local-only details (priority, a time Google doesn't
     * carry, reminder firing state) are kept; relative reminders re-arm when the schedule moved.
     */
    fun refreshFromRemote(prev: TaskItem, incoming: RemoteTask, newReminderId: () -> String = { Ids.reminderId() }): TaskItem {
        val inc = incoming.task
        val prevBySemantic = prev.reminders.orEmpty().associateBy { reminderSemantic(it) }
        var reminders = if (incoming.explicitReminders) {
            inc.reminders?.map { r -> prevBySemantic[reminderSemantic(r)] ?: r }
        } else {
            prev.reminders ?: inc.reminders
        }
        val timeLabel = when {
            inc.timeLabel != NO_TIME_SET -> inc.timeLabel
            prev.timeLabel != NO_TIME_SET -> prev.timeLabel
            else -> inc.timeLabel
        }
        val scheduleChanged = prev.dateKey != inc.dateKey || prev.timeLabel != timeLabel || prev.isInbox != inc.isInbox
        if (scheduleChanged) {
            reminders = reminders?.map { r ->
                if (r.mode == ReminderMode.Relative && r.firedAt != null) r.copy(id = newReminderId(), firedAt = null) else r
            }
        }
        return inc.copy(
            id = prev.id,
            reminders = reminders,
            recurrence = inc.recurrence ?: prev.recurrence,
            recurrenceSeriesId = prev.recurrenceSeriesId ?: inc.recurrenceSeriesId,
            timeLabel = timeLabel,
            priority = if (prev.priority != TaskPriority.Normal) prev.priority else inc.priority,
        )
    }

    // ---- Google Calendar ---------------------------------------------------------------------

    private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

    /** mapGoogleEventToLocal (times are shown in the phone's time zone). */
    fun mapEvent(item: JsonObject, zone: ZoneId): CalendarEvent? {
        val gid = item.str("id") ?: return null
        if (item.str("status") == "cancelled") return null
        if (item.obj("extendedProperties")?.obj("private")?.str("buhReminderSync") == "1") return null
        val start = item.obj("start")
        val end = item.obj("end")
        val startDateTime = start?.str("dateTime")
        val startDate = start?.str("date")
        if (startDateTime == null && startDate == null) return null

        var dateKey: String
        var endDateKey: String? = null
        var startTime = "09:00"
        var endTime = "10:00"
        var duration = 60
        var startClock = LocalTime.MIDNIGHT

        if (startDateTime != null) {
            val s = parseInstant(startDateTime)?.atZone(zone) ?: return null
            dateKey = DateKeys.toKey(s.toLocalDate())
            startTime = s.format(HHMM)
            startClock = s.toLocalTime()
            end?.str("dateTime")?.let { parseInstant(it) }?.atZone(zone)?.let { e ->
                endTime = e.format(HHMM)
                val endKey = DateKeys.toKey(e.toLocalDate())
                if (endKey != dateKey) endDateKey = endKey
                duration = maxOf(15, ((e.toInstant().toEpochMilli() - s.toInstant().toEpochMilli()) / 60_000.0).roundToInt())
            }
        } else {
            dateKey = startDate!!.take(10)
            end?.str("date")?.take(10)?.let { raw ->
                // all-day end.date is exclusive
                val inclusive = runCatching { LocalDate.parse(raw).minusDays(1) }.getOrNull()
                val key = inclusive?.let { DateKeys.toKey(it) }
                if (key != null && key > dateKey) endDateKey = key
            }
            startTime = FULL_DAY
            endTime = FULL_DAY
        }

        return CalendarEvent(
            id = "gcal-$gid",
            title = item.str("summary")?.trim()?.ifEmpty { null } ?: "(Untitled event)",
            dateKey = dateKey,
            endDateKey = endDateKey,
            startTime = startTime,
            endTime = endTime,
            durationMinutes = duration,
            calendarName = "Google Calendar",
            location = item.str("location")?.trim()?.ifEmpty { null },
            recurrence = Recurrence.parseGoogleRRule(item.strings("recurrence"), zone, startClock),
            recurringEventId = item.str("recurringEventId"),
            source = ItemSource.Google,
            googleEventId = gid,
            htmlLink = item.str("htmlLink"),
        )
    }

    private fun parseHm(raw: String): LocalTime? =
        TimeFormats.parseTo24hParts(raw)?.let { LocalTime.of(it.hours, it.minutes) }

    /** createGoogleCalendarEvent payload. All-day ("Full") blocks become all-day events. */
    fun eventBody(ev: CalendarEvent, zone: ZoneId): JsonObject {
        val startDate = runCatching { LocalDate.parse(ev.dateKey) }.getOrElse { LocalDate.now(zone) }
        val endDate = ev.endDateKey?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: startDate
        val st = parseHm(ev.startTime)
        val allDay = ev.startTime == FULL_DAY || st == null
        val rrule = ev.recurrence?.let { Recurrence.toGoogleRRule(it, zone, allDay) }
        return buildJsonObject {
            put("summary", ev.title)
            ev.location?.let { put("location", it) }
            put("description", if (ev.calendarName.isNotEmpty()) "Created from buh. (${ev.calendarName})" else "Created from buh.")
            if (allDay || st == null) {
                put("start", buildJsonObject { put("date", DateKeys.toKey(startDate)) })
                put("end", buildJsonObject { put("date", DateKeys.toKey(maxOf(endDate, startDate).plusDays(1))) })
            } else {
                val startDt: ZonedDateTime = LocalDateTime.of(startDate, st).atZone(zone)
                var endDt: ZonedDateTime = parseHm(ev.endTime)?.let { LocalDateTime.of(endDate, it).atZone(zone) }
                    ?: startDt.plusMinutes(ev.durationMinutes.coerceAtLeast(15).toLong())
                // 23:00–01:00 on one day runs overnight; anything else that doesn't end after it starts gets an hour.
                if (endDt.isBefore(startDt) && ev.endDateKey == null) endDt = endDt.plusDays(1)
                if (!endDt.isAfter(startDt)) endDt = startDt.plusHours(1)
                val fmt = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                put("start", buildJsonObject { put("dateTime", startDt.toOffsetDateTime().format(fmt)); put("timeZone", zone.id) })
                put("end", buildJsonObject { put("dateTime", endDt.toOffsetDateTime().format(fmt)); put("timeZone", zone.id) })
            }
            if (rrule != null) put("recurrence", buildJsonArray { add(JsonPrimitive(rrule)) })
        }
    }

    fun items(page: JsonObject?): List<JsonObject> =
        (page?.get("items") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    fun nextPageToken(page: JsonObject?): String? = page?.str("nextPageToken")

    fun taskLists(page: JsonObject?): List<TaskList> = items(page).mapNotNull { l ->
        val id = l.str("id") ?: return@mapNotNull null
        TaskList(id, l.str("title")?.trim()?.ifEmpty { null } ?: DEFAULT_LIST_TITLE)
    }
}

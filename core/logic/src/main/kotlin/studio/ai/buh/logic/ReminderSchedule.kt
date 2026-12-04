package studio.ai.buh.logic

import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskReminder
import studio.ai.buh.model.TimeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Reminder scheduling rules from src/utils/taskReminders.ts and the reminder handlers in App.tsx:
 * computeReminderTriggerMs, formatTaskReminderBody, isReminderBlockedByFired,
 * buildScheduledPushPayloadReminders, createSnoozedReminder, handleSnoozeReminder and
 * handleCompleteFromReminderAlert. Pure functions; the Android alarm layer calls these.
 */
object ReminderSchedule {
    const val MAX_SCHEDULED = 100
    const val SNOOZE_MINUTES = 10
    const val FIRED_KEY_TTL_MS = 48L * 60 * 60 * 1000

    data class Scheduled(
        val taskId: String,
        val reminderId: String,
        val triggerAtMs: Long,
        val title: String,
        val body: String,
        val category: String,
        val tag: String,
    ) {
        val timedKey get() = timedKey(taskId, reminderId, triggerAtMs)
        val pairKey get() = pairKey(taskId, reminderId)
    }

    fun tag(taskId: String, reminderId: String) = "buh-reminder-$taskId-$reminderId"
    fun pairKey(taskId: String, reminderId: String) = "$taskId:$reminderId"
    fun timedKey(taskId: String, reminderId: String, triggerAtMs: Long) =
        "$taskId:$reminderId:${Math.round(triggerAtMs / 1000.0)}"

    /** JS `new Date(y, m - 1, d, hh, mm)` including overflow normalisation; DST gaps shift forward like JS. */
    private fun localMs(y: Int, m: Int, d: Int, hh: Int, mm: Int, zone: ZoneId): Long {
        val dt: LocalDateTime = LocalDate.of(y, 1, 1)
            .plusMonths((m - 1).toLong())
            .plusDays((d - 1).toLong())
            .atStartOfDay()
            .plusHours(hh.toLong())
            .plusMinutes(mm.toLong())
        return dt.atZone(zone).toInstant().toEpochMilli()
    }

    private val M12 = Regex("^(\\d{1,2}):(\\d{2})\\s*(AM|PM)$", RegexOption.IGNORE_CASE)
    private val M24 = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")

    /** parseTimeLabelTo24h — note: unlike TimeFormats, the 12h hour is not range-checked (same as the TS). */
    fun parseTimeLabelTo24h(label: String): Pair<Int, Int>? {
        M12.find(label)?.let { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            val mer = m.groupValues[3].uppercase()
            if (mer == "PM" && h < 12) h += 12
            if (mer == "AM" && h == 12) h = 0
            return h to min
        }
        M24.find(label)?.let { m -> return m.groupValues[1].toInt() to m.groupValues[2].toInt() }
        return null
    }

    /** JS Number(): "" -> 0, non-numeric -> NaN (null here). */
    private fun jsNumber(s: String?): Int? = if (s.isNullOrEmpty()) 0 else s.trim().toIntOrNull()

    /** computeReminderTriggerMs */
    fun triggerMs(task: TaskItem, rem: TaskReminder, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (rem.mode == ReminderMode.Exact) {
            val dateKey = rem.dateKey
            val time24 = rem.time24
            if (dateKey.isNullOrEmpty() || time24.isNullOrEmpty()) return null
            val dp = dateKey.split("-")
            val tp = time24.split(":")
            val y = jsNumber(dp.getOrNull(0)) ?: return null
            val m = jsNumber(dp.getOrNull(1)) ?: return null
            val d = jsNumber(dp.getOrNull(2)) ?: return null
            val hh = jsNumber(tp.getOrNull(0)) ?: return null
            val mm = jsNumber(tp.getOrNull(1)) ?: return null
            if (y == 0 || m == 0 || d == 0) return null
            return localMs(y, m, d, hh, mm, zone)
        }
        // parseTaskScheduledDate: Inbox tasks have no schedule; untimed tasks count as 09:00 local.
        if (task.isInbox) return null
        // The automatic Google "at time" reminder means nothing on a task with no time (older data).
        if (rem.id.startsWith("gtask-due-") && task.timeLabel == NO_TIME_SET) return null
        val dp = task.dateKey.split("-")
        val y = jsNumber(dp.getOrNull(0)) ?: return null
        val m = jsNumber(dp.getOrNull(1)) ?: return null
        val d = jsNumber(dp.getOrNull(2)) ?: return null
        if (y == 0 || m == 0 || d == 0) return null
        val (hh, mm) = parseTimeLabelTo24h(task.timeLabel) ?: (9 to 0)
        val scheduled = localMs(y, m, d, hh, mm, zone)
        return scheduled - (rem.offsetMinutes ?: 0) * 60_000L
    }

    /** formatTaskReminderBody */
    fun body(task: TaskItem, rem: TaskReminder, timeFormat: TimeFormat, today: LocalDate): String {
        val label = ReminderLabels.label(rem, timeFormat, today)
        val first = if (rem.mode == ReminderMode.Relative) {
            label + if (task.timeLabel != NO_TIME_SET) " · ${TimeFormats.formatTimeDisplay(task.timeLabel, timeFormat)}" else ""
        } else {
            "Scheduled reminder · $label"
        }
        return listOf(first, task.category).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** isReminderBlockedByFired */
    fun isBlocked(fired: Map<String, Long>, taskId: String, reminderId: String, triggerAtMs: Long): Boolean {
        if (fired.containsKey(timedKey(taskId, reminderId, triggerAtMs))) return true
        val pairTs = fired[pairKey(taskId, reminderId)]
        return pairTs != null && triggerAtMs <= pairTs
    }

    /** buildScheduledPushPayloadReminders: future, unfired, unblocked reminders, soonest first, capped at 100. */
    fun upcoming(
        tasks: List<TaskItem>,
        nowMs: Long,
        fired: Map<String, Long>,
        timeFormat: TimeFormat,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Scheduled> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val out = mutableListOf<Scheduled>()
        for (task in tasks) {
            val reminders = task.reminders
            if (task.completed || reminders.isNullOrEmpty()) continue
            for (rem in reminders) {
                if (rem.firedAt != null) continue
                val trigger = triggerMs(task, rem, zone) ?: continue
                if (trigger <= nowMs) continue
                if (isBlocked(fired, task.id, rem.id, trigger)) continue
                out += Scheduled(
                    taskId = task.id,
                    reminderId = rem.id,
                    triggerAtMs = trigger,
                    title = task.title.ifEmpty { "Task reminder" },
                    body = body(task, rem, timeFormat, today),
                    category = task.category,
                    tag = tag(task.id, rem.id),
                )
            }
        }
        return out.sortedBy { it.triggerAtMs }.take(MAX_SCHEDULED)
    }

    /** Fired keys older than 48h are dropped. */
    fun pruneFired(fired: Map<String, Long>, nowMs: Long): Map<String, Long> =
        fired.filterValues { nowMs - it < FIRED_KEY_TTL_MS }

    /** createSnoozedReminder: an exact reminder at now + minutes (local date/time). */
    fun snoozedReminder(nowMs: Long, minutes: Int = SNOOZE_MINUTES, zone: ZoneId = ZoneId.systemDefault(), id: String = Ids.reminderId(nowMs)): TaskReminder {
        val t = Instant.ofEpochMilli(nowMs + minutes * 60_000L).atZone(zone)
        return TaskReminder(
            id = id,
            mode = ReminderMode.Exact,
            dateKey = DateKeys.toKey(t.toLocalDate()),
            time24 = "%02d:%02d".format(java.util.Locale.ROOT, t.hour, t.minute),
        )
    }

    /** A reminder fired: stamp firedAt (keeps an existing stamp). */
    fun markFired(tasks: List<TaskItem>, taskId: String, reminderId: String, nowMs: Long): List<TaskItem> =
        tasks.map { t ->
            if (t.id != taskId) t
            else t.copy(reminders = t.reminders?.map { r -> if (r.id == reminderId) r.copy(firedAt = r.firedAt ?: nowMs) else r })
        }

    /** handleSnoozeReminder: mark the fired reminder and append an exact reminder 10 minutes out. */
    fun snooze(tasks: List<TaskItem>, taskId: String, reminderId: String?, nowMs: Long, snoozed: TaskReminder): List<TaskItem> =
        tasks.map { t ->
            if (t.id != taskId) {
                t
            } else {
                val existing = t.reminders.orEmpty().map { r ->
                    if (reminderId != null && r.id == reminderId) r.copy(firedAt = r.firedAt ?: nowMs) else r
                }
                t.copy(reminders = existing + snoozed)
            }
        }

    data class DoneResult(val tasks: List<TaskItem>, val title: String?, val next: TaskItem?)

    /**
     * handleCompleteFromReminderAlert: complete the task, stamp all its reminders, and create the next
     * occurrence of a repeating task unless an equivalent open task already exists on that date.
     */
    fun done(tasks: List<TaskItem>, taskId: String, nowMs: Long, nowIso: String): DoneResult {
        val match = tasks.firstOrNull { it.id == taskId } ?: return DoneResult(tasks, null, null)
        val nextOcc = if (!match.completed && match.recurrence != null) Recurrence.buildNextRecurringTaskInstance(match) else null
        val updated = tasks.map { t ->
            if (t.id != taskId) t
            else t.copy(
                completed = true,
                completedAt = t.completedAt ?: nowIso,
                reminders = t.reminders?.map { r -> r.copy(firedAt = r.firedAt ?: nowMs) },
            )
        }
        if (nextOcc != null) {
            val seriesId = nextOcc.recurrenceSeriesId
            val duplicate = updated.any { t ->
                !t.completed && t.dateKey == nextOcc.dateKey && (
                    (seriesId != null && (t.recurrenceSeriesId == seriesId || t.id == seriesId)) ||
                        (t.title.trim().lowercase() == nextOcc.title.trim().lowercase() && t.category == nextOcc.category)
                    )
            }
            if (!duplicate) return DoneResult(listOf(nextOcc) + updated, if (match.completed) null else match.title, nextOcc)
        }
        return DoneResult(updated, if (match.completed) null else match.title, null)
    }
}

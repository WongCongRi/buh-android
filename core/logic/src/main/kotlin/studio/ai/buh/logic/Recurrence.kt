package studio.ai.buh.logic

import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.TaskItem
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Port of src/utils/recurrence.ts. Quirks are intentional and must be kept:
 *  - task next-occurrence steps from the *due date* and drifts at month ends
 *    (Jan 31 -> Feb 28 -> Mar 28), while event occurrence is anchored (no drift);
 *  - RRULE import ignores COUNT/BYMONTHDAY and reads BYDAY by its last two chars.
 */
object Recurrence {
    enum class Preset(val id: String, val label: String) {
        None("none", "Off"),
        Daily("daily", "Daily"),
        Weekdays("weekdays", "Weekdays"),
        Weekly("weekly", "Weekly"),
        Monthly("monthly", "Monthly"),
        Yearly("yearly", "Yearly"),
    }

    /** RECURRENCE_PRESETS order */
    val PRESETS: List<Preset> = Preset.entries.toList()

    data class WeekdayButton(val day: Int, val short: String, val letter: String)

    val WEEKDAY_BUTTONS = listOf(
        WeekdayButton(1, "Mon", "M"),
        WeekdayButton(2, "Tue", "T"),
        WeekdayButton(3, "Wed", "W"),
        WeekdayButton(4, "Thu", "T"),
        WeekdayButton(5, "Fri", "F"),
        WeekdayButton(6, "Sat", "S"),
        WeekdayButton(0, "Sun", "S"),
    )

    private val RRULE_BYDAY = listOf("SU", "MO", "TU", "WE", "TH", "FR", "SA")
    private val TINY_WEEKDAYS = listOf("Su", "M", "Tu", "W", "Th", "F", "Sa")

    private fun sanitizeDaysOfWeek(days: List<Int>?): List<Int>? {
        if (days.isNullOrEmpty()) return null
        val unique = days.filter { it in 0..6 }.distinct()
        if (unique.isEmpty()) return null
        return unique.sortedBy { (it + 6) % 7 }
    }

    fun normalize(rule: RecurrenceRule?): RecurrenceRule? {
        if (rule == null) return null
        val interval = rule.interval.coerceIn(1, 365)
        val days = if (rule.frequency == RecurrenceFrequency.Weekly) sanitizeDaysOfWeek(rule.daysOfWeek) else null
        val end = rule.endDateKey?.takeIf { DateKeys.isValidKey(it) }
        return RecurrenceRule(rule.frequency, interval, days, end)
    }

    /** Returns a Preset, or null meaning 'custom'. */
    fun presetForRule(rule: RecurrenceRule?): Preset? {
        if (rule == null) return Preset.None
        if (rule.interval != 1 || rule.endDateKey != null) return null
        return when (rule.frequency) {
            RecurrenceFrequency.Daily -> Preset.Daily
            RecurrenceFrequency.Monthly -> Preset.Monthly
            RecurrenceFrequency.Yearly -> Preset.Yearly
            RecurrenceFrequency.Weekly -> {
                val days = sanitizeDaysOfWeek(rule.daysOfWeek)
                when {
                    days.isNullOrEmpty() -> Preset.Weekly
                    days.size == 5 && listOf(1, 2, 3, 4, 5).all { it in days } -> Preset.Weekdays
                    days.size == 1 -> Preset.Weekly
                    else -> null
                }
            }
        }
    }

    fun ruleFromPreset(preset: Preset, anchorDateKey: String?, today: LocalDate = DateKeys.today()): RecurrenceRule? =
        when (preset) {
            Preset.None -> null
            Preset.Daily -> RecurrenceRule(RecurrenceFrequency.Daily, 1)
            Preset.Weekdays -> RecurrenceRule(RecurrenceFrequency.Weekly, 1, listOf(1, 2, 3, 4, 5))
            Preset.Weekly -> {
                // JS: `anchorDateKey ? ... : undefined` — an empty string counts as absent.
                val dow = anchorDateKey?.takeIf { it.isNotEmpty() }?.let { DateKeys.jsDay(DateKeys.parse(it, today)) }
                RecurrenceRule(RecurrenceFrequency.Weekly, 1, dow?.let { listOf(it) })
            }
            Preset.Monthly -> RecurrenceRule(RecurrenceFrequency.Monthly, 1)
            Preset.Yearly -> RecurrenceRule(RecurrenceFrequency.Yearly, 1)
        }

    fun nextOccurrenceDateKey(currentDateKey: String, rawRule: RecurrenceRule, today: LocalDate = DateKeys.today()): String? {
        val rule = normalize(rawRule) ?: return null
        val dt = DateKeys.parse(currentDateKey, today)

        val nextKey: String = when (rule.frequency) {
            RecurrenceFrequency.Daily -> DateKeys.addDays(currentDateKey, rule.interval, today)
            RecurrenceFrequency.Weekly -> {
                val days = rule.daysOfWeek
                if (!days.isNullOrEmpty()) {
                    val curMonOffset = (DateKeys.jsDay(dt) + 6) % 7
                    val mondayKey = DateKeys.mondayKey(currentDateKey, today)
                    val later = days.firstOrNull { (it + 6) % 7 > curMonOffset }
                    if (later != null) {
                        DateKeys.addDays(mondayKey, (later + 6) % 7, today)
                    } else {
                        val nextWeekMonday = DateKeys.addDays(mondayKey, rule.interval * 7, today)
                        DateKeys.addDays(nextWeekMonday, (days[0] + 6) % 7, today)
                    }
                } else {
                    DateKeys.addDays(currentDateKey, rule.interval * 7, today)
                }
            }
            RecurrenceFrequency.Monthly -> {
                val totalMonths = dt.year * 12 + (dt.monthValue - 1) + rule.interval
                val targetYear = Math.floorDiv(totalMonths, 12)
                val targetMonth0 = Math.floorMod(totalMonths, 12)
                val targetDay = minOf(dt.dayOfMonth, DateKeys.daysInMonth(targetYear, targetMonth0 + 1))
                DateKeys.toKey(LocalDate.of(targetYear, targetMonth0 + 1, targetDay))
            }
            RecurrenceFrequency.Yearly -> {
                val targetYear = dt.year + rule.interval
                val targetDay = minOf(dt.dayOfMonth, DateKeys.daysInMonth(targetYear, dt.monthValue))
                DateKeys.toKey(LocalDate.of(targetYear, dt.monthValue, targetDay))
            }
        }

        val end = rule.endDateKey
        if (end != null && nextKey > end) return null
        return nextKey
    }

    fun occursOnDate(anchorDateKey: String, rawRule: RecurrenceRule?, targetDateKey: String, today: LocalDate = DateKeys.today()): Boolean {
        val rule = normalize(rawRule) ?: return anchorDateKey == targetDateKey
        if (targetDateKey < anchorDateKey) return false
        val end = rule.endDateKey
        if (end != null && targetDateKey > end) return false

        val anchor = DateKeys.parse(anchorDateKey, today)
        val target = DateKeys.parse(targetDateKey, today)

        return when (rule.frequency) {
            RecurrenceFrequency.Daily -> {
                val diff = DateKeys.diffDays(anchorDateKey, targetDateKey, today)
                diff >= 0 && diff % rule.interval == 0
            }
            RecurrenceFrequency.Weekly -> {
                val weeksDiff = DateKeys.diffDays(
                    DateKeys.mondayKey(anchorDateKey, today),
                    DateKeys.mondayKey(targetDateKey, today),
                    today,
                ) / 7
                if (weeksDiff < 0 || weeksDiff % rule.interval != 0) {
                    false
                } else {
                    val active = rule.daysOfWeek?.takeIf { it.isNotEmpty() } ?: listOf(DateKeys.jsDay(anchor))
                    DateKeys.jsDay(target) in active
                }
            }
            RecurrenceFrequency.Monthly -> {
                val monthsDiff = (target.year - anchor.year) * 12 + (target.monthValue - anchor.monthValue)
                if (monthsDiff < 0 || monthsDiff % rule.interval != 0) {
                    false
                } else {
                    target.dayOfMonth == minOf(anchor.dayOfMonth, target.lengthOfMonth())
                }
            }
            RecurrenceFrequency.Yearly -> {
                val yearsDiff = target.year - anchor.year
                if (yearsDiff < 0 || yearsDiff % rule.interval != 0) false
                else if (target.monthValue != anchor.monthValue) false
                else target.dayOfMonth == minOf(anchor.dayOfMonth, target.lengthOfMonth())
            }
        }
    }

    private fun eventSpanDays(ev: CalendarEvent, today: LocalDate): Int {
        val end = ev.endDateKey
        return if (end != null && end > ev.dateKey) minOf(60, DateKeys.diffDays(ev.dateKey, end, today)) else 0
    }

    fun eventOccursOnDate(ev: CalendarEvent, targetDateKey: String, today: LocalDate = DateKeys.today()): Boolean {
        if (ev.recurrence == null) {
            val endKey = ev.endDateKey?.takeIf { it >= ev.dateKey } ?: ev.dateKey
            return ev.dateKey <= targetDateKey && endKey >= targetDateKey
        }
        val span = eventSpanDays(ev, today)
        for (offset in 0..span) {
            val candidate = if (offset == 0) targetDateKey else DateKeys.addDays(targetDateKey, -offset, today)
            if (occursOnDate(ev.dateKey, ev.recurrence, candidate, today)) return true
        }
        return false
    }

    fun materializeEventForDate(ev: CalendarEvent, targetDateKey: String, today: LocalDate = DateKeys.today()): CalendarEvent {
        if (ev.recurrence == null) return ev
        val span = eventSpanDays(ev, today)
        for (offset in 0..span) {
            val candidate = if (offset == 0) targetDateKey else DateKeys.addDays(targetDateKey, -offset, today)
            if (occursOnDate(ev.dateKey, ev.recurrence, candidate, today)) {
                return ev.copy(
                    dateKey = candidate,
                    endDateKey = if (span > 0) DateKeys.addDays(candidate, span, today) else null,
                )
            }
        }
        return ev
    }

    fun formatLabel(rawRule: RecurrenceRule?, compact: Boolean = false, today: LocalDate = DateKeys.today()): String {
        val rule = normalize(rawRule) ?: return "Does not repeat"
        val n = rule.interval
        val base: String = when (rule.frequency) {
            RecurrenceFrequency.Daily ->
                if (compact) "${n}d" else if (n == 1) "Daily" else "Every $n days"
            RecurrenceFrequency.Weekly -> {
                val days = rule.daysOfWeek
                val isWeekdays = n == 1 && days != null && days.size == 5 && listOf(1, 2, 3, 4, 5).all { it in days }
                val isWeekends = n == 1 && days != null && days.size == 2 && 0 in days && 6 in days
                when {
                    isWeekdays -> if (compact) "M-F" else "Weekdays"
                    isWeekends -> if (compact) "Wknd" else "Weekends"
                    days != null && days.size > 1 -> {
                        val list = if (compact) days.joinToString("/") { TINY_WEEKDAYS[it] }
                        else days.joinToString(", ") { DateKeys.SHORT_WEEKDAYS[it] }
                        if (n == 1) {
                            if (compact) list else "Weekly ($list)"
                        } else {
                            if (compact) "${n}w $list" else "Every ${n}w ($list)"
                        }
                    }
                    n == 1 -> if (compact) "1w" else "Weekly"
                    else -> if (compact) "${n}w" else "Every $n weeks"
                }
            }
            RecurrenceFrequency.Monthly -> if (compact) "${n}m" else if (n == 1) "Monthly" else "Every $n months"
            RecurrenceFrequency.Yearly -> if (compact) "${n}y" else if (n == 1) "Yearly" else "Every $n years"
        }
        val end = rule.endDateKey
        if (!compact && end != null) {
            val endDt = DateKeys.parse(end, today)
            return "$base · until %02d %s".format(java.util.Locale.ROOT,endDt.dayOfMonth, DateKeys.SHORT_MONTHS[endDt.monthValue - 1])
        }
        return base
    }

    private val UNTIL_UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

    /**
     * Without [zone], UNTIL is the date marker used in Google Task notes (read back by its date).
     * For Calendar events it ends the last day in [zone]: a plain date for all-day events, or
     * 23:59:59 local time given in UTC for timed ones, so the last day is kept in every time zone.
     */
    fun toGoogleRRule(rawRule: RecurrenceRule, zone: ZoneId? = null, allDay: Boolean = false): String? {
        val rule = normalize(rawRule) ?: return null
        val freq = when (rule.frequency) {
            RecurrenceFrequency.Daily -> "DAILY"
            RecurrenceFrequency.Weekly -> "WEEKLY"
            RecurrenceFrequency.Monthly -> "MONTHLY"
            RecurrenceFrequency.Yearly -> "YEARLY"
        }
        val parts = mutableListOf("FREQ=$freq")
        if (rule.interval > 1) parts.add("INTERVAL=${rule.interval}")
        val days = rule.daysOfWeek
        if (rule.frequency == RecurrenceFrequency.Weekly && !days.isNullOrEmpty()) {
            parts.add("BYDAY=" + days.joinToString(",") { RRULE_BYDAY[it] })
        }
        rule.endDateKey?.let { end ->
            val compact = end.replace("-", "")
            val endDate = runCatching { LocalDate.parse(end) }.getOrNull()
            parts.add(
                "UNTIL=" + when {
                    zone == null || endDate == null -> "${compact}T235959Z"
                    allDay -> compact
                    else -> endDate.atTime(23, 59, 59).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).format(UNTIL_UTC)
                },
            )
        }
        return "RRULE:" + parts.joinToString(";")
    }

    private val LEADING_INT = Regex("^\\s*([+-]?\\d+)")
    private val UNTIL_VALUE = Regex("^(\\d{8})(?:T(\\d{6})(Z)?)?")
    private val UNTIL_DAY = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val UNTIL_TIME = DateTimeFormatter.ofPattern("HHmmss")

    /**
     * Without [zone], UNTIL is read by its date (Google Task notes). For Calendar events a UTC
     * UNTIL is moved into [zone], and the last day is the last one whose occurrence, starting at
     * [startTime], is not after it.
     */
    fun parseGoogleRRule(lines: List<String>?, zone: ZoneId? = null, startTime: LocalTime = LocalTime.MIDNIGHT): RecurrenceRule? {
        if (lines == null) return null
        val line = lines.firstOrNull { it.uppercase().startsWith("RRULE:") } ?: return null
        val map = mutableMapOf<String, String>()
        for (part in line.substring(6).split(";")) {
            val kv = part.split("=")
            val k = kv.getOrNull(0) ?: ""
            val v = kv.getOrNull(1) ?: ""
            if (k.isNotEmpty() && v.isNotEmpty()) map[k.trim().uppercase()] = v.trim().uppercase()
        }
        val frequency = when (map["FREQ"]) {
            "DAILY" -> RecurrenceFrequency.Daily
            "WEEKLY" -> RecurrenceFrequency.Weekly
            "MONTHLY" -> RecurrenceFrequency.Monthly
            "YEARLY" -> RecurrenceFrequency.Yearly
            else -> return null
        }
        // JS: Math.max(1, parseInt(x || '1', 10) || 1)
        val parsedInterval = LEADING_INT.find(map["INTERVAL"] ?: "1")?.groupValues?.get(1)?.toIntOrNull()
        val interval = maxOf(1, if (parsedInterval == null || parsedInterval == 0) 1 else parsedInterval)

        var daysOfWeek: List<Int>? = null
        val byDay = map["BYDAY"]
        if (byDay != null && frequency == RecurrenceFrequency.Weekly) {
            val parsed = byDay.split(",").map { RRULE_BYDAY.indexOf(it.takeLast(2)) }.filter { it >= 0 }
            if (parsed.isNotEmpty()) daysOfWeek = parsed
        }
        var endDateKey: String? = null
        val until = map["UNTIL"]?.let { UNTIL_VALUE.find(it) }
        if (until != null) {
            val day = until.groupValues[1]
            endDateKey = "${day.substring(0, 4)}-${day.substring(4, 6)}-${day.substring(6, 8)}"
            val time = until.groups[2]?.value
            if (zone != null && time != null) {
                runCatching {
                    var local = LocalDateTime.of(LocalDate.parse(day, UNTIL_DAY), LocalTime.parse(time, UNTIL_TIME))
                    if (until.groups[3] != null) local = local.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDateTime()
                    val last = if (startTime > local.toLocalTime()) local.toLocalDate().minusDays(1) else local.toLocalDate()
                    endDateKey = DateKeys.toKey(last)
                }
            }
        }
        return normalize(RecurrenceRule(frequency, interval, daysOfWeek, endDateKey))
    }

    fun buildNextRecurringTaskInstance(completed: TaskItem, today: LocalDate = DateKeys.today()): TaskItem? {
        val recurrence = completed.recurrence ?: return null
        val nextDateKey = nextOccurrenceDateKey(completed.dateKey, recurrence, today) ?: return null
        val dayDelta = DateKeys.diffDays(completed.dateKey, nextDateKey, today)

        val nextReminders = completed.reminders?.takeIf { it.isNotEmpty() }?.map { rem ->
            val remDate = rem.dateKey
            if (rem.mode == ReminderMode.Exact && !remDate.isNullOrEmpty()) {
                rem.copy(id = Ids.reminderId(), dateKey = DateKeys.addDays(remDate, dayDelta, today), firedAt = null)
            } else {
                rem.copy(id = Ids.reminderId(), firedAt = null)
            }
        }

        return completed.copy(
            id = Ids.recurringTaskId(),
            dateKey = nextDateKey,
            completed = false,
            completedAt = null,
            isInbox = false,
            subtasks = completed.subtasks.map { it.copy(done = false) },
            reminders = nextReminders,
            recurrence = normalize(recurrence),
            recurrenceSeriesId = completed.recurrenceSeriesId?.takeIf { it.isNotEmpty() } ?: completed.id,
        )
    }
}

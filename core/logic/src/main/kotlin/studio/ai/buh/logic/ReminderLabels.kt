package studio.ai.buh.logic

import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.TaskReminder
import studio.ai.buh.model.TimeFormat
import java.time.LocalDate

/**
 * Label helpers from src/utils/taskReminders.ts (formatOffsetMinutes / formatReminderLabel,
 * REMINDER presets). Trigger scheduling (AlarmManager) is milestone 3.
 */
object ReminderLabels {
    data class OffsetPreset(val label: String, val minutes: Int)

    /** At time / 10m / 1h / 1d */
    val PRESETS = listOf(
        OffsetPreset("At time", 0),
        OffsetPreset("10m", 10),
        OffsetPreset("1h", 60),
        OffsetPreset("1d", 1440),
    )

    fun formatOffsetMinutes(minutes: Int): String = when {
        minutes <= 0 -> "At time"
        minutes % 10080 == 0 -> "${minutes / 10080}w before"
        minutes % 1440 == 0 -> "${minutes / 1440}d before"
        minutes % 60 == 0 -> "${minutes / 60}h before"
        else -> "${minutes}m before"
    }

    fun formatExact(dateKey: String, time24: String, format: TimeFormat, today: LocalDate = DateKeys.today()): String {
        val t = TimeFormats.formatTimeDisplay(time24, format)
        val todayKey = DateKeys.toKey(today)
        return when (dateKey) {
            todayKey -> "Today $t"
            DateKeys.addDays(todayKey, 1, today) -> "Tmrw $t"
            else -> "${DateLabels.formatRelativeTaskDate(dateKey, today = today).label} · $t"
        }
    }

    /** formatReminderLabel: exact reminders default to today / 09:00 when date or time is missing. */
    fun label(rem: TaskReminder, format: TimeFormat, today: LocalDate = DateKeys.today()): String =
        if (rem.mode == ReminderMode.Exact) {
            formatExact(
                rem.dateKey?.takeIf { it.isNotEmpty() } ?: DateKeys.toKey(today),
                rem.time24?.takeIf { it.isNotEmpty() } ?: "09:00",
                format,
                today,
            )
        } else {
            formatOffsetMinutes(rem.offsetMinutes ?: 0)
        }

    /** reminderKey() — identity used to de-duplicate reminders. */
    fun key(rem: TaskReminder): String =
        if (rem.mode == ReminderMode.Relative) "rel:${rem.offsetMinutes ?: 0}"
        else "exact:${rem.dateKey ?: ""}:${rem.time24 ?: ""}"

    /** dedupeReminders(): first occurrence of each key wins. */
    fun dedupe(reminders: List<TaskReminder>): List<TaskReminder> = reminders.distinctBy { key(it) }
}

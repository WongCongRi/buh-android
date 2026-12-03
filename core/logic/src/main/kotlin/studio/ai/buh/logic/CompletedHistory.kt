package studio.ai.buh.logic

import studio.ai.buh.model.TaskItem
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * App.tsx visibleTasks / hiddenCompletedTasksCount: with a history limit of Y years + M months, completed
 * tasks finished before (today − Y years − M months, midnight) are hidden from lists, search and Lookup.
 * The completion time is completedAt, else the task's day at 23:59:59. Open tasks are never hidden.
 */
object CompletedHistory {
    data class Result(val visible: List<TaskItem>, val hiddenCount: Int)

    /** Start of the cutoff day in [zone], or null when the history is unlimited (0 years, 0 months). */
    fun cutoffMs(years: Int?, months: Int?, today: LocalDate, zone: ZoneId): Long? {
        val y = maxOf(0, years ?: 0)
        val m = maxOf(0, months ?: 0)
        if (y == 0 && m == 0) return null
        return cutoffDate(y, m, today).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /** new Date(year − y, month − m, date): JS rolls an overflowing day into the next month (31 Mar − 1m → 3 Mar). */
    fun cutoffDate(years: Int, months: Int, today: LocalDate): LocalDate =
        LocalDate.of(today.year, today.monthValue, 1).minusYears(years.toLong()).minusMonths(months.toLong())
            .plusDays((today.dayOfMonth - 1).toLong())

    fun filter(tasks: List<TaskItem>, years: Int?, months: Int?, today: LocalDate, zone: ZoneId): Result {
        val cutoff = cutoffMs(years, months, today, zone) ?: return Result(tasks, 0)
        var hidden = 0
        val visible = tasks.filter { t ->
            if (!t.completed) return@filter true
            val at = completedMs(t, zone)
            if (at != null && at < cutoff) {
                hidden++
                false
            } else true
        }
        return Result(visible, hidden)
    }

    private fun completedMs(t: TaskItem, zone: ZoneId): Long? {
        t.completedAt?.let { s -> runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()?.let { return it } }
        val d = runCatching { LocalDate.parse(t.dateKey) }.getOrNull() ?: return null
        return d.atTime(LocalTime.of(23, 59, 59)).atZone(zone).toInstant().toEpochMilli()
    }
}

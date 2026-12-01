package studio.ai.buh.logic

import java.time.LocalDate

/** Port of src/utils/dateLabels.ts */
object DateLabels {
    data class RelativeTaskDateInfo(
        val label: String,
        val fullLabel: String,
        val isOverdue: Boolean,
        val isToday: Boolean,
    )

    fun formatDDMMM(dateKey: String, today: LocalDate = DateKeys.today()): String {
        val dt = DateKeys.parse(dateKey, today)
        return "%02d %s".format(java.util.Locale.ROOT,dt.dayOfMonth, DateKeys.SHORT_MONTHS[dt.monthValue - 1])
    }

    fun formatDDMMYYYY(dateKey: String, today: LocalDate = DateKeys.today()): String {
        val dt = DateKeys.parse(dateKey, today)
        return formatDate(dt)
    }

    fun formatDate(dt: LocalDate): String = "%02d/%02d/%d".format(java.util.Locale.ROOT,dt.dayOfMonth, dt.monthValue, dt.year)

    fun formatRelativeTaskDate(
        dateKey: String,
        includeMonthDayForRelative: Boolean = false,
        includeYearIfDifferent: Boolean = true,
        compact: Boolean = false,
        today: LocalDate = DateKeys.today(),
    ): RelativeTaskDateInfo {
        if (dateKey.isEmpty() || !DateKeys.isValidKey(dateKey)) {
            return RelativeTaskDateInfo("No date", "No date", isOverdue = false, isToday = false)
        }

        val todayKey = DateKeys.toKey(today)
        val yesterdayKey = DateKeys.addDays(todayKey, -1, today)
        val tomorrowKey = DateKeys.addDays(todayKey, 1, today)

        val dt = DateKeys.parse(dateKey, today)
        val ddMmm = formatDDMMM(dateKey, today)
        val isOverdue = dateKey < todayKey

        if (dateKey == todayKey) {
            val full = if (includeMonthDayForRelative) "Today, $ddMmm" else "Today"
            return RelativeTaskDateInfo(full, full, isOverdue = false, isToday = true)
        }
        if (dateKey == yesterdayKey) {
            val full = if (includeMonthDayForRelative) "Yesterday, $ddMmm" else "Yesterday"
            return RelativeTaskDateInfo(if (compact) "Yest" else full, full, isOverdue = true, isToday = false)
        }
        if (dateKey == tomorrowKey) {
            val full = if (includeMonthDayForRelative) "Tomorrow, $ddMmm" else "Tomorrow"
            return RelativeTaskDateInfo(if (compact) "Tmrw" else full, full, isOverdue = false, isToday = false)
        }

        val showYear = includeYearIfDifferent && dt.year != today.year
        val formatted = if (showYear) formatDDMMYYYY(dateKey, today) else ddMmm
        val label = if (includeMonthDayForRelative) "${DateKeys.SHORT_WEEKDAYS[DateKeys.jsDay(dt)]}, $formatted" else formatted
        return RelativeTaskDateInfo(label, label, isOverdue, isToday = false)
    }

    /** HomeScreen getDayMeta() */
    data class DayMeta(
        val dateKey: String,
        val short: String,
        val dayNum: String,
        val fullLabel: String,
        val compactLabel: String,
    )

    fun dayMeta(dateKey: String, today: LocalDate = DateKeys.today()): DayMeta {
        val dt = DateKeys.parse(dateKey, today)
        val dow = DateKeys.jsDay(dt)
        val padded = "%02d".format(java.util.Locale.ROOT,dt.dayOfMonth)
        val shortDay = DateKeys.SHORT_WEEKDAYS[dow]
        return DayMeta(
            dateKey = dateKey,
            short = shortDay,
            dayNum = dt.dayOfMonth.toString(),
            fullLabel = "${DateKeys.FULL_WEEKDAYS[dow]}, $padded ${DateKeys.MONTH_NAMES[dt.monthValue - 1]} ${dt.year}",
            compactLabel = "$shortDay, $padded ${DateKeys.SHORT_MONTHS[dt.monthValue - 1]}",
        )
    }

    /** HomeScreen getWeekDaysFor(): Monday-first week containing the anchor. */
    fun weekDaysFor(anchorDateKey: String, today: LocalDate = DateKeys.today()): List<DayMeta> {
        val monday = DateKeys.parse(DateKeys.mondayKey(anchorDateKey, today), today)
        return (0 until 7).map { dayMeta(DateKeys.toKey(monday.plusDays(it.toLong())), today) }
    }

    /** HomeScreen getTargetDateForWeekStep() */
    fun targetDateForWeekStep(anchorDateKey: String, delta: Int, today: LocalDate = DateKeys.today()): String {
        val dt = DateKeys.parse(anchorDateKey, today)
        val diffToMonday = (DateKeys.jsDay(dt) + 6) % 7
        var target = dt.minusDays(diffToMonday.toLong()).plusDays(delta * 7L)
        if (delta < 0) target = target.plusDays(6)
        return DateKeys.toKey(target)
    }

    /** HomeScreen getMonthGridFor(): Monday-first cells, null = blank. month1 is 1..12. */
    fun monthGrid(year: Int, month1: Int, today: LocalDate = DateKeys.today()): List<DayMeta?> {
        val first = LocalDate.of(year, month1, 1)
        val leading = (DateKeys.jsDay(first) + 6) % 7
        val cells = mutableListOf<DayMeta?>()
        repeat(leading) { cells.add(null) }
        for (d in 1..first.lengthOfMonth()) cells.add(dayMeta(DateKeys.toKey(first.withDayOfMonth(d)), today))
        while (cells.size % 7 != 0) cells.add(null)
        return cells
    }

    /** HomeScreen formatDurationLabel() */
    fun formatDurationLabel(minutes: Int): String {
        if (minutes <= 0) return "0m"
        val days = minutes / 1440
        val rem = minutes % 1440
        val hours = rem / 60
        val mins = rem % 60
        val parts = mutableListOf<String>()
        if (days > 0) parts.add("${days}d")
        if (hours > 0) parts.add("${hours}h")
        if (mins > 0) parts.add("${mins}m")
        return parts.joinToString(" ")
    }
}

package studio.ai.buh.logic

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Local 'YYYY-MM-DD' date-key helpers. Ports parseDateKeyLocal / toDateKeyLocal /
 * addDaysToDateKey / diffDaysDateKeys from src/utils/recurrence.ts and
 * getTodayDateKey / getTomorrowDateKey from src/data/initialData.ts.
 *
 * Date keys are compared as plain strings everywhere, exactly like the web app.
 */
object DateKeys {
    private val KEY_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    val SHORT_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    val MONTH_NAMES = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )

    /** 0=Sun..6=Sat — same as JS Date.getDay() */
    val SHORT_WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    val FULL_WEEKDAYS = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")

    fun isValidKey(key: String?): Boolean = key != null && KEY_REGEX.matches(key)

    fun today(): LocalDate = LocalDate.now()

    fun todayKey(today: LocalDate = today()): String = toKey(today)

    fun tomorrowKey(today: LocalDate = today()): String = toKey(today.plusDays(1))

    fun toKey(date: LocalDate): String =
        if (date.year in 0..9999) date.toString() // ISO yyyy-MM-dd, without String.format's cost
        else "%04d-%02d-%02d".format(java.util.Locale.ROOT, date.year, date.monthValue, date.dayOfMonth)

    /**
     * Mirrors JS `new Date(y, m - 1, d)` built from the key parts, including the
     * fallback to today's parts for missing/zero/NaN segments and JS overflow
     * normalisation (e.g. 2026-02-31 -> 2026-03-03).
     */
    fun parse(dateKey: String?, today: LocalDate = today()): LocalDate {
        val parts = (dateKey ?: "").split("-")
        val y = parts.getOrNull(0)?.trim()?.toIntOrNull()?.takeIf { it != 0 } ?: today.year
        val m = parts.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it != 0 } ?: today.monthValue
        val d = parts.getOrNull(2)?.trim()?.toIntOrNull()?.takeIf { it != 0 } ?: today.dayOfMonth
        return LocalDate.of(y, 1, 1).plusMonths((m - 1).toLong()).plusDays((d - 1).toLong())
    }

    fun addDays(dateKey: String, days: Int, today: LocalDate = today()): String =
        toKey(parse(dateKey, today).plusDays(days.toLong()))

    /** DST-safe whole-day difference (endKey - startKey). */
    fun diffDays(startKey: String, endKey: String, today: LocalDate = today()): Int =
        ChronoUnit.DAYS.between(parse(startKey, today), parse(endKey, today)).toInt()

    /** JS Date.getDay(): 0=Sun..6=Sat */
    fun jsDay(date: LocalDate): Int = date.dayOfWeek.value % 7

    fun daysInMonth(year: Int, month1: Int): Int = LocalDate.of(year, month1, 1).lengthOfMonth()

    fun mondayKey(dateKey: String, today: LocalDate = today()): String {
        val dt = parse(dateKey, today)
        val diffToMonday = (jsDay(dt) + 6) % 7
        return toKey(dt.minusDays(diffToMonday.toLong()))
    }
}

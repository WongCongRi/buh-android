package studio.ai.buh.logic

import studio.ai.buh.model.FULL_DAY
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.TimeFormat
import java.time.LocalTime

/** Port of src/utils/timeFormat.ts (24h is the default format, as on the web). */
object TimeFormats {
    data class HourMinute(val hours: Int, val minutes: Int)

    private val M12 = Regex("^(\\d{1,2}):(\\d{2})\\s*(AM|PM)$", RegexOption.IGNORE_CASE)
    private val M24 = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")

    fun parseTo24hParts(raw: String): HourMinute? {
        val s = raw.trim()
        if (s.isEmpty() || s.equals(NO_TIME_SET, ignoreCase = true) || s.equals(FULL_DAY, ignoreCase = true)) return null

        M12.find(s)?.let { m ->
            var hours = m.groupValues[1].toInt()
            val minutes = m.groupValues[2].toInt()
            val mer = m.groupValues[3].uppercase()
            if (hours < 1 || hours > 12 || minutes < 0 || minutes > 59) return null
            if (mer == "PM" && hours < 12) hours += 12
            if (mer == "AM" && hours == 12) hours = 0
            return HourMinute(hours, minutes)
        }

        M24.find(s)?.let { m ->
            return HourMinute(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        return null
    }

    fun to24hString(raw: String): String {
        val p = parseTo24hParts(raw) ?: return ""
        return "%02d:%02d".format(java.util.Locale.ROOT,p.hours, p.minutes)
    }

    /** Stored timeLabel form used by the web app: zero-padded 12h, e.g. "07:15 AM". */
    fun toStoredLabel(hours: Int, minutes: Int): String {
        val mer = if (hours >= 12) "PM" else "AM"
        val h12 = if (hours % 12 == 0) 12 else hours % 12
        return "%02d:%02d %s".format(java.util.Locale.ROOT,h12, minutes, mer)
    }

    fun formatTimeDisplay(raw: String, format: TimeFormat = TimeFormat.H24, compact: Boolean = false): String {
        if (raw.isEmpty() || raw == NO_TIME_SET || raw == FULL_DAY) return raw
        val p = parseTo24hParts(raw) ?: return raw
        if (format == TimeFormat.H24) return "%02d:%02d".format(java.util.Locale.ROOT,p.hours, p.minutes)

        val meridiem = if (p.hours >= 12) "PM" else "AM"
        val h12 = if (p.hours % 12 == 0) 12 else p.hours % 12
        val mm = "%02d".format(java.util.Locale.ROOT,p.minutes)
        if (compact) {
            val suffix = if (meridiem == "PM") "p" else "a"
            return if (p.minutes == 0) "$h12$suffix" else "$h12:$mm$suffix"
        }
        return "$h12:$mm $meridiem"
    }

    fun formatClock(time: LocalTime, format: TimeFormat = TimeFormat.H24): String {
        val h24 = time.hour
        val mm = "%02d".format(java.util.Locale.ROOT,time.minute)
        if (format == TimeFormat.H24) return "%02d:%s".format(java.util.Locale.ROOT,h24, mm)
        val meridiem = if (h24 >= 12) "PM" else "AM"
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        return "$h12:$mm $meridiem"
    }

    /** Minutes since midnight, or null for "No time set" / "Full" / unparseable. Port of taskSort getTimeMinutes. */
    fun timeMinutes(value: String?): Int? {
        if (value.isNullOrEmpty() || value == NO_TIME_SET || value == FULL_DAY) return null
        val p = parseTo24hParts(value) ?: return null
        return p.hours * 60 + p.minutes
    }
}

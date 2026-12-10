package studio.ai.buh.logic

import studio.ai.buh.model.INBOX
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TaskReminder
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Port of src/utils/quickAddParser.ts (parseQuickTaskInput + tokenizeQuickTaskInput).
 *
 * The regex sources are copied verbatim from the TypeScript. One deliberate difference:
 * `\b` is rewritten to an explicit ASCII word boundary, because JavaScript's `\b` (no `u`
 * flag) is ASCII-only while Java/Android (ICU) treat accented letters as word characters.
 * Behaviour is pinned by golden fixtures generated from parity/web-src (QuickAddParityTest), a
 * copy of the TypeScript carrying the same Android fixes: stripping the matched text by position,
 * bare "high"/"low" only as the last word, and "29 Feb" finding the next leap year.
 */
object QuickAddParser {
    data class Parsed(
        val title: String,
        val timeLabel: String,
        val category: String,
        val priority: TaskPriority,
        val dateKey: String,
        val explicitDate: Boolean,
        val reminders: List<TaskReminder>,
        val recurrence: RecurrenceRule? = null,
        /** Android-only (not part of the web output): exact reminders given a time but no day ("remind at 8am"). */
        val timeOnlyReminderIds: Set<String> = emptySet(),
    )

    enum class TokenKind(val id: String) {
        Text("text"), Time("time"), Date("date"), List("list"), Priority("priority"), Reminder("reminder"), Recurrence("recurrence"),
    }

    data class Segment(val text: String, val kind: TokenKind)

    val DEFAULT_LISTS = listOf("Work", "Projects", "Personal")

    // ---- Regex sources (verbatim from the TS) -------------------------------------------------

    private const val W = "[A-Za-z0-9_]"
    private const val ASCII_BOUNDARY = "(?:(?<=$W)(?!$W)|(?<!$W)(?=$W))"

    private fun rx(src: String, ignoreCase: Boolean = true): Regex {
        val pattern = src.replace("\\b", ASCII_BOUNDARY)
        return if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)
    }

    private val MONTH_MAP = mapOf(
        "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4, "may" to 5, "jun" to 6, "june" to 6, "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8, "sep" to 9, "sept" to 9, "september" to 9, "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11, "dec" to 12, "december" to 12,
    )

    private const val MONTH_TOKEN =
        """(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"""

    private const val SINGLE_WEEKDAY_TOKEN =
        """(?:sun(?:day)?|mon(?:day)?|tue(?:s(?:day)?)?|wed(?:s|nesday)?|thu(?:r(?:s(?:day)?)?)?|fri(?:day)?|sat(?:urday)?)"""

    private const val WEEKDAY_DATE = """(?:(?:next|this)\s+)?$SINGLE_WEEKDAY_TOKEN"""

    private const val DATE_PATTERN =
        """(?:\d{4}-\d{2}-\d{2}|\d{1,2}/\d{1,2}(?:/\d{2,4})?|\d{1,2}(?:st|nd|rd|th)?\s+$MONTH_TOKEN(?:,?\s*\d{4})?|$MONTH_TOKEN\s+\d{1,2}(?:st|nd|rd|th)?(?:,?\s*\d{4})?|today|tomorrow|tmrw|yesterday|$WEEKDAY_DATE)"""

    private const val TIME_12H_CORE =
        """(?:(?:0?[1-9]|1[0-2]):[0-5]\d|(?:1[0-2]|0?[1-9])[0-5]\d|1[0-2]|0?[1-9])\s*(?:am|pm)"""

    private const val TIME_PATTERN = """(?:$TIME_12H_CORE|(?:[01]?\d|2[0-3]):[0-5]\d)"""

    private const val OFFSET_ITEM =
        """\d+(?:\.\d+)?\s*(?:weeks?|wks?|wk|w|days?|d|hours?|hrs?|hr|h|minutes?|mins?|min|m)"""

    private const val OFFSET_CHAIN = """(?:$OFFSET_ITEM)(?:\s*(?:,|\band\b|&)?\s*(?:$OFFSET_ITEM))*"""

    private const val TRIGGER = """(?:remind(?:\s+me)?|notify(?:\s+me)?|alert(?:\s+me)?)"""

    private const val WEEKDAY_TOKEN =
        """(?:sun(?:days?)?|mon(?:days?)?|tue(?:s(?:days?)?)?|wed(?:s|nesdays?)?|thu(?:rs?(?:days?)?)?|fri(?:days?)?|sat(?:urdays?)?)"""

    private val RELATIVE_REMINDER = rx("""(?:\b$TRIGGER\s+)?($OFFSET_CHAIN)\s+before\b""")
    private val AT_TIME_REMINDER = rx("""\b$TRIGGER\s+(?:at|on)\s+time\b""")
    private val IN_OFFSET_REMINDER = rx("""\b$TRIGGER\s+in\s+($OFFSET_CHAIN)\b""")
    private val EXACT_REMINDER = rx(
        """\b$TRIGGER\s+(?:(?:on|at)\s+)?(?:($DATE_PATTERN)(?:\s+(?:at\s+)?($TIME_PATTERN))?|($TIME_PATTERN)(?:\s+(?:on\s+)?($DATE_PATTERN))?)(?=\s|$|[,.!?])""",
    )
    private val IN_OFFSET_SCHEDULE = rx("""\bin\s+($OFFSET_CHAIN)\b""")
    private val RECURRENCE = rx(
        """\b(?:every\s+(?:(\d+)\s*(days?|weeks?|wks?|months?|mos?|years?|yrs?)|other\s+(day|week|month|year)|(weekdays?|weekends?)|($WEEKDAY_TOKEN(?:\s*(?:,|\band\b|&)\s*$WEEKDAY_TOKEN)*)|(day|week|month|year))|(daily|weekly|biweekly|monthly|yearly|annually|weekdays|weekends))\b""",
    )
    private val WEEKDAY_ITEM = rx("""\b($WEEKDAY_TOKEN)\b""")
    private val WEEKDAY_DATE_MATCH = rx("""^(?:(next|this)\s+)?($SINGLE_WEEKDAY_TOKEN)$""")
    private val OFFSET_ITEM_RX = rx("""(\d+(?:\.\d+)?)\s*(weeks?|wks?|wk|w|days?|d|hours?|hrs?|hr|h|minutes?|mins?|min|m)""")

    // Bare "high"/"low" only set priority as the last word or before "priority", so
    // "high five" and "fix low battery" stay titles. !high, !low, urgent, p1 and p3 work anywhere.
    private const val PRIORITY_TAIL = """(?:\s+prio(?:rity)?\b|(?=\s*[,.!?]*$))"""
    private val PRIORITY_TOKEN = rx("""(?:^|\s)(!high|!low)\b|\b(urgent|p1|p3|(?:high|low)\s+prio(?:rity)?)\b""")
    private val BARE_PRIORITY = rx("""\b(?:high|low)\b""")
    private val ONLY_PUNCTUATION = Regex("""^[\s,.!?]*$""")
    private val PROJ_ALIAS_TOKEN = rx("""(?:^|\s)(#?project)(?=\s|$|[,.!?])""")
    private val DATE_TOKEN = rx("""(?:\bon\s+)?\b($DATE_PATTERN)\b""")
    private val TIME_12H_TOKEN = rx("""(?:\bat\s+)?\b($TIME_12H_CORE)\b""")
    private val TIME_24H_TOKEN = rx("""(?:\bat\s+)?\b([01]?\d|2[0-3]):([0-5]\d)\b""")

    private val TASK_DATE_MATCH = DATE_TOKEN
    private val TIME_12H_PARSE =
        rx("""(?:\bat\s+)?\b((?:0?[1-9]|1[0-2]):[0-5]\d|(?:1[0-2]|0?[1-9])[0-5]\d|1[0-2]|0?[1-9])\s*(am|pm)\b""")
    private val TIME_24H_PARSE = rx("""(?:\bat\s+)?\b([01]?\d|2[0-3]):([0-5]\d)\b""", ignoreCase = false)

    private val HIGH = rx("""(?:^|\s)!high\b|\b(?:urgent|p1)\b|\bhigh$PRIORITY_TAIL""")
    private val LOW = rx("""(?:^|\s)!low\b|\bp3\b|\blow$PRIORITY_TAIL""")
    private val TRAILING_CONJUNCTION = rx("""\s+(?:and|&)\s*$""")
    private val TOMORROW_WORD = rx("""\btomorrow\b|\btmrw\b""")
    private val TODAY_WORD = rx("""\btoday\b""")
    private val MULTI_SPACE = Regex("""\s{2,}""")
    private val TRAILING_LINKER = rx("""\s+(?:at|on|and|&)$""")
    private val TRAILING_COMMAS = Regex("""[,]+$""")

    private val ISO = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")
    private val SLASH = Regex("""^(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?$""")
    private val DAY_MONTH_WORD = Regex("""^(\d{1,2})(?:st|nd|rd|th)?\s+([a-z]+)(?:,?\s*(\d{4}))?$""")
    private val MONTH_WORD = Regex("""^([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s*(\d{4}))?$""")
    private val M12 = Regex("""^(\d{1,4}(?::\d{2})?)\s*(am|pm)$""")
    private val M24 = Regex("""^([01]?\d|2[0-3]):([0-5]\d)$""")

    private val WEEKDAY_NAME_MAP = mapOf(
        "sun" to 0, "sunday" to 0, "sundays" to 0,
        "mon" to 1, "monday" to 1, "mondays" to 1,
        "tue" to 2, "tues" to 2, "tuesday" to 2, "tuesdays" to 2,
        "wed" to 3, "weds" to 3, "wednesday" to 3, "wednesdays" to 3,
        "thu" to 4, "thur" to 4, "thurs" to 4, "thursday" to 4, "thursdays" to 4,
        "fri" to 5, "friday" to 5, "fridays" to 5,
        "sat" to 6, "saturday" to 6, "saturdays" to 6,
    )

    private val listRegexCache = HashMap<String, Regex>()

    private fun listRegex(listName: String): Regex = synchronized(listRegexCache) {
        listRegexCache.getOrPut(listName.lowercase()) {
            if (listRegexCache.size >= 64) listRegexCache.clear()
            Regex("""(?:^|\s)(#?""" + Regex.escape(listName) + """)(?=\s|$|[,.!?])""", RegexOption.IGNORE_CASE)
        }
    }

    // ---- Helpers ----------------------------------------------------------------------------------

    private fun formatYmd(year: Int, month: Int, day: Int) = "%d-%02d-%02d".format(java.util.Locale.ROOT, year, month, day)

    private fun parseRecurrence(m: MatchResult): RecurrenceRule? {
        fun g(i: Int) = m.groups[i]?.value?.lowercase()
        val intervalNum = m.groups[1]?.value?.toIntOrNull() ?: 1
        val intervalUnit = g(2)
        val otherUnit = g(3)
        val wkGroup = g(4)
        val weekdayChain = g(5)
        val singleUnit = g(6)
        val keyword = g(7)

        fun freqOf(unit: String) = when {
            unit.startsWith("d") -> RecurrenceFrequency.Daily
            unit.startsWith("w") -> RecurrenceFrequency.Weekly
            unit.startsWith("m") -> RecurrenceFrequency.Monthly
            else -> RecurrenceFrequency.Yearly
        }
        fun freqOfWord(unit: String) = when (unit) {
            "day" -> RecurrenceFrequency.Daily
            "week" -> RecurrenceFrequency.Weekly
            "month" -> RecurrenceFrequency.Monthly
            else -> RecurrenceFrequency.Yearly
        }

        if (intervalUnit != null) return Recurrence.normalize(RecurrenceRule(freqOf(intervalUnit), maxOf(1, intervalNum)))
        if (otherUnit != null) return Recurrence.normalize(RecurrenceRule(freqOfWord(otherUnit), 2))
        if (wkGroup != null) {
            return if (wkGroup.startsWith("weekday")) {
                Recurrence.normalize(RecurrenceRule(RecurrenceFrequency.Weekly, 1, listOf(1, 2, 3, 4, 5)))
            } else {
                Recurrence.normalize(RecurrenceRule(RecurrenceFrequency.Weekly, 1, listOf(0, 6)))
            }
        }
        if (weekdayChain != null) {
            val days = WEEKDAY_ITEM.findAll(weekdayChain).mapNotNull { WEEKDAY_NAME_MAP[it.groupValues[1].lowercase()] }.toList()
            if (days.isNotEmpty()) return Recurrence.normalize(RecurrenceRule(RecurrenceFrequency.Weekly, 1, days))
        }
        if (singleUnit != null) return Recurrence.normalize(RecurrenceRule(freqOfWord(singleUnit), 1))
        // Keyword rules are returned un-normalized, exactly like the TS (e.g. weekends stays [0, 6]).
        return when (keyword) {
            "daily" -> RecurrenceRule(RecurrenceFrequency.Daily, 1)
            "weekly" -> RecurrenceRule(RecurrenceFrequency.Weekly, 1)
            "biweekly" -> RecurrenceRule(RecurrenceFrequency.Weekly, 2)
            "monthly" -> RecurrenceRule(RecurrenceFrequency.Monthly, 1)
            "yearly", "annually" -> RecurrenceRule(RecurrenceFrequency.Yearly, 1)
            "weekdays" -> RecurrenceRule(RecurrenceFrequency.Weekly, 1, listOf(1, 2, 3, 4, 5))
            "weekends" -> RecurrenceRule(RecurrenceFrequency.Weekly, 1, listOf(0, 6))
            else -> null
        }
    }

    /** parseDateExpression */
    fun parseDateExpression(rawDate: String, now: ZonedDateTime): String? {
        val today = now.toLocalDate()
        val todayKey = DateKeys.toKey(today)
        val s = rawDate.trim().lowercase()
        when (s) {
            "today" -> return todayKey
            "tomorrow", "tmrw" -> return DateKeys.toKey(today.plusDays(1))
            "yesterday" -> return DateKeys.addDays(todayKey, -1, today)
        }
        ISO.find(s)?.let { return "${it.groupValues[1]}-${it.groupValues[2]}-${it.groupValues[3]}" }

        fun resolveDayMonthYear(day: Int, month: Int, explicitYear: String?): String? {
            if (month < 1 || month > 12 || day < 1 || day > 31) return null
            if (explicitYear == null) {
                // The next valid date from yesterday on ("29 Feb" finds the next leap year).
                val cutoff = today.minusDays(1)
                for (year in today.year..today.year + 8) {
                    val d = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: continue
                    if (!d.isBefore(cutoff)) return formatYmd(year, month, day)
                }
                return null
            }
            var year = explicitYear.toInt()
            if (year < 100) year += 2000
            runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
            return formatYmd(year, month, day)
        }

        SLASH.find(s)?.let { m ->
            var day = m.groupValues[1].toInt()
            var month = m.groupValues[2].toInt()
            if (month > 12 && day in 1..12) {
                val tmp = day
                day = month
                month = tmp
            }
            return resolveDayMonthYear(day, month, m.groups[3]?.value)
        }
        DAY_MONTH_WORD.find(s)?.let { m ->
            val month = MONTH_MAP[m.groupValues[2]]
            if (month != null) return resolveDayMonthYear(m.groupValues[1].toInt(), month, m.groups[3]?.value)
        }
        MONTH_WORD.find(s)?.let { m ->
            val month = MONTH_MAP[m.groupValues[1]]
            if (month != null) return resolveDayMonthYear(m.groupValues[2].toInt(), month, m.groups[3]?.value)
        }
        WEEKDAY_DATE_MATCH.find(s)?.let { m ->
            val modifier = m.groups[1]?.value?.lowercase()
            val targetDow = WEEKDAY_NAME_MAP[m.groupValues[2].lowercase()] ?: return@let
            val todayDow = DateKeys.jsDay(today)
            val delta = when (modifier) {
                "next" -> 7 - (todayDow + 6) % 7 + (targetDow + 6) % 7 // that weekday in next Mon–Sun week
                "this" -> (targetDow - todayDow + 7) % 7 // 0..6 days ahead
                else -> ((targetDow - todayDow + 7) % 7).let { if (it == 0) 7 else it } // 1..7 days ahead
            }
            return DateKeys.addDays(todayKey, delta, today)
        }
        return null
    }

    private data class Clock12(val hour12: Int, val mins: Int, val pm: Boolean)

    private fun parse12hClockParts(hourMinPart: String, meridiemRaw: String): Clock12? {
        val digits = hourMinPart.trim()
        val pm = meridiemRaw.trim().uppercase() == "PM"
        val hour12: Int
        val mins: Int
        when {
            digits.contains(':') -> {
                val parts = digits.split(':')
                hour12 = parts[0].toIntOrNull() ?: return null
                mins = parts.getOrNull(1)?.toIntOrNull() ?: return null
            }
            digits.length <= 2 -> {
                hour12 = digits.toIntOrNull() ?: return null
                mins = 0
            }
            digits.length == 3 || digits.length == 4 -> {
                hour12 = digits.dropLast(2).toIntOrNull() ?: return null
                mins = digits.takeLast(2).toIntOrNull() ?: return null
            }
            else -> return null
        }
        if (hour12 < 1 || hour12 > 12 || mins < 0 || mins > 59) return null
        return Clock12(hour12, mins, pm)
    }

    private fun format12hLabel(hour24: Int, mins: Int): String = TimeFormats.toStoredLabel(hour24, mins)

    private fun parseTimeExpressionTo24h(rawTime: String): String? {
        val s = rawTime.trim().lowercase()
        M12.find(s)?.let { m ->
            val p = parse12hClockParts(m.groupValues[1], m.groupValues[2]) ?: return null
            var hour = p.hour12
            if (p.pm && hour < 12) hour += 12
            if (!p.pm && hour == 12) hour = 0
            return "%02d:%02d".format(java.util.Locale.ROOT, hour, p.mins)
        }
        M24.find(s)?.let { m ->
            return "%02d:%02d".format(java.util.Locale.ROOT, m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        return null
    }

    /** JS Math.round: half rounds toward +infinity (Java Math.round does the same). */
    private fun unitToMinutes(amount: Double, rawUnit: String): Int {
        val u = rawUnit.lowercase()
        return when {
            u.startsWith("w") -> Math.round(amount * 10080).toInt()
            u.startsWith("d") -> Math.round(amount * 1440).toInt()
            u.startsWith("h") -> Math.round(amount * 60).toInt()
            else -> Math.round(amount).toInt()
        }
    }

    private data class OffsetChain(val totalMinutes: Int, val hasClockUnit: Boolean)

    private fun parseOffsetChain(chain: String): OffsetChain {
        var total = 0
        var hasClock = false
        for (part in OFFSET_ITEM_RX.findAll(chain)) {
            val amount = part.groupValues[1].toDoubleOrNull() ?: continue
            if (!amount.isFinite() || amount < 0) continue
            val unit = part.groupValues[2].lowercase()
            if (unit.startsWith("h") || unit.startsWith("m")) hasClock = true
            total += unitToMinutes(amount, unit)
        }
        return OffsetChain(total, hasClock)
    }

    private fun uniqueListsLongestFirst(availableLists: List<String>): List<String> =
        (availableLists + INBOX).distinct().filter { it.isNotBlank() }.sortedByDescending { it.length }

    // ---- Tokenizer --------------------------------------------------------------------------------

    private data class Span(val start: Int, val end: Int, val kind: TokenKind)

    /** tokenizeQuickTaskInput: highlight segments for the quick-capture field. */
    fun tokenize(raw: String, nlpEnabled: Boolean, availableLists: List<String> = DEFAULT_LISTS): List<Segment> {
        if (!nlpEnabled || raw.isEmpty()) return if (raw.isNotEmpty()) listOf(Segment(raw, TokenKind.Text)) else emptyList()

        val spans = mutableListOf<Span>()
        val reminderRanges = mutableListOf<IntRange>()
        fun overlapsReminder(start: Int, end: Int) = reminderRanges.any { start < it.last + 1 && end > it.first }

        // 0. Reminder spans first, so dates/times inside reminder clauses stay reminder tokens.
        for (regex in listOf(RELATIVE_REMINDER, AT_TIME_REMINDER, IN_OFFSET_REMINDER, EXACT_REMINDER)) {
            for (m in regex.findAll(raw)) {
                val start = m.range.first
                val end = start + m.value.length
                if (!overlapsReminder(start, end)) {
                    spans += Span(start, end, TokenKind.Reminder)
                    reminderRanges += start until end
                }
            }
        }
        // 0b. Recurrence spans
        for (m in RECURRENCE.findAll(raw)) {
            val start = m.range.first
            val end = start + m.value.length
            if (!overlapsReminder(start, end)) {
                spans += Span(start, end, TokenKind.Recurrence)
                reminderRanges += start until end
            }
        }
        // 1. Priority
        for (m in PRIORITY_TOKEN.findAll(raw)) {
            val idx = m.range.first
            val bang = m.groups[1]?.value
            if (bang != null) {
                val tokenStart = idx + (m.value.length - bang.length)
                val end = tokenStart + bang.length
                if (!overlapsReminder(tokenStart, end)) spans += Span(tokenStart, end, TokenKind.Priority)
            } else if (m.groups[2] != null) {
                val end = idx + m.value.length
                if (!overlapsReminder(idx, end)) spans += Span(idx, end, TokenKind.Priority)
            }
        }
        // 2. Named lists (+ Inbox), longest names first
        val uniqueLists = uniqueListsLongestFirst(availableLists)
        for (listName in uniqueLists) {
            for (m in listRegex(listName).findAll(raw)) {
                val captured = m.groups[1]?.value ?: continue
                val tokenStart = m.range.first + (m.value.length - captured.length)
                val end = tokenStart + captured.length
                if (!overlapsReminder(tokenStart, end)) spans += Span(tokenStart, end, TokenKind.List)
            }
        }
        if (uniqueLists.any { it.lowercase() == "projects" }) {
            for (m in PROJ_ALIAS_TOKEN.findAll(raw)) {
                val captured = m.groups[1]?.value ?: continue
                val tokenStart = m.range.first + (m.value.length - captured.length)
                val end = tokenStart + captured.length
                if (!overlapsReminder(tokenStart, end)) spans += Span(tokenStart, end, TokenKind.List)
            }
        }
        // 3. Dates
        for (m in DATE_TOKEN.findAll(raw)) {
            val start = m.range.first
            val end = start + m.value.length
            if (!overlapsReminder(start, end)) spans += Span(start, end, TokenKind.Date)
        }
        // 4. Times (12h, 24h) and "in 30mins" offsets
        for (regex in listOf(TIME_12H_TOKEN, TIME_24H_TOKEN)) {
            for (m in regex.findAll(raw)) {
                val start = m.range.first
                val end = start + m.value.length
                if (!overlapsReminder(start, end)) spans += Span(start, end, TokenKind.Time)
            }
        }
        for (m in IN_OFFSET_SCHEDULE.findAll(raw)) {
            val start = m.range.first
            val end = start + m.value.length
            val chain = m.groups[1]?.value
            if (!overlapsReminder(start, end) && !chain.isNullOrEmpty()) {
                spans += Span(start, end, if (parseOffsetChain(chain).hasClockUnit) TokenKind.Time else TokenKind.Date)
            }
        }

        // Non-overlapping spans: by start, longest first (stable sort, like Array.prototype.sort).
        val accepted = mutableListOf<Span>()
        var cursor = 0
        for (span in spans.sortedWith(compareBy<Span> { it.start }.thenByDescending { it.end })) {
            if (span.start >= cursor && span.end > span.start) {
                accepted += span
                cursor = span.end
            }
        }
        // Bare "high"/"low": a priority only when nothing but other tokens and punctuation follow it.
        val tails = BARE_PRIORITY.findAll(raw).mapNotNull { m ->
            val start = m.range.first
            val end = m.range.last + 1
            if (overlapsReminder(start, end) || accepted.any { start < it.end && end > it.start }) return@mapNotNull null
            var pos = end
            for (span in accepted) {
                if (span.start < end) continue
                if (!ONLY_PUNCTUATION.matches(raw.substring(pos, span.start))) return@mapNotNull null
                pos = span.end
            }
            if (ONLY_PUNCTUATION.matches(raw.substring(pos))) Span(start, end, TokenKind.Priority) else null
        }.toList()
        if (tails.isNotEmpty()) {
            accepted += tails
            accepted.sortBy { it.start }
        }
        if (accepted.isEmpty()) return listOf(Segment(raw, TokenKind.Text))

        val segments = mutableListOf<Segment>()
        var pos = 0
        for (span in accepted) {
            if (span.start > pos) segments += Segment(raw.substring(pos, span.start), TokenKind.Text)
            segments += Segment(raw.substring(span.start, span.end), span.kind)
            pos = span.end
        }
        if (pos < raw.length) segments += Segment(raw.substring(pos), TokenKind.Text)
        return segments
    }

    // ---- Parser -----------------------------------------------------------------------------------

    /** parseQuickTaskInput */
    fun parse(
        raw: String,
        nlpEnabled: Boolean,
        defaultInbox: Boolean,
        availableLists: List<String> = DEFAULT_LISTS,
        fallbackCategory: String? = null,
        now: ZonedDateTime = ZonedDateTime.now(),
        newReminderId: () -> String = { Ids.reminderId() },
    ): Parsed {
        val trimmed = raw.trim()
        val baseCategory = fallbackCategory?.takeIf { it.isNotEmpty() }
            ?: if (defaultInbox) INBOX else availableLists.firstOrNull()?.takeIf { it.isNotEmpty() } ?: "Personal"
        val today = now.toLocalDate()
        val todayKey = DateKeys.toKey(today)
        val tomorrowKey = DateKeys.toKey(today.plusDays(1))

        if (!nlpEnabled) {
            return Parsed(trimmed, NO_TIME_SET, baseCategory, TaskPriority.Normal, todayKey, false, emptyList())
        }

        var working = trimmed
        var timeLabel = NO_TIME_SET
        var category = baseCategory
        var priority = TaskPriority.Normal
        var dateKey = todayKey
        var explicitDate = false
        var recurrence: RecurrenceRule? = null
        val reminders = mutableListOf<TaskReminder>()
        val pendingTimeOnlyExact = mutableListOf<Int>()

        // 0a. Relative reminders: "remind 1d, 1h and 10m before", "10 mins before"
        working = RELATIVE_REMINDER.replace(working) { m ->
            for (part in OFFSET_ITEM_RX.findAll(m.groupValues[1])) {
                val amount = part.groupValues[1].toDoubleOrNull() ?: continue
                if (amount.isFinite() && amount >= 0) {
                    reminders += TaskReminder(newReminderId(), ReminderMode.Relative, offsetMinutes = unitToMinutes(amount, part.groupValues[2]))
                }
            }
            " "
        }
        // 0b. "remind at time" / "notify on time"
        working = AT_TIME_REMINDER.replace(working) {
            reminders += TaskReminder(newReminderId(), ReminderMode.Relative, offsetMinutes = 0)
            " "
        }
        // 0b2. "remind me in 30mins" → exact reminder at now + offset
        working = IN_OFFSET_REMINDER.replace(working) { m ->
            val (total, _) = parseOffsetChain(m.groupValues[1])
            val target = now.plusMinutes(total.toLong())
            reminders += TaskReminder(
                newReminderId(), ReminderMode.Exact,
                dateKey = formatYmd(target.year, target.monthValue, target.dayOfMonth),
                time24 = "%02d:%02d".format(java.util.Locale.ROOT, target.hour, target.minute),
            )
            " "
        }
        // 0c. Exact reminders: "remind tomorrow 9am", "notify Nov 25 at 2pm", "remind me at 8:30am"
        working = EXACT_REMINDER.replace(working) { m ->
            val rawDate = m.groups[1]?.value?.takeIf { it.isNotEmpty() } ?: m.groups[4]?.value?.takeIf { it.isNotEmpty() }
            val rawTime = m.groups[2]?.value?.takeIf { it.isNotEmpty() } ?: m.groups[3]?.value?.takeIf { it.isNotEmpty() }
            val parsedDate = rawDate?.let { parseDateExpression(it, now) }
            val parsedTime = rawTime?.let { parseTimeExpressionTo24h(it) }
            if (parsedDate != null || parsedTime != null) {
                if (parsedDate == null) pendingTimeOnlyExact += reminders.size
                reminders += TaskReminder(newReminderId(), ReminderMode.Exact, dateKey = parsedDate ?: todayKey, time24 = parsedTime ?: "09:00")
                " "
            } else {
                m.value
            }
        }
        // Stray conjunction left between stripped reminder clauses
        working = TRAILING_CONJUNCTION.replaceFirst(working, " ").trim()

        // 0d. Recurrence (first match only)
        RECURRENCE.find(working)?.let { m ->
            parseRecurrence(m)?.let { rule ->
                recurrence = rule
                working = working.replaceRange(m.range, " ").trim()
            }
        }

        // 2. List hashtags or list words, longest first
        val uniqueLists = uniqueListsLongestFirst(availableLists)
        for (listName in uniqueLists) {
            val regex = listRegex(listName)
            if (regex.containsMatchIn(working)) {
                category = listName
                working = regex.replace(working, " ").trim()
                break
            }
        }
        if (category == baseCategory && uniqueLists.any { it.lowercase() == "projects" }) {
            if (PROJ_ALIAS_TOKEN.containsMatchIn(working)) {
                category = uniqueLists.firstOrNull { it.lowercase() == "projects" } ?: "Projects"
                working = PROJ_ALIAS_TOKEN.replace(working, " ").trim()
            }
        }

        // 3. Task date
        val taskDate = TASK_DATE_MATCH.find(working)
        val taskDateToken = taskDate?.groups?.get(1)?.value
        if (taskDate != null && !taskDateToken.isNullOrEmpty()) {
            val resolved = parseDateExpression(taskDateToken, now)
            if (resolved != null) {
                dateKey = resolved
                explicitDate = true
                working = working.replaceRange(taskDate.range, " ").trim()
            }
        } else if (TOMORROW_WORD.containsMatchIn(working)) {
            dateKey = tomorrowKey
            explicitDate = true
            working = TOMORROW_WORD.replace(working, " ").trim()
        } else if (TODAY_WORD.containsMatchIn(working)) {
            dateKey = todayKey
            explicitDate = true
            working = TODAY_WORD.replace(working, " ").trim()
        }

        // 3b. "in 30mins", "in 1h 15m", "in 2 days"
        IN_OFFSET_SCHEDULE.find(working)?.let { m ->
            val chain = m.groups[1]?.value
            if (!chain.isNullOrEmpty()) {
                val (total, hasClock) = parseOffsetChain(chain)
                val target = now.plusMinutes(total.toLong())
                dateKey = formatYmd(target.year, target.monthValue, target.dayOfMonth)
                explicitDate = true
                if (hasClock) timeLabel = format12hLabel(target.hour, target.minute)
                working = working.replaceRange(m.range, " ").trim()
            }
        }

        // Weekly rule with specific days and no explicit date: start on the soonest matching weekday.
        val rule = recurrence
        val days = rule?.daysOfWeek
        if (!explicitDate && rule?.frequency == RecurrenceFrequency.Weekly && !days.isNullOrEmpty()) {
            if (DateKeys.jsDay(DateKeys.parse(dateKey, today)) !in days) {
                for (offset in 1..7) {
                    val cand = DateKeys.addDays(dateKey, offset, today)
                    if (DateKeys.jsDay(DateKeys.parse(cand, today)) in days) {
                        dateKey = cand
                        break
                    }
                }
            }
        }

        // Time-only exact reminders take the resolved task date.
        for (i in pendingTimeOnlyExact) {
            reminders.getOrNull(i)?.let { reminders[i] = it.copy(dateKey = dateKey) }
        }

        // 4. Clock time: 12h wins over 24h
        val t12 = TIME_12H_PARSE.find(working)
        val t24 = TIME_24H_PARSE.find(working)
        if (t12 != null) {
            parse12hClockParts(t12.groupValues[1], t12.groupValues[2])?.let { p ->
                timeLabel = "%02d:%02d %s".format(java.util.Locale.ROOT, p.hour12, p.mins, if (p.pm) "PM" else "AM")
                working = working.replaceRange(t12.range, " ").trim()
            }
        } else if (t24 != null) {
            timeLabel = format12hLabel(t24.groupValues[1].toInt(), t24.groupValues[2].toInt())
            working = working.replaceRange(t24.range, " ").trim()
        }

        // 5. Priority, last, so a bare "high"/"low" counts when only a list, date or time follows it.
        if (HIGH.containsMatchIn(working)) {
            priority = TaskPriority.High
            working = HIGH.replace(working, " ").trim()
        } else if (LOW.containsMatchIn(working)) {
            priority = TaskPriority.Low
            working = LOW.replace(working, " ").trim()
        }

        val cleaned = TRAILING_COMMAS.replace(
            TRAILING_LINKER.replaceFirst(MULTI_SPACE.replace(working, " "), ""),
            "",
        ).trim()

        return Parsed(
            title = cleaned.ifEmpty { trimmed },
            timeLabel = timeLabel,
            category = category,
            priority = priority,
            dateKey = dateKey,
            explicitDate = explicitDate,
            reminders = ReminderLabels.dedupe(reminders),
            recurrence = recurrence,
            timeOnlyReminderIds = pendingTimeOnlyExact.mapNotNullTo(HashSet()) { reminders.getOrNull(it)?.id },
        )
    }
}

package studio.ai.buh.logic

import studio.ai.buh.model.INBOX
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskReminder
import java.time.ZonedDateTime

/** Quick-capture task creation — port of FoldDeviceFrame.submitQuickTask. */
object QuickAdd {
    /**
     * Android addition (not in the web app): a quick-added task with no time takes its time from an
     * exact reminder ("Call Sam remind me at 3pm", "remind tomorrow 9am", "remind me in 30mins"), and
     * its date too when no day was given. The reminder becomes "At time" so it follows the task if it
     * is moved later. A task whose explicit day differs from the reminder's day is left unchanged.
     * Applied after the parser, so QuickAddParser itself still matches quickAddParser.ts exactly.
     */
    /**
     * Android addition: "remind at 8am" with no day given means the next 8am. At 7am that's today;
     * at noon it's tomorrow. A day the user did say ("today", "fri") is kept as is.
     */
    fun nextOccurrence(parsed: QuickAddParser.Parsed, now: ZonedDateTime): QuickAddParser.Parsed {
        if (parsed.explicitDate || parsed.timeOnlyReminderIds.isEmpty()) return parsed
        val today = DateKeys.toKey(now.toLocalDate())
        val tomorrow = DateKeys.toKey(now.toLocalDate().plusDays(1))
        val nowHm = "%02d:%02d".format(java.util.Locale.ROOT, now.hour, now.minute)
        val moved = parsed.reminders.map { r ->
            if (r.id in parsed.timeOnlyReminderIds && r.dateKey == today && (r.time24 ?: return@map r) <= nowHm) r.copy(dateKey = tomorrow) else r
        }
        return parsed.copy(reminders = moved)
    }

    fun adoptReminderTime(parsed: QuickAddParser.Parsed): QuickAddParser.Parsed {
        if (parsed.timeLabel != NO_TIME_SET) return parsed
        val exact = parsed.reminders.firstOrNull { r ->
            r.mode == ReminderMode.Exact && !r.dateKey.isNullOrEmpty() && !r.time24.isNullOrEmpty() &&
                (!parsed.explicitDate || r.dateKey == parsed.dateKey)
        } ?: return parsed
        val (hours, minutes) = TimeFormats.parseTo24hParts(exact.time24!!)?.let { it.hours to it.minutes } ?: return parsed
        val atTime = TaskReminder(exact.id, ReminderMode.Relative, offsetMinutes = 0)
        return parsed.copy(
            timeLabel = TimeFormats.toStoredLabel(hours, minutes),
            dateKey = exact.dateKey!!,
            explicitDate = true,
            reminders = ReminderLabels.dedupe(parsed.reminders.map { if (it.id == exact.id) atTime else it }),
        )
    }

    /** Returns null for blank input (web: `if (!trimmed) return`). */
    fun buildTask(
        raw: String,
        defaultInbox: Boolean,
        availableLists: List<String>,
        explicitList: String? = null,
        explicitRepeat: Recurrence.Preset? = null,
        nlpEnabled: Boolean = true,
        now: ZonedDateTime = ZonedDateTime.now(),
        nowMs: Long = System.currentTimeMillis(),
    ): TaskItem? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parsed = adoptReminderTime(
            nextOccurrence(QuickAddParser.parse(
                raw = trimmed,
                nlpEnabled = nlpEnabled,
                defaultInbox = defaultInbox,
                availableLists = availableLists,
                fallbackCategory = explicitList?.takeIf { it.isNotEmpty() },
                now = now,
            ), now),
        )
        val chosenCategory = explicitList?.takeIf { it.isNotEmpty() } ?: parsed.category
        val recurrence = if (explicitRepeat != null) {
            Recurrence.ruleFromPreset(explicitRepeat, parsed.dateKey, now.toLocalDate())
        } else {
            parsed.recurrence
        }
        val isUnscheduled = recurrence == null && !parsed.explicitDate && chosenCategory == INBOX
        return TaskItem(
            id = Ids.quickTaskId(nowMs),
            title = parsed.title,
            timeLabel = parsed.timeLabel,
            dateKey = if (isUnscheduled) "" else parsed.dateKey,
            category = chosenCategory,
            priority = parsed.priority,
            completed = false,
            isInbox = isUnscheduled,
            notes = "",
            subtasks = emptyList(),
            reminders = parsed.reminders.ifEmpty { null },
            recurrence = recurrence,
        )
    }
}

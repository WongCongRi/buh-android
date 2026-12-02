package studio.ai.buh.logic

import studio.ai.buh.model.INBOX
import studio.ai.buh.model.TaskItem
import java.time.ZonedDateTime

/** Quick-capture task creation — port of FoldDeviceFrame.submitQuickTask. */
object QuickAdd {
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
        val parsed = QuickAddParser.parse(
            raw = trimmed,
            nlpEnabled = nlpEnabled,
            defaultInbox = defaultInbox,
            availableLists = availableLists,
            fallbackCategory = explicitList?.takeIf { it.isNotEmpty() },
            now = now,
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

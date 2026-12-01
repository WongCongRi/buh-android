package studio.ai.buh.logic

import studio.ai.buh.model.INBOX
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import java.time.LocalDate

/**
 * Quick-capture task creation (FoldDeviceFrame.submitQuickTask).
 *
 * Milestone 1 implements the parser's `nlpEnabled = false` branch exactly; the full
 * natural-language parser (quickAddParser.ts) is the next logic milestone and will
 * plug in behind [parse] without changing callers.
 */
object QuickAdd {
    data class Parsed(
        val title: String,
        val timeLabel: String,
        val category: String,
        val priority: TaskPriority,
        val dateKey: String,
        val explicitDate: Boolean,
        val recurrence: RecurrenceRule? = null,
    )

    fun parse(
        raw: String,
        defaultInbox: Boolean,
        availableLists: List<String>,
        fallbackCategory: String? = null,
        today: LocalDate = DateKeys.today(),
    ): Parsed {
        val trimmed = raw.trim()
        val baseCategory = fallbackCategory?.takeIf { it.isNotEmpty() }
            ?: if (defaultInbox) INBOX else availableLists.firstOrNull() ?: "Personal"
        return Parsed(
            title = trimmed,
            timeLabel = NO_TIME_SET,
            category = baseCategory,
            priority = TaskPriority.Normal,
            dateKey = DateKeys.toKey(today),
            explicitDate = false,
        )
    }

    /** Returns null for blank input (web: `if (!trimmed) return`). */
    fun buildTask(
        raw: String,
        defaultInbox: Boolean,
        availableLists: List<String>,
        explicitList: String? = null,
        explicitRepeat: Recurrence.Preset? = null,
        today: LocalDate = DateKeys.today(),
        now: Long = System.currentTimeMillis(),
    ): TaskItem? {
        if (raw.trim().isEmpty()) return null
        val parsed = parse(raw, defaultInbox, availableLists, explicitList, today)
        val chosenCategory = explicitList ?: parsed.category
        val recurrence = if (explicitRepeat != null) Recurrence.ruleFromPreset(explicitRepeat, parsed.dateKey, today) else parsed.recurrence
        val isUnscheduled = recurrence == null && !parsed.explicitDate && chosenCategory == INBOX
        return TaskItem(
            id = Ids.quickTaskId(now),
            title = parsed.title,
            timeLabel = parsed.timeLabel,
            dateKey = if (isUnscheduled) "" else parsed.dateKey,
            category = chosenCategory,
            priority = parsed.priority,
            completed = false,
            isInbox = isUnscheduled,
            notes = "",
            subtasks = emptyList(),
            reminders = null,
            recurrence = recurrence,
        )
    }
}

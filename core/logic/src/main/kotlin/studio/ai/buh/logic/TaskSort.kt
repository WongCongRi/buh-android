package studio.ai.buh.logic

import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.FULL_DAY
import studio.ai.buh.model.TaskItem
import java.text.Collator

/**
 * Port of src/utils/taskSort.ts. JS `localeCompare` is approximated with a
 * java.text.Collator for the default locale; golden tests pin the behaviour.
 */
object TaskSort {
    private val collator: Collator = Collator.getInstance()

    private fun localeCompare(a: String, b: String): Int = collator.compare(a, b)

    private fun titleThenId(a: TaskItem, b: TaskItem): Int {
        val t = localeCompare(a.title, b.title)
        return if (t != 0) t else localeCompare(a.id, b.id)
    }

    val tasksAscending: Comparator<TaskItem> = Comparator { a, b -> compareTasks(a, b) }

    fun compareTasks(a: TaskItem, b: TaskItem): Int {
        val completedDiff = (if (a.completed) 1 else 0) - (if (b.completed) 1 else 0)
        if (completedDiff != 0) return completedDiff

        val aHasDate = !a.isInbox && a.dateKey.isNotEmpty()
        val bHasDate = !b.isInbox && b.dateKey.isNotEmpty()
        val aTime = TimeFormats.timeMinutes(a.timeLabel)
        val bTime = TimeFormats.timeMinutes(b.timeLabel)

        if (!aHasDate && !bHasDate) {
            if (aTime == null && bTime != null) return -1
            if (aTime != null && bTime == null) return 1
            if (aTime != null && bTime != null && aTime != bTime) return aTime - bTime
            return titleThenId(a, b)
        }
        if (aHasDate != bHasDate) return if (!aHasDate) -1 else 1
        if (a.dateKey != b.dateKey) return localeCompare(a.dateKey, b.dateKey)

        if (aTime == null && bTime != null) return -1
        if (aTime != null && bTime == null) return 1
        if (aTime != null && bTime != null && aTime != bTime) return aTime - bTime
        return titleThenId(a, b)
    }

    val eventsAscending: Comparator<CalendarEvent> = Comparator { a, b -> compareEvents(a, b) }

    fun compareEvents(a: CalendarEvent, b: CalendarEvent): Int {
        val dateDiff = localeCompare(a.dateKey, b.dateKey)
        if (dateDiff != 0) return dateDiff

        val aFull = a.startTime.isEmpty() || a.startTime == FULL_DAY
        val bFull = b.startTime.isEmpty() || b.startTime == FULL_DAY
        if (aFull != bFull) return if (aFull) -1 else 1

        val aStart = TimeFormats.timeMinutes(a.startTime)
        val bStart = TimeFormats.timeMinutes(b.startTime)
        if (aStart != null && bStart != null && aStart != bStart) return aStart - bStart
        if (aStart != null && bStart == null) return -1
        if (aStart == null && bStart != null) return 1

        val aEnd = TimeFormats.timeMinutes(a.endTime)
        val bEnd = TimeFormats.timeMinutes(b.endTime)
        if (aEnd != null && bEnd != null && aEnd != bEnd) return aEnd - bEnd

        val s = localeCompare(a.startTime, b.startTime)
        if (s != 0) return s
        val t = localeCompare(a.title, b.title)
        if (t != 0) return t
        return localeCompare(a.id, b.id)
    }
}

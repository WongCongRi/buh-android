package studio.ai.buh.logic

import kotlinx.serialization.Serializable
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.SubTask
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskReminder
import java.time.Instant

/**
 * Port of src/utils/taskReconciliation.ts: silent 3-way, field-level merge where the offline/local
 * edit wins, plus the offline task journal (web: localStorage `buh_cloud_task_journal_v1`).
 */
object TaskMerge {
    @Serializable
    data class DirtyRecord(val task: TaskItem, val baseTask: TaskItem? = null, val editedAt: Long)

    @Serializable
    data class Journal(
        val upserts: MutableMap<String, DirtyRecord> = mutableMapOf(),
        val deletes: MutableMap<String, Long> = mutableMapOf(),
    )

    /** mergeFieldOfflinePriority */
    private fun <T> field(local: T, remote: T, base: T?, hasBase: Boolean): T {
        if (local == remote) return local
        if (!hasBase) return local // no common ancestor: offline/local edit wins
        val localChanged = local != base
        val remoteChanged = remote != base
        return when {
            localChanged -> local
            remoteChanged -> remote
            else -> local
        }
    }

    /** mergeSubtasksOfflinePriority */
    private fun subtasks(local: List<SubTask>, remote: List<SubTask>, base: List<SubTask>?): List<SubTask> {
        if (base == null) return local
        val baseById = base.associateBy { it.id }
        val remoteById = remote.associateBy { it.id }
        val merged = mutableListOf<SubTask>()
        val seen = mutableSetOf<String>()
        for (ls in local) {
            seen += ls.id
            val rs = remoteById[ls.id]
            val bs = baseById[ls.id]
            if (rs == null) {
                val deletedRemotely = bs != null
                val editedLocally = bs == null || bs.title != ls.title || bs.done != ls.done
                if (!deletedRemotely || editedLocally) merged += ls
                continue
            }
            val hasBase = bs != null
            merged += SubTask(ls.id, field(ls.title, rs.title, bs?.title, hasBase), field(ls.done, rs.done, bs?.done, hasBase))
        }
        for (rs in remote) {
            if (rs.id in seen) continue
            if (!baseById.containsKey(rs.id)) merged += rs // brand-new remote subtask
        }
        return merged
    }

    private fun semanticKey(r: TaskReminder) =
        if (r.mode == ReminderMode.Exact) "exact:${r.dateKey ?: ""}:${r.time24 ?: ""}" else "rel:${r.offsetMinutes ?: 0}"

    private data class Spec(val mode: ReminderMode, val offset: Int?, val dateKey: String?, val time24: String?)
    private fun stripFired(list: List<TaskReminder>) = list.map { Spec(it.mode, it.offsetMinutes, it.dateKey, it.time24) }

    /** mergeRemindersOfflinePriority */
    private fun reminders(
        local: List<TaskReminder>?,
        remote: List<TaskReminder>?,
        base: List<TaskReminder>?,
        hasBase: Boolean,
        localScheduleChanged: Boolean,
        remoteScheduleChanged: Boolean,
    ): List<TaskReminder>? {
        if (local == null && remote == null) return null
        val localList = local.orEmpty()
        val remoteList = remote.orEmpty()

        if (!hasBase) {
            if (local == null) return remote
            val remoteByKey = remoteList.filter { it.firedAt != null }.associateBy { semanticKey(it) }
            return localList.map { r ->
                if (r.firedAt != null) return@map r
                if (r.mode == ReminderMode.Relative && localScheduleChanged) return@map r
                val match = remoteByKey[semanticKey(r)]
                if (match?.firedAt != null && match.id == r.id) r.copy(firedAt = match.firedAt) else r
            }
        }

        val baseList = base.orEmpty()
        val localSpecChanged = stripFired(localList) != stripFired(baseList)
        val remoteSpecChanged = stripFired(remoteList) != stripFired(baseList)
        val chosenIsLocal = localSpecChanged || !remoteSpecChanged
        val chosen = if (chosenIsLocal) localList else remoteList
        val other = if (chosenIsLocal) remoteList else localList
        val chosenScheduleChanged = if (chosenIsLocal) localScheduleChanged else remoteScheduleChanged

        val otherByKey = mutableMapOf<String, TaskReminder>()
        for (r in other) {
            val fired = r.firedAt ?: continue
            val key = semanticKey(r)
            val prev = otherByKey[key]
            if (prev == null || fired > (prev.firedAt ?: 0)) otherByKey[key] = r
        }
        return chosen.map { r ->
            val key = semanticKey(r)
            val otherMatch = otherByKey[key]
            val otherFired = otherMatch?.firedAt
            // Never restore an old firedAt onto a re-armed or rescheduled reminder.
            if (r.mode == ReminderMode.Relative && chosenScheduleChanged) return@map r
            if (r.firedAt == null && otherMatch != null && otherMatch.id != r.id) return@map r
            val baseMatch = baseList.firstOrNull { semanticKey(it) == key }
            val localClearedFired = chosenIsLocal && r.firedAt == null && baseMatch?.firedAt != null
            if (!localClearedFired && otherFired != null && (r.firedAt == null || otherFired > r.firedAt!!)) {
                r.copy(firedAt = otherFired)
            } else {
                r
            }
        }
    }

    /** mergeTaskItemOfflinePriority */
    fun merge(local: TaskItem, remote: TaskItem, base: TaskItem?, nowIso: () -> String = { Instant.now().toString() }): TaskItem {
        val hasBase = base != null
        val completed = field(local.completed, remote.completed, base?.completed, hasBase)
        val completedAt = if (completed) {
            field(local.completedAt, remote.completedAt, base?.completedAt, hasBase)?.takeIf { it.isNotEmpty() }
                ?: local.completedAt?.takeIf { it.isNotEmpty() }
                ?: remote.completedAt?.takeIf { it.isNotEmpty() }
                ?: nowIso()
        } else {
            null
        }
        val isInbox = field(local.isInbox, remote.isInbox, base?.isInbox, hasBase)
        val dateKey = field(local.dateKey, remote.dateKey, base?.dateKey, hasBase)
        val timeLabel = field(local.timeLabel, remote.timeLabel, base?.timeLabel, hasBase)
        val recurrence = field(local.recurrence, remote.recurrence, base?.recurrence, hasBase)
        val seriesId = field(local.recurrenceSeriesId, remote.recurrenceSeriesId, base?.recurrenceSeriesId, hasBase)

        val mergedDateKey = if (isInbox && recurrence == null) "" else dateKey
        val remoteEffectiveDate = if (remote.isInbox && remote.recurrence == null) "" else remote.dateKey
        val localEffectiveDate = if (local.isInbox && local.recurrence == null) "" else local.dateKey
        val localScheduleChanged = mergedDateKey != remoteEffectiveDate || timeLabel != remote.timeLabel || isInbox != remote.isInbox
        val remoteScheduleChanged = mergedDateKey != localEffectiveDate || timeLabel != local.timeLabel || isInbox != local.isInbox

        return local.copy(
            title = field(local.title, remote.title, base?.title, hasBase),
            timeLabel = timeLabel,
            dateKey = mergedDateKey,
            category = field(local.category, remote.category, base?.category, hasBase),
            priority = field(local.priority, remote.priority, base?.priority, hasBase),
            completed = completed,
            completedAt = completedAt,
            isInbox = isInbox,
            notes = field(local.notes, remote.notes, base?.notes, hasBase),
            subtasks = subtasks(local.subtasks, remote.subtasks, base?.subtasks),
            reminders = reminders(local.reminders, remote.reminders, base?.reminders, hasBase, localScheduleChanged, remoteScheduleChanged),
            recurrence = recurrence,
            recurrenceSeriesId = seriesId?.takeIf { it.isNotEmpty() },
            source = local.source ?: remote.source ?: ItemSource.Local,
            googleTaskId = local.googleTaskId ?: remote.googleTaskId,
            googleTaskListId = local.googleTaskListId ?: remote.googleTaskListId,
            googleTaskListTitle = local.googleTaskListTitle ?: remote.googleTaskListTitle,
        )
    }
}

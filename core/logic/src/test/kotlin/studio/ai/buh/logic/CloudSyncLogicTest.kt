package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.model.AppSettings
import studio.ai.buh.model.DesignDecisions
import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.SubTask
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TaskReminder
import studio.ai.buh.model.TimeFormat
import studio.ai.buh.model.VisualStyle

class CloudSyncLogicTest {
    private val task = TaskItem(
        id = "t-1", title = "Deck", timeLabel = "10:30 AM", dateKey = "2026-11-30", category = "Work",
        priority = TaskPriority.High, notes = "n",
        subtasks = listOf(SubTask("s1", "Chart", true)),
        reminders = listOf(TaskReminder("r1", ReminderMode.Relative, offsetMinutes = 15)),
        recurrence = RecurrenceRule(RecurrenceFrequency.Weekly, 1, listOf(5, 1, 1)),
    )

    @Test fun cloudIdsAreSanitised() {
        assertEquals("t-1", CloudModel.sanitizeCloudId("t-1", "t"))
        assertEquals("a-b-c", CloudModel.sanitizeCloudId("a.b c", "t"))
        assertEquals("t-42", CloudModel.sanitizeCloudId("", "t", nowMs = 42))
        assertEquals(listOf("Work"), CloudModel.sanitizeFolders(listOf(" ", "")))
        assertEquals(listOf("A", "B"), CloudModel.sanitizeFolders(listOf(" A ", "B", "A")))
    }

    @Test fun taskRoundTripsThroughTheCloudShape() {
        val payload = CloudModel.taskPayload(task, "uid")
        assertEquals("uid", payload["ownerId"])
        assertEquals("High", payload["priority"])
        // Recurrence days are de-duplicated and sorted 0..6 on the way to the cloud (web behaviour).
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf(1, 5), (payload["recurrence"] as Map<String, Any?>)["daysOfWeek"])
        assertFalse(payload.containsKey("completedAt"))

        // Firestore hands numbers back as Long.
        val asStored = payload.mapValues { (k, v) -> if (k == "reminders") listOf(mapOf("id" to "r1", "mode" to "relative", "offsetMinutes" to 15L)) else v }
        val back = CloudModel.taskFromCloud(asStored, "t-1")!!
        assertEquals(task.title, back.title)
        assertEquals(15, back.reminders!!.single().offsetMinutes)
        assertEquals(listOf(1, 5), back.recurrence!!.daysOfWeek)
        assertEquals(CloudModel.fingerprintTask(back), CloudModel.fingerprintTask(back.copy()))
    }

    @Test fun fingerprintIgnoresOwnerButSeesEdits() {
        assertEquals(CloudModel.fingerprintTask(task), CloudModel.fingerprintTask(task.copy()))
        assertTrue(CloudModel.fingerprintTask(task) != CloudModel.fingerprintTask(task.copy(title = "Deck v2")))
    }

    @Test fun noteShapeAndEmptyNotes() {
        val note = NoteItem("n-1", "", "Work", "Today", blocks = listOf(NoteBlock("b1", NoteBlockType.Checklist, "x")))
        assertTrue(CloudModel.isNoteNonEmpty(note))
        assertFalse(CloudModel.isNoteNonEmpty(note.copy(blocks = listOf(NoteBlock("b1", NoteBlockType.Paragraph, " ")))))
        @Suppress("UNCHECKED_CAST")
        val block = (CloudModel.notePayload(note, "u", "Work")["blocks"] as List<Map<String, Any?>>).single()
        assertEquals(false, block["checked"]) // checklist blocks always carry `checked`
        assertEquals("Synced", CloudModel.noteFromCloud(mapOf("title" to "T"), "n-2")!!.updatedAt)
    }

    @Test fun workspacePrefsAreNormalised() {
        val prefs = CloudModel.WorkspacePrefs(
            taskLists = listOf("Work", "Work", " "),
            settings = AppSettings(timeFormat = TimeFormat.H12, completedTaskHistoryMonths = 40),
            decisions = DesignDecisions(visualStyle = VisualStyle.Samsung, accentColor = "#abcdef"),
            recentColors = listOf("#abcdef", "nope"),
            darkMode = true,
        )
        val map = CloudModel.workspaceToMap(prefs)
        assertEquals(listOf("Work"), map["taskLists"])
        @Suppress("UNCHECKED_CAST")
        val settings = map["settings"] as Map<String, Any?>
        assertEquals("12h", settings["timeFormat"])
        assertEquals(11, settings["completedTaskHistoryMonths"])
        @Suppress("UNCHECKED_CAST")
        assertEquals("#ABCDEF", (map["decisions"] as Map<String, Any?>)["accentColor"])
        assertEquals(listOf("#ABCDEF"), map["recentColors"])

        val back = CloudModel.workspaceFromCloud(map)
        assertEquals(VisualStyle.Samsung, back.decisions.visualStyle)
        assertEquals(TimeFormat.H12, back.settings.timeFormat)
        assertEquals(CloudModel.fingerprintWorkspace(prefs), CloudModel.fingerprintWorkspace(back))
    }

    @Test fun mergeKeepsLocalEditsAndTakesRemoteOnlyChanges() {
        val base = task
        val local = base.copy(title = "Deck (local)")
        val remote = base.copy(notes = "remote notes", priority = TaskPriority.Low)
        val merged = TaskMerge.merge(local, remote, base)
        assertEquals("Deck (local)", merged.title)
        assertEquals("remote notes", merged.notes)
        assertEquals(TaskPriority.Low, merged.priority)
    }

    @Test fun conflictingEditsAndNoBasePreferLocal() {
        val local = task.copy(title = "L")
        val remote = task.copy(title = "R")
        assertEquals("L", TaskMerge.merge(local, remote, task).title)
        assertEquals("L", TaskMerge.merge(local, remote, null).title)
    }

    @Test fun subtaskMerge() {
        val base = task.copy(subtasks = listOf(SubTask("a", "A", false), SubTask("b", "B", false)))
        val local = base.copy(subtasks = listOf(SubTask("a", "A", true))) // b deleted locally, a ticked
        val remote = base.copy(subtasks = base.subtasks + SubTask("c", "C", false)) // c added remotely
        val merged = TaskMerge.merge(local, remote, base).subtasks
        assertEquals(listOf("a", "c"), merged.map { it.id })
        assertTrue(merged.first().done)
    }

    @Test fun firedAtMergesAcrossDevices() {
        val base = task
        val remote = base.copy(reminders = listOf(TaskReminder("r1", ReminderMode.Relative, offsetMinutes = 15, firedAt = 99L)))
        val merged = TaskMerge.merge(base.copy(title = "edited"), remote, base)
        assertEquals(99L, merged.reminders!!.single().firedAt)

        // Rescheduled locally: the old firedAt is not carried onto the re-armed reminder.
        val moved = base.copy(timeLabel = "11:30 AM")
        assertNull(TaskMerge.merge(moved, remote, base).reminders!!.single().firedAt)
    }

    @Test fun inboxWithoutRepeatHasNoDate() {
        val local = task.copy(isInbox = true, recurrence = null)
        val merged = TaskMerge.merge(local, task, task)
        assertEquals("", merged.dateKey)
        assertTrue(merged.isInbox)
    }
}

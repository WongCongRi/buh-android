package studio.ai.buh.state

import studio.ai.buh.logic.DateKeys
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.SubTask
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TaskReminder
import java.time.LocalDate

/**
 * Debug-only demo data that reproduces the PNGs in public/screenshots so the native UI can be
 * compared side by side with the web app. Release builds start empty, like the web app
 * (INITIAL_TASKS / INITIAL_EVENTS / INITIAL_NOTES are empty arrays).
 */
object DemoSeed {
    /** web initialData.ts DEMO_SEED_IDS — demo items are dropped before cloud sync starts. */
    val TASK_IDS = setOf("t-1", "t-2", "t-3", "t-4", "t-5", "t-6", "t-7", "t-8")
    val EVENT_IDS = setOf("ev-1", "ev-2", "ev-3", "ev-4", "ev-5", "ev-6")
    val NOTE_IDS = setOf("n-1", "n-2", "n-3")

    fun tasks(today: LocalDate = DateKeys.today()): List<TaskItem> {
        val d0 = DateKeys.toKey(today)
        val d1 = DateKeys.toKey(today.plusDays(1))
        val d2 = DateKeys.toKey(today.plusDays(2))
        return listOf(
            TaskItem(
                id = "t-1", title = "Finalize Q4 product roadmap deck", timeLabel = "10:30 AM", dateKey = d0,
                category = "Work", priority = TaskPriority.High,
                notes = "Include timeline milestones and Fold UX metrics before design review.",
                subtasks = listOf(
                    SubTask("st-1", "Export updated metrics chart", true),
                    SubTask("st-2", "Review slide pacing with Priya", false),
                ),
                reminders = listOf(TaskReminder("rem-1", ReminderMode.Relative, offsetMinutes = 15)),
                source = ItemSource.Local,
            ),
            TaskItem(
                id = "t-2", title = "Send client onboarding checklist", timeLabel = "02:00 PM", dateKey = d0,
                category = "Projects",
                reminders = listOf(TaskReminder("rem-2", ReminderMode.Relative, offsetMinutes = 0)),
                source = ItemSource.Local,
            ),
            TaskItem(id = "t-3", title = "Pick up coffee beans & oat milk", timeLabel = "06:15 PM", dateKey = d0, category = "Personal", source = ItemSource.Local),
            TaskItem(id = "t-4", title = "Prepare sprint retro notes", timeLabel = "09:30 AM", dateKey = d1, category = "Work", source = ItemSource.Local),
            TaskItem(id = "t-5", title = "Book dentist follow-up", timeLabel = "11:00 AM", dateKey = d2, category = "Personal", source = ItemSource.Local),
            TaskItem(
                id = "t-6", title = "Morning mobility stretch", timeLabel = "07:30 AM", dateKey = d0, category = "Personal",
                completed = true, completedAt = "${d0}T07:45:00.000Z", source = ItemSource.Local,
            ),
        )
    }

    fun events(today: LocalDate = DateKeys.today()): List<CalendarEvent> {
        val d0 = DateKeys.toKey(today)
        return listOf(
            CalendarEvent("ev-1", "Design Sync — Adaptive Layout", d0, null, "09:30", "10:15", 45, "Work", location = "Studio Room B", source = ItemSource.Local),
            CalendarEvent("ev-2", "Deep Focus: Prototype Polish", d0, null, "11:00", "12:30", 90, "Focus", location = "Focus block", source = ItemSource.Local),
            CalendarEvent("ev-3", "Coffee Walk with Alex", d0, null, "15:30", "16:15", 45, "Personal", source = ItemSource.Local),
        )
    }

    fun notes(): List<NoteItem> = listOf(
        NoteItem(
            id = "n-1", title = "Weekly Focus & Release Notes", folder = "Work", updatedAt = "Today, 09:42", pinned = true,
            blocks = listOf(
                NoteBlock("b-1", NoteBlockType.Heading, "Key Priorities"),
                NoteBlock("b-2", NoteBlockType.Checklist, "Ship adaptive Fold split-pane navigation", true),
                NoteBlock("b-3", NoteBlockType.Checklist, "Polish reminder notifications with Snooze & Done", true),
                NoteBlock("b-4", NoteBlockType.Checklist, "Prepare final release walkthrough", false),
                NoteBlock("b-5", NoteBlockType.Paragraph, "Keep the interface calm, fast, and effortless one-handed on cover screen and spacious unfolded."),
            ),
        ),
        NoteItem(
            id = "n-2", title = "Architecture Ideas", folder = "Projects", updatedAt = "Yesterday",
            blocks = listOf(NoteBlock("b-6", NoteBlockType.Paragraph, "Offline-first sync queue with instant optimistic UI updates across devices.")),
        ),
        NoteItem(
            id = "n-3", title = "Kyoto Autumn Itinerary", folder = "Personal", updatedAt = "Mon",
            blocks = listOf(NoteBlock("b-7", NoteBlockType.Paragraph, "Philosopher Path early morning walk")),
        ),
    )
}

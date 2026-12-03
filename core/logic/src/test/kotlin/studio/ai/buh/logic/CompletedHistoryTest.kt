package studio.ai.buh.logic

import studio.ai.buh.model.TaskItem
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CompletedHistoryTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private val today = LocalDate.of(2026, 12, 3)

    private fun task(id: String, completed: Boolean, completedAt: String? = null, dateKey: String = "") =
        TaskItem(id = id, title = id, dateKey = dateKey, category = "Personal", completed = completed, completedAt = completedAt)

    @Test
    fun unlimitedShowsEverything() {
        val tasks = listOf(task("a", true, "2020-01-01T00:00:00.000Z"))
        assertNull(CompletedHistory.cutoffMs(0, 0, today, zone))
        assertEquals(CompletedHistory.Result(tasks, 0), CompletedHistory.filter(tasks, 0, 0, today, zone))
    }

    @Test
    fun hidesCompletedBeforeCutoffOnly() {
        val tasks = listOf(
            task("open-old", false, dateKey = "2020-01-01"),
            task("done-old", true, "2026-10-01T10:00:00.000Z"),
            task("done-recent", true, "2026-11-20T10:00:00.000Z"),
            task("done-no-stamp-old", true, dateKey = "2026-09-01"),
            task("done-no-date", true),
        )
        val r = CompletedHistory.filter(tasks, 0, 1, today, zone) // since 3 Nov 2026
        assertEquals(listOf("open-old", "done-recent", "done-no-date"), r.visible.map { it.id })
        assertEquals(2, r.hiddenCount)
    }

    @Test
    fun tickTickCsvMatchesWebFormat() {
        val csv = TickTickCsv.build(
            listOf(
                TaskItem(id = "1", title = "Say \"hi\"", dateKey = "2026-12-03", category = "Work", priority = studio.ai.buh.model.TaskPriority.High),
                TaskItem(id = "2", title = "Done", category = "Inbox", completed = true, priority = studio.ai.buh.model.TaskPriority.Low),
            ),
        )
        assertEquals(
            "Folder Name,Title,Priority,Due Date,Status\n\"Work\",\"Say \"\"hi\"\"\",5,2026-12-03,0\n\"Inbox\",\"Done\",1,,2",
            csv,
        )
    }

    @Test
    fun cutoffDateRollsOverLikeJsDate() {
        assertEquals(LocalDate.of(2026, 3, 3), CompletedHistory.cutoffDate(0, 1, LocalDate.of(2026, 3, 31)))
        assertEquals(LocalDate.of(2025, 12, 3), CompletedHistory.cutoffDate(1, 0, today))
    }
}

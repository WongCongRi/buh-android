package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.model.TaskItem
import java.time.LocalDate

class SortColorQuickAddTest {
    private val today = LocalDate.of(2026, 11, 30)
    private val lists = listOf("Work", "Projects", "Personal")

    private fun task(id: String, title: String, date: String = "2026-11-30", time: String = "No time set", done: Boolean = false, inbox: Boolean = false) =
        TaskItem(id = id, title = title, timeLabel = time, dateKey = date, category = "Work", completed = done, isInbox = inbox)

    @Test fun taskOrdering() {
        val input = listOf(
            task("a", "Done early", time = "07:30 AM", done = true),
            task("b", "Later", time = "02:00 PM"),
            task("c", "Earlier", time = "10:30 AM"),
            task("d", "Untimed today"),
            task("e", "Inbox item", date = "", inbox = true),
            task("f", "Tomorrow", date = "2026-12-01", time = "09:30 AM"),
            task("g", "Alpha", time = "10:30 AM"),
        )
        val sorted = input.sortedWith(TaskSort.tasksAscending).map { it.id }
        assertEquals(listOf("e", "d", "g", "c", "b", "f", "a"), sorted)
    }

    @Test fun hexNormalisationAndPalette() {
        assertEquals("#AABBCC", AccentColors.normalizeHex("abc"))
        assertEquals("#C7DFF1", AccentColors.normalizeHex(" #c7dff1 "))
        assertEquals("#C7DFF1", AccentColors.normalizeHex("zzz"))
        assertTrue(AccentColors.isValidHex("#fff"))
        assertFalse(AccentColors.isValidHex("#ffff"))

        val p = AccentColors.buildPalette("#C7DFF1")
        assertEquals("#0F172A", p.solidFg)
        assertEquals("#B5CBDD", p.solidHoverBg)
        assertTrue(AccentColors.relativeLuminance(AccentColors.hexToRgb(p.textLight)) <= 0.17)
        assertTrue(AccentColors.relativeLuminance(AccentColors.hexToRgb(p.textDark)) >= 0.45)
        assertEquals("#FFFFFF", AccentColors.buildPalette("#1E3A8A").solidFg)
    }

    private val nowZ = java.time.ZonedDateTime.of(2026, 11, 30, 10, 15, 0, 0, java.time.ZoneId.of("Asia/Singapore"))

    @Test fun quickAddWithoutNlpMatchesWeb() {
        val t = QuickAdd.buildTask("  Buy milk ", defaultInbox = false, availableLists = lists, nlpEnabled = false, now = nowZ, nowMs = 42L)!!
        assertEquals("t-42", t.id)
        assertEquals("Buy milk", t.title)
        assertEquals("Work", t.category)
        assertEquals("2026-11-30", t.dateKey)
        assertEquals("No time set", t.timeLabel)
        assertFalse(t.isInbox)

        val inbox = QuickAdd.buildTask("Idea", defaultInbox = false, availableLists = lists, explicitList = "Inbox", now = nowZ)!!
        assertTrue(inbox.isInbox)
        assertEquals("", inbox.dateKey)

        val repeating = QuickAdd.buildTask("Water plants", false, lists, explicitList = "Inbox", explicitRepeat = Recurrence.Preset.Daily, now = nowZ)!!
        assertFalse(repeating.isInbox)
        assertEquals("2026-11-30", repeating.dateKey)

        assertEquals("Inbox", QuickAdd.buildTask("x", defaultInbox = true, availableLists = lists, now = nowZ)!!.category)
        assertNull(QuickAdd.buildTask("   ", false, lists, now = nowZ))
    }
}

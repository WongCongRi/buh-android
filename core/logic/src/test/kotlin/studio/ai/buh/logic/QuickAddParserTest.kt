package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.logic.QuickAddParser.TokenKind
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.TaskPriority
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Hand-checked cases (Monday 30 Nov 2026, 10:15 Singapore time). The exhaustive comparison against
 * the TypeScript lives in QuickAddParityTest.
 */
class QuickAddParserTest {
    private val now = ZonedDateTime.of(2026, 11, 30, 10, 15, 0, 0, ZoneId.of("Asia/Singapore"))
    private fun parse(s: String) = QuickAddParser.parse(s, nlpEnabled = true, defaultInbox = false, now = now, newReminderId = { "r" })

    @Test fun dateTimeListAndRelativeReminder() {
        val p = parse("Call Sam tmrw 3pm #work remind 10m before")
        assertEquals("Call Sam", p.title)
        assertEquals("2026-12-01", p.dateKey)
        assertTrue(p.explicitDate)
        assertEquals("03:00 PM", p.timeLabel)
        assertEquals("Work", p.category)
        assertEquals(listOf(10), p.reminders.map { it.offsetMinutes })
        assertEquals(ReminderMode.Relative, p.reminders.single().mode)
    }

    @Test fun weekdayRecurrenceStartsOnMatchingDay() {
        val p = parse("Gym every mon, wed 7am remind 15m before #personal")
        assertEquals("Gym", p.title)
        assertEquals(RecurrenceRule(RecurrenceFrequency.Weekly, 1, listOf(1, 3)), p.recurrence)
        assertEquals("2026-11-30", p.dateKey) // today is a Monday
        assertFalse(p.explicitDate)
        assertEquals("07:00 AM", p.timeLabel)
        assertEquals("Personal", p.category)
    }

    @Test fun nextWeekdayAndPriority() {
        val p = parse("Report next fri !high")
        assertEquals("Report", p.title)
        assertEquals("2026-12-11", p.dateKey) // Friday of next Mon–Sun week
        assertEquals(TaskPriority.High, p.priority)
    }

    @Test fun dayFirstSlashDateAnd24hTime() {
        val p = parse("Dentist 5/12 at 14:30")
        assertEquals("Dentist", p.title)
        assertEquals("2026-12-05", p.dateKey)
        assertEquals("02:30 PM", p.timeLabel)
    }

    @Test fun inOffsetWithoutClockUnitKeepsNoTime() {
        val p = parse("Pay rent in 2 days")
        assertEquals("Pay rent", p.title)
        assertEquals("2026-12-02", p.dateKey)
        assertEquals("No time set", p.timeLabel)
    }

    @Test fun bareLowIsAPriorityWordLikeTheWeb() {
        val p = parse("fix low battery")
        assertEquals("fix battery", p.title)
        assertEquals(TaskPriority.Low, p.priority)
    }

    @Test fun tokenizerSegments() {
        val segs = QuickAddParser.tokenize("Call Sam tmrw 3pm #work", nlpEnabled = true)
        assertEquals(
            listOf(
                "Call Sam " to TokenKind.Text,
                "tmrw" to TokenKind.Date,
                " " to TokenKind.Text,
                "3pm" to TokenKind.Time,
                " " to TokenKind.Text,
                "#work" to TokenKind.List,
            ),
            segs.map { it.text to it.kind },
        )
    }
}

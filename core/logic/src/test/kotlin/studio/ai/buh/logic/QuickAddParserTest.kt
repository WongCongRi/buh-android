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

    @Test fun bareHighOrLowInsideATitleIsNotAPriority() {
        parse("fix low battery").let {
            assertEquals("fix low battery", it.title)
            assertEquals(TaskPriority.Normal, it.priority)
        }
        parse("high five friday").let {
            assertEquals("high five", it.title)
            assertEquals(TaskPriority.Normal, it.priority)
            assertEquals("2026-12-04", it.dateKey)
        }
    }

    @Test fun bareHighOrLowAsLastWordOrBeforePriorityIsAPriority() {
        parse("Fix bug high tomorrow 3pm").let {
            assertEquals("Fix bug", it.title)
            assertEquals(TaskPriority.High, it.priority)
            assertEquals("2026-12-01", it.dateKey)
        }
        parse("high priority call bank").let {
            assertEquals("call bank", it.title)
            assertEquals(TaskPriority.High, it.priority)
        }
        parse("Water plants low prio").let {
            assertEquals("Water plants", it.title)
            assertEquals(TaskPriority.Low, it.priority)
        }
        parse("Call urgent care").let { assertEquals(TaskPriority.High, it.priority) }
    }

    @Test fun strippingRemovesTheMatchNotAnEarlierCopy() {
        val p = parse("Room 9pm2 9pm")
        assertEquals("Room 9pm2", p.title)
        assertEquals("09:00 PM", p.timeLabel)
    }

    @Test fun leapDayFindsTheNextLeapYear() {
        assertEquals("2028-02-29", parse("Party 29 feb").dateKey)
        assertEquals("2028-02-29", parse("Party 29/2").dateKey)
        assertEquals("2028-02-29", QuickAddParser.parseDateExpression("29 feb", now.withYear(2028).withMonth(1)))
        assertEquals("2032-02-29", QuickAddParser.parseDateExpression("29 feb", now.withYear(2028).withMonth(3)))
        assertEquals(null, QuickAddParser.parseDateExpression("31/4", now))
    }

    @Test fun tokenizerMarksOnlyTrailingBarePriority() {
        val kinds = { s: String -> QuickAddParser.tokenize(s, nlpEnabled = true).map { it.text to it.kind } }
        assertEquals(listOf("high five" to TokenKind.Text), kinds("high five"))
        assertEquals(
            listOf("Fix bug " to TokenKind.Text, "high" to TokenKind.Priority, " " to TokenKind.Text, "tomorrow" to TokenKind.Date),
            kinds("Fix bug high tomorrow"),
        )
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

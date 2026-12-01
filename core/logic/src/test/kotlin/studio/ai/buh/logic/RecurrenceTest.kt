package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.RecurrenceFrequency.Daily
import studio.ai.buh.model.RecurrenceFrequency.Monthly
import studio.ai.buh.model.RecurrenceFrequency.Weekly
import studio.ai.buh.model.RecurrenceFrequency.Yearly
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.SubTask
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskReminder
import java.time.LocalDate

class RecurrenceTest {
    private val today = LocalDate.of(2026, 11, 30)
    private fun next(key: String, rule: RecurrenceRule) = Recurrence.nextOccurrenceDateKey(key, rule, today)

    @Test fun monthlyTasksDriftAtMonthEnd() {
        assertEquals("2026-02-28", next("2026-01-31", RecurrenceRule(Monthly)))
        assertEquals("2026-03-28", next("2026-02-28", RecurrenceRule(Monthly)))
        assertEquals("2029-02-28", next("2028-02-29", RecurrenceRule(Yearly)))
    }

    @Test fun dailyAndWeeklySteps() {
        assertEquals("2026-12-03", next("2026-11-30", RecurrenceRule(Daily, 3)))
        val mwf = RecurrenceRule(Weekly, 1, listOf(1, 3, 5))
        assertEquals("2026-12-04", next("2026-12-02", mwf))
        assertEquals("2026-12-07", next("2026-12-04", mwf))
        assertEquals("2026-12-14", next("2026-12-04", mwf.copy(interval = 2)))
        assertEquals("2026-12-07", next("2026-11-30", RecurrenceRule(Weekly)))
        assertNull(next("2026-12-01", RecurrenceRule(Daily, 1, endDateKey = "2026-12-01")))
    }

    @Test fun eventsAreAnchoredNoDrift() {
        val monthly = RecurrenceRule(Monthly)
        assertTrue(Recurrence.occursOnDate("2026-01-31", monthly, "2026-02-28", today))
        assertTrue(Recurrence.occursOnDate("2026-01-31", monthly, "2026-03-31", today))
        assertFalse(Recurrence.occursOnDate("2026-01-31", monthly, "2026-03-28", today))

        assertTrue(Recurrence.occursOnDate("2026-11-30", RecurrenceRule(Weekly), "2026-12-07", today))
        assertFalse(Recurrence.occursOnDate("2026-11-30", RecurrenceRule(Weekly), "2026-12-08", today))

        val everyOther = RecurrenceRule(Daily, 2)
        assertTrue(Recurrence.occursOnDate("2026-11-30", everyOther, "2026-12-02", today))
        assertFalse(Recurrence.occursOnDate("2026-11-30", everyOther, "2026-12-01", today))
        assertFalse(Recurrence.occursOnDate("2026-11-30", everyOther, "2026-11-28", today))
        assertTrue(Recurrence.occursOnDate("2026-11-30", null, "2026-11-30", today))
    }

    @Test fun multiDayEvents() {
        val ev = CalendarEvent(
            id = "ev", title = "Trip", dateKey = "2026-12-01", endDateKey = "2026-12-03",
            startTime = "Full", endTime = "Full", durationMinutes = 0, calendarName = "Personal",
        )
        assertTrue(Recurrence.eventOccursOnDate(ev, "2026-12-02", today))
        assertFalse(Recurrence.eventOccursOnDate(ev, "2026-12-04", today))
    }

    @Test fun labels() {
        assertEquals("Does not repeat", Recurrence.formatLabel(null, today = today))
        assertEquals("Daily", Recurrence.formatLabel(RecurrenceRule(Daily), today = today))
        assertEquals("1d", Recurrence.formatLabel(RecurrenceRule(Daily), compact = true, today = today))
        val weekdays = RecurrenceRule(Weekly, 1, listOf(1, 2, 3, 4, 5))
        assertEquals("Weekdays", Recurrence.formatLabel(weekdays, today = today))
        assertEquals("M-F", Recurrence.formatLabel(weekdays, compact = true, today = today))
        val mw2 = RecurrenceRule(Weekly, 2, listOf(3, 1))
        assertEquals("Every 2w (Mon, Wed)", Recurrence.formatLabel(mw2, today = today))
        assertEquals("2w M/W", Recurrence.formatLabel(mw2, compact = true, today = today))
        assertEquals("Weekends", Recurrence.formatLabel(RecurrenceRule(Weekly, 1, listOf(0, 6)), today = today))
        assertEquals("Monthly · until 25 Dec", Recurrence.formatLabel(RecurrenceRule(Monthly, 1, endDateKey = "2026-12-25"), today = today))
    }

    @Test fun rruleRoundTrip() {
        val rule = RecurrenceRule(Weekly, 2, listOf(1, 3), "2026-12-25")
        assertEquals("RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE;UNTIL=20261225T235959Z", Recurrence.toGoogleRRule(rule))
        assertEquals(rule, Recurrence.parseGoogleRRule(listOf("RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE;UNTIL=20261225T235959Z")))
        // COUNT ignored, BYDAY read from its last two characters
        assertEquals(
            RecurrenceRule(Weekly, 1, listOf(1, 5)),
            Recurrence.parseGoogleRRule(listOf("EXDATE:x", "RRULE:FREQ=WEEKLY;BYDAY=1MO,FR;COUNT=5")),
        )
        assertNull(Recurrence.parseGoogleRRule(listOf("RRULE:FREQ=HOURLY")))
    }

    @Test fun presets() {
        assertEquals(Recurrence.Preset.Weekly, Recurrence.presetForRule(RecurrenceRule(Weekly, 1, listOf(3))))
        assertNull(Recurrence.presetForRule(RecurrenceRule(Weekly, 1, listOf(1, 3))))
        assertNull(Recurrence.presetForRule(RecurrenceRule(Daily, 2)))
        assertEquals(Recurrence.Preset.None, Recurrence.presetForRule(null))
        assertEquals(listOf(3), Recurrence.ruleFromPreset(Recurrence.Preset.Weekly, "2026-12-02", today)?.daysOfWeek)
        assertNull(Recurrence.ruleFromPreset(Recurrence.Preset.Weekly, "", today)?.daysOfWeek)
    }

    @Test fun nextRecurringInstance() {
        val task = TaskItem(
            id = "t-1", title = "Stretch", timeLabel = "07:30 AM", dateKey = "2026-11-30", category = "Personal",
            completed = true, completedAt = "2026-11-30T08:00:00.000Z",
            subtasks = listOf(SubTask("s1", "Hips", true)),
            reminders = listOf(TaskReminder("r1", ReminderMode.Exact, dateKey = "2026-11-30", time24 = "07:00", firedAt = 1L)),
            recurrence = RecurrenceRule(Daily),
        )
        val nextTask = Recurrence.buildNextRecurringTaskInstance(task, today)
        assertNotNull(nextTask); nextTask!!
        assertEquals("2026-12-01", nextTask.dateKey)
        assertFalse(nextTask.completed)
        assertNull(nextTask.completedAt)
        assertFalse(nextTask.subtasks.single().done)
        assertEquals("2026-12-01", nextTask.reminders!!.single().dateKey)
        assertNull(nextTask.reminders!!.single().firedAt)
        assertNotEquals("r1", nextTask.reminders!!.single().id)
        assertEquals("t-1", nextTask.recurrenceSeriesId)
        assertTrue(nextTask.id.startsWith("t-"))
    }
}

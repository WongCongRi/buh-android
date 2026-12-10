package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import studio.ai.buh.model.ReminderMode
import java.time.ZoneId
import java.time.ZonedDateTime

/** QuickAdd.adoptReminderTime — Monday 30 Nov 2026, 10:15 Singapore time. */
class ReminderTimeAdoptionTest {
    private val now = ZonedDateTime.of(2026, 11, 30, 10, 15, 0, 0, ZoneId.of("Asia/Singapore"))
    private val lists = listOf("Work", "Projects", "Personal")
    private fun build(text: String, explicitList: String? = null) =
        QuickAdd.buildTask(text, defaultInbox = false, availableLists = lists, explicitList = explicitList, now = now)!!

    @Test fun timeOnlyReminderSetsTaskTimeToday() {
        val t = build("Call Sam remind me at 3pm")
        assertEquals("Call Sam", t.title)
        assertEquals("2026-11-30", t.dateKey)
        assertEquals("03:00 PM", t.timeLabel)
        val r = t.reminders!!.single()
        assertEquals(ReminderMode.Relative, r.mode)
        assertEquals(0, r.offsetMinutes)
    }

    @Test fun inOffsetReminderSetsDateAndTime() {
        val t = build("Pay bill remind me in 30mins")
        assertEquals("2026-11-30", t.dateKey)
        assertEquals("10:45 AM", t.timeLabel)
        assertEquals(0, t.reminders!!.single().offsetMinutes)
    }

    @Test fun reminderOnTheTaskDaySetsTheTime() {
        val t = build("Meeting tomorrow remind at 1pm")
        assertEquals("2026-12-01", t.dateKey)
        assertEquals("01:00 PM", t.timeLabel)
    }

    @Test fun reminderOnADifferentDayIsLeftAlone() {
        val t = build("Party sat remind fri 5pm")
        assertEquals("2026-12-05", t.dateKey)
        assertEquals("No time set", t.timeLabel)
        val r = t.reminders!!.single()
        assertEquals(ReminderMode.Exact, r.mode)
        assertEquals("2026-12-04", r.dateKey)
        assertEquals("17:00", r.time24)
    }

    @Test fun existingTaskTimeWins() {
        val t = build("Meeting 3pm remind at 1pm")
        assertEquals("03:00 PM", t.timeLabel)
        assertEquals(ReminderMode.Exact, t.reminders!!.single().mode)
    }

    @Test fun passedReminderTimeMeansTomorrow() {
        val t = build("Gym remind me at 8am")
        assertEquals("2026-12-01", t.dateKey)
        assertEquals("08:00 AM", t.timeLabel)
    }

    @Test fun laterReminderTimeStaysToday() {
        val early = now.withHour(7).withMinute(0)
        val t = QuickAdd.buildTask("Gym remind me at 8am", defaultInbox = false, availableLists = lists, now = early)!!
        assertEquals("2026-11-30", t.dateKey)
        assertEquals("08:00 AM", t.timeLabel)
    }

    @Test fun reminderAtTheCurrentMinuteMeansTomorrow() {
        assertEquals("2026-12-01", build("Stretch remind at 10:15am").dateKey)
    }

    @Test fun explicitTodayKeepsAPassedTime() {
        val t = build("Gym today remind at 8am")
        assertEquals("2026-11-30", t.dateKey)
        assertEquals("08:00 AM", t.timeLabel)
    }

    @Test fun timedTaskGetsTheNextReminderOccurrence() {
        val r = build("Meeting 3pm remind at 8am").reminders!!.single()
        assertEquals("2026-12-01", r.dateKey)
        assertEquals("08:00", r.time24)
    }

    @Test fun inboxCaptureWithReminderBecomesScheduled() {
        val t = build("Idea remind me at 3pm", explicitList = "Inbox")
        assertFalse(t.isInbox)
        assertEquals("2026-11-30", t.dateKey)
        assertEquals("03:00 PM", t.timeLabel)
    }
}

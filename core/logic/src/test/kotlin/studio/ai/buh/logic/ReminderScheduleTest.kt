package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskReminder
import studio.ai.buh.model.TimeFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderScheduleTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private val rel15 = TaskReminder("r1", ReminderMode.Relative, offsetMinutes = 15)
    private val task = TaskItem(id = "t1", title = "Deck", timeLabel = "10:30 AM", dateKey = "2026-11-30", category = "Work", reminders = listOf(rel15))

    @Test fun relativeTriggerCountsBackFromTaskTime() {
        assertEquals(ms(2026, 11, 30, 10, 15), ReminderSchedule.triggerMs(task, rel15, zone))
    }

    @Test fun untimedTaskDefaultsTo9amAndInboxHasNoTrigger() {
        val untimed = task.copy(timeLabel = "No time set")
        assertEquals(ms(2026, 11, 30, 8, 45), ReminderSchedule.triggerMs(untimed, rel15, zone))
        assertNull(ReminderSchedule.triggerMs(task.copy(isInbox = true), rel15, zone))
    }

    @Test fun exactTriggerUsesLocalDateAndTime() {
        // Singapore has no daylight saving, so every local time exists.
        val exact = TaskReminder("r2", ReminderMode.Exact, dateKey = "2028-02-29", time24 = "01:30")
        assertEquals(ms(2028, 2, 29, 1, 30), ReminderSchedule.triggerMs(task, exact, zone))
        assertNull(ReminderSchedule.triggerMs(task, exact.copy(time24 = null), zone))
    }

    @Test fun relativeTriggerCrossesMidnight() {
        // 15m before a 00:10 task on 1 Jan 2027 fires at 23:55 on 31 Dec 2026.
        val early = task.copy(dateKey = "2027-01-01", timeLabel = "12:10 AM")
        assertEquals(ms(2026, 12, 31, 23, 55), ReminderSchedule.triggerMs(early, rel15, zone))
    }

    @Test fun bodyMatchesWebFormat() {
        val today = LocalDate.of(2026, 11, 30)
        assertEquals("15m before · 10:30 · Work", ReminderSchedule.body(task, rel15, TimeFormat.H24, today))
        val exact = TaskReminder("r2", ReminderMode.Exact, dateKey = "2026-12-01", time24 = "09:00")
        assertEquals("Scheduled reminder · Tmrw 09:00 · Work", ReminderSchedule.body(task, exact, TimeFormat.H24, today))
    }

    @Test fun upcomingSkipsPastFiredCompletedAndBlocked() {
        val now = ms(2026, 11, 30, 9, 0)
        val past = TaskReminder("p", ReminderMode.Exact, dateKey = "2026-11-30", time24 = "08:00")
        val fired = rel15.copy(id = "f", firedAt = 1L)
        val tasks = listOf(
            task.copy(reminders = listOf(rel15, past, fired)),
            task.copy(id = "t2", completed = true),
        )
        val up = ReminderSchedule.upcoming(tasks, now, emptyMap(), TimeFormat.H24, zone)
        assertEquals(listOf("t1:r1"), up.map { it.pairKey })
        assertEquals("buh-reminder-t1-r1", up.single().tag)

        val blocked = mapOf(ReminderSchedule.pairKey("t1", "r1") to ms(2026, 11, 30, 11, 0))
        assertTrue(ReminderSchedule.upcoming(tasks, now, blocked, TimeFormat.H24, zone).isEmpty())
        assertFalse(ReminderSchedule.isBlocked(mapOf("t1:r1" to 0L), "t1", "r1", ms(2026, 11, 30, 10, 15)))
    }

    @Test fun snoozeAndDone() {
        val now = ms(2026, 11, 30, 10, 15)
        val snoozed = ReminderSchedule.snoozedReminder(now, zone = zone, id = "s")
        assertEquals("2026-11-30", snoozed.dateKey)
        assertEquals("10:25", snoozed.time24)

        val afterSnooze = ReminderSchedule.snooze(listOf(task), "t1", "r1", now, snoozed).single()
        assertEquals(now, afterSnooze.reminders!![0].firedAt)
        assertEquals("s", afterSnooze.reminders!![1].id)

        val daily = task.copy(recurrence = RecurrenceRule(RecurrenceFrequency.Daily))
        val result = ReminderSchedule.done(listOf(daily), "t1", now, "2026-11-30T10:15:00Z")
        assertEquals(2, result.tasks.size)
        assertEquals("2026-12-01", result.next!!.dateKey)
        assertTrue(result.tasks.last().completed)
        assertEquals(now, result.tasks.last().reminders!!.single().firedAt)
        assertEquals("Deck", result.title)
    }
}

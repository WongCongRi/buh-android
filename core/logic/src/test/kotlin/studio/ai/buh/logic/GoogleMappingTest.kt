package studio.ai.buh.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.model.FULL_DAY
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TaskReminder
import studio.ai.buh.model.TimeFormat
import java.time.ZoneId

/** Google Tasks / Calendar mapping (googleTasks.ts, googleCalendar.ts). Clock: Singapore. */
class GoogleMappingTest {
    private val sg = ZoneId.of("Asia/Singapore")
    private val today = "2026-11-30"
    private val list = GoogleMapping.TaskList("L1", "Work")
    private fun obj(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun notesMetadataRoundTrip() {
        val rule = RecurrenceRule(RecurrenceFrequency.Weekly, 1, listOf(1, 3))
        val reminders = listOf(
            TaskReminder("a", ReminderMode.Relative, offsetMinutes = 0),
            TaskReminder("b", ReminderMode.Relative, offsetMinutes = 90),
            TaskReminder("c", ReminderMode.Exact, dateKey = "2026-12-01", time24 = "08:05"),
        )
        val notes = GoogleMapping.composeNotes("Bring slides", "02:30 PM", rule, reminders, TimeFormat.H24)
        assertTrue(notes.startsWith("Bring slides\n\n⏰ Time: 14:30\n↻ Repeat: "))
        assertTrue(notes.contains("[RRULE:FREQ=WEEKLY;BYDAY=MO,WE]"))
        assertTrue(notes.endsWith("🔔 Notify: At time, 90m before, 2026-12-01 08:05"))

        val meta = GoogleMapping.extractMeta(notes, "g1")
        assertEquals("Bring slides", meta.cleanNotes)
        assertEquals("02:30 PM", meta.timeLabel)
        assertEquals(rule, meta.recurrence)
        assertEquals(listOf(0, 90, null), meta.reminders!!.map { it.offsetMinutes })
        assertEquals("08:05", meta.reminders!![2].time24)
    }

    @Test
    fun explicitNoRemindersSurvives() {
        val notes = GoogleMapping.composeNotes("", NO_TIME_SET, null, emptyList(), TimeFormat.H12)
        assertEquals("🔔 Notify: None", notes)
        assertEquals(emptyList<TaskReminder>(), GoogleMapping.extractMeta(notes).reminders)
    }

    @Test
    fun mapsTaskWithDueAndDefaultReminder() {
        val item = obj("""{"id":"g1","title":"Call at 3pm","status":"needsAction","due":"2026-12-02T00:00:00.000Z","notes":"hello"}""")
        val r = GoogleMapping.mapTask(item, list, emptyList(), sg, today)!!
        val t = r.task
        assertEquals("gtask-L1-g1", t.id)
        assertEquals("2026-12-02", t.dateKey)
        assertEquals("03:00 PM", t.timeLabel) // from the title
        assertEquals("Work", t.category)
        assertFalse(t.isInbox)
        assertEquals(ItemSource.Google, t.source)
        assertEquals("gtask-due-g1", t.reminders!!.single().id)
        assertFalse(r.explicitReminders)
    }

    @Test
    fun untimedTaskGetsNoDefaultReminder() {
        val item = obj("""{"id":"g2","title":"Buy milk","status":"needsAction","due":"2026-12-02T00:00:00.000Z"}""")
        val t = GoogleMapping.mapTask(item, list, emptyList(), sg, today)!!.task
        assertEquals(NO_TIME_SET, t.timeLabel)
        assertEquals(null, t.reminders)
        // Older data that already carries the automatic reminder never schedules it.
        val rem = TaskReminder("gtask-due-g2", studio.ai.buh.model.ReminderMode.Relative, offsetMinutes = 0)
        assertEquals(null, ReminderSchedule.triggerMs(t.copy(reminders = listOf(rem)), rem))
    }

    @Test
    fun undatedTaskIsInboxWithoutReminders() {
        val item = obj("""{"id":"g2","title":"Someday","status":"needsAction"}""")
        val t = GoogleMapping.mapTask(item, list, emptyList(), sg, today)!!.task
        assertTrue(t.isInbox)
        assertEquals("", t.dateKey)
        assertEquals(NO_TIME_SET, t.timeLabel)
        assertNull(t.reminders)
    }

    @Test
    fun childTasksBecomeSubtasks() {
        val items = listOf(
            obj("""{"id":"p","title":"Parent"}"""),
            obj("""{"id":"c1","title":"Child","parent":"p","status":"completed"}"""),
            obj("""{"id":"x","title":"Gone","deleted":true}"""),
        )
        val mapped = GoogleMapping.mapTaskList(items, list, sg, today)
        assertEquals(1, mapped.size)
        assertEquals("gsub-c1", mapped[0].task.subtasks.single().id)
        assertTrue(mapped[0].task.subtasks.single().done)
    }

    @Test
    fun pushKeyIgnoresDisplayFormatAndFiring() {
        val t = TaskItem(
            id = "t", title = "A", timeLabel = "09:00 AM", dateKey = "2026-12-01", category = "Work",
            reminders = listOf(TaskReminder("r", ReminderMode.Relative, offsetMinutes = 0)),
        )
        val fired = t.copy(reminders = listOf(TaskReminder("r2", ReminderMode.Relative, offsetMinutes = 0, firedAt = 5L)), priority = TaskPriority.High)
        assertEquals(GoogleMapping.pushKey(t), GoogleMapping.pushKey(fired))
        assertTrue(GoogleMapping.pushKey(t) != GoogleMapping.pushKey(t.copy(dateKey = "2026-12-02")))
    }

    @Test
    fun taskBodyClearsDueForInbox() {
        val t = TaskItem(id = "t", title = " ", category = "Work", isInbox = true)
        val body = GoogleMapping.taskBody(t, TimeFormat.H24, forCreate = false)
        assertEquals("(Untitled task)", body["title"].toString().trim('"'))
        assertEquals("null", body["due"].toString())
        assertEquals("\"needsAction\"", body["status"].toString())
    }

    @Test
    fun refreshKeepsLocalOnlyDetails() {
        val prev = TaskItem(
            id = "local-1", title = "Old", timeLabel = "09:00 AM", dateKey = "2026-12-01", category = "Work",
            priority = TaskPriority.High, source = ItemSource.Google, googleTaskId = "g1",
            reminders = listOf(TaskReminder("keep", ReminderMode.Relative, offsetMinutes = 0, firedAt = 10L)),
        )
        val item = obj("""{"id":"g1","title":"New","status":"needsAction","due":"2026-12-01T00:00:00.000Z"}""")
        val remote = GoogleMapping.mapTask(item, list, emptyList(), sg, today)!!
        val merged = GoogleMapping.refreshFromRemote(prev, remote)
        assertEquals("local-1", merged.id)
        assertEquals("New", merged.title)
        assertEquals("09:00 AM", merged.timeLabel)
        assertEquals(TaskPriority.High, merged.priority)
        assertEquals(10L, merged.reminders!!.single().firedAt) // schedule unchanged: stays fired

        val moved = obj("""{"id":"g1","title":"New","status":"needsAction","due":"2026-12-03T00:00:00.000Z"}""")
        val rearmed = GoogleMapping.refreshFromRemote(prev, GoogleMapping.mapTask(moved, list, emptyList(), sg, today)!!) { "fresh" }
        assertEquals("fresh", rearmed.reminders!!.single().id)
        assertNull(rearmed.reminders!!.single().firedAt)
    }

    @Test
    fun mapsTimedEventInPhoneZone() {
        val item = obj(
            """{"id":"e1","summary":"Standup","start":{"dateTime":"2026-12-01T01:30:00Z"},"end":{"dateTime":"2026-12-01T02:15:00Z"}}""",
        )
        val ev = GoogleMapping.mapEvent(item, sg)!!
        assertEquals("gcal-e1", ev.id)
        assertEquals("2026-12-01", ev.dateKey)
        assertEquals("09:30", ev.startTime)
        assertEquals("10:15", ev.endTime)
        assertEquals(45, ev.durationMinutes)
        assertEquals("Google Calendar", ev.calendarName)
    }

    @Test
    fun mapsAllDayEventWithExclusiveEnd() {
        val item = obj("""{"id":"e2","summary":"Trip","start":{"date":"2026-12-04"},"end":{"date":"2026-12-07"}}""")
        val ev = GoogleMapping.mapEvent(item, sg)!!
        assertEquals(FULL_DAY, ev.startTime)
        assertEquals("2026-12-06", ev.endDateKey)
    }

    @Test
    fun skipsCancelledAndReminderMirrorEvents() {
        assertNull(GoogleMapping.mapEvent(obj("""{"id":"e3","status":"cancelled","start":{"date":"2026-12-04"}}"""), sg))
        assertNull(
            GoogleMapping.mapEvent(
                obj("""{"id":"e4","start":{"date":"2026-12-04"},"extendedProperties":{"private":{"buhReminderSync":"1"}}}"""),
                sg,
            ),
        )
    }

    @Test
    fun eventBodyUsesPhoneZone() {
        val ev = studio.ai.buh.model.CalendarEvent(
            id = "x", title = "Focus", dateKey = "2026-12-01", startTime = "09:00", endTime = "10:30",
            durationMinutes = 90, calendarName = "Work",
        )
        val body = GoogleMapping.eventBody(ev, sg)
        assertEquals("\"2026-12-01T09:00:00+08:00\"", body["start"]!!.jsonObject["dateTime"].toString())
        assertEquals("\"Asia/Singapore\"", body["end"]!!.jsonObject["timeZone"].toString())
        assertEquals("\"Created from buh. (Work)\"", body["description"].toString())
    }

    @Test
    fun overnightEventEndsNextDay() {
        val ev = studio.ai.buh.model.CalendarEvent(
            id = "x", title = "Night shift", dateKey = "2026-12-01", startTime = "23:00", endTime = "01:00",
            durationMinutes = 120, calendarName = "Work",
        )
        val body = GoogleMapping.eventBody(ev, sg)
        assertEquals("\"2026-12-02T01:00:00+08:00\"", body["end"]!!.jsonObject["dateTime"].toString())
    }
}

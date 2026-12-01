package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.model.TimeFormat
import java.time.LocalDate

class TimeAndDateTest {
    // Monday 30 Nov 2026 — the date shown in public/screenshots
    private val today = LocalDate.of(2026, 11, 30)

    @Test fun parsesStoredAnd24hTimes() {
        assertEquals(TimeFormats.HourMinute(7, 15), TimeFormats.parseTo24hParts("07:15 AM"))
        assertEquals(TimeFormats.HourMinute(0, 0), TimeFormats.parseTo24hParts("12:00 AM"))
        assertEquals(TimeFormats.HourMinute(12, 30), TimeFormats.parseTo24hParts("12:30 pm"))
        assertEquals(TimeFormats.HourMinute(9, 5), TimeFormats.parseTo24hParts("9:05"))
        assertNull(TimeFormats.parseTo24hParts("13:00 PM"))
        assertNull(TimeFormats.parseTo24hParts("24:00"))
        assertNull(TimeFormats.parseTo24hParts("No time set"))
        assertNull(TimeFormats.parseTo24hParts("Full"))
    }

    @Test fun formatsTimeDisplay() {
        assertEquals("10:30", TimeFormats.formatTimeDisplay("10:30 AM", TimeFormat.H24))
        assertEquals("18:15", TimeFormats.formatTimeDisplay("06:15 PM", TimeFormat.H24))
        assertEquals("6:15 PM", TimeFormats.formatTimeDisplay("06:15 PM", TimeFormat.H12))
        assertEquals("3p", TimeFormats.formatTimeDisplay("03:00 PM", TimeFormat.H12, compact = true))
        assertEquals("3:30p", TimeFormats.formatTimeDisplay("03:30 PM", TimeFormat.H12, compact = true))
        assertEquals("Full", TimeFormats.formatTimeDisplay("Full", TimeFormat.H12))
        assertEquals("garbage", TimeFormats.formatTimeDisplay("garbage"))
        assertEquals("12:05 AM", TimeFormats.toStoredLabel(0, 5))
        assertEquals("02:00 PM", TimeFormats.toStoredLabel(14, 0))
    }

    @Test fun relativeTaskDates() {
        val t = DateLabels.formatRelativeTaskDate("2026-11-30", today = today)
        assertEquals("Today", t.label); assertTrue(t.isToday); assertFalse(t.isOverdue)

        val y = DateLabels.formatRelativeTaskDate("2026-11-29", compact = true, today = today)
        assertEquals("Yest", y.label); assertEquals("Yesterday", y.fullLabel); assertTrue(y.isOverdue)

        assertEquals("Tmrw", DateLabels.formatRelativeTaskDate("2026-12-01", compact = true, today = today).label)
        assertEquals("Tomorrow", DateLabels.formatRelativeTaskDate("2026-12-01", today = today).label)
        assertEquals("02 Dec", DateLabels.formatRelativeTaskDate("2026-12-02", today = today).label)
        assertEquals("05/01/2027", DateLabels.formatRelativeTaskDate("2027-01-05", today = today).label)
        assertEquals("Fri, 04 Dec", DateLabels.formatRelativeTaskDate("2026-12-04", includeMonthDayForRelative = true, today = today).label)
        assertEquals("Today, 30 Nov", DateLabels.formatRelativeTaskDate("2026-11-30", includeMonthDayForRelative = true, today = today).label)
        assertEquals("No date", DateLabels.formatRelativeTaskDate("", today = today).label)
        assertTrue(DateLabels.formatRelativeTaskDate("2026-11-01", today = today).isOverdue)
    }

    @Test fun dayMetaAndWeeks() {
        assertEquals("Mon, 30 Nov", DateLabels.dayMeta("2026-11-30", today).compactLabel)
        assertEquals("Monday, 30 November 2026", DateLabels.dayMeta("2026-11-30", today).fullLabel)
        val week = DateLabels.weekDaysFor("2026-12-02", today)
        assertEquals("2026-11-30", week.first().dateKey)
        assertEquals("2026-12-06", week.last().dateKey)
        assertEquals("2026-12-07", DateLabels.targetDateForWeekStep("2026-12-02", 1, today))
        assertEquals("2026-11-29", DateLabels.targetDateForWeekStep("2026-12-02", -1, today))
    }

    @Test fun monthGridIsMondayFirst() {
        val grid = DateLabels.monthGrid(2026, 12, today) // 1 Dec 2026 is a Tuesday
        assertEquals(35, grid.size)
        assertNull(grid[0])
        assertEquals("1", grid[1]?.dayNum)
        assertEquals("31", grid[31]?.dayNum)
    }

    @Test fun durations() {
        assertEquals("45m", DateLabels.formatDurationLabel(45))
        assertEquals("1h 30m", DateLabels.formatDurationLabel(90))
        assertEquals("1d 1h", DateLabels.formatDurationLabel(1500))
        assertEquals("0m", DateLabels.formatDurationLabel(0))
    }

    @Test fun dateKeyParsingMatchesJsOverflow() {
        assertEquals(LocalDate.of(2026, 3, 3), DateKeys.parse("2026-02-31", today))
        assertEquals(today, DateKeys.parse("", today))
        assertEquals("2026-12-03", DateKeys.addDays("2026-11-30", 3, today))
        assertEquals(-2, DateKeys.diffDays("2026-12-02", "2026-11-30", today))
        assertEquals("2026-11-30", DateKeys.mondayKey("2026-12-06", today))
    }
}

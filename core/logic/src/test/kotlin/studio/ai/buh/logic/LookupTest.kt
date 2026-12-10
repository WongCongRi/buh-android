package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.LookupEntry
import studio.ai.buh.model.LookupMedia
import studio.ai.buh.model.LookupMediaType
import studio.ai.buh.model.LookupSource
import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TimeFormat
import java.time.LocalTime

class LookupTest {
    private val today = "2026-12-02"

    @Test
    fun suggestionsRankUpcomingItemsFirstThenANote() {
        val tasks = listOf(
            TaskItem(id = "t1", title = "Buy espresso", timeLabel = "06:00 PM", dateKey = today, category = "Personal"),
            TaskItem(id = "t2", title = "Draft Kotlin proposal", timeLabel = "10:00 AM", dateKey = today, category = "Work"),
            TaskItem(id = "t3", title = "Done thing", dateKey = today, category = "Work", completed = true),
        )
        val events = listOf(CalendarEvent(id = "e1", title = "Trail walk", dateKey = "2026-12-03", startTime = "07:00", endTime = "08:00", durationMinutes = 60, calendarName = "Personal"))
        val notes = listOf(NoteItem(id = "n1", title = "Morning routine", folder = "Personal", updatedAt = "Today, 08:00"))
        val s = Lookup.suggestions(tasks, events, notes, TimeFormat.H24, today, LocalTime.of(9, 30))
        assertEquals(
            listOf(
                "Kotlin Multiplatform vs native Android Room migration guide",
                "Best freshly roasted espresso beans & roast date tips",
                "Current weather & sunset time for Trail walk",
                "Focused 3-priority morning planning tips",
            ),
            s.map { it.prompt },
        )
        assertEquals(listOf("10:00", "18:00", "Tmrw", "Note"), s.map { it.badge })
    }

    @Test
    fun noItemsGivesTheFallbackChecks() {
        assertEquals(listOf("fallback-1", "fallback-2"), Lookup.suggestions(emptyList(), emptyList(), emptyList(), TimeFormat.H24, today).map { it.id })
    }

    @Test
    fun offlineLookupSearchesSavedItems() {
        val tasks = listOf(TaskItem(id = "t1", title = "Renew passport", dateKey = today, category = "Personal"))
        val notes = listOf(NoteItem(id = "n1", title = "Passport", folder = "Personal", updatedAt = "", blocks = listOf(NoteBlock("b", NoteBlockType.Paragraph, "Photos at the post office"))))
        val answer = Lookup.offlineAnswer("passport", tasks, emptyList(), notes)
        assertEquals(
            "**Saved tasks (1)**\n- Renew passport ($today · No time set · Personal)\n**Saved notes (1)**\n- **Passport**: Photos at the post office",
            answer,
        )
        assertTrue(Lookup.offlineAnswer("zebra", tasks, emptyList(), notes).startsWith("Offline workspace lookup found no"))
    }

    @Test
    fun parsesTheServerResponseAndBuildsTheRequest() {
        val r = Lookup.parseResponse(
            """{"answer":"Hi","sources":[{"title":"A","uri":"https://a.com/x"},{"title":"no uri"}],
               "media":[{"id":"m1","type":"video","title":"V","url":"https://v"},{"type":"image"}],"webSearchQueries":["q"]}""",
        )
        assertEquals("Hi", r.answer)
        assertEquals(listOf(LookupSource("A", "https://a.com/x")), r.sources)
        assertEquals(1, r.media.size)
        assertEquals(LookupMediaType.Video, r.media[0].type)
        val body = Lookup.requestBody("next?", listOf(LookupEntry("qc-1", "first", "answer")), null)
        assertEquals("""{"prompt":"next?","history":[{"role":"user","text":"first"},{"role":"model","text":"answer"}]}""", body)
        assertEquals("a.com", Lookup.formatDomain("https://www.a.com/x"))
    }

    @Test
    fun cloudRoundTripKeepsTheEntry() {
        val e = LookupEntry(
            id = "qc-1764650000000", prompt = "p", answer = "a",
            sources = listOf(LookupSource("S", "https://s")),
            media = listOf(LookupMedia(id = "m1", url = "https://img", title = "I")),
            timestamp = "09:00", usedAgenda = true, savedNote = true, savedNoteId = "n-1",
        )
        val payload = Lookup.payload(e, "uid")
        assertEquals(1764650000000L, payload["orderMs"])
        @Suppress("UNCHECKED_CAST")
        val back = Lookup.fromCloud(payload.filterValues { it != null } as Map<String, Any?>, "qc-1764650000000", null)!!
        assertEquals(e, back.first)
        assertEquals(Lookup.fingerprint(e), Lookup.fingerprint(back.first))
    }

    @Test
    fun markdownBlocksAndInlineSpans() {
        val md = "# Title\nIntro line\ncontinued\n\n- one\n  - two\n1. first\n> quote\n---\n| A | B |\n|:--|--:|\n| 1 | 2 |\n```kt\nval x = 1\n```"
        val blocks = LookupMarkdown.parse(md)
        assertEquals(LookupMarkdown.Block.Heading(1, "Title"), blocks[0])
        assertEquals(LookupMarkdown.Block.Paragraph("Intro line continued"), blocks[1])
        assertEquals(LookupMarkdown.Block.Bullets(listOf(LookupMarkdown.Item("one", 0), LookupMarkdown.Item("two", 1))), blocks[2])
        assertEquals(LookupMarkdown.Block.Numbered(listOf(LookupMarkdown.Item("first", 0, "1"))), blocks[3])
        assertEquals(LookupMarkdown.Block.Quote(listOf("quote")), blocks[4])
        assertEquals(LookupMarkdown.Block.Rule, blocks[5])
        assertEquals(
            LookupMarkdown.Block.Table(listOf("A", "B"), listOf(LookupMarkdown.Align.Left, LookupMarkdown.Align.Right), listOf(listOf("1", "2"))),
            blocks[6],
        )
        assertEquals(LookupMarkdown.Block.Code("kt", "val x = 1"), blocks[7])

        val spans = LookupMarkdown.inline("a **b** [c](https://c.com) `d` _e_")
        assertEquals(
            listOf(
                LookupMarkdown.Inline.Text("a "),
                LookupMarkdown.Inline.Bold(listOf(LookupMarkdown.Inline.Text("b"))),
                LookupMarkdown.Inline.Text(" "),
                LookupMarkdown.Inline.Link(listOf(LookupMarkdown.Inline.Text("c")), "https://c.com"),
                LookupMarkdown.Inline.Text(" "),
                LookupMarkdown.Inline.Code("d"),
                LookupMarkdown.Inline.Text(" "),
                LookupMarkdown.Inline.Italic(listOf(LookupMarkdown.Inline.Text("e"))),
            ),
            spans,
        )
    }

    @Test
    fun markdownHeadingKeepsAttachedHashAndRuleAfterPipeText() {
        assertEquals(LookupMarkdown.Block.Heading(2, "Learn C#"), LookupMarkdown.parse("## Learn C#")[0])
        assertEquals(LookupMarkdown.Block.Heading(1, "Title"), LookupMarkdown.parse("# Title ##")[0])
        val blocks = LookupMarkdown.parse("either a | b\n---\nafter")
        assertEquals(LookupMarkdown.Block.Rule, blocks[1])
    }
}

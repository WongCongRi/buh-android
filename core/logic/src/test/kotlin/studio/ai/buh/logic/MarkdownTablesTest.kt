package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownTablesTest {
    @Test
    fun columnsArePaddedToTheWidestCell() {
        val raw = "Intro\n| Name | Qty |\n|---|:-:|\n| Apples | 3 |\n| Kiwi | 12 |\nAfter"
        val l = MarkdownTables.layout(raw)!!
        assertEquals(
            "Intro\n" +
                "| Name   | Qty |\n" +
                "|--------|:---:|\n" +
                "| Apples | 3   |\n" +
                "| Kiwi   | 12  |\n" +
                "After",
            l.padded(raw),
        )
        assertEquals(4, l.lines.size)
    }

    @Test
    fun caretMapsAroundPadding() {
        val raw = "| a | b |\n|-|-|\n| ccc | d |"
        val l = MarkdownTables.layout(raw)!!
        val padded = l.padded(raw)
        assertEquals("| a   | b |\n|-----|---|\n| ccc | d |", padded)
        // Caret right after "a " (before its padding) stays there.
        assertEquals(4, l.toPadded(4))
        // Inside the padding maps back to the end of the cell's text.
        assertEquals(4, l.fromPadded(5))
        // After the padding, positions shift by the padding length, both ways.
        val rawB = raw.indexOf('b')
        assertEquals(padded.indexOf('b'), l.toPadded(rawB))
        assertEquals(rawB, l.fromPadded(padded.indexOf('b')))
        // The end of the text round-trips.
        assertEquals(raw.length, l.fromPadded(l.toPadded(raw.length)))
    }

    @Test
    fun noSeparatorMeansNoTable() {
        assertNull(MarkdownTables.layout("a | b\nc | d"))
        assertNull(MarkdownTables.layout("---\ntext"))
    }
}

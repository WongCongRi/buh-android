package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem

class DriveNotesTest {
    private val note = NoteItem(
        id = "n-1", title = "Trip", folder = "Personal", updatedAt = "Today, 09:42",
        blocks = listOf(
            NoteBlock("b1", NoteBlockType.Heading, "Day 1"),
            NoteBlock("b2", NoteBlockType.Paragraph, "Arrive at noon"),
            NoteBlock("b3", NoteBlockType.Checklist, "Book hotel", checked = true),
            NoteBlock("b4", NoteBlockType.Checklist, "Rail pass", checked = false),
            NoteBlock("b5", NoteBlockType.Bullet, "Kiyomizu-dera"),
            NoteBlock("b6", NoteBlockType.Paragraph, ""),
        ),
    )

    @Test
    fun roundTripsThroughDocsPlainTextExport() {
        val text = DriveNotes.toPlainText(note)
        assertEquals("# Day 1\nArrive at noon\n☑ Book hotel\n☐ Rail pass\n• Kiyomizu-dera\n", text)
        // Docs exports with a BOM and CRLF line endings.
        val exported = "﻿" + text.replace("\n", "\r\n") + "\r\n"
        val parsed = DriveNotes.fromPlainText(exported, note.blocks) { "new-$it" }
        assertEquals(note.blocks.dropLast(1), parsed) // trailing empty line is trimmed
    }

    @Test
    fun editsMadeInDocsKeepBlockIdsWhereTypesMatch() {
        val parsed = DriveNotes.fromPlainText("# Day 1 (updated)\n- new bullet\n[x] done", note.blocks) { "new-$it" }
        assertEquals("b1", parsed[0].id)
        assertEquals("Day 1 (updated)", parsed[0].text)
        assertEquals(NoteBlockType.Bullet, parsed[1].type)
        assertEquals("new-1", parsed[1].id)
        assertEquals(NoteBlockType.Checklist, parsed[2].type)
        assertEquals(true, parsed[2].checked)
        assertEquals("b3", parsed[2].id)
    }

    @Test
    fun paragraphLineBreaksSurviveTheRoundTrip() {
        val md = note.copy(
            blocks = listOf(
                NoteBlock("p1", NoteBlockType.Paragraph, "# Plan\n\nFirst line\n- dash item\n**bold** end"),
                NoteBlock("c1", NoteBlockType.Checklist, "Pack", checked = false),
                NoteBlock("p2", NoteBlockType.Paragraph, "## Solo heading line"),
            ),
        )
        val text = DriveNotes.toPlainText(md)
        assertEquals("# Plan\n\nFirst line\n- dash item\n**bold** end\n☐ Pack\n## Solo heading line", text)
        val exported = "﻿" + text.replace("\n", "\r\n") + "\r\n"
        assertTrue(DriveNotes.sameBody(exported, md))
        assertEquals(md.blocks, DriveNotes.fromPlainText(exported, md.blocks) { "new-$it" })
        // A line added in Docs inside the paragraph stays in it.
        val edited = DriveNotes.fromPlainText("# Plan\n\nFirst line\n- dash item\n**bold** end\n☐ Pack\n## Solo heading line\nAdded", md.blocks) { "new-$it" }
        assertEquals("# Plan\n\nFirst line\n- dash item\n**bold** end", edited[0].text)
        // A line added in Docs right after a paragraph joins that paragraph.
        assertEquals("## Solo heading line\nAdded", edited.last().text)
    }

    @Test
    fun oneBlankLineStaysOneBlankLine() {
        val exported = "﻿P - Person\r\n\r\nOther Objects\r\n"
        // Read back with no matching previous paragraph (e.g. after an edit in Docs).
        val parsed = DriveNotes.fromPlainText(exported, emptyList()) { "p$it" }
        assertEquals(listOf(NoteBlock("p0", NoteBlockType.Paragraph, "P - Person\n\nOther Objects")), parsed)
        // Notes already split into separate blocks (text, empty, text) join back the same way.
        val split = listOf(
            NoteBlock("a", NoteBlockType.Paragraph, "P - Person"),
            NoteBlock("b", NoteBlockType.Paragraph, ""),
            NoteBlock("c", NoteBlockType.Paragraph, "Other Objects"),
            NoteBlock("d", NoteBlockType.Bullet, "Item"),
        )
        val merged = DriveNotes.mergeAdjacentParagraphs(split)
        assertEquals(listOf(NoteBlock("a", NoteBlockType.Paragraph, "P - Person\n\nOther Objects"), split[3]), merged)
        // Same Doc text either way, so nothing is re-uploaded.
        assertEquals(DriveNotes.toPlainText(note.copy(blocks = split)), DriveNotes.toPlainText(note.copy(blocks = merged)))
    }

    @Test
    fun docsSpacingChangesAreNotAnEdit() {
        val n = note.copy(blocks = listOf(NoteBlock("p", NoteBlockType.Paragraph, "P - Person\n\nOther Objects\nLast")))
        // BOM, CRLF, NBSP, trailing spaces, doubled or added blank lines: still our own upload.
        assertTrue(DriveNotes.looselySame("﻿P - Person  \r\n\r\n\r\nOther Objects\r\n\r\nLast\r\n", n))
        assertFalse(DriveNotes.looselySame("P - Person\n\nOther Objects\nLast word", n))
    }

    @Test
    fun aRealDocsEditKeepsOurBlankLines() {
        val ours = "Intro\n\nA\nB\n\n\nC"
        val echo = "Intro\n\n\n\nA\n\nB\n\n\n\n\n\nC" // Docs doubled every gap
        // Edited in Docs: "B" changed, a line added at the end with Docs-style spacing.
        val exported = "Intro\r\n\r\n\r\n\r\nA\r\n\r\nB2\r\n\r\n\r\n\r\n\r\n\r\nC\r\n\r\n\r\nNew"
        assertEquals("Intro\n\nA\nB2\n\n\nC\n\nNew", DriveNotes.undoDocsBlankLines(exported, echo, ours))
        // Unchanged lines keep exactly our gaps.
        assertEquals(ours, DriveNotes.undoDocsBlankLines(echo, echo, ours))
        // Without an echo: runs of blank lines become one.
        assertEquals("a\n\nb\nc", DriveNotes.undoDocsBlankLines("a\n\n\n\nb\nc", null, "a\n\nb\nc"))
    }

    @Test
    fun collapseBlankLinesCleansOnce() {
        val blocks = listOf(
            NoteBlock("a", NoteBlockType.Paragraph, "x\n\n\n\ny\n\n"),
            NoteBlock("b", NoteBlockType.Paragraph, ""),
            NoteBlock("c", NoteBlockType.Bullet, "keep\n\n\nme"),
        )
        assertEquals(
            listOf(NoteBlock("a", NoteBlockType.Paragraph, "x\n\ny\n"), blocks[2]),
            DriveNotes.collapseBlankLines(blocks),
        )
        val clean = listOf(NoteBlock("a", NoteBlockType.Paragraph, "x\n\ny"), blocks[2])
        assertSame(clean, DriveNotes.collapseBlankLines(clean))
    }

    @Test
    fun emptyDocBecomesOneEmptyParagraph() {
        val parsed = DriveNotes.fromPlainText("﻿", emptyList()) { "p$it" }
        assertEquals(listOf(NoteBlock("p0", NoteBlockType.Paragraph, "")), parsed)
    }

    @Test
    fun notesInAMissingFolderUseTheFolderTheAppShows() {
        // A note stored as "Product" but no "Product" folder exists: shown under (and synced to) the first folder.
        val folders = listOf("Personal", "Work")
        assertEquals("Personal", DriveNotes.resolveFolder("Product", folders))
        assertEquals("Work", DriveNotes.resolveFolder("Work", folders))
        val key = DriveNotes.pushKey(note.copy(folder = "Product"), folders)
        assertEquals(DriveNotes.pushKey(note, folders), key)
        assertEquals(
            DriveNotes.pushKey(note.copy(folder = "Home"), listOf("Home")),
            DriveNotes.renameFolderInKey(DriveNotes.pushKey(note, folders), "Personal", "Home"),
        )
    }

    @Test
    fun draftsAreNotUploaded() {
        assertTrue(DriveNotes.isEmpty(note.copy(title = " ", blocks = listOf(NoteBlock("x", NoteBlockType.Paragraph, "")))))
        assertEquals("Untitled Note", DriveNotes.docTitle(note.copy(title = "")))
    }
}

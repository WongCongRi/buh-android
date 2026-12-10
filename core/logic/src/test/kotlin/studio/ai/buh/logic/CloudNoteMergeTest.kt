package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem

class CloudNoteMergeTest {
    private fun note(text: String) = NoteItem(
        id = "n-1", title = "T", folder = "Work", updatedAt = "Edited just now",
        blocks = listOf(NoteBlock("b1", NoteBlockType.Paragraph, text)),
    )

    @Test
    fun anOlderSnapshotDoesNotUndoUnsentTyping() {
        val sent = note("Line one")
        val local = note("Line one\n") // a line break typed after that write
        val merged = CloudModel.mergeIncomingNote(local, sent, CloudModel.fingerprintNote(sent), pending = false)
        assertSame(local, merged)
    }

    @Test
    fun aPendingWriteKeepsTheLocalCopy() {
        val local = note("A")
        assertSame(local, CloudModel.mergeIncomingNote(local, note("B"), CloudModel.fingerprintNote(note("B")), pending = true))
    }

    @Test
    fun withNothingUnsentARemoteEditApplies() {
        val local = note("A")
        val remote = note("A edited on the web")
        assertEquals(remote, CloudModel.mergeIncomingNote(local, remote, CloudModel.fingerprintNote(local), pending = false))
        // First sync (nothing known yet): the cloud copy wins.
        assertEquals(remote, CloudModel.mergeIncomingNote(local, remote, null, pending = false))
    }

    @Test
    fun splitParagraphsFromTheCloudAreJoined() {
        val split = note("").copy(
            blocks = listOf(
                NoteBlock("a", NoteBlockType.Paragraph, "P - Person"),
                NoteBlock("b", NoteBlockType.Paragraph, ""),
                NoteBlock("c", NoteBlockType.Paragraph, "Other Objects"),
            ),
        )
        val merged = CloudModel.mergeIncomingNote(null, split, null, pending = false)
        assertEquals(listOf(NoteBlock("a", NoteBlockType.Paragraph, "P - Person\n\nOther Objects")), merged.blocks)
    }
}

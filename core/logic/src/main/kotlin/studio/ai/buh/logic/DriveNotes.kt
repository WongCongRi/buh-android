package studio.ai.buh.logic

import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem

/**
 * buh. notes ↔ Google Docs in a dedicated Drive folder ("buh. Notes/<folder>").
 *
 * The Doc's name is the note title; its body is one line per block, so it reads naturally in
 * Google Docs and survives a round trip through Docs' plain-text export:
 *   heading "# Text" · bullet "• Text" · checklist "☐ Text" / "☑ Text" · paragraph as typed.
 */
object DriveNotes {
    const val ROOT_FOLDER_NAME = "buh. Notes"
    const val DOC_MIME = "application/vnd.google-apps.document"
    const val FOLDER_MIME = "application/vnd.google-apps.folder"
    const val PROP_NOTE_ID = "buhNoteId"
    const val PROP_ROOT = "buhRoot"

    private const val UNCHECKED = "☐ "
    private const val CHECKED = "☑ "
    private const val BULLET = "• "

    /** Unsaved drafts (no title, no text) are never uploaded. */
    fun isEmpty(note: NoteItem) = note.title.isBlank() && note.blocks.all { it.text.isBlank() }

    fun docTitle(note: NoteItem) = note.title.trim().ifEmpty { "Untitled Note" }

    /**
     * A paragraph keeps its line breaks: each of its lines is its own Doc line (they're read back into
     * one paragraph by [fromPlainText]). Single-line rows (heading, bullet, checklist) can't hold one.
     */
    fun toPlainText(note: NoteItem): String = note.blocks.joinToString("\n") { b ->
        val raw = b.text.replace("\r\n", "\n").replace("\r", "\n")
        val text = if (b.type == NoteBlockType.Paragraph) raw else raw.replace("\n", " ")
        when (b.type) {
            NoteBlockType.Heading -> "# $text"
            NoteBlockType.Bullet -> BULLET + text
            NoteBlockType.Checklist -> (if (b.checked == true) CHECKED else UNCHECKED) + text
            NoteBlockType.Paragraph -> text
        }
    }

    private fun normalize(raw: String) = raw.removePrefix("﻿").replace("\r\n", "\n").replace("\r", "\n").trimEnd('\n', ' ')

    /** The exported Doc text is what was uploaded for [note] (Docs adds a BOM, CRLF and trailing newlines). */
    fun sameBody(exported: String, note: NoteItem) = normalize(exported) == normalize(toPlainText(note))

    private val CHECK_ASCII = Regex("^\\[( |x|X)]\\s?")

    private fun isRowLine(line: String) = line.startsWith(BULLET) || line.startsWith(UNCHECKED) || line.startsWith(CHECKED)

    /**
     * Parse Docs' plain-text export back into blocks. Block ids are kept where the type at the
     * same position is unchanged, so the note editor doesn't lose its place. Where the previous note
     * had a multi-line paragraph, the same number of lines is read back into one paragraph (line breaks
     * kept), and an unchanged paragraph line such as a Markdown "# Title" stays a paragraph.
     */
    fun fromPlainText(raw: String, previous: List<NoteBlock>, newId: (Int) -> String): List<NoteBlock> {
        val lines = raw.removePrefix("﻿").replace("\r\n", "\n").replace("\r", "\n").trimEnd('\n', ' ').split("\n")
        val blocks = mutableListOf<NoteBlock>()
        var li = 0
        while (li < lines.size) {
            val i = blocks.size
            val prev = previous.getOrNull(i)
            if (prev != null && prev.type == NoteBlockType.Paragraph) {
                val k = prev.text.replace("\r\n", "\n").split("\n").size
                val chunk = if (li + k <= lines.size) lines.subList(li, li + k) else null
                if (chunk != null && (chunk.joinToString("\n") == prev.text || (k > 1 && chunk.none(::isRowLine)))) {
                    blocks += NoteBlock(prev.id, NoteBlockType.Paragraph, chunk.joinToString("\n"))
                    li += k
                    continue
                }
            }
            val line = lines[li++]
            val (type, text, checked) = when {
                line.startsWith("# ") -> Triple(NoteBlockType.Heading, line.substring(2), null)
                line.startsWith(BULLET) -> Triple(NoteBlockType.Bullet, line.substring(BULLET.length), null)
                line.startsWith("* ") || line.startsWith("- ") -> Triple(NoteBlockType.Bullet, line.substring(2), null)
                line.startsWith(UNCHECKED) -> Triple(NoteBlockType.Checklist, line.substring(UNCHECKED.length), false)
                line.startsWith(CHECKED) -> Triple(NoteBlockType.Checklist, line.substring(CHECKED.length), true)
                CHECK_ASCII.containsMatchIn(line) -> {
                    val m = CHECK_ASCII.find(line)!!
                    Triple(NoteBlockType.Checklist, line.substring(m.range.last + 1), m.groupValues[1].isNotBlank())
                }
                else -> Triple(NoteBlockType.Paragraph, line, null)
            }
            blocks += NoteBlock(
                id = if (prev != null && prev.type == type) prev.id else newId(i),
                type = type,
                text = text,
                checked = if (type == NoteBlockType.Checklist) checked else null,
            )
        }
        return mergeAdjacentParagraphs(blocks).ifEmpty { listOf(NoteBlock(newId(0), NoteBlockType.Paragraph, "")) }
    }

    /**
     * Paragraph blocks next to each other become one paragraph with line breaks (keeping the first one's
     * id). Otherwise a blank line read back from a Doc is an empty block of its own, which the editor
     * shows as an extra blank line, and the split can't be backspaced through. The plain text is unchanged.
     */
    fun mergeAdjacentParagraphs(blocks: List<NoteBlock>): List<NoteBlock> {
        val out = ArrayList<NoteBlock>(blocks.size)
        for (b in blocks) {
            val last = out.lastOrNull()
            if (last != null && last.type == NoteBlockType.Paragraph && b.type == NoteBlockType.Paragraph) {
                out[out.lastIndex] = last.copy(text = last.text + "\n" + b.text)
            } else {
                out += b
            }
        }
        return out
    }

    /**
     * The folder a note is shown in (NotesScreen.tsx `resolveFolder`): its own folder if that
     * folder exists, otherwise the first folder. Drive uses the same folder the app shows.
     */
    fun resolveFolder(folder: String, folders: List<String>): String =
        if (folder in folders) folder else folders.firstOrNull() ?: folder.trim().ifEmpty { "Notes" }

    /** What is written to Drive for a note; equal keys need no upload. */
    fun pushKey(note: NoteItem, folders: List<String>): String =
        listOf(docTitle(note), resolveFolder(note.folder, folders), toPlainText(note)).joinToString("\u0001")

    /** A synced key with its folder renamed (so a folder rename doesn't re-upload every note). */
    fun renameFolderInKey(key: String, old: String, new: String): String {
        val parts = key.split("\u0001", limit = 3)
        if (parts.size != 3 || parts[1] != old) return key
        return listOf(parts[0], new, parts[2]).joinToString("\u0001")
    }
}

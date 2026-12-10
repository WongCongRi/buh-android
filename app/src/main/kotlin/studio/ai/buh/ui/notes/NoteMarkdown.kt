package studio.ai.buh.ui.notes

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import studio.ai.buh.logic.LookupMarkdown
import studio.ai.buh.logic.MarkdownLive
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.lookup.MarkdownTable
import studio.ai.buh.logic.MarkdownTables
import studio.ai.buh.logic.MarkdownLive.LineKind
import studio.ai.buh.logic.MarkdownLive.Segment
import studio.ai.buh.logic.MarkdownLive.Style
import studio.ai.buh.ui.theme.BuhColors
import studio.ai.buh.ui.theme.BuhFonts
import studio.ai.buh.ui.theme.codeBg

/** getSegmentClassName (MarkdownLiveField) / getPreviewTokenClass (MarkdownPreviewText). */
private fun segmentStyle(seg: Segment, kind: LineKind, c: BuhColors, preview: Boolean): SpanStyle? {
    if (seg.style == Style.Syntax) {
        val glyph = seg.raw.firstOrNull()
        return when {
            glyph == MarkdownLive.QUOTE_GLYPH -> SpanStyle(color = c.accent, fontStyle = FontStyle.Normal)
            glyph == MarkdownLive.BULLET_GLYPH -> SpanStyle(color = c.text400, fontStyle = FontStyle.Normal)
            else -> SpanStyle(color = c.text400, fontWeight = FontWeight.Normal, fontStyle = FontStyle.Normal, textDecoration = TextDecoration.None)
        }
    }
    val m = seg.marks ?: return null
    var s = SpanStyle()
    if (m.code) {
        s = s.merge(SpanStyle(fontFamily = BuhFonts.mono, fontSize = 0.9.em, background = c.codeBg))
        if (!m.bold && !m.link && !m.strike) s = s.merge(SpanStyle(color = c.text900))
    }
    if (m.bold) {
        s = s.merge(SpanStyle(fontWeight = FontWeight.SemiBold))
        if (!m.link && !m.strike) s = s.merge(SpanStyle(color = c.text900))
    }
    if (m.italic) s = s.merge(SpanStyle(fontStyle = FontStyle.Italic))
    if (m.strike) {
        s = s.merge(SpanStyle(textDecoration = TextDecoration.LineThrough))
        if (!m.link) s = s.merge(SpanStyle(color = if (preview) c.text500.copy(alpha = 0.75f) else c.text400))
    }
    if (m.link) s = s.merge(SpanStyle(color = c.accentText, textDecoration = TextDecoration.Underline))
    return s
}

/** getLineClassName: headings grow (editor) or just turn semibold (one-line preview); quotes are italic. */
private fun lineStyle(kind: LineKind, c: BuhColors, preview: Boolean): SpanStyle? = when (kind) {
    LineKind.H1, LineKind.H2, LineKind.H3 -> if (preview) {
        SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text700)
    } else {
        SpanStyle(
            fontFamily = BuhFonts.display, fontWeight = FontWeight.SemiBold,
            fontSize = when (kind) { LineKind.H1 -> 20.sp; LineKind.H2 -> 17.5.sp; else -> 16.sp },
            color = if (kind == LineKind.H3) c.text700 else c.text900,
        )
    }
    LineKind.Quote -> SpanStyle(fontStyle = FontStyle.Italic, color = c.text600)
    else -> null
}

/** Builds the visible text of [lines] with markdown styles (hidden segments are skipped). */
fun markdownAnnotated(lines: List<MarkdownLive.Line>, c: BuhColors, preview: Boolean): AnnotatedString = buildAnnotatedString {
    lines.forEachIndexed { i, line ->
        // The line style goes first so token styles (bold/link colours) layered on top win.
        val ls = lineStyle(line.kind, c, preview)
        if (ls != null) pushStyle(ls)
        for (seg in line.segments) {
            if (!seg.visible) continue
            val ss = segmentStyle(seg, line.kind, c, preview)
            if (ss != null) withStyle(ss) { append(seg.raw) } else append(seg.raw)
        }
        if (ls != null) pop()
        if (i < lines.lastIndex) append('\n')
    }
}

/**
 * MarkdownLiveField for Compose text fields: styles the raw text, hides syntax away from the caret
 * and maps caret offsets between raw and visible text. Re-created whenever the selection or focus
 * changes, since what's revealed depends on where the caret is.
 */
data class MarkdownLiveTransformation(
    val selectionStart: Int,
    val selectionEnd: Int,
    val focused: Boolean,
    val allowBlockSyntax: Boolean,
    val colors: BuhColors,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val p = MarkdownLive.project(
            raw, selectionStart.coerceIn(0, raw.length), selectionEnd.coerceIn(0, raw.length), focused, allowBlockSyntax, glyphs = true,
        )
        val styled = markdownAnnotated(p.lines, colors, preview = false)
        val visLen = styled.length
        // Tables: cells padded to their column's width and shown in a monospace font, so the pipes line up.
        val tables = if (allowBlockSyntax) MarkdownTables.layout(styled.text) else null
        val shown = if (tables == null) styled else padTables(styled, tables)
        val shownLen = shown.length
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                val vis = MarkdownLive.rawToVisible(p, offset).coerceIn(0, visLen)
                return (tables?.toPadded(vis) ?: vis).coerceIn(0, shownLen)
            }
            override fun transformedToOriginal(offset: Int): Int {
                val vis = (tables?.fromPadded(offset) ?: offset).coerceIn(0, visLen)
                return MarkdownLive.visibleToRaw(p, vis, after = vis >= visLen).coerceIn(0, raw.length)
            }
        }
        return TransformedText(shown, mapping)
    }
}

/** [styled] with the table padding inserted (styles kept) and table lines set in a fixed-size monospace font. */
private fun padTables(styled: AnnotatedString, l: MarkdownTables.Layout): AnnotatedString = buildAnnotatedString {
    var prev = 0
    for (ins in l.inserts) {
        append(styled.subSequence(prev, ins.at))
        append(ins.text)
        prev = ins.at
    }
    append(styled.subSequence(prev, styled.length))
    // Added last so it wins over inline sizes (e.g. code's 0.9em), keeping every character the same width.
    val mono = SpanStyle(fontFamily = BuhFonts.mono, fontSize = 13.sp, letterSpacing = 0.sp)
    for (r in l.lines) addStyle(mono, l.toPadded(r.first), l.toPadded(r.last))
}

/** True when a Markdown paragraph holds a table (shown as a grid while not being edited). */
fun hasMarkdownTable(text: String) = '|' in text && MarkdownTables.layout(text) != null

/**
 * A Markdown paragraph with tables, while it isn't being edited: text as the editor styles it, and each
 * table as the same grid Lookup uses. [onTap] gets the raw offset to put the caret at (the end of the
 * tapped part) when the paragraph is tapped to edit.
 */
@Composable
fun MarkdownTablePreview(text: String, style: TextStyle, c: BuhColors, onTap: (Int) -> Unit) {
    val parts = remember(text) { tableParts(text) }
    androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        for (part in parts) {
            val tap = Modifier.plainClickable { onTap(part.end) }
            val tables = if (part.table) LookupMarkdown.parse(part.text).filterIsInstance<LookupMarkdown.Block.Table>() else emptyList()
            if (tables.isNotEmpty()) {
                androidx.compose.foundation.layout.Column(tap, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    for (t in tables) MarkdownTable(t)
                }
            } else {
                val shown = remember(part.text, c) {
                    markdownAnnotated(MarkdownLive.project(part.text, 0, 0, false, true, glyphs = true).lines, c, preview = false)
                }
                Text(shown, style = style, modifier = tap.fillMaxWidth())
            }
        }
    }
}

private data class TablePart(val text: String, val table: Boolean, val end: Int)

/** Splits [text] into runs of table lines and the text between them (the joining newlines dropped). */
private fun tableParts(text: String): List<TablePart> {
    val lines = MarkdownTables.layout(text)?.lines ?: return listOf(TablePart(text, false, text.length))
    val groups = mutableListOf<IntRange>()
    for (r in lines) {
        val last = groups.lastOrNull()
        if (last != null && r.first == last.last + 1) groups[groups.lastIndex] = last.first..r.last else groups += r
    }
    val out = mutableListOf<TablePart>()
    var cursor = 0
    for (g in groups) {
        if (g.first > cursor) {
            val before = text.substring(cursor, g.first).removeSuffix("\n")
            if (before.isNotEmpty() || g.first - cursor > 1) out += TablePart(before, false, cursor + before.length)
        }
        out += TablePart(text.substring(g.first, g.last), true, g.last)
        cursor = g.last + 1
    }
    if (cursor < text.length) out += TablePart(text.substring(cursor), false, text.length)
    return out
}

/** MarkdownPreviewText (single line): first non-blank line, syntax hidden, bullets as "•". */
@Composable
fun MarkdownPreviewText(text: String, style: TextStyle, c: BuhColors, modifier: Modifier = Modifier) {
    val annotated = remember(text, c) {
        MarkdownLive.previewLine(text)?.let { markdownAnnotated(listOf(it), c, preview = true) }
            ?: AnnotatedString(text.lineSequence().firstOrNull { it.isNotBlank() } ?: text)
    }
    Text(annotated, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

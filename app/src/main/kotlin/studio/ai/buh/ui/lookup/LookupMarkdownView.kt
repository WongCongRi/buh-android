package studio.ai.buh.ui.lookup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import studio.ai.buh.logic.LookupMarkdown
import studio.ai.buh.logic.LookupMarkdown.Block
import studio.ai.buh.logic.LookupMarkdown.Inline
import studio.ai.buh.ui.components.Hairline
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.BuhColors
import studio.ai.buh.ui.theme.BuhFonts
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle
import studio.ai.buh.ui.theme.codeBg

/** LookupMarkdown.tsx: renders a Lookup answer (14.5sp, relaxed leading, accent bullets and links). */
@Composable
fun LookupMarkdownView(content: String, modifier: Modifier = Modifier) {
    val c = Buh.colors
    val blocks = remember(content) { LookupMarkdown.parse(content) }
    val body = bodyStyle(14.5f, c.text700, leading = Leading.RELAXED)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (block in blocks) {
            when (block) {
                is Block.Heading -> {
                    val (size, weight) = when (block.level) {
                        1 -> 17f to FontWeight.Bold
                        2 -> 16f to FontWeight.SemiBold
                        3 -> 15f to FontWeight.SemiBold
                        else -> 14.5f to FontWeight.SemiBold
                    }
                    Text(inlineText(block.text, c), style = bodyStyle(size, c.text900, weight, Leading.SNUG))
                }
                Block.Rule -> Hairline(Modifier.padding(vertical = 4.dp))
                is Block.Code -> Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(c.codeBg).border(1.dp, c.divider, RoundedCornerShape(8.dp)),
                ) {
                    if (block.lang.isNotEmpty()) {
                        Text(
                            block.lang.uppercase(), style = bodyStyle(11f, c.text500, family = BuhFonts.mono),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                        Hairline()
                    }
                    Text(
                        block.code, style = bodyStyle(12.5f, c.text900, leading = Leading.RELAXED, family = BuhFonts.mono), softWrap = false,
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(2.dp).fillMaxHeight().background(c.accent))
                    Column(Modifier.padding(start = 12.dp, top = 2.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (line in block.lines) Text(inlineText(line, c), style = body.copy(color = c.text600, fontStyle = FontStyle.Italic))
                    }
                }
                is Block.Table -> MarkdownTable(block)
                is Block.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (item in block.items) {
                        Row(Modifier.padding(start = (2 + item.indent * 16).dp)) {
                            val dot = Modifier.padding(top = 9.dp).size(6.dp).clip(CircleShape)
                            Box(if (item.indent > 0) dot.border(1.dp, c.accent, CircleShape) else dot.background(c.accent))
                            Text(inlineText(item.text, c), style = body, modifier = Modifier.padding(start = 10.dp).weight(1f))
                        }
                    }
                }
                is Block.Numbered -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (item in block.items) {
                        Row(Modifier.padding(start = (2 + item.indent * 16).dp)) {
                            Text(
                                "${item.num}.", style = bodyStyle(13f, c.accentText, FontWeight.SemiBold, Leading.RELAXED, tabular = true),
                                modifier = Modifier.widthIn(min = 20.dp),
                            )
                            Text(inlineText(item.text, c), style = body, modifier = Modifier.padding(start = 8.dp).weight(1f))
                        }
                    }
                }
                is Block.Paragraph -> Text(inlineText(block.text, c), style = body)
            }
        }
    }
}

/** A tap on this element: where it landed, in the element's own and in window coordinates. */
internal fun Modifier.tapAt(onTap: (local: Offset, window: Offset) -> Unit): Modifier = composed {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latest = rememberUpdatedState(onTap)
    onGloballyPositioned { coords[0] = it }.pointerInput(Unit) {
        detectTapGestures { p -> latest.value(p, coords[0]?.takeIf { it.isAttached }?.localToWindow(p) ?: p) }
    }
}

/**
 * A Markdown table as a grid (also used by notes, see NoteMarkdown.kt). [onCellTap] gets the tapped
 * cell (row 0 is the header) and the tap's window position.
 */
@Composable
internal fun MarkdownTable(t: Block.Table, onCellTap: ((row: Int, col: Int, window: Offset) -> Unit)? = null) {
    fun cellTap(row: Int, col: Int): Modifier =
        if (onCellTap == null) Modifier else Modifier.tapAt { _, w -> onCellTap(row, col, w) }
    val c = Buh.colors
    val shape = RoundedCornerShape(8.dp)
    fun align(a: LookupMarkdown.Align) = when (a) {
        LookupMarkdown.Align.Center -> TextAlign.Center
        LookupMarkdown.Align.Right -> TextAlign.End
        LookupMarkdown.Align.Left -> TextAlign.Start
    }
    val cols = t.headers.size
    if (cols == 0) return
    val divider = c.divider
    Box(Modifier.fillMaxWidth().clip(shape).border(1.dp, divider, shape).horizontalScroll(rememberScrollState())) {
        // One grid: every cell in a column gets the column's width, every cell in a row the row's height.
        Layout(
            content = {
                t.headers.forEachIndexed { i, h ->
                    Text(
                        inlineText(h, c), style = bodyStyle(13f, c.text900, FontWeight.SemiBold, Leading.SNUG), textAlign = align(t.alignments[i]),
                        modifier = cellTap(0, i).background(c.subtle).padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
                t.rows.forEachIndexed { r, row ->
                    for (i in 0 until cols) {
                        Text(
                            inlineText(row.getOrElse(i) { "" }, c), style = bodyStyle(13f, c.text700, leading = Leading.SNUG), textAlign = align(t.alignments[i]),
                            modifier = cellTap(r + 1, i)
                                .drawBehind { drawLine(divider, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            },
        ) { measurables, _ ->
            val rowCount = measurables.size / cols
            val minW = 72.dp.roundToPx()
            val maxW = 220.dp.roundToPx()
            val widths = IntArray(cols) { col ->
                (0 until rowCount).maxOf { r -> measurables[r * cols + col].maxIntrinsicWidth(Constraints.Infinity) }.coerceIn(minW, maxW)
            }
            val heights = IntArray(rowCount) { r ->
                (0 until cols).maxOf { col -> measurables[r * cols + col].minIntrinsicHeight(widths[col]) }
            }
            val placeables = measurables.mapIndexed { i, m -> m.measure(Constraints.fixed(widths[i % cols], heights[i / cols])) }
            layout(widths.sum(), heights.sum()) {
                var y = 0
                for (r in 0 until rowCount) {
                    var x = 0
                    for (col in 0 until cols) {
                        placeables[r * cols + col].place(x, y)
                        x += widths[col]
                    }
                    y += heights[r]
                }
            }
        }
    }
}

/** Inline spans → AnnotatedString; links open in the browser (http/https only). */
private fun inlineText(text: String, c: BuhColors): AnnotatedString = buildAnnotatedString {
    fun emit(spans: List<Inline>) {
        for (s in spans) when (s) {
            is Inline.Text -> append(s.text)
            // Hair spaces inside the span pad the chip like the web's px-1.
            is Inline.Code -> withStyle(SpanStyle(fontFamily = BuhFonts.mono, fontSize = 12.5.sp, background = c.codeBg, color = c.text900)) {
                append(" ")
                append(s.text)
                append(" ")
            }
            is Inline.Link -> withLink(
                LinkAnnotation.Url(
                    s.url,
                    TextLinkStyles(SpanStyle(color = c.accentText, textDecoration = TextDecoration.Underline)),
                ),
            ) { emit(s.children) }
            is Inline.Bold -> withStyle(
                SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text900, fontStyle = if (s.italic) FontStyle.Italic else null),
            ) { emit(s.children) }
            is Inline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { emit(s.children) }
            is Inline.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { emit(s.children) }
        }
    }
    emit(LookupMarkdown.inline(text))
}

package studio.ai.buh.logic

/**
 * Port of utils/markdownLive.ts: projects raw Markdown into lines and styled segments. Syntax markers
 * (`**`, `#`, `- ` …) are hidden unless the caret touches the word they belong to, which is how notes
 * with Markdown on are shown on the web (MarkdownLiveField while editing, MarkdownPreviewText in lists).
 */
object MarkdownLive {
    enum class Style { Plain, Syntax, Bold, Italic, BoldItalic, Strike, Code, Link }
    enum class LineKind { Normal, H1, H2, H3, Quote, Bullet }

    data class Marks(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strike: Boolean = false,
        val code: Boolean = false,
        val link: Boolean = false,
    ) {
        val any get() = bold || italic || strike || code || link
    }

    data class Segment(
        val rawStart: Int,
        val rawEnd: Int,
        val raw: String,
        val visible: Boolean,
        val style: Style,
        val marks: Marks?,
        val visStart: Int,
        val visEnd: Int,
    )

    data class Line(val lineStart: Int, val lineEnd: Int, val kind: LineKind, val segments: List<Segment>)

    data class Projection(val lines: List<Line>, val segments: List<Segment>, val visibleText: String)

    private val ESCAPABLE = setOf('\\', '*', '_', '~', '`', '#', '>', '[', ']', '(', ')', '!', '-')
    private fun isEscapable(c: Char?) = c != null && c in ESCAPABLE
    private fun isWordChar(c: Char?) = c != null && (c.isLetterOrDigit() && c.code < 128 || c == '_')
    private fun isAlnum(c: Char?) = c != null && c.code < 128 && c.isLetterOrDigit()

    private fun isEscapedAt(text: String, index: Int): Boolean {
        var n = 0
        var i = index - 1
        while (i >= 0 && text[i] == '\\') { n++; i-- }
        return n % 2 == 1
    }

    private fun overlap(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Boolean =
        minOf(aStart, aEnd) <= bEnd && maxOf(aStart, aEnd) >= bStart

    private fun firstWordEnd(text: String): Int {
        var i = 0
        while (i < text.length && !text[i].isWhitespace()) i++
        return i
    }

    private fun wordBounds(line: String, pos: Int): IntRange {
        var start = pos.coerceIn(0, line.length)
        var end = start
        while (start > 0 && !line[start - 1].isWhitespace()) start--
        while (end < line.length && !line[end].isWhitespace()) end++
        return start..end
    }

    private fun expandAlnum(line: String, s: Int, e: Int): IntRange {
        var start = s
        var end = e
        while (start > 0 && isAlnum(line[start - 1])) start--
        while (end < line.length && isAlnum(line[end])) end++
        return start..end
    }

    private class InlineMatch(
        val index: Int,
        val fullLength: Int,
        val open: String,
        val inner: String,
        val close: String,
        val style: Style,
        val processEscapes: Boolean,
    )

    private fun tryDelimited(line: String, i: Int, startLimit: Int, endLimit: Int, delim: String, style: Style, wordBoundary: Boolean): InlineMatch? {
        if (i + delim.length > endLimit || !line.startsWith(delim, i)) return null
        val dc = delim[0]
        if (i > startLimit && line[i - 1] == dc && !isEscapedAt(line, i - 1)) return null
        if (i + delim.length < endLimit && line[i + delim.length] == dc) return null
        if (wordBoundary && isWordChar(line.getOrNull(i - 1))) return null
        val contentStart = i + delim.length
        if (contentStart >= endLimit || line[contentStart].isWhitespace()) return null

        var j = contentStart
        while (j <= endLimit - delim.length) {
            if (line[j] == '\\' && j + 1 < endLimit && isEscapable(line[j + 1])) { j += 2; continue }
            if (line[j] == '`') {
                val close = line.indexOf('`', j + 1)
                if (close > j + 1 && close < endLimit) { j = close + 1; continue }
            }
            if (line.startsWith(delim, j)) {
                val prevSame = j > contentStart && line[j - 1] == dc && !isEscapedAt(line, j - 1)
                val nextSame = j + delim.length < endLimit && line[j + delim.length] == dc
                val valid = !prevSame && !nextSame && j > contentStart && !line[j - 1].isWhitespace()
                if (valid) {
                    if (wordBoundary && isWordChar(line.getOrNull(j + delim.length))) { j += delim.length; continue }
                    return InlineMatch(i, j + delim.length - i, delim, line.substring(contentStart, j), delim, style, true)
                }
                var runEnd = j + 1
                while (runEnd < endLimit && line[runEnd] == dc) runEnd++
                j = runEnd
                continue
            }
            j++
        }
        return null
    }

    private fun tryInlineAt(line: String, i: Int, startLimit: Int, endLimit: Int): InlineMatch? {
        when (line[i]) {
            '`' -> {
                val close = line.indexOf('`', i + 1)
                return if (close > i + 1 && close < endLimit) {
                    InlineMatch(i, close - i + 1, "`", line.substring(i + 1, close), "`", Style.Code, false)
                } else null
            }
            '[' -> {
                var j = i + 1
                var labelClose = -1
                while (j < endLimit) {
                    if (line[j] == '\\' && j + 1 < endLimit && isEscapable(line[j + 1])) { j += 2; continue }
                    if (line[j] == '`') {
                        val close = line.indexOf('`', j + 1)
                        if (close > j + 1 && close < endLimit) { j = close + 1; continue }
                    }
                    if (line[j] == ']') { labelClose = j; break }
                    j++
                }
                if (labelClose > i + 1 && labelClose + 1 < endLimit && line[labelClose + 1] == '(') {
                    var k = labelClose + 2
                    var urlClose = -1
                    while (k < endLimit) {
                        if (line[k].isWhitespace()) break
                        if (line[k] == '\\' && k + 1 < endLimit && isEscapable(line[k + 1])) { k += 2; continue }
                        if (line[k] == ')') { urlClose = k; break }
                        k++
                    }
                    if (urlClose > labelClose + 2) {
                        return InlineMatch(
                            i, urlClose - i + 1, "[", line.substring(i + 1, labelClose), line.substring(labelClose, urlClose + 1), Style.Link, true,
                        )
                    }
                }
                return null
            }
            '*' -> return tryDelimited(line, i, startLimit, endLimit, "***", Style.BoldItalic, false)
                ?: tryDelimited(line, i, startLimit, endLimit, "**", Style.Bold, false)
                ?: tryDelimited(line, i, startLimit, endLimit, "*", Style.Italic, false)
            '_' -> return tryDelimited(line, i, startLimit, endLimit, "__", Style.Bold, true)
                ?: tryDelimited(line, i, startLimit, endLimit, "_", Style.Italic, true)
            '~' -> return tryDelimited(line, i, startLimit, endLimit, "~~", Style.Strike, false)
            else -> return null
        }
    }

    private fun nextInline(line: String, from: Int, endLimit: Int): InlineMatch? {
        var i = from
        while (i < endLimit) {
            if (line[i] == '\\' && i + 1 < endLimit && isEscapable(line[i + 1])) { i += 2; continue }
            tryInlineAt(line, i, from, endLimit)?.let { return it }
            i++
        }
        return null
    }

    private fun merge(base: Marks, style: Style) = when (style) {
        Style.Bold -> base.copy(bold = true)
        Style.Italic -> base.copy(italic = true)
        Style.BoldItalic -> base.copy(bold = true, italic = true)
        Style.Strike -> base.copy(strike = true)
        Style.Code -> base.copy(code = true)
        Style.Link -> base.copy(link = true)
        else -> base
    }

    private fun resolve(m: Marks) = when {
        m.code -> Style.Code
        m.link -> Style.Link
        m.strike -> Style.Strike
        m.bold && m.italic -> Style.BoldItalic
        m.bold -> Style.Bold
        m.italic -> Style.Italic
        else -> Style.Plain
    }

    // Beyond the web's markdownLive.ts: #### – ###### (shown as H3) and indented / "+" bullets, which
    // Lookup answers saved as notes often contain; otherwise they'd show stray "#" and "*".
    private val HEADING = Regex("^(#{1,6})([ \\t]+)")
    private val QUOTE = Regex("^(>)([ \\t]+)")
    private val BULLET = Regex("^[ \\t]*([-*+])([ \\t]+)")
    private val ORDERED = Regex("^[ \\t]*(\\d+[.)])([ \\t]+)")

    /** Shown in place of a hidden bullet / quote prefix when [project] is called with glyphs = true. */
    const val BULLET_GLYPH = '•'
    const val QUOTE_GLYPH = '▍'

    /**
     * projectMarkdownLive. With [glyphs], a hidden "- " / "> " prefix is instead shown as "• " / "▍ "
     * (same length, so caret mapping is unchanged) — the web draws these with CSS, which a text field can't.
     */
    fun project(raw: String, cursorStart: Int, cursorEnd: Int, focused: Boolean, allowBlockSyntax: Boolean, glyphs: Boolean = false): Projection {
        val lines = mutableListOf<Line>()
        val all = mutableListOf<Segment>()
        var vis = 0

        fun push(target: MutableList<Segment>, rawStart: Int, text: String, visible: Boolean, style: Style, marks: Marks? = null) {
            if (text.isEmpty()) return
            val visStart = vis
            val visEnd = if (visible) vis + text.length else vis
            vis = visEnd
            val seg = Segment(rawStart, rawStart + text.length, text, visible, style, marks?.takeIf { it.any }, visStart, visEnd)
            target += seg
            all += seg
        }

        fun pushWithEscapes(target: MutableList<Segment>, line: String, lineStart: Int, from: Int, to: Int, marks: Marks) {
            val style = resolve(marks)
            val m = marks.takeIf { it.any }
            var chunk = from
            var i = from
            while (i < to) {
                if (line[i] == '\\' && i + 1 < to && isEscapable(line[i + 1])) {
                    if (i > chunk) push(target, lineStart + chunk, line.substring(chunk, i), true, style, m)
                    val w = wordBounds(line, i)
                    val show = focused && overlap(cursorStart, cursorEnd, lineStart + w.first, lineStart + w.last)
                    push(target, lineStart + i, "\\", show, Style.Syntax)
                    push(target, lineStart + i + 1, line[i + 1].toString(), true, style, m)
                    i += 2
                    chunk = i
                    continue
                }
                i++
            }
            if (chunk < to) push(target, lineStart + chunk, line.substring(chunk, to), true, style, m)
        }

        fun emit(target: MutableList<Segment>, line: String, lineStart: Int, from: Int, to: Int, marks: Marks) {
            var cursor = from
            while (cursor < to) {
                val match = nextInline(line, cursor, to)
                if (match == null) {
                    pushWithEscapes(target, line, lineStart, cursor, to, marks)
                    break
                }
                if (match.index > cursor) pushWithEscapes(target, line, lineStart, cursor, match.index, marks)
                val innerStart = match.index + match.open.length
                val innerEnd = innerStart + match.inner.length
                val tokenEnd = match.index + match.fullLength
                val reveal = expandAlnum(line, match.index, tokenEnd)
                val showPair = focused && overlap(cursorStart, cursorEnd, lineStart + reveal.first, lineStart + reveal.last)
                val next = merge(marks, match.style)
                push(target, lineStart + match.index, match.open, showPair, Style.Syntax)
                if (match.processEscapes) {
                    emit(target, line, lineStart, innerStart, innerEnd, next)
                } else {
                    push(target, lineStart + innerStart, match.inner, true, resolve(next), next)
                }
                push(target, lineStart + innerEnd, match.close, showPair, Style.Syntax)
                cursor = tokenEnd
            }
        }

        val rawLines = raw.split('\n')
        var offset = 0
        rawLines.forEachIndexed { idx, text ->
            val lineStart = offset
            val lineEnd = offset + text.length
            val segs = mutableListOf<Segment>()
            var kind = LineKind.Normal
            var inline = 0

            if (allowBlockSyntax) {
                val h = HEADING.find(text)
                val q = if (h == null) QUOTE.find(text) else null
                val b = if (h == null && q == null) BULLET.find(text) else null
                val o = if (h == null && q == null && b == null) ORDERED.find(text) else null
                val prefixMatch = h ?: q ?: b
                if (prefixMatch != null) {
                    val prefix = prefixMatch.value
                    kind = when {
                        h != null -> when (h.groupValues[1].length) { 1 -> LineKind.H1; 2 -> LineKind.H2; else -> LineKind.H3 }
                        q != null -> LineKind.Quote
                        else -> LineKind.Bullet
                    }
                    val fw = firstWordEnd(text.substring(prefix.length))
                    val attachedEnd = if (fw > 0) lineStart + prefix.length + fw else lineEnd
                    val show = focused && overlap(cursorStart, cursorEnd, lineStart, attachedEnd)
                    val glyph = when (kind) {
                        LineKind.Bullet -> BULLET_GLYPH
                        LineKind.Quote -> QUOTE_GLYPH
                        else -> null
                    }
                    if (!show && glyphs && glyph != null) {
                        // Same length as the raw prefix: the marker character becomes the glyph.
                        val markerAt = prefixMatch.groups[1]!!.range.first
                        push(segs, lineStart, prefix.substring(0, markerAt) + glyph + prefix.substring(markerAt + 1), true, Style.Syntax)
                    } else {
                        push(segs, lineStart, prefix, show, Style.Syntax)
                    }
                    inline = prefix.length
                } else if (o != null) {
                    push(segs, lineStart, o.value, true, Style.Syntax)
                    inline = o.value.length
                }
            }
            emit(segs, text, lineStart, inline, text.length, Marks())
            lines += Line(lineStart, lineEnd, kind, segs)
            if (idx < rawLines.lastIndex) push(mutableListOf(), lineEnd, "\n", true, Style.Plain)
            offset = lineEnd + 1
        }
        val visible = buildString { for (s in all) if (s.visible) append(s.raw) }
        return Projection(lines, all, visible)
    }

    /** rawOffsetToVisible */
    fun rawToVisible(p: Projection, rawOffset: Int): Int {
        val o = maxOf(0, rawOffset)
        for (s in p.segments) {
            if (o < s.rawStart) return s.visStart
            if (o <= s.rawEnd) return if (s.visible) s.visStart + (o - s.rawStart) else s.visStart
        }
        return p.visibleText.length
    }

    /** visibleOffsetToRaw */
    fun visibleToRaw(p: Projection, visOffset: Int, after: Boolean = false): Int {
        val v = visOffset.coerceIn(0, p.visibleText.length)
        val visible = p.segments.filter { it.visible }
        if (visible.isEmpty()) return if (after && p.segments.isNotEmpty()) p.segments.last().rawEnd else 0
        for ((i, s) in visible.withIndex()) {
            if (v < s.visStart) return s.rawStart
            if (v == s.visStart) return if (!after && i == 0 && s.rawStart > 0) 0 else s.rawStart
            if (v < s.visEnd) return s.rawStart + (v - s.visStart)
            if (v == s.visEnd) {
                val next = visible.getOrNull(i + 1)
                if (next == null) return if (after && p.segments.isNotEmpty()) p.segments.last().rawEnd else s.rawEnd
                return if (after && next.rawStart > s.rawEnd) next.rawStart else s.rawEnd
            }
        }
        return visible.last().rawEnd
    }

    /** MarkdownPreviewText (single line): the first non-blank line, projected with syntax hidden. */
    fun previewLine(text: String, allowBlockSyntax: Boolean = true): Line? {
        val first = text.split('\n').firstOrNull { it.isNotBlank() } ?: text
        val line = project(first, 0, 0, focused = false, allowBlockSyntax = allowBlockSyntax, glyphs = true).lines.firstOrNull() ?: return null
        return line.takeIf { l -> l.segments.any { it.visible } }
    }
}

package studio.ai.buh.logic

/**
 * LookupMarkdown.tsx parser: block structure (headings, rules, fenced code, quotes, tables,
 * bullet/numbered lists, paragraphs) and inline spans (code, links, bold, italic, strike).
 * The app renders these with Compose.
 */
object LookupMarkdown {
    enum class Align { Left, Center, Right }

    sealed interface Block {
        data class Heading(val level: Int, val text: String) : Block
        data object Rule : Block
        data class Code(val lang: String, val code: String) : Block
        data class Quote(val lines: List<String>) : Block
        data class Table(val headers: List<String>, val alignments: List<Align>, val rows: List<List<String>>) : Block
        data class Bullets(val items: List<Item>) : Block
        data class Numbered(val items: List<Item>) : Block
        data class Paragraph(val text: String) : Block
    }

    data class Item(val text: String, val indent: Int, val num: String = "")

    sealed interface Inline {
        data class Text(val text: String) : Inline
        data class Code(val text: String) : Inline
        data class Link(val children: List<Inline>, val url: String) : Inline
        data class Bold(val children: List<Inline>, val italic: Boolean = false) : Inline
        data class Italic(val children: List<Inline>) : Inline
        data class Strike(val children: List<Inline>) : Inline
    }

    private val UL_ITEM = Regex("^(\\s*)[-*+•]\\s+(.+\\S)\\s*$")
    private val OL_ITEM = Regex("^(\\s*)(\\d+)[.)]\\s+(.+\\S)\\s*$")
    private val IMAGE = Regex("!\\[[^\\]]*\\]\\(https?://[^\\s)]+\\)", RegexOption.IGNORE_CASE)
    private val FENCE = Regex("^(```|~~~)\\s*([a-zA-Z0-9_+-]*)\\s*$")
    private val HEADING = Regex("^(#{1,6})\\s+(.+?)(?:\\s+#+)?\\s*$") // a closing "#" run needs a space before it ("# C#" keeps its #)
    private val HEADING_START = Regex("^#{1,6}\\s+")
    private val RULE = Regex("^([-*_])(?:\\s*\\1){2,}$")
    private val QUOTE = Regex("^>\\s?")
    private val SEPARATOR_LINE = Regex("^\\|?[\\s:|-]+\\|?$")
    private val SEPARATOR_CELL = Regex("^:?-{2,}:?$")
    private val CRLF = Regex("\r\n?")

    private fun isRule(line: String) = RULE.matches(line.trim())

    fun splitTableRow(line: String): List<String> {
        var t = line.trim()
        if (t.startsWith("|")) t = t.substring(1)
        if (t.endsWith("|") && !t.endsWith("\\|")) t = t.dropLast(1)
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < t.length) {
            when {
                t[i] == '\\' && i + 1 < t.length && t[i + 1] == '|' -> { cur.append('|'); i++ }
                t[i] == '|' -> { cells += cur.toString().trim(); cur.clear() }
                else -> cur.append(t[i])
            }
            i++
        }
        cells += cur.toString().trim()
        return cells
    }

    private fun tableSeparator(line: String): List<Align>? {
        val t = line.trim()
        // Needs a pipe: a bare "---" under a line that happens to contain "|" is a rule, not a table.
        if ('-' !in t || '|' !in t || !SEPARATOR_LINE.matches(t)) return null
        val cells = splitTableRow(t)
        if (cells.isEmpty()) return null
        return cells.map { cell ->
            val c = cell.trim()
            if (!SEPARATOR_CELL.matches(c)) return null
            when {
                c.startsWith(":") && c.endsWith(":") -> Align.Center
                c.endsWith(":") -> Align.Right
                else -> Align.Left
            }
        }
    }

    private fun indentOf(ws: String) = minOf(2, ws.replace("\t", "  ").length / 2)

    fun parse(raw: String): List<Block> {
        val cleaned = raw.replace(CRLF, "\n").replace(IMAGE, "").trim()
        if (cleaned.isEmpty()) return emptyList()
        val lines = cleaned.split("\n")
        val blocks = mutableListOf<Block>()
        var i = 0
        while (i < lines.size) {
            val start = i
            val rawLine = lines[i]
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) { i++; continue }

            val fence = FENCE.matchEntire(trimmed)
            if (fence != null) {
                val marker = fence.groupValues[1]
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(marker)) { code += lines[i]; i++ }
                if (i < lines.size) i++
                blocks += Block.Code(fence.groupValues[2], code.joinToString("\n"))
                continue
            }

            if ('|' in trimmed && i + 1 < lines.size) {
                val aligns = tableSeparator(lines[i + 1])
                if (aligns != null) {
                    val headers = splitTableRow(trimmed)
                    val cols = maxOf(headers.size, aligns.size)
                    val rows = mutableListOf<List<String>>()
                    i += 2
                    while (i < lines.size) {
                        val r = lines[i].trim()
                        if (r.isEmpty() || '|' !in r) break
                        if (tableSeparator(r) != null) { i++; continue }
                        val cells = splitTableRow(r)
                        rows += List(cols) { cells.getOrElse(it) { "" } }
                        i++
                    }
                    blocks += Block.Table(List(cols) { headers.getOrElse(it) { "" } }, List(cols) { aligns.getOrElse(it) { Align.Left } }, rows)
                    continue
                }
            }

            val h = HEADING.matchEntire(trimmed)
            if (h != null) {
                blocks += Block.Heading(h.groupValues[1].length, h.groupValues[2].trim())
                i++
                continue
            }
            if (isRule(trimmed)) { blocks += Block.Rule; i++; continue }
            if (QUOTE.containsMatchIn(trimmed)) {
                val q = mutableListOf<String>()
                while (i < lines.size && QUOTE.containsMatchIn(lines[i].trim())) {
                    q += lines[i].trim().replaceFirst(QUOTE, "")
                    i++
                }
                blocks += Block.Quote(q)
                continue
            }
            if (UL_ITEM.matches(rawLine)) {
                val items = mutableListOf<Item>()
                while (i < lines.size) {
                    val m = UL_ITEM.matchEntire(lines[i]) ?: break
                    items += Item(m.groupValues[2].trim(), indentOf(m.groupValues[1]))
                    i++
                }
                blocks += Block.Bullets(items)
                continue
            }
            if (OL_ITEM.matches(rawLine)) {
                val items = mutableListOf<Item>()
                while (i < lines.size) {
                    val m = OL_ITEM.matchEntire(lines[i]) ?: break
                    items += Item(m.groupValues[3].trim(), indentOf(m.groupValues[1]), m.groupValues[2])
                    i++
                }
                blocks += Block.Numbered(items)
                continue
            }

            val para = mutableListOf(trimmed)
            i++
            while (i < lines.size) {
                val nr = lines[i]
                val nt = nr.trim()
                if (nt.isEmpty() || nt.startsWith("```") || nt.startsWith("~~~") || HEADING_START.containsMatchIn(nt) || isRule(nt) ||
                    QUOTE.containsMatchIn(nt) || UL_ITEM.matches(nr) || OL_ITEM.matches(nr) ||
                    ('|' in nt && i + 1 < lines.size && tableSeparator(lines[i + 1]) != null)
                ) break
                para += nt
                i++
            }
            blocks += Block.Paragraph(para.joinToString(" "))
            if (i == start) i++
        }
        return blocks
    }

    private val INLINE = Regex(
        "(`[^`\\n]+`|\\[(?:`[^`\\n]+`|[^\\]\\n])+\\]\\((?:https?://[^\\s)]+)\\)|\\*\\*\\*(?:`[^`\\n]+`|[^*\\n])+?\\*\\*\\*|" +
            // Unlike the web pattern, bold may contain *italic*, and italic can't open on a space, so
            // "**a *b* c**" and "2 * 3 * 4" don't leave stray asterisks.
            "\\*\\*(?:`[^`\\n]+`|\\*[^*\\n]+\\*|[^*\\n])+?\\*\\*|__(?:`[^`\\n]+`|[^_\\n])+?__|~~(?:`[^`\\n]+`|[^~\\n])+?~~|" +
            "\\*(?![\\s*])(?:`[^`\\n]+`|[^*\\n])+?\\*|(?<!\\w)_(?:`[^`\\n]+`|[^_\\n])+?_(?!\\w))",
    )
    private val LINK = Regex("^\\[([^\\]]+)\\]\\((https?://[^\\s)]+)\\)$")

    fun inline(text: String, depth: Int = 0): List<Inline> {
        if (text.isEmpty()) return emptyList()
        if (depth >= 4) return listOf(Inline.Text(text))
        val out = mutableListOf<Inline>()
        var last = 0
        for (m in INLINE.findAll(text)) {
            val token = m.value
            if (token.isEmpty()) continue
            if (m.range.first > last) out += Inline.Text(text.substring(last, m.range.first))
            out += when {
                token.length >= 2 && token.startsWith("`") && token.endsWith("`") -> Inline.Code(token.substring(1, token.length - 1))
                token.startsWith("[") -> LINK.matchEntire(token)?.let { l -> Inline.Link(inline(l.groupValues[1], depth + 1), l.groupValues[2]) }
                    ?: Inline.Text(token)
                token.length > 6 && token.startsWith("***") && token.endsWith("***") -> Inline.Bold(inline(token.substring(3, token.length - 3), depth + 1), italic = true)
                token.length > 4 && ((token.startsWith("**") && token.endsWith("**")) || (token.startsWith("__") && token.endsWith("__"))) ->
                    Inline.Bold(inline(token.substring(2, token.length - 2), depth + 1))
                token.length > 4 && token.startsWith("~~") && token.endsWith("~~") -> Inline.Strike(inline(token.substring(2, token.length - 2), depth + 1))
                token.length > 2 && ((token.startsWith("*") && token.endsWith("*")) || (token.startsWith("_") && token.endsWith("_"))) ->
                    Inline.Italic(inline(token.substring(1, token.length - 1), depth + 1))
                else -> Inline.Text(token)
            }
            last = m.range.last + 1
        }
        if (last < text.length) out += Inline.Text(text.substring(last))
        return out
    }
}

package studio.ai.buh.logic

/**
 * Lines up Markdown tables in a note for display: each cell is padded (spaces, or dashes on the
 * separator row) to its column's widest cell, so with a monospace font the pipes line up. The note's
 * text is never changed; this only describes what to insert when showing it, and how caret offsets
 * move between the typed text and the padded one.
 *
 * A table is a line with "|", then a separator line ("|---|:--:|"), then any following lines with "|".
 */
object MarkdownTables {
    /** [text] inserted before position [at] of the unpadded text. */
    data class Insert(val at: Int, val text: String)

    /** [lines]: each table line's start and end offsets in the unpadded text. */
    data class Layout(val inserts: List<Insert>, val lines: List<IntRange>) {
        fun padded(raw: String): String {
            val sb = StringBuilder(raw.length + inserts.sumOf { it.text.length })
            var prev = 0
            for (ins in inserts) {
                sb.append(raw, prev, ins.at).append(ins.text)
                prev = ins.at
            }
            return sb.append(raw, prev, raw.length).toString()
        }

        /** A caret at the end of a cell stays right after the cell's text, before its padding. */
        fun toPadded(offset: Int): Int {
            var shift = 0
            for (ins in inserts) {
                if (ins.at < offset) shift += ins.text.length else break
            }
            return offset + shift
        }

        /** A position inside padding maps to the end of that cell's text. */
        fun fromPadded(offset: Int): Int {
            var shift = 0
            for (ins in inserts) {
                val start = ins.at + shift
                if (offset <= start) break
                if (offset < start + ins.text.length) return ins.at
                shift += ins.text.length
            }
            return offset - shift
        }
    }

    private val SEPARATOR = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

    private fun pipes(line: String): List<Int> = line.indices.filter { line[it] == '|' && (it == 0 || line[it - 1] != '\\') }

    private fun isSeparator(line: String) = pipes(line).isNotEmpty() && SEPARATOR.matches(line)

    /** Null when [text] has no table. */
    fun layout(text: String): Layout? {
        val lineStarts = ArrayList<Int>()
        val lines = ArrayList<String>()
        var start = 0
        while (true) {
            val nl = text.indexOf('\n', start)
            val end = if (nl == -1) text.length else nl
            lineStarts += start
            lines += text.substring(start, end)
            if (nl == -1) break
            start = nl + 1
        }

        val inserts = ArrayList<Insert>()
        val tableLines = ArrayList<IntRange>()
        var i = 0
        while (i < lines.size) {
            if (i + 1 < lines.size && pipes(lines[i]).isNotEmpty() && isSeparator(lines[i + 1])) {
                var j = i + 2
                while (j < lines.size && lines[j].isNotBlank() && pipes(lines[j]).isNotEmpty()) j++
                alignTable(i until j, lines, lineStarts, inserts)
                for (k in i until j) tableLines += lineStarts[k]..(lineStarts[k] + lines[k].length)
                i = j
            } else {
                i++
            }
        }
        if (tableLines.isEmpty()) return null
        return Layout(inserts.filter { it.text.isNotEmpty() }.sortedBy { it.at }, tableLines)
    }

    private fun alignTable(rows: IntRange, lines: List<String>, lineStarts: List<Int>, out: MutableList<Insert>) {
        // Cell k of a line runs from just after pipe k-1 (or the line start) up to pipe k. The text after
        // the last pipe is left as is: it's usually empty, and padding the end of a line shows nothing.
        val bounds = rows.map { r -> listOf(-1) + pipes(lines[r]) }
        val widths = IntArray(bounds.maxOf { it.size - 1 })
        bounds.forEach { b ->
            for (k in 0 until b.size - 1) widths[k] = maxOf(widths[k], b[k + 1] - b[k] - 1)
        }
        rows.forEachIndexed { n, r ->
            val line = lines[r]
            val b = bounds[n]
            val separator = n == 1
            for (k in 0 until b.size - 1) {
                val cellStart = b[k] + 1
                val pipe = b[k + 1]
                val missing = widths[k] - (pipe - cellStart)
                if (missing <= 0) continue
                if (separator) {
                    // Dashes go after the cell's last dash, so ":--:" alignment colons stay at the edges.
                    val lastDash = line.lastIndexOf('-', pipe - 1).takeIf { it >= cellStart }
                    out += Insert(lineStarts[r] + (lastDash?.plus(1) ?: pipe), "-".repeat(missing))
                } else {
                    out += Insert(lineStarts[r] + pipe, " ".repeat(missing))
                }
            }
        }
    }
}

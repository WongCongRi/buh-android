package studio.ai.buh.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.ai.buh.logic.MarkdownLive.LineKind
import studio.ai.buh.logic.MarkdownLive.Style

class MarkdownLiveTest {
    @Test
    fun unfocusedHidesSyntaxAndMarksBold() {
        val p = MarkdownLive.project("**OOSB** is the SAP code", 0, 0, focused = false, allowBlockSyntax = true)
        assertEquals("OOSB is the SAP code", p.visibleText)
        val bold = p.segments.first { it.raw == "OOSB" }
        assertEquals(Style.Bold, bold.style)
        assertTrue(bold.marks!!.bold)
    }

    @Test
    fun caretOnTokenRevealsItsSyntaxOnly() {
        val raw = "**a** and *b*"
        val p = MarkdownLive.project(raw, 2, 2, focused = true, allowBlockSyntax = true)
        assertEquals("**a** and b", p.visibleText)
    }

    @Test
    fun blockKindsAndPrefixes() {
        val p = MarkdownLive.project("# Title\n- item\n> quote\n1. first", 0, 0, focused = false, allowBlockSyntax = true)
        assertEquals(listOf(LineKind.H1, LineKind.Bullet, LineKind.Quote, LineKind.Normal), p.lines.map { it.kind })
        assertEquals("Title\nitem\nquote\n1. first", p.visibleText)
    }

    @Test
    fun glyphsReplaceHiddenPrefixesWithSameLength() {
        val raw = "- item\n> quote"
        val p = MarkdownLive.project(raw, 0, 0, focused = false, allowBlockSyntax = true, glyphs = true)
        assertEquals("• item\n▍ quote", p.visibleText)
        assertEquals(raw.length, p.visibleText.length)
        // Caret on the bullet line shows the raw "- " again.
        val q = MarkdownLive.project(raw, 1, 1, focused = true, allowBlockSyntax = true, glyphs = true)
        assertEquals("- item\n▍ quote", q.visibleText)
    }

    @Test
    fun blockSyntaxOffKeepsPrefixes() {
        val p = MarkdownLive.project("# not a heading", 0, 0, focused = false, allowBlockSyntax = false)
        assertEquals("# not a heading", p.visibleText)
    }

    @Test
    fun nestedCodeInsideBoldAndLinks() {
        val p = MarkdownLive.project("**`P_ORGIN`:** see [docs](https://x.y)", 0, 0, focused = false, allowBlockSyntax = true)
        assertEquals("P_ORGIN: see docs", p.visibleText)
        val code = p.segments.first { it.raw == "P_ORGIN" }
        assertTrue(code.marks!!.code && code.marks!!.bold)
        assertEquals(Style.Link, p.segments.first { it.raw == "docs" }.style)
    }

    @Test
    fun escapesAndSnakeCaseStayLiteral() {
        val p = MarkdownLive.project("\\*not italic\\* and snake_case_name", 0, 0, focused = false, allowBlockSyntax = true)
        assertEquals("*not italic* and snake_case_name", p.visibleText)
    }

    @Test
    fun offsetMappingRoundTrips() {
        val raw = "a **bold** z"
        val p = MarkdownLive.project(raw, 0, 0, focused = false, allowBlockSyntax = true)
        assertEquals("a bold z", p.visibleText)
        assertEquals(2, MarkdownLive.rawToVisible(p, 2))
        assertEquals(2, MarkdownLive.rawToVisible(p, 4)) // after the hidden "**"
        assertEquals(7, MarkdownLive.rawToVisible(p, 11))
        assertEquals(raw.length, MarkdownLive.visibleToRaw(p, p.visibleText.length))
        for (v in 0..p.visibleText.length) {
            val r = MarkdownLive.visibleToRaw(p, v)
            assertTrue(r in 0..raw.length)
        }
    }

    @Test
    fun deepHeadingsAndIndentedBulletsHideSyntax() {
        val p = MarkdownLive.project("#### Deep\n    * sub item\n+ plus", 0, 0, focused = false, allowBlockSyntax = true, glyphs = true)
        assertEquals("Deep\n    • sub item\n• plus", p.visibleText)
        assertEquals(MarkdownLive.LineKind.H3, p.lines[0].kind)
        assertEquals(MarkdownLive.LineKind.Bullet, p.lines[1].kind)
    }

    @Test
    fun previewUsesFirstNonBlankLine() {
        val line = MarkdownLive.previewLine("\n\n**Bold** start\nsecond")
        assertNotNull(line)
        assertEquals("Bold start", line!!.segments.filter { it.visible }.joinToString("") { it.raw })
        assertFalse(line.segments.first().visible)
    }
}

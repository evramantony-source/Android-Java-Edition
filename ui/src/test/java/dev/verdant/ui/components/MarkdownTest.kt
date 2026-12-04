package dev.verdant.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test fun blocks() {
        val md = """
            # Sodium
            A **fast** rendering mod.
            Second line.

            ![banner](https://cdn.example/b.png)

            - one
            - two
            1. first
            > quote
            ```
            code here
            ```
            ---
        """.trimIndent()
        val b = Markdown.parse(md)
        assertEquals(MdBlock.Heading(1, "Sodium"), b[0])
        assertEquals(MdBlock.Paragraph("A **fast** rendering mod. Second line."), b[1])
        assertEquals(MdBlock.Image("https://cdn.example/b.png", "banner"), b[2])
        assertEquals(MdBlock.ListItem("one", null, 0), b[3])
        assertEquals(MdBlock.ListItem("first", 1, 0), b[5])
        assertEquals(MdBlock.Quote("quote"), b[6])
        assertEquals(MdBlock.Code("code here"), b[7])
        assertEquals(MdBlock.Rule, b[8])
    }

    @Test fun html() {
        val html = "<p>Hello <strong>world</strong> &amp; <a href=\"https://x.org\">link</a></p><img src=\"https://i/x.png\"><ul><li>a</li></ul><script>bad()</script>"
        val b = Markdown.parse(html, html = true)
        assertEquals(MdBlock.Paragraph("Hello **world** & [link](https://x.org)"), b[0])
        assertEquals(MdBlock.Image("https://i/x.png", ""), b[1])
        assertEquals(MdBlock.ListItem("a", null, 0), b[2])
        assertTrue(b.none { it is MdBlock.Paragraph && it.text.contains("bad") })
    }

    @Test fun inlineImageSplitsParagraph() {
        val b = Markdown.parse("Look ![x](https://a/b.png) here")
        assertEquals(listOf(MdBlock.Paragraph("Look"), MdBlock.Image("https://a/b.png", "x"), MdBlock.Paragraph("here")), b)
    }
}

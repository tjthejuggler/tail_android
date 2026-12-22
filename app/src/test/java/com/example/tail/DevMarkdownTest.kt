package com.example.tail

import com.example.tail.ui.dev.DevMarkdown
import com.example.tail.ui.dev.MdBlock
import com.example.tail.ui.dev.MdInline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The markdown the agent's replies are written in, as the phone reads it back. */
class DevMarkdownTest {

    // ── blocks ─────────────────────────────────────────────────────────────────

    @Test
    fun `a reply with the usual parts is read into its blocks`() {
        val blocks = DevMarkdown.parse(
            """
            ## What I changed
            Fixed the padding.
            The row now wraps.

            - one
            - two

            1. first
            2) second

            > quoted from the log

            ```kotlin
            val x = 1
              .toString()
            ```
            Done.
            """.trimIndent()
        )
        assertEquals(
            listOf(
                MdBlock.Heading(2, "What I changed"),
                MdBlock.Paragraph("Fixed the padding. The row now wraps."),
                MdBlock.Bullets(listOf("one", "two")),
                MdBlock.Numbered(listOf("first", "second")),
                MdBlock.Quote("quoted from the log"),
                MdBlock.Code("kotlin", "val x = 1\n  .toString()"),
                MdBlock.Paragraph("Done.")
            ),
            blocks
        )
    }

    @Test
    fun `two trailing spaces break a line`() {
        assertEquals(MdBlock.Paragraph("line one\nline two"), DevMarkdown.parse("line one  \nline two").single())
    }

    @Test
    fun `a fence left open runs to the end`() {
        assertEquals(listOf(MdBlock.Code("text", "a\nb")), DevMarkdown.parse("```text\na\nb"))
    }

    @Test
    fun `a rule and a blank run of lines are nothing`() {
        assertEquals(listOf(MdBlock.Paragraph("above"), MdBlock.Paragraph("below")), DevMarkdown.parse("above\n---\n\n\nbelow"))
    }

    @Test
    fun `windows line endings and an empty reply are fine`() {
        assertEquals(listOf(MdBlock.Paragraph("a b")), DevMarkdown.parse("a\r\nb"))
        assertTrue(DevMarkdown.parse("").isEmpty())
        assertTrue(DevMarkdown.parse("   \n\n").isEmpty())
    }

    @Test
    fun `a hyphen inside a sentence is not a list`() {
        assertEquals(listOf(MdBlock.Paragraph("state - running")), DevMarkdown.parse("state - running"))
    }

    // ── inlines ────────────────────────────────────────────────────────────────

    @Test
    fun `code bold italic and an escaped star`() {
        assertEquals(
            listOf(
                MdInline.Text("run "),
                MdInline.Code("./gradlew installDebug"),
                MdInline.Text(" then "),
                MdInline.Bold(listOf(MdInline.Text("twice"))),
                MdInline.Text(" "),
                MdInline.Italic(listOf(MdInline.Text("really"))),
                MdInline.Text(" 5 * 3")
            ),
            DevMarkdown.inlines("run `./gradlew installDebug` then **twice** *really* 5 \\* 3")
        )
    }

    @Test
    fun `a marker that never closes is a character`() {
        assertEquals(listOf(MdInline.Text("a * b and **c and `d")), DevMarkdown.inlines("a * b and **c and `d"))
        // a star glued to the word's end, as in a version string, is not emphasis
        assertEquals(listOf(MdInline.Text("v1.2*3")), DevMarkdown.inlines("v1.2*3"))
    }

    @Test
    fun `bold can hold code`() {
        assertEquals(
            listOf(MdInline.Bold(listOf(MdInline.Text("see "), MdInline.Code("x"))), MdInline.Text(".")),
            DevMarkdown.inlines("**see `x`**.")
        )
    }

    @Test
    fun `a link reads as its label and its address`() {
        assertEquals(listOf(MdInline.Text("docs (https://example.com/a)")), DevMarkdown.inlines("[docs](https://example.com/a)"))
        assertEquals(listOf(MdInline.Text("[a] (b)")), DevMarkdown.inlines("[a] (b)"))
    }

    @Test
    fun `a double backtick holds a single one`() {
        assertEquals(listOf(MdInline.Code("a ` b")), DevMarkdown.inlines("``a ` b``"))
    }
}

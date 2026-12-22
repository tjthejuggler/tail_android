package com.example.tail.ui.dev

import com.example.tail.data.debug.DevFormat
import com.example.tail.data.debug.DevJob

/**
 * The markdown the agent's replies are written in — enough of it to read
 * them as they were meant: headings, paragraphs, bullet and numbered lists,
 * quotations and fenced code, with `code`, **bold**, *italic* and links
 * inside a line. Pure, so it is unit-tested (DevMarkdownTest).
 */
sealed class MdInline {
    data class Text(val text: String) : MdInline()
    data class Code(val code: String) : MdInline()
    data class Bold(val parts: List<MdInline>) : MdInline()
    data class Italic(val parts: List<MdInline>) : MdInline()
}

sealed class MdBlock {
    /** Level 1–6 as written. */
    data class Heading(val level: Int, val text: String) : MdBlock()

    /** Lines joined with spaces, or with a newline where the writer broke one (two trailing spaces). */
    data class Paragraph(val text: String) : MdBlock()

    data class Bullets(val items: List<String>) : MdBlock()
    data class Numbered(val items: List<String>) : MdBlock()

    /** A fenced block; the fence's word (`kotlin`, `text`) when there was one. */
    data class Code(val language: String?, val code: String) : MdBlock()

    data class Quote(val text: String) : MdBlock()
}

object DevMarkdown {

    private val HEADING = Regex("^(#{1,6})\\s+(.+)$")
    private val BULLET = Regex("^[-*+]\\s+(.+)$")
    private val NUMBERED = Regex("^\\d+[.)]\\s+(.+)$")
    private val RULE = Regex("^(-{3,}|\\*{3,}|_{3,})$")

    fun parse(text: String): List<MdBlock> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = ArrayList<MdBlock>()
        val paragraph = ArrayList<String>()
        val quote = ArrayList<String>()

        // whether the last paragraph line ended with two spaces: a break after it, as written
        var breakAfter = false

        fun flushParagraph() {
            if (paragraph.isEmpty()) return
            blocks += MdBlock.Paragraph(joinLines(paragraph))
            paragraph.clear()
            breakAfter = false
        }

        fun flushQuote() {
            if (quote.isEmpty()) return
            blocks += MdBlock.Quote(quote.joinToString("\n"))
            quote.clear()
        }

        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trim()

            when {
                line.startsWith("```") -> {
                    flushParagraph()
                    flushQuote()
                    val language = line.removePrefix("```").trim().ifEmpty { null }
                    val code = ArrayList<String>()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) {
                        code += lines[i]
                        i++
                    }
                    i++                                    // the closing fence, or past the end of one left open
                    blocks += MdBlock.Code(language, code.joinToString("\n"))
                    continue
                }
                line.isBlank() -> {
                    flushParagraph()
                    flushQuote()
                    i++
                    continue
                }
            }

            if (!line.startsWith(">")) flushQuote()
            val heading = HEADING.find(line)
            val bullet = BULLET.find(line)
            val numbered = NUMBERED.find(line)
            when {
                heading != null -> {
                    flushParagraph()
                    blocks += MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
                }
                line.startsWith(">") -> {
                    flushParagraph()
                    quote += line.removePrefix(">").removePrefix(" ")
                }
                bullet != null -> {
                    flushParagraph()
                    val items = ArrayList<String>()
                    while (i < lines.size) {
                        val match = BULLET.find(lines[i].trim()) ?: break
                        items += match.groupValues[1].trim()
                        i++
                    }
                    blocks += MdBlock.Bullets(items)
                    continue
                }
                numbered != null -> {
                    flushParagraph()
                    val items = ArrayList<String>()
                    while (i < lines.size) {
                        val match = NUMBERED.find(lines[i].trim()) ?: break
                        items += match.groupValues[1].trim()
                        i++
                    }
                    blocks += MdBlock.Numbered(items)
                    continue
                }
                RULE.matches(line) -> flushParagraph()
                else -> {
                    paragraph += if (breakAfter && paragraph.isNotEmpty()) "\n$line" else line
                    breakAfter = raw.endsWith("  ")
                }
            }
            i++
        }
        flushParagraph()
        flushQuote()
        return blocks
    }

    /** A line's runs of plain, code, bold and italic text. Never throws on odd input. */
    fun inlines(text: String): List<MdInline> {
        val out = ArrayList<MdInline>()
        val plain = StringBuilder()

        fun flush() {
            if (plain.isEmpty()) return
            out += MdInline.Text(plain.toString())
            plain.setLength(0)
        }

        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length -> {            // \* is a star, not a marker
                    plain.append(text[i + 1])
                    i += 2
                }
                c == '`' -> {
                    val fence = "`".repeat(runLength(text, i))
                    val close = text.indexOf(fence, i + fence.length)
                    if (close > i + fence.length) {
                        flush()
                        out += MdInline.Code(text.substring(i + fence.length, close))
                        i = close + fence.length
                    } else {
                        plain.append(fence)
                        i += fence.length
                    }
                }
                text.startsWith("**", i) || text.startsWith("__", i) -> {
                    val marker = text.substring(i, i + 2)
                    val close = text.indexOf(marker, i + 2)
                    val inner = if (close > i + 2) text.substring(i + 2, close) else ""
                    if (close > i + 2 && inner.isNotBlank() && !inner.startsWith(' ')) {
                        flush()
                        out += MdInline.Bold(inlines(inner))
                        i = close + 2
                    } else {
                        plain.append(marker)
                        i += 2
                    }
                }
                (c == '*' || c == '_') && startsWord(text, i) -> {
                    val close = text.indexOf(c, i + 1)
                    val inner = if (close > i + 1) text.substring(i + 1, close) else ""
                    val endsWord = close < 0 || close == text.length - 1 || !text[close + 1].isLetterOrDigit()
                    if (close > i + 1 && inner.isNotBlank() && !inner.startsWith(' ') && c !in inner && endsWord) {
                        flush()
                        out += MdInline.Italic(inlines(inner))
                        i = close + 1
                    } else {
                        plain.append(c)
                        i++
                    }
                }
                c == '[' -> {                                    // [label](url), shown as "label (url)"
                    val labelEnd = text.indexOf(']', i + 1)
                    val urlStart = if (labelEnd > i) text.indexOf('(', labelEnd + 1) else -1
                    val urlEnd = if (urlStart == labelEnd + 1) text.indexOf(')', urlStart + 1) else -1
                    val label = if (labelEnd > i + 1) text.substring(i + 1, labelEnd) else ""
                    val url = if (urlEnd > urlStart + 1) text.substring(urlStart + 1, urlEnd) else ""
                    if (urlEnd > 0 && label.isNotBlank() && url.isNotBlank() && ' ' !in url) {
                        plain.append(label).append(" (").append(url).append(')')
                        i = urlEnd + 1
                    } else {
                        plain.append(c)
                        i++
                    }
                }
                else -> {
                    plain.append(c)
                    i++
                }
            }
        }
        flush()
        return out
    }

    private fun startsWord(text: String, at: Int): Boolean =
        at == 0 || !text[at - 1].isLetterOrDigit()

    private fun runLength(text: String, at: Int): Int {
        var n = 0
        while (at + n < text.length && text[at + n] == '`') n++
        return n
    }

    private fun joinLines(lines: List<String>): String {
        val out = StringBuilder()
        for (line in lines) {
            if (line.startsWith("\n")) {
                out.append('\n').append(line, 1, line.length)
            } else {
                if (out.isNotEmpty()) out.append(' ')
                out.append(line)
            }
        }
        return out.toString()
    }
}

/** A job in the history list, with the follow-ups filed against it shown beneath it. */
data class DevHistoryRow(val job: DevJob, val followUps: List<DevJob>)

/** The history as the list shows it: each request with its follow-ups under it, the rest as it came. */
object DevHistory {
    fun rows(jobs: List<DevJob>): List<DevHistoryRow> {
        val children = jobs.filter { it.parentId != null }.groupBy { it.parentId!! }
        return jobs
            .filter { it.parentId == null || jobs.none { parent -> parent.id == it.parentId } }
            .map { job ->
                DevHistoryRow(job, (children[job.id] ?: emptyList()).sortedBy { DevFormat.parseIso(it.created) ?: 0L })
            }
    }
}

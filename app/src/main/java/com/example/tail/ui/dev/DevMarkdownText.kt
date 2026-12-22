package com.example.tail.ui.dev

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** An agent's reply, drawn as it was written. Selectable, so a line can be copied out of it. */
@Composable
fun DevMarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { DevMarkdown.parse(text) }
    SelectionContainer {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { DevMarkdownBlock(it) }
        }
    }
}

@Composable
private fun DevMarkdownBlock(block: MdBlock) {
    val codeBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    when (block) {
        is MdBlock.Heading -> MdInlineText(
            DevMarkdown.inlines(block.text),
            modifier = Modifier.padding(top = 6.dp),
            fontSize = when (block.level) { 1 -> 18.sp; 2 -> 16.sp; else -> 15.sp },
            fontWeight = FontWeight.Bold
        )
        is MdBlock.Paragraph -> MdInlineText(DevMarkdown.inlines(block.text))
        is MdBlock.Bullets -> block.items.forEach { MdListLine("•", it) }
        is MdBlock.Numbered -> block.items.forEachIndexed { n, item -> MdListLine("${n + 1}.", item) }
        is MdBlock.Code -> Surface(color = codeBg, shape = RoundedCornerShape(8.dp)) {
            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                block.language?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(2.dp))
                }
                Text(block.code, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        is MdBlock.Quote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(10.dp))
            MdInlineText(DevMarkdown.inlines(block.text), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MdListLine(marker: String, item: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            marker,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 20.dp)
        )
        MdInlineText(DevMarkdown.inlines(item), Modifier.weight(1f))
    }
}

@Composable
private fun MdInlineText(
    parts: List<MdInline>,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    color: Color = Color.Unspecified
) {
    val codeBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    val codeColor = MaterialTheme.colorScheme.primary
    val style = if (fontSize == TextUnit.Unspecified) MaterialTheme.typography.bodyMedium else TextStyle(fontSize = fontSize, lineHeight = 21.sp)
    Text(
        buildAnnotatedString { append(parts, codeBg, codeColor) },
        modifier = modifier,
        color = color,
        fontWeight = fontWeight,
        style = style
    )
}

private fun AnnotatedString.Builder.append(parts: List<MdInline>, codeBg: Color, codeColor: Color) {
    for (part in parts) {
        when (part) {
            is MdInline.Text -> append(part.text)
            is MdInline.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, color = codeColor)) {
                append(part.code)
            }
            is MdInline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part.parts, codeBg, codeColor) }
            is MdInline.Italic -> withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) {
                append(part.parts, codeBg, codeColor)
            }
        }
    }
}

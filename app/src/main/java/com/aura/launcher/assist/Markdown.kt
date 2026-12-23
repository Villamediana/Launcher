package com.aura.launcher.assist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.launcher.ui.theme.Aura

/** A block of the answer. */
internal sealed interface Block {
    data class Heading(val text: String) : Block
    data class Bullet(val marker: String, val text: String) : Block
    data class Paragraph(val text: String) : Block
}

/**
 * The little Markdown the assistant is told to write: headings, lists,
 * bold, italics and links. Pictures and the search's internal references
 * ("turn0image1") are taken out — the pictures are shown above the text.
 */
internal object Markdown {

    private val image = Regex("""!\[[^\]]*]\([^)]*\)""")
    private val internalRef = Regex("""[\s(]*\b(?:turn\d+\w*?\d+)\b\)?|【[^】]*】|[^]*""")

    private val bullet = Regex("""^[-*•]\s+""")
    private val numbered = Regex("""^\d+[.)]\s+""")
    private val token = Regex("""\*\*(.+?)\*\*|\[([^\]]+)]\((https?://[^)\s]+)\)|(?<![\w*])[*_](?!\s)(.+?)(?<!\s)[*_](?![\w*])""")

    fun clean(text: String): String = text.replace(image, "").replace(internalRef, "")

    fun blocks(text: String): List<Block> {
        val out = ArrayList<Block>()
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out += Block.Paragraph(para.toString().trim())
            para.clear()
        }
        for (raw in clean(text).lines()) {
            val line = raw.trimEnd()
            val t = line.trimStart()
            when {
                t.isEmpty() -> flush()
                t.startsWith("#") -> { flush(); out += Block.Heading(t.trimStart('#').trim()) }
                bullet.containsMatchIn(t) -> { flush(); out += Block.Bullet("•", t.replaceFirst(bullet, "")) }
                numbered.containsMatchIn(t) -> {
                    flush()
                    out += Block.Bullet(t.takeWhile { it.isDigit() } + ".", t.replaceFirst(numbered, ""))
                }
                else -> { if (para.isNotEmpty()) para.append(' '); para.append(t) }
            }
        }
        flush()
        return out
    }

    /** **bold**, *italic* / _italic_ and [text](url), in one pass. */
    fun inline(text: String, link: SpanStyle): AnnotatedString = buildAnnotatedString {
        var at = 0
        for (m in token.findAll(text)) {
            append(text.substring(at, m.range.first))
            when {
                m.groups[1] != null -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(m.groupValues[1]) }
                m.groups[2] != null -> withLink(LinkAnnotation.Url(m.groupValues[3], TextLinkStyles(link))) {
                    append(m.groupValues[2])
                }
                else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(m.groupValues[4]) }
            }
            at = m.range.last + 1
        }
        append(text.substring(at))
    }
}

@Composable
internal fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val colors = Aura.colors
    val body = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp, color = colors.ink)
    val link = SpanStyle(color = colors.inkMuted, fontSize = 13.sp, textDecoration = TextDecoration.Underline)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // While it is being written only the last block changes: the others keep their text.
        for (block in remember(text) { Markdown.blocks(text) }) {
            when (block) {
                is Block.Heading -> Text(
                    inline(block.text, link),
                    style = MaterialTheme.typography.titleMedium.copy(color = colors.ink),
                    modifier = Modifier.padding(top = 6.dp),
                )
                is Block.Bullet -> Row {
                    Text(block.marker, style = body.copy(color = colors.inkMuted))
                    Spacer(Modifier.width(8.dp))
                    Text(inline(block.text, link), style = body)
                }
                is Block.Paragraph -> Text(inline(block.text, link), style = body)
            }
        }
    }
}

@Composable
private fun inline(text: String, link: SpanStyle): AnnotatedString = remember(text, link) { Markdown.inline(text, link) }

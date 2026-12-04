package dev.verdant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/** A block of a project description. */
sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class ListItem(val text: String, val ordered: Int?, val depth: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val text: String) : MdBlock
    data class Image(val url: String, val alt: String) : MdBlock
    data object Rule : MdBlock
}

/**
 * A small Markdown reader for Modrinth descriptions and CurseForge HTML: headings, paragraphs,
 * lists, quotes, code, images, links, bold/italic/code spans. Unknown HTML is reduced to text.
 */
object Markdown {
    private val img = Regex("!\\[([^\\]]*)]\\(\\s*<?([^)\\s>]+)>?(?:\\s+\"[^\"]*\")?\\s*\\)")

    fun htmlToMarkdown(html: String): String {
        var s = html.replace("\r", "")
        s = s.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
        s = s.replace(Regex("(?is)<!--.*?-->"), "")
        s = s.replace(Regex("(?is)<pre[^>]*>(.*?)</pre>")) { "\n```\n" + it.groupValues[1].replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "") + "\n```\n" }
        s = s.replace(Regex("(?is)<img\\b[^>]*?src\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>")) { "\n\n![](" + it.groupValues[1] + ")\n\n" }
        s = s.replace(Regex("(?is)<a\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>")) { m ->
            val inner = m.groupValues[2].trim()
            if (inner.startsWith("\n\n![](")) inner else "[" + inner.replace(Regex("<[^>]+>"), "") + "](" + m.groupValues[1] + ")"
        }
        s = s.replace(Regex("(?is)<h([1-6])[^>]*>(.*?)</h\\1>")) { "\n\n" + "#".repeat(it.groupValues[1].toInt()) + " " + it.groupValues[2].replace(Regex("<[^>]+>"), "").trim() + "\n\n" }
        s = s.replace(Regex("(?i)</?(strong|b)>"), "**").replace(Regex("(?i)</?(em|i)>"), "*").replace(Regex("(?i)</?code>"), "`")
        s = s.replace(Regex("(?i)<li[^>]*>"), "\n- ").replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("(?i)<hr\\s*/?>"), "\n\n---\n\n")
        s = s.replace(Regex("(?i)</?(p|div|ul|ol|table|tr|blockquote|center|section|details|summary)\\b[^>]*>"), "\n\n")
        s = s.replace(Regex("(?i)</t[dh]>"), " | ")
        s = s.replace(Regex("<[^>]+>"), "")
        return decodeEntities(s)
    }

    fun decodeEntities(s: String): String = s
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { runCatching { String(Character.toChars(it)) }.getOrNull() } ?: "" }
        .replace("&amp;", "&")

    fun parse(source: String, html: Boolean = false): List<MdBlock> {
        val text = if (html) htmlToMarkdown(source) else htmlToMarkdown(source.replace("\r", ""))
        val out = mutableListOf<MdBlock>()
        val para = StringBuilder()
        fun flush() {
            val p = para.toString().trim()
            para.clear()
            if (p.isEmpty()) return
            // Images inside a paragraph become their own blocks.
            var last = 0
            img.findAll(p).forEach { m ->
                p.substring(last, m.range.first).trim().takeIf { it.isNotEmpty() && it.any(Char::isLetterOrDigit) }?.let { out += MdBlock.Paragraph(it) }
                out += MdBlock.Image(m.groupValues[2], m.groupValues[1])
                last = m.range.last + 1
            }
            p.substring(last).trim().takeIf { it.isNotEmpty() && it.any(Char::isLetterOrDigit) }?.let { out += MdBlock.Paragraph(it) }
        }
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trimEnd()
            val t = line.trim()
            when {
                t.startsWith("```") -> {
                    flush()
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) { code.appendLine(lines[i]); i++ }
                    out += MdBlock.Code(code.toString().trimEnd())
                }
                t.isEmpty() -> flush()
                Regex("^#{1,6}\\s+").containsMatchIn(t) -> { flush(); out += MdBlock.Heading(t.takeWhile { it == '#' }.length, t.trimStart('#').trim().trimEnd('#').trim()) }
                Regex("^([-*_])\\s*(\\1\\s*){2,}$").matches(t) -> { flush(); out += MdBlock.Rule }
                t.startsWith(">") -> { flush(); out += MdBlock.Quote(t.trimStart('>').trim()) }
                Regex("^[-*+]\\s+").containsMatchIn(t) -> {
                    flush(); out += MdBlock.ListItem(t.replaceFirst(Regex("^[-*+]\\s+"), ""), null, (line.length - line.trimStart().length) / 2)
                }
                Regex("^\\d{1,3}[.)]\\s+").containsMatchIn(t) -> {
                    flush(); out += MdBlock.ListItem(t.replaceFirst(Regex("^\\d{1,3}[.)]\\s+"), ""), t.takeWhile(Char::isDigit).toInt(), (line.length - line.trimStart().length) / 2)
                }
                Regex("^\\|?\\s*:?-{3,}").containsMatchIn(t) && t.contains('-') && t.all { it in "|:- " } -> Unit // table separator
                else -> { if (para.isNotEmpty()) para.append(' '); para.append(t.trim('|').replace(Regex("\\s*\\|\\s*"), "  ·  ")) }
            }
            i++
        }
        flush()
        return out
    }

    /** Inline formatting: links, **bold**, *italic*, `code`, ~~strike~~. */
    fun inline(text: String, link: Color, codeBg: Color): AnnotatedString = buildAnnotatedString {
        var i = 0
        val linkRe = Regex("\\[([^\\]]*)]\\(\\s*<?([^)\\s>]+)>?(?:\\s+\"[^\"]*\")?\\s*\\)")
        val autoRe = Regex("https?://[^\\s)]+")
        while (i < text.length) {
            val rest = text.substring(i)
            when {
                rest.startsWith("**") || rest.startsWith("__") -> {
                    val end = rest.indexOf(rest.take(2), 2)
                    if (end > 2) { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(inline(rest.substring(2, end), link, codeBg)) }; i += end + 2 } else { append(rest.take(2)); i += 2 }
                }
                rest.startsWith("~~") -> {
                    val end = rest.indexOf("~~", 2)
                    if (end > 2) { withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(rest.substring(2, end)) }; i += end + 2 } else { append("~~"); i += 2 }
                }
                (rest.startsWith("*") || rest.startsWith("_")) && rest.length > 2 && !rest[1].isWhitespace() -> {
                    val end = rest.indexOf(rest[0], 1)
                    if (end > 1) { withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inline(rest.substring(1, end), link, codeBg)) }; i += end + 1 } else { append(rest[0]); i++ }
                }
                rest.startsWith("`") -> {
                    val end = rest.indexOf('`', 1)
                    if (end > 0) { withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(rest.substring(1, end)) }; i += end + 1 } else { append('`'); i++ }
                }
                rest.startsWith("[") && linkRe.matchesAt(text, i) -> {
                    val m = linkRe.matchAt(text, i)!!
                    val url = m.groupValues[2]
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline)))) { append(inline(m.groupValues[1], link, codeBg)) }
                    } else append(inline(m.groupValues[1], link, codeBg))
                    i = m.range.last + 1
                }
                rest.startsWith("http") && autoRe.matchesAt(text, i) -> {
                    val m = autoRe.matchAt(text, i)!!
                    withLink(LinkAnnotation.Url(m.value, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline)))) { append(m.value) }
                    i = m.range.last + 1
                }
                else -> { append(text[i]); i++ }
            }
        }
    }
}

@Composable
fun MarkdownText(source: String, html: Boolean = false, modifier: Modifier = Modifier) {
    val blocks = remember(source, html) { Markdown.parse(source, html) }
    val link = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { b ->
            when (b) {
                is MdBlock.Heading -> Text(
                    Markdown.inline(b.text, link, codeBg),
                    style = when (b.level) { 1 -> MaterialTheme.typography.headlineSmall; 2 -> MaterialTheme.typography.titleLarge; else -> MaterialTheme.typography.titleMedium },
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp),
                )
                is MdBlock.Paragraph -> Text(Markdown.inline(b.text, link, codeBg), style = MaterialTheme.typography.bodyMedium)
                is MdBlock.ListItem -> Row(Modifier.padding(start = (b.depth * 16).dp)) {
                    Text(b.ordered?.let { "$it." } ?: "•", Modifier.width(22.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(Markdown.inline(b.text, link, codeBg), style = MaterialTheme.typography.bodyMedium)
                }
                is MdBlock.Quote -> Row {
                    Box(Modifier.width(3.dp).heightIn(min = 20.dp).background(MaterialTheme.colorScheme.outline))
                    Text(Markdown.inline(b.text, link, codeBg), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is MdBlock.Code -> Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(codeBg).horizontalScroll(rememberScrollState()).padding(10.dp)) {
                    Text(b.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                is MdBlock.Image -> if (b.url.startsWith("https://") || b.url.startsWith("http://")) AsyncImage(
                    model = b.url, contentDescription = b.alt.ifBlank { null }, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(8.dp)),
                )
                MdBlock.Rule -> HorizontalDivider()
            }
        }
    }
}

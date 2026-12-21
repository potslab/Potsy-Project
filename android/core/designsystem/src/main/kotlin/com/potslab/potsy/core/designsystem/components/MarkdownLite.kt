package com.potslab.potsy.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.PotsyColors

// ---------- Чистый парсер (тестируется JVM-юнит-тестами) ----------

data class MarkdownDocument(
    val frontmatter: Map<String, String>,
    val frontmatterOrder: List<String>,
    val body: String,
)

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock

    data class Paragraph(val text: String) : MdBlock

    data class ListItem(
        val ordered: Boolean,
        val marker: String,
        val depth: Int,
        val text: String,
        val checked: Boolean?,
    ) : MdBlock

    data class CodeBlock(val language: String, val code: String) : MdBlock

    data class Quote(val text: String) : MdBlock

    data object Divider : MdBlock
}

data class WikiLinkInfo(val target: String, val label: String, val start: Int, val end: Int)

object MarkdownParser {
    private val WIKI_LINK_REGEX = Regex("""\[\[([^\]|]+)(?:\|([^\]]+))?]]""")
    private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.*)$""")
    private val CHECKBOX_REGEX = Regex("""^(\s*)[-*]\s+\[([ xX])]\s+(.*)$""")
    private val UNORDERED_REGEX = Regex("""^(\s*)[-*]\s+(.*)$""")
    private val ORDERED_REGEX = Regex("""^(\s*)(\d+)[.)]\s+(.*)$""")
    private val QUOTE_REGEX = Regex("""^>\s?(.*)$""")
    private val FENCE_REGEX = Regex("""^```(.*)$""")

    /** Отделяет YAML frontmatter ( ведущий блок между `---` … `---` ) от тела. */
    fun parseDocument(markdown: String): MarkdownDocument {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        if (!normalized.startsWith("---\n") && normalized.trimStart() != "---") {
            return MarkdownDocument(emptyMap(), emptyList(), normalized)
        }
        val lines = normalized.split('\n')
        if (lines.firstOrNull()?.trim() != "---") {
            return MarkdownDocument(emptyMap(), emptyList(), normalized)
        }
        var closing = -1
        for (i in 1 until lines.size) {
            if (lines[i].trim() == "---") {
                closing = i
                break
            }
        }
        if (closing < 0) {
            return MarkdownDocument(emptyMap(), emptyList(), normalized)
        }
        val map = linkedMapOf<String, String>()
        for (i in 1 until closing) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            var value = line.substring(colon + 1).trim()
            if (value.length >= 2 &&
                ((value.startsWith("\"") && value.endsWith("\"")) ||
                    (value.startsWith("'") && value.endsWith("'")))
            ) {
                value = value.substring(1, value.length - 1)
            }
            if (key.isNotEmpty()) map[key] = value
        }
        val bodyLines = lines.drop(closing + 1)
        // Сразу после закрывающего `---` обычно идёт пустая строка — не считаем её абзацем.
        val trimmedBody =
            if (bodyLines.firstOrNull()?.isBlank() == true) bodyLines.drop(1).joinToString("\n")
            else bodyLines.joinToString("\n")
        return MarkdownDocument(map, map.keys.toList(), trimmedBody)
    }

    fun parseBlocks(body: String): List<MdBlock> {
        val lines = body.replace("\r\n", "\n").split('\n')
        val blocks = mutableListOf<MdBlock>()
        val paragraph = mutableListOf<String>()
        var i = 0

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks += MdBlock.Paragraph(paragraph.joinToString(" "))
                paragraph.clear()
            }
        }

        while (i < lines.size) {
            val line = lines[i]
            val fence = FENCE_REGEX.matchEntire(line.trim())
            if (fence != null) {
                flushParagraph()
                val language = fence.groupValues[1].trim()
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && lines[i].trim() != "```") {
                    code += lines[i]
                    i++
                }
                blocks += MdBlock.CodeBlock(language, code.joinToString("\n"))
                i++
                continue
            }
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                continue
            }
            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                flushParagraph()
                blocks += MdBlock.Divider
                i++
                continue
            }
            val heading = HEADING_REGEX.matchEntire(trimmed)
            if (heading != null) {
                flushParagraph()
                blocks += MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
                i++
                continue
            }
            val checkbox = CHECKBOX_REGEX.matchEntire(line)
            if (checkbox != null) {
                flushParagraph()
                val indent = checkbox.groupValues[1].length
                val checked = checkbox.groupValues[2] != " "
                blocks +=
                    MdBlock.ListItem(
                        ordered = false,
                        marker = "-",
                        depth = indent / 2,
                        text = checkbox.groupValues[3].trim(),
                        checked = checked,
                    )
                i++
                continue
            }
            val unordered = UNORDERED_REGEX.matchEntire(line)
            if (unordered != null) {
                flushParagraph()
                blocks +=
                    MdBlock.ListItem(
                        ordered = false,
                        marker = "–",
                        depth = unordered.groupValues[1].length / 2,
                        text = unordered.groupValues[2].trim(),
                        checked = null,
                    )
                i++
                continue
            }
            val ordered = ORDERED_REGEX.matchEntire(line)
            if (ordered != null) {
                flushParagraph()
                blocks +=

                    MdBlock.ListItem(
                        ordered = true,
                        marker = "${ordered.groupValues[2]}.",
                        depth = ordered.groupValues[1].length / 2,
                        text = ordered.groupValues[3].trim(),
                        checked = null,
                    )
                i++
                continue
            }
            val quote = QUOTE_REGEX.matchEntire(trimmed)
            if (quote != null) {
                flushParagraph()
                blocks += MdBlock.Quote(quote.groupValues[1].trim())
                i++
                continue
            }
            paragraph += trimmed
            i++
        }
        flushParagraph()
        return blocks
    }

    /** Все `[[wikilinks]]` с позициями в исходной строке. */
    fun wikiLinks(text: String): List<WikiLinkInfo> =
        WIKI_LINK_REGEX.findAll(text).map { match ->
            val rawTarget = match.groupValues[1].trim()
            val alias = match.groupValues[2].trim().takeIf { it.isNotEmpty() }
            val target = rawTarget.substringBefore('#').trim()
            val label = alias ?: rawTarget
            WikiLinkInfo(target = target, label = label, start = match.range.first, end = match.range.last + 1)
        }.toList()
}

// ---------- Composable ----------

private val INLINE_TOKEN_REGEX = Regex("""\*\*(.+?)\*\*|`([^`]+)`""")

/**
 * Облегчённый рендер Markdown (docs/02 §5): заголовки, списки, чекбоксы, код,
 * цитаты, разделители, YAML frontmatter-блок и кликабельные `[[wikilinks]]`.
 */
@Composable
fun MarkdownLite(
    markdown: String,
    modifier: Modifier = Modifier,
    onWikiLinkClick: ((String) -> Unit)? = null,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    val shapes = LocalPotsyShapes.current

    val document = remember(markdown) { MarkdownParser.parseDocument(markdown) }
    val blocks = remember(document.body) { MarkdownParser.parseBlocks(document.body) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(dimens.sm)) {
        if (document.frontmatter.isNotEmpty()) {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(colors.glassElevated.copy(alpha = 0.65f), shapes.sm)
                        .border(1.dp, colors.glassStroke, shapes.sm)
                        .padding(dimens.md),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "FRONTMATTER",
                    style = typography.monoMicro,
                    color = colors.neonViolet,
                )
                for (key in document.frontmatterOrder) {
                    Row {
                        Text(
                            text = "$key: ",
                            style = typography.monoSmall,
                            color = colors.neonCyan,
                        )
                        Text(
                            text = document.frontmatter.getValue(key),
                            style = typography.monoSmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }

        for (block in blocks) {
            when (block) {
                is MdBlock.Heading -> {
                    val style =
                        when (block.level) {
                            1 -> typography.headlineMedium
                            2 -> typography.titleMedium
                            else -> typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        }
                    Text(
                        text = buildInline(block.text, colors, onWikiLinkClick),
                        style = style,
                        color = colors.textPrimary,
                    )
                }
                is MdBlock.Paragraph ->
                    Text(
                        text = buildInline(block.text, colors, onWikiLinkClick),
                        style = typography.bodyMedium,
                        color = colors.textPrimary,
                    )
                is MdBlock.ListItem -> {
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .padding(start = (dimens.sm * block.depth.toFloat()) + dimens.xs),
                        verticalAlignment = Alignment.Top,
                    ) {
                        if (block.checked != null) {
                            CheckBoxGlyph(
                                checked = block.checked,
                                color = if (block.checked) colors.neonMint else colors.textMuted,
                                modifier = Modifier.padding(top = 3.dp).size(14.dp),
                            )
                        } else {
                            Text(
                                text = block.marker,
                                style = typography.monoSmall,
                                color = colors.neonViolet,
                                modifier = Modifier.padding(top = 1.dp),
                            )
                        }
                        Spacer(Modifier.width(dimens.sm))
                        Text(
                            text = buildInline(block.text, colors, onWikiLinkClick),
                            style = typography.bodyMedium,
                            color = if (block.checked == true) colors.textSecondary else colors.textPrimary,
                            textDecoration = if (block.checked == true) TextDecoration.LineThrough else null,
                        )
                    }
                }
                is MdBlock.CodeBlock -> {
                    Column(
                        modifier =
                            Modifier.fillMaxWidth()
                                .background(colors.obsidianSurface, shapes.sm)
                                .border(1.dp, colors.glassStroke, shapes.sm)
                                .padding(dimens.md),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (block.language.isNotEmpty()) {
                            Text(
                                text = block.language.uppercase(),
                                style = typography.monoMicro,
                                color = colors.textMuted,
                            )
                        }
                        Text(
                            text = block.code,
                            style = typography.monoSmall,
                            color = colors.neonMint,
                        )
                    }
                }
                is MdBlock.Quote -> {
                    Row(Modifier.fillMaxWidth()) {
                        Box(
                            Modifier.width(2.dp)
                                .height(18.dp)
                                .background(colors.neonViolet, shapes.pill)
                        )
                        Spacer(Modifier.width(dimens.sm))
                        Text(
                            text = buildInline(block.text, colors, onWikiLinkClick),
                            style = typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                            color = colors.textSecondary,
                        )
                    }
                }
                MdBlock.Divider -> {
                    Box(
                        Modifier.fillMaxWidth().height(1.dp).background(colors.glassStroke)
                    )
                }
            }
        }
    }
}

@Composable
private fun CheckBoxGlyph(checked: Boolean, color: Color, modifier: Modifier = Modifier) {
    val shapes = LocalPotsyShapes.current
    Box(
        modifier =
            modifier.background(if (checked) color.copy(alpha = 0.25f) else Color.Transparent, shapes.sm)
                .border(1.dp, color, shapes.sm),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            PotsyGlyphIcon(
                glyph = PotsyGlyph.CHECK,
                color = color,
                modifier = Modifier.size(10.dp),
            )
        }
    }
}

private fun buildInline(
    text: String,
    colors: PotsyColors,
    onWikiLinkClick: ((String) -> Unit)?,
): AnnotatedString =
    buildAnnotatedString {
        val links = MarkdownParser.wikiLinks(text)
        var cursor = 0
        for (link in links) {
            if (link.start > cursor) appendFormatted(text.substring(cursor, link.start), colors)
            val linkStyles =
                TextLinkStyles(
                    style =
                        SpanStyle(
                            color = colors.neonCyan,
                            textDecoration = TextDecoration.Underline,
                            fontWeight = FontWeight.Medium,
                        ),
                    pressedStyle = SpanStyle(color = colors.neonMint),
                )
            val annotation =
                LinkAnnotation.Clickable(
                    tag = link.target,
                    styles = linkStyles,
                    linkInteractionListener = { onWikiLinkClick?.invoke(link.target) },
                )
            withLink(annotation) { append(link.label) }
            cursor = link.end
        }
        if (cursor < text.length) appendFormatted(text.substring(cursor), colors)
    }

private fun AnnotatedString.Builder.appendFormatted(text: String, colors: PotsyColors) {
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(text)) {
        if (match.range.first > cursor) append(text.substring(cursor, match.range.first))
        val bold = match.groupValues[1]
        val code = match.groupValues[2]
        if (bold.isNotEmpty()) {
            pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = colors.textPrimary))
            append(bold)
            pop()
        } else if (code.isNotEmpty()) {
            pushStyle(
                SpanStyle(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = colors.neonMint,
                    background = colors.glassElevated,
                )
            )
            append(code)
            pop()
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

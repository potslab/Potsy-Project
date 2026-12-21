package com.potslab.potsy.core.designsystem.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MarkdownParserTest {
    @Test
    fun parseDocument_extractsFrontmatterAndBody() {
        val markdown =
            """
            ---
            title: Встреча с курьером
            date: 2026-12-21
            source: "PHONE"
            tags: [meetings, courier]
            ---

            # Заголовок
            Текст заметки.
            """
                .trimIndent()
        val doc = MarkdownParser.parseDocument(markdown)
        assertThat(doc.frontmatter).containsEntry("title", "Встреча с курьером")
        assertThat(doc.frontmatter).containsEntry("date", "2026-12-21")
        assertThat(doc.frontmatter).containsEntry("source", "PHONE")
        assertThat(doc.frontmatter).containsEntry("tags", "[meetings, courier]")
        assertThat(doc.frontmatterOrder).containsExactly("title", "date", "source", "tags").inOrder()
        assertThat(doc.body).isEqualTo("# Заголовок\nТекст заметки.")
    }

    @Test
    fun parseDocument_withoutFrontmatterKeepsBody() {
        val doc = MarkdownParser.parseDocument("# Просто заметка\n\nАбзац.")
        assertThat(doc.frontmatter).isEmpty()
        assertThat(doc.body).isEqualTo("# Просто заметка\n\nАбзац.")
    }

    @Test
    fun parseDocument_unclosedFrontmatterFallsBackToBody() {
        val markdown = "---\ntitle: broken\nбез закрывающего разделителя"
        val doc = MarkdownParser.parseDocument(markdown)
        assertThat(doc.frontmatter).isEmpty()
        assertThat(doc.body).isEqualTo(markdown)
    }

    @Test
    fun parseBlocks_recognizesAllBlockKinds() {
        val body =
            """
            # Заголовок

            Абзац с **жирным** и `кодом`.

            - [x] Сделано
            - [ ] Не сделано
            - обычный пункт
            1. Первый
            2. Второй

            > Цитата

            ```kotlin
            val x = 1
            ```

            ---
            """
                .trimIndent()
        val blocks = MarkdownParser.parseBlocks(body)
        val headings = blocks.filterIsInstance<MdBlock.Heading>()
        assertThat(headings).hasSize(1)
        assertThat(headings.first().level).isEqualTo(1)
        assertThat(headings.first().text).isEqualTo("Заголовок")

        val paragraphs = blocks.filterIsInstance<MdBlock.Paragraph>()
        assertThat(paragraphs.first().text).contains("Абзац с **жирным** и `кодом`.")

        val items = blocks.filterIsInstance<MdBlock.ListItem>()
        assertThat(items).hasSize(5)
        assertThat(items[0].checked).isTrue()
        assertThat(items[0].text).isEqualTo("Сделано")
        assertThat(items[1].checked).isFalse()
        assertThat(items[2].checked).isNull()
        assertThat(items[3].ordered).isTrue()
        assertThat(items[3].marker).isEqualTo("1.")
        assertThat(items[4].marker).isEqualTo("2.")

        val quotes = blocks.filterIsInstance<MdBlock.Quote>()
        assertThat(quotes).hasSize(1)
        assertThat(quotes.first().text).isEqualTo("Цитата")

        val code = blocks.filterIsInstance<MdBlock.CodeBlock>()
        assertThat(code).hasSize(1)
        assertThat(code.first().language).isEqualTo("kotlin")
        assertThat(code.first().code).isEqualTo("val x = 1")

        assertThat(blocks.filterIsInstance<MdBlock.Divider>()).hasSize(1)
    }

    @Test
    fun wikiLinks_parsesTargetsAliasesAndAnchors() {
        val text = "Смотри [[Daily/2026-12-21]], [[Ideas/Вечерняя доставка|идея]] и [[Проект#Раздел]]."
        val links = MarkdownParser.wikiLinks(text)
        assertThat(links).hasSize(3)
        assertThat(links[0].target).isEqualTo("Daily/2026-12-21")
        assertThat(links[0].label).isEqualTo("Daily/2026-12-21")
        assertThat(text.substring(links[0].start, links[0].end)).isEqualTo("[[Daily/2026-12-21]]")

        assertThat(links[1].target).isEqualTo("Ideas/Вечерняя доставка")
        assertThat(links[1].label).isEqualTo("идея")
        assertThat(text.substring(links[1].start, links[1].end)).isEqualTo("[[Ideas/Вечерняя доставка|идея]]")

        assertThat(links[2].target).isEqualTo("Проект")
        assertThat(links[2].label).isEqualTo("Проект#Раздел")
    }

    @Test
    fun wikiLinks_ignoresIncompleteBrackets() {
        assertThat(MarkdownParser.wikiLinks("[[не закрыт и [одинарные]")).isEmpty()
        assertThat(MarkdownParser.wikiLinks("Обычный текст без ссылок")).isEmpty()
    }
}

package com.potslab.potsy.feature.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.common.Formatters
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.MarkdownLite
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsyOptionRow
import com.potslab.potsy.core.designsystem.components.PotsyProgress
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.RagHit
import com.potslab.potsy.core.model.SearchMode
import com.potslab.potsy.core.model.VaultDocument
import com.potslab.potsy.core.model.VaultNode

/**
 * Пространство Vault: SAF-подключение папки, дерево Daily/Transcripts/Meetings/Ideas/
 * Promises/Tasks/Audio, Markdown-просмотр и редактор с frontmatter и кликабельными
 * [[wikilinks]], гибридный поиск со сниппетами, статус индексации FTS5+векторы и
 * переиндексация, переход к графу связей.
 */
@Composable
fun VaultScreen(
    state: VaultUiState,
    onFolderUriChange: (String) -> Unit,
    onConnect: () -> Unit,
    onToggleFolder: (String) -> Unit,
    onOpenNote: (String) -> Unit,
    onWikiLink: (String) -> Unit,
    onStartEdit: () -> Unit,
    onEditorChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancelEdit: () -> Unit,
    onNewNotePathChange: (String) -> Unit,
    onCreateNote: () -> Unit,
    onStartRename: () -> Unit,
    onRenameDraftChange: (String) -> Unit,
    onConfirmRename: () -> Unit,
    onCancelRename: () -> Unit,
    onDelete: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchModeChange: (Int) -> Unit,
    onRunSearch: () -> Unit,
    onReindex: () -> Unit,
    onOpenGraph: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.listContentTop, bottom = DefaultPotsyDimens.screenBottomInset),
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val scroll = rememberScrollState()
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(dimens.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Column(Modifier.weight(1f)) {
                Text(text = "Vault", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = if (state.connected) "Obsidian-совместимое хранилище · SAF" else "Подключите папку Obsidian через SAF",
                    style = typography.monoMicro,
                    color = colors.neonViolet,
                )
            }
            PotsyBadge(text = "VAULT", color = colors.neonViolet)
        }

        if (state.message != null) {
            PotsyBadge(text = state.message, color = colors.neonMint)
        }

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            borderColors = listOf(colors.neonViolet, colors.neonCyan),
            active = state.connected,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "ПАПКА VAULT (SAF)", style = typography.monoMicro, color = colors.neonViolet, modifier = Modifier.weight(1f))
                PotsyBadge(
                    text = if (state.connected) "ПОДКЛЮЧЕНО" else "НЕ ПОДКЛЮЧЕНО",
                    color = if (state.connected) colors.neonMint else colors.neonAmber,
                )
            }
            Spacer(Modifier.height(dimens.space6))
            PotsyTextField(
                value = state.folderUri,
                onValueChange = onFolderUriChange,
                label = "Document tree URI",
                modifier = Modifier.fillMaxWidth(),
                accent = colors.neonViolet,
            )
            Spacer(Modifier.height(dimens.sm))
            PotsyWrapRow {
                PotsyButton(
                    text = if (state.connected) "Переподключить папку" else "Подключить папку",
                    onClick = onConnect,
                    accent = colors.neonViolet,
                    filled = true,
                )
                PotsyButton(text = "Граф связей", onClick = onOpenGraph, accent = colors.neonCyan)
            }
        }

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            borderColors = listOf(colors.neonViolet, colors.neonCyan),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "ИНДЕКСАЦИЯ FTS5 + ВЕКТОРЫ", style = typography.monoMicro, color = colors.neonCyan, modifier = Modifier.weight(1f))
                PotsyBadge(text = if (state.indexing) "ИНДЕКСАЦИЯ…" else "ГОТОВО", color = colors.neonMint)
            }
            Spacer(Modifier.height(dimens.space6))
            PotsyProgress(progress = if (state.indexStatus.totalNotes > 0) state.indexStatus.indexedNotes.toFloat() / state.indexStatus.totalNotes else 0f, accent = colors.neonCyan)
            Spacer(Modifier.height(dimens.space6))
            Text(
                text =
                    "заметок: ${state.indexStatus.indexedNotes}/${state.indexStatus.totalNotes} · " +
                        "векторов: ${state.indexStatus.embeddings} · ${state.indexStatus.message.ifBlank { "индекс актуален" }}",
                style = typography.monoMicro,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(dimens.sm))
            PotsyButton(
                text = if (state.indexing) "Индексация…" else "Переиндексировать",
                onClick = onReindex,
                accent = colors.neonCyan,
                filled = true,
                enabled = !state.indexing,
            )
        }

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            borderColors = listOf(colors.neonCyan, colors.neonViolet),
        ) {
            Text(text = "ГИБРИДНЫЙ ПОИСК", style = typography.monoMicro, color = colors.neonCyan)
            Spacer(Modifier.height(dimens.space6))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                PotsyTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = "Запрос по заметкам и транскриптам",
                    modifier = Modifier.weight(1f),
                    accent = colors.neonCyan,
                )
                PotsyButton(text = "Найти", onClick = onRunSearch, accent = colors.neonCyan, filled = true)
            }
            Spacer(Modifier.height(dimens.sm))
            PotsyOptionRow(
                options = SearchMode.entries.map { it.label },
                selectedIndex = SearchMode.entries.indexOf(state.searchMode),
                onSelect = onSearchModeChange,
                accent = colors.neonViolet,
            )
            Spacer(Modifier.height(dimens.sm))
            if (state.searchPerformed && state.hits.isEmpty()) {
                Text(text = "Ничего не найдено. Попробуйте другой режим или запрос.", style = typography.monoMicro, color = colors.textSecondary)
            }
            state.hits.forEach { hit -> SearchHitCard(hit = hit, onClick = { onOpenNote(hit.path) }) }
        }

        PotsySectionHeader(
            title = "Дерево Vault",
            subtitle = "Daily · Transcripts · Meetings · Ideas · Promises · Tasks · Audio",
            accent = colors.neonViolet,
        )
        if (!state.connected) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(
                    text = "Подключите папку Vault, чтобы увидеть дерево заметок. Пример URI уже подставлен.",
                    style = typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(dimens.sm))
                PotsyButton(text = "Подключить папку", onClick = onConnect, accent = colors.neonViolet, filled = true)
            }
        } else {
            GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonViolet.copy(alpha = 0.3f))) {
                state.tree.forEach { node ->
                    TreeRow(node = node, depth = 0, expanded = state.expanded, selectedPath = state.openDoc?.path, onToggle = onToggleFolder, onOpen = onOpenNote)
                }
                Spacer(Modifier.height(dimens.sm))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                    PotsyTextField(
                        value = state.newNotePath,
                        onValueChange = onNewNotePathChange,
                        placeholder = "Ideas/Новая идея",
                        modifier = Modifier.weight(1f),
                        accent = colors.neonMint,
                    )
                    PotsyButton(text = "+ Заметка", onClick = onCreateNote, accent = colors.neonMint)
                }
            }
        }

        val doc = state.openDoc
        if (doc != null) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColors = listOf(colors.neonCyan, colors.neonViolet),
                active = true,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
                    Column(Modifier.weight(1f)) {
                        Text(text = doc.title, style = typography.titleMedium, color = colors.textPrimary)
                        Text(
                            text = "${doc.path} · обновлено ${Formatters.formatDate(doc.updatedAt)}",
                            style = typography.monoMicro,
                            color = colors.neonCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    PotsyBadge(text = "${doc.wordCount(doc.content)} сл.", color = colors.neonViolet)
                }
                Spacer(Modifier.height(dimens.sm))
                if (!state.editing) {
                    PotsyWrapRow {
                        PotsyButton(text = "Редактировать", onClick = onStartEdit, accent = colors.neonCyan, filled = true)
                        PotsyButton(text = "Переименовать", onClick = onStartRename, accent = colors.neonViolet)
                        PotsyButton(text = "Удалить", onClick = onDelete, accent = colors.danger)
                    }
                    if (state.renaming) {
                        Spacer(Modifier.height(dimens.sm))
                        PotsyTextField(value = state.renameDraft, onValueChange = onRenameDraftChange, modifier = Modifier.fillMaxWidth(), label = "Новое имя")
                        Spacer(Modifier.height(dimens.sm))
                        PotsyWrapRow {
                            PotsyButton(text = "Сохранить", onClick = onConfirmRename, accent = colors.neonMint, filled = true)
                            PotsyButton(text = "Отмена", onClick = onCancelRename, accent = colors.textSecondary)
                        }
                    }
                    Spacer(Modifier.height(dimens.space10))
                    if (doc.links.isNotEmpty()) {
                        PotsyWrapRow(verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
                            Text(text = "Связи:", style = typography.monoMicro, color = colors.textSecondary)
                            doc.links.take(3).forEach { link ->
                                PotsyChip(text = link, selected = false, onClick = { onWikiLink(link) }, accent = colors.neonViolet)
                            }
                        }
                        Spacer(Modifier.height(dimens.sm))
                    }
                    if (doc.frontmatter.isNotEmpty()) {
                        Text(
                            text = "frontmatter · " + doc.frontmatter.entries.joinToString(" · ") { "${it.key}: ${it.value}" },
                            style = typography.monoMicro,
                            color = colors.textMuted,
                        )
                        Spacer(Modifier.height(dimens.space6))
                    }
                    MarkdownLite(
                        markdown = doc.content,
                        modifier = Modifier.fillMaxWidth(),
                        onWikiLinkClick = onWikiLink,
                    )
                } else {
                    PotsyTextField(
                        value = state.editorContent,
                        onValueChange = onEditorChange,
                        label = "Markdown + YAML frontmatter",
                        modifier = Modifier.fillMaxWidth(),
                        accent = colors.neonCyan,
                        singleLine = false,
                        minLines = 8,
                    )
                    Spacer(Modifier.height(dimens.sm))
                    PotsyWrapRow {
                        PotsyButton(text = "Сохранить", onClick = onSave, accent = colors.neonMint, filled = true)
                        PotsyButton(text = "Отмена", onClick = onCancelEdit, accent = colors.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchHitCard(hit: RagHit, onClick: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth().padding(top = dimens.space6),
        borderColors = listOf(colors.neonCyan.copy(alpha = 0.6f), colors.glassStroke),
        contentPadding = PaddingValues(dimens.md),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
            Text(text = hit.title, style = typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
            PotsyBadge(text = "${hit.source} · ${(hit.score * 100).toInt()}%", color = colors.neonCyan)
        }
        Text(text = hit.path, style = typography.monoMicro, color = colors.textMuted)
        Spacer(Modifier.height(dimens.xs))
        Text(text = hit.snippet, style = typography.bodyMedium, color = colors.textSecondary, maxLines = 3)
    }
}

@Composable
private fun TreeRow(
    node: VaultNode,
    depth: Int,
    expanded: Set<String>,
    selectedPath: String?,
    onToggle: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val isOpen = node.path in expanded || node.path.endsWith(":") || node.path.isEmpty()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = dimens.space14 * depth, top = dimens.xs, bottom = dimens.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(dimens.sm),
    ) {
        if (node.isFolder) {
            PotsyChip(
                text = (if (isOpen) "▾ " else "▸ ") + node.name,
                selected = isOpen,
                onClick = { onToggle(node.path) },
                accent = colors.neonViolet,
            )
            if (node.children.isNotEmpty()) {
                Text(
                    text = "${node.children.size}",
                    style = typography.monoMicro,
                    color = colors.textMuted,
                )
            }
        } else {
            PotsyChip(
                text = "· ${node.title}",
                selected = node.path == selectedPath,
                onClick = { onOpen(node.path) },
                accent = colors.neonCyan,
            )
            if (node.tags.isNotEmpty()) {
                Text(text = node.tags.joinToString(" ") { "#$it" }, style = typography.monoMicro, color = colors.textMuted)
            }
        }
    }
    if (node.isFolder && isOpen) {
        node.children.forEach { child ->
            TreeRow(node = child, depth = depth + 1, expanded = expanded, selectedPath = selectedPath, onToggle = onToggle, onOpen = onOpen)
        }
    }
}

private fun VaultDocument.wordCount(content: String): Int =
    content.trim().split(Regex("\\s+")).count { it.isNotBlank() }

internal fun hitMatches(hit: RagHit, query: String): Boolean =
    hit.title.contains(query, ignoreCase = true) || hit.snippet.contains(query, ignoreCase = true)

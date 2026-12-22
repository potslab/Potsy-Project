package com.potslab.potsy.prod

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition
import org.junit.Test

class PermissionResolverTest {

    private val resolver = PermissionResolver()

    private fun def(
        name: String = "vault_search",
        category: ToolCategory = ToolCategory.VAULT,
        permission: PermissionLevel = PermissionLevel.AUTO_READ,
    ): ToolDefinition = ToolDefinition(name, "test", category, permission)

    private fun resolve(
        categoryLevel: PermissionLevel,
        tool: ToolDefinition,
    ): PermissionLevel =
        resolver.resolve(tool, mapOf(tool.category to categoryLevel))

    @Test
    fun `table of category and tool levels`() {
        data class Row(
            val categoryLevel: PermissionLevel,
            val tool: ToolDefinition,
            val expected: PermissionLevel,
        )

        val rows =
            listOf(
                // OFF категории/инструмента — безусловный запрет.
                Row(PermissionLevel.OFF, def(permission = PermissionLevel.AUTO), PermissionLevel.OFF),
                Row(PermissionLevel.OFF, def(permission = PermissionLevel.ASK), PermissionLevel.OFF),
                Row(PermissionLevel.AUTO, def(permission = PermissionLevel.OFF), PermissionLevel.OFF),
                Row(PermissionLevel.ASK, def(permission = PermissionLevel.OFF), PermissionLevel.OFF),
                // ASK категории или инструмента — подтверждение.
                Row(PermissionLevel.ASK, def(permission = PermissionLevel.AUTO_READ), PermissionLevel.ASK),
                Row(PermissionLevel.ASK, def(permission = PermissionLevel.AUTO), PermissionLevel.ASK),
                Row(PermissionLevel.AUTO, def(permission = PermissionLevel.ASK), PermissionLevel.ASK),
                Row(PermissionLevel.AUTO_READ, def(permission = PermissionLevel.ASK), PermissionLevel.ASK),
                Row(PermissionLevel.ASK, def(permission = PermissionLevel.ASK), PermissionLevel.ASK),
                // Разрешительные уровни.
                Row(PermissionLevel.AUTO_READ, def(permission = PermissionLevel.AUTO_READ), PermissionLevel.AUTO_READ),
                Row(PermissionLevel.AUTO, def(permission = PermissionLevel.AUTO_READ), PermissionLevel.AUTO_READ),
                Row(PermissionLevel.AUTO_READ, def(permission = PermissionLevel.AUTO), PermissionLevel.AUTO_READ),
                Row(PermissionLevel.AUTO, def(permission = PermissionLevel.AUTO), PermissionLevel.AUTO),
            )

        rows.forEach { row ->
            val actual = resolve(row.categoryLevel, row.tool)
            assertThat(actual).isEqualTo(row.expected)
        }
    }

    @Test
    fun `missing category falls back to documented default permissions`() {
        val vault = def(category = ToolCategory.VAULT, permission = PermissionLevel.AUTO_READ)
        // Дефолт VAULT — ASK.
        assertThat(resolver.resolve(vault, emptyMap())).isEqualTo(PermissionLevel.ASK)
        val artifacts = def("artifact_create", ToolCategory.ARTIFACTS, PermissionLevel.AUTO)
        assertThat(resolver.resolve(artifacts, emptyMap())).isEqualTo(PermissionLevel.AUTO)
        val web = def("web_search", ToolCategory.WEB, PermissionLevel.ASK)
        assertThat(resolver.resolve(web, emptyMap())).isEqualTo(PermissionLevel.OFF)
    }

    @Test
    fun `calls are always ask even when category is set to auto`() {
        val phone = def("phone_prepare_call", ToolCategory.TELEPHONY, PermissionLevel.AUTO_READ)
        listOf(PermissionLevel.AUTO, PermissionLevel.AUTO_READ, PermissionLevel.ASK).forEach { level ->
            assertThat(resolve(level, phone)).isEqualTo(PermissionLevel.ASK)
        }
        val anyPhone = def("phone_confirm_call", ToolCategory.MEMORY, PermissionLevel.AUTO)
        assertThat(resolve(PermissionLevel.AUTO, anyPhone)).isEqualTo(PermissionLevel.ASK)
        val anyTelephony = def("call_history", ToolCategory.TELEPHONY, PermissionLevel.AUTO_READ)
        assertThat(resolve(PermissionLevel.AUTO, anyTelephony)).isEqualTo(PermissionLevel.ASK)
        // Но OFF остаётся запретом.
        assertThat(resolve(PermissionLevel.OFF, phone)).isEqualTo(PermissionLevel.OFF)
    }

    @Test
    fun `mutating tools always require confirmation regardless of settings`() {
        val mutatingNames =
            listOf(
                "tasks_create",
                "calendar_create_event",
                "contacts_create",
                "vault_write_note",
                "sticker_accept",
            )
        mutatingNames.forEach { name ->
            val tool = def(name, ToolCategory.TASKS, PermissionLevel.AUTO_READ)
            assertThat(resolve(PermissionLevel.AUTO, tool)).isEqualTo(PermissionLevel.ASK)
            assertThat(resolve(PermissionLevel.AUTO_READ, tool)).isEqualTo(PermissionLevel.ASK)
            assertThat(resolve(PermissionLevel.OFF, tool)).isEqualTo(PermissionLevel.OFF)
        }
    }

    @Test
    fun `read tools execute immediately when category permits`() {
        val now = def("now", ToolCategory.MEMORY, PermissionLevel.AUTO_READ)
        assertThat(resolve(PermissionLevel.AUTO_READ, now)).isEqualTo(PermissionLevel.AUTO_READ)
        val companion = def("companion_status", ToolCategory.COMPANION, PermissionLevel.AUTO_READ)
        assertThat(resolve(PermissionLevel.AUTO_READ, companion)).isEqualTo(PermissionLevel.AUTO_READ)
        val vaultUserAuto = def("vault_search", ToolCategory.VAULT, PermissionLevel.AUTO_READ)
        assertThat(resolve(PermissionLevel.AUTO, vaultUserAuto)).isEqualTo(PermissionLevel.AUTO_READ)
    }
}

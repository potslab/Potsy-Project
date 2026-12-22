package com.potslab.potsy.prod

import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition

/**
 * Матрица прав инструментов (docs/06 §3.1): итог = пересечение уровня категории из
 * SettingsRepository и уровня инструмента из [ToolDefinition].
 *
 * Инварианты:
 * - `OFF` категории или инструмента — запрет;
 * - звонки (`phone_*`, категория TELEPHONY) и меняющие действия всегда минимум `ASK`;
 * - `ASK` категории или инструмента — подтверждение;
 * - иначе чтение/локальное действие выполняется сразу (`AUTO_READ`/`AUTO`).
 */
class PermissionResolver {

    fun resolve(
        definition: ToolDefinition,
        categoryPermissions: Map<ToolCategory, PermissionLevel>,
    ): PermissionLevel {
        val category = categoryPermissions[definition.category] ?: defaultLevel(definition.category)
        if (category == PermissionLevel.OFF || definition.permission == PermissionLevel.OFF) {
            return PermissionLevel.OFF
        }
        if (isAlwaysConfirm(definition)) return PermissionLevel.ASK
        if (category == PermissionLevel.ASK || definition.permission == PermissionLevel.ASK) {
            return PermissionLevel.ASK
        }
        if (category == PermissionLevel.AUTO_READ || definition.permission == PermissionLevel.AUTO_READ) {
            return PermissionLevel.AUTO_READ
        }
        return PermissionLevel.AUTO
    }

    fun isAlwaysConfirm(definition: ToolDefinition): Boolean =
        definition.category == ToolCategory.TELEPHONY ||
            definition.name.startsWith("phone_") ||
            definition.name in MUTATING_TOOLS

    private fun defaultLevel(category: ToolCategory): PermissionLevel =
        ProdSeed.defaultPermissions[category] ?: PermissionLevel.ASK

    companion object {
        /** Меняющие локальные/внешние действия: подтверждение независимо от настроек. */
        val MUTATING_TOOLS: Set<String> =
            setOf(
                "tasks_create",
                "calendar_create_event",
                "contacts_create",
                "vault_write_note",
                "sticker_accept",
                "stickers_create",
                "companion_notify",
            )
    }
}

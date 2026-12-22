package com.potslab.potsy.core.engine.openai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal val openAiJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}

internal fun parseJsonObjectOrThrow(text: String): JsonObject {
    val element = try {
        openAiJson.parseToJsonElement(text)
    } catch (e: Exception) {
        throw OpenAiParseException("Некорректный JSON от провайдера: ${e.message ?: "ошибка разбора"}")
    }
    return element as? JsonObject ?: throw OpenAiParseException("Некорректный JSON от провайдера: ожидался объект")
}

internal fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject

internal fun JsonObject.stringOrNull(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content
}

internal fun JsonObject.intOrNull(key: String): Int? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content.toIntOrNull() ?: primitive.content.toDoubleOrNull()?.toInt()
}

internal fun JsonObject.doubleOrNull(key: String): Double? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content.toDoubleOrNull()
}

internal fun JsonObject.floatOrNull(key: String): Float? = doubleOrNull(key)?.toFloat()

internal fun JsonObject.objOrNull(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arrayOrNull(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonElement.primitiveOrNull(): JsonPrimitive? = this as? JsonPrimitive

internal fun JsonPrimitive.floatValueOrNull(): Float? {
    if (this is JsonNull) return null
    return content.toFloatOrNull()
}

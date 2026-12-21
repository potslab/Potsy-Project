package com.potslab.potsy.core.database

import androidx.room.TypeConverter
import com.potslab.potsy.core.model.SpeakerLabel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class Converters {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

    @TypeConverter
    fun fromStringList(value: List<String>): String = json.encodeToString(value)

    @TypeConverter
    fun toStringList(value: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(value) }.getOrDefault(emptyList())

    @TypeConverter
    fun fromFloatList(value: List<Float>): String = json.encodeToString(value)

    @TypeConverter
    fun toFloatList(value: String): List<Float> =
        runCatching { json.decodeFromString<List<Float>>(value) }.getOrDefault(emptyList())

    @TypeConverter
    fun fromSpeakerList(value: List<SpeakerLabel>): String = json.encodeToString(value)

    @TypeConverter
    fun toSpeakerList(value: String): List<SpeakerLabel> =
        runCatching { json.decodeFromString<List<SpeakerLabel>>(value) }.getOrDefault(emptyList())

    @TypeConverter
    fun fromStringMap(value: Map<String, String>): String = json.encodeToString(value)

    @TypeConverter
    fun toStringMap(value: String): Map<String, String> =
        runCatching { json.decodeFromString<Map<String, String>>(value) }.getOrDefault(emptyMap())

    @TypeConverter
    fun fromFloatArray(value: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(value.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        value.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    @TypeConverter
    fun toFloatArray(value: ByteArray): FloatArray {
        val buffer = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(value.size / 4)
        for (i in out.indices) out[i] = buffer.float
        return out
    }
}

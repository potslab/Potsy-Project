package com.potslab.potsy.prod.audio

import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.model.SttEngine
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TtsEngine
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.prod.RoutingLlmProvider

/**
 * Только пользовательские тексты голосового пайплайна (P0-2: никаких `NotImplementedError`,
 * `SafeStorage`, имён классов и стектрейсов в UI). Сырые ошибки провайдеров маппятся в понятные
 * формулировки.
 */
object VoiceErrorText {
    const val NOT_CONFIGURED = "Настройте STT и TTS в AI Hub"
    const val AIR_GAP = "Air-Gap: облачные STT и TTS отключены — настройте локальные в AI Hub"
    const val TOO_SHORT = "Слишком короткая запись — удерживайте кнопку и говорите"
    const val NOT_RECOGNIZED = "Речь не распознана — попробуйте ещё раз"
    const val STT_FAILED = "Не удалось распознать речь — попробуйте ещё раз"
    const val TTS_FAILED = "Не удалось озвучить ответ — проверьте TTS в AI Hub"
    const val PLAYBACK_FAILED = "Не удалось воспроизвести ответ"
    const val AGENT_FAILED = "Не удалось получить ответ — попробуйте ещё раз"
    const val CANCELLED = "Отменено"

    fun mapProviderError(raw: String?): String {
        val text = raw.orEmpty()
        return when {
            text.isBlank() -> AGENT_FAILED
            text.contains("Air-Gap", ignoreCase = true) -> AIR_GAP
            text.contains("не настроен", ignoreCase = true) ||
                text.contains("пустой baseUrl", ignoreCase = true) ||
                text.contains("NotImplementedError", ignoreCase = true) ||
                text.contains("SafeStorage", ignoreCase = true) -> NOT_CONFIGURED
            text.contains("401", ignoreCase = true) ||
                text.contains("403", ignoreCase = true) ||
                text.contains("Unauthorized", ignoreCase = true) ||
                text.contains("API key", ignoreCase = true) ||
                text.contains("ключ", ignoreCase = true) -> "Проверьте ключ доступа в AI Hub"
            text.contains("таймаут", ignoreCase = true) ||
                text.contains("timeout", ignoreCase = true) ||
                text.contains("вовремя", ignoreCase = true) -> "Сервис не ответил вовремя — попробуйте ещё раз"
            text.contains("Сетевая ошибка", ignoreCase = true) ||
                text.contains("подключ", ignoreCase = true) ||
                text.contains("Connection", ignoreCase = true) ||
                text.contains("UnknownHost", ignoreCase = true) -> "Нет связи с сервисом — проверьте сеть и настройки в AI Hub"
            else -> "Не удалось выполнить голосовой запрос — проверьте настройки в AI Hub"
        }
    }

    fun forStt(raw: String?): String {
        val mapped = mapProviderError(raw)
        return if (mapped == AGENT_FAILED) STT_FAILED else mapped
    }

    fun forTts(raw: String?): String {
        val mapped = mapProviderError(raw)
        return if (mapped == AGENT_FAILED) TTS_FAILED else mapped
    }
}

/** Результат проверки готовности голосовых провайдеров. */
data class VoiceReadiness(
    val ready: Boolean,
    val hint: String? = null,
)

/**
 * Готовность STT/TTS prod: движок «Облачный» выбран в AI Hub, у фонового провайдера задан
 * baseUrl; в Air-Gap допускается только локальный endpoint. Локальные GigaAM/Piper ещё не
 * подключены, поэтому при Air-Gap и облачном baseUrl голос недоступен с понятной подсказкой.
 */
object VoiceConfig {
    suspend fun readiness(
        configStore: AiProviderConfigStore,
        stt: SttSettings,
        tts: TtsSettings,
    ): VoiceReadiness {
        val sttReason = unavailableReason(configStore, isStt = true, stt = stt, tts = tts)
        val ttsReason = unavailableReason(configStore, isStt = false, stt = stt, tts = tts)
        return when {
            sttReason == null && ttsReason == null -> VoiceReadiness(ready = true, hint = null)
            sttReason == VoiceErrorText.AIR_GAP || ttsReason == VoiceErrorText.AIR_GAP ->
                VoiceReadiness(ready = false, hint = VoiceErrorText.AIR_GAP)
            else -> VoiceReadiness(ready = false, hint = VoiceErrorText.NOT_CONFIGURED)
        }
    }

    suspend fun sttUnavailableReason(configStore: AiProviderConfigStore, stt: SttSettings): String? =
        unavailableReason(configStore, isStt = true, stt = stt, tts = TtsSettings())

    suspend fun ttsUnavailableReason(configStore: AiProviderConfigStore, tts: TtsSettings): String? =
        unavailableReason(configStore, isStt = false, stt = SttSettings(), tts = tts)

    private suspend fun unavailableReason(
        configStore: AiProviderConfigStore,
        isStt: Boolean,
        stt: SttSettings,
        tts: TtsSettings,
    ): String? {
        val engineCloud = if (isStt) stt.engine == SttEngine.OPENAI_CLOUD else tts.engine == TtsEngine.OPENAI_CLOUD
        if (!engineCloud) return VoiceErrorText.NOT_CONFIGURED
        val baseUrl = if (isStt) configStore.sttConfig().baseUrl else configStore.ttsConfig().baseUrl
        if (baseUrl.isBlank()) return VoiceErrorText.NOT_CONFIGURED
        val airGap = configStore.airGapEnabled()
        if (airGap && !RoutingLlmProvider.isLocalEndpoint(baseUrl)) return VoiceErrorText.AIR_GAP
        return null
    }
}

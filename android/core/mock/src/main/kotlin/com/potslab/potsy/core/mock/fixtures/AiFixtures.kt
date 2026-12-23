package com.potslab.potsy.core.mock.fixtures

import com.potslab.potsy.core.model.GigaAmVariant
import com.potslab.potsy.core.model.HfModelInfo
import com.potslab.potsy.core.model.InstalledModel
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VadSettings

/** Каталоги AI Hub: OpenAI-compatible провайдеры, LiteRT-LM/HF, GigaAM-v4, Piper (docs/01 §3.7). */
object AiFixtures {
    val providers: List<OpenAiProvider> =
        listOf(
            OpenAiProvider(
                id = "openai",
                name = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                timeoutSec = 60,
            ),
            OpenAiProvider(
                id = "openrouter",
                name = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                apiKey = "",
                headers = mapOf("HTTP-Referer" to "https://potsy.local"),
                timeoutSec = 90,
            ),
            OpenAiProvider(
                id = "lmstudio",
                name = "LM Studio (локально)",
                baseUrl = "http://192.168.1.10:1234/v1",
                apiKey = "",
                timeoutSec = 30,
            ),
        )

    val liteRtCatalog: List<LiteRtModelInfo> =
        listOf(
            LiteRtModelInfo(
                id = "qwen3-1.7b",
                name = "Qwen3 1.7B",
                paramsLabel = "1.7B",
                sizeMb = 1_100,
                ramRequiredMb = 2_400,
                quantization = "int4",
                supportsTools = true,
                hfRepo = "litert-community/Qwen3-1.7B",
                fileName = "Qwen3-1.7B-int4.litertlm",
                sha256 = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678",
            ),
            LiteRtModelInfo(
                id = "qwen3-4b",
                name = "Qwen3 4B",
                paramsLabel = "4B",
                sizeMb = 2_500,
                ramRequiredMb = 4_600,
                quantization = "int4",
                supportsTools = true,
                hfRepo = "litert-community/Qwen3-4B",
                fileName = "Qwen3-4B-int4.litertlm",
                sha256 = "b2c3d4e5f60718293a4b5c6d7e8f9012345678901",
            ),
            LiteRtModelInfo(
                id = "gemma3-1b",
                name = "Gemma-3 1B",
                paramsLabel = "1B",
                sizeMb = 760,
                ramRequiredMb = 1_800,
                quantization = "int4",
                supportsTools = true,
                hfRepo = "litert-community/Gemma-3-1B-it",
                fileName = "Gemma-3-1B-it-int4.litertlm",
                sha256 = "c3d4e5f60718293a4b5c6d7e8f90123456789012",
            ),
            LiteRtModelInfo(
                id = "phi4-mini",
                name = "Phi-4-mini",
                paramsLabel = "3.8B",
                sizeMb = 2_200,
                ramRequiredMb = 4_200,
                quantization = "int4",
                supportsTools = true,
                hfRepo = "litert-community/Phi-4-mini-instruct",
                fileName = "Phi-4-mini-int4.litertlm",
                sha256 = "d4e5f60718293a4b5c6d7e8f9012345678901234",
            ),
        )

    val hfModels: List<HfModelInfo> =
        liteRtCatalog.map { model ->
            HfModelInfo(
                id = model.id,
                repoId = model.hfRepo,
                fileName = model.fileName,
                sizeMb = model.sizeMb,
                ramRequiredMb = model.ramRequiredMb,
                quantization = model.quantization,
                supportsTools = model.supportsTools,
                downloads = if (model.id == "qwen3-1.7b") 48_200 else 12_400,
                sha256 = model.sha256,
            )
        }

    val gigaAmCatalog: List<GigaAmVariant> =
        listOf(
            GigaAmVariant(
                id = "gigaam-v4-ctc-int8",
                name = "GigaAM-v4 CTC E2E (int8)",
                kind = "CTC",
                sizeMb = 210,
                accuracyLabel = "быстрый фон",
                description = "Потоковая расшифровка для фоновой записи, минимальное энергопотребление.",
                installed = true,
            ),
            GigaAmVariant(
                id = "gigaam-v4-rntt-int8",
                name = "GigaAM-v4 RNN-T E2E (int8)",
                kind = "RNN_T",
                sizeMb = 350,
                accuracyLabel = "повышенная точность",
                description = "Для перетранскрибации важных встреч и звонков.",
                installed = false,
            ),
            GigaAmVariant(
                id = "gigaam-multilingual-v2",
                name = "GigaAM Multilingual v2",
                kind = "MULTILINGUAL",
                sizeMb = 480,
                accuracyLabel = "RU + EN + ещё 5 языков",
                description = "Опционально для смешанных диалогов.",
                installed = false,
            ),
        )

    val piperCatalog: List<PiperVoice> =
        listOf(
            PiperVoice(
                id = "ru_irina_medium",
                name = "Ирина",
                lang = "ru",
                quality = "medium",
                sizeMb = 63,
                description = "Тёплый женский голос, по умолчанию для агента.",
                installed = true,
            ),
            PiperVoice(
                id = "ru_dmitri_medium",
                name = "Дмитрий",
                lang = "ru",
                quality = "medium",
                sizeMb = 60,
                description = "Спокойный мужской голос.",
            ),
            PiperVoice(
                id = "ru_denis_high",
                name = "Денис",
                lang = "ru",
                quality = "high",
                sizeMb = 108,
                description = "Выразительный голос высокой точности.",
            ),
            PiperVoice(
                id = "en_amy_medium",
                name = "Amy",
                lang = "en",
                quality = "medium",
                sizeMb = 63,
                description = "Английский голос по умолчанию.",
            ),
            PiperVoice(
                id = "en_lessac_high",
                name = "Lessac",
                lang = "en",
                quality = "high",
                sizeMb = 109,
                description = "Английский голос высокой точности.",
            ),
        )

    val installedModels: List<InstalledModel> =
        listOf(
            InstalledModel(
                id = "gigaam-v4-ctc-int8",
                name = "GigaAM-v4 CTC E2E (int8)",
                layer = ModelLayer.STT,
                sizeMb = 210,
                path = "/data/user/0/com.potslab.potsy.demo/files/models/gigaam-v4-ctc-int8/model.int8.onnx",
                installedAt = MockFixtures.BASE_EPOCH_MS - 72 * MockFixtures.HOUR_MS,
                active = true,
            ),
            InstalledModel(
                id = "ru_irina_medium",
                name = "Piper: Ирина",
                layer = ModelLayer.TTS,
                sizeMb = 63,
                path = "/data/user/0/com.potslab.potsy.demo/files/models/piper/ru_irina_medium",
                installedAt = MockFixtures.BASE_EPOCH_MS - 72 * MockFixtures.HOUR_MS,
                active = true,
            ),
        )

    val mainLlmConfig: LlmProviderConfig =
        LlmProviderConfig(
            providerId = "local",
            providerName = "LiteRT-LM",
            model = "qwen3-1.7b",
            localModelId = "qwen3-1.7b",
            routingProfile = RoutingProfile.LOCAL_CLOUD,
            systemPrompt = "Ты — Potsy, локальный персональный ассистент. Отвечай кратко и по делу.",
        )

    val backgroundLlmConfig: LlmProviderConfig =
        LlmProviderConfig(
            providerId = "local",
            providerName = "LiteRT-LM",
            model = "gemma3-1b",
            localModelId = "gemma3-1b",
            temperature = 0.2f,
            maxTokens = 512,
            routingProfile = RoutingProfile.AIR_GAP,
            systemPrompt = "Сформируй саммари встречи и предложи стикеры действий в JSON.",
        )

    val sttSettings: SttSettings =
        SttSettings(
            variantId = "gigaam-v4-ctc-int8",
            streaming = true,
            chunkMs = 1000,
            vadEnabled = true,
            silencePauseMs = 800,
            diarization = true,
            myVoiceSampleRecorded = true,
        )

    val ttsSettings: TtsSettings =
        TtsSettings(
            voiceId = "ru_irina_medium",
            speed = 1.0f,
            pauseMs = 150,
        )

    val vadSettings: VadSettings =
        VadSettings(
            threshold = 0.52f,
            minSpeechMs = 250,
            silencePauseMs = 800,
            mergeGapMs = 400,
            sensitivity = 0.6f,
        )
}

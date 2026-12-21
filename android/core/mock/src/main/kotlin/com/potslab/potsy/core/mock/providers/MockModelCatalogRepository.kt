package com.potslab.potsy.core.mock.providers

import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.ModelCatalogRepository
import com.potslab.potsy.core.mock.fixtures.AiFixtures
import com.potslab.potsy.core.model.GigaAmVariant
import com.potslab.potsy.core.model.InstalledModel
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.ModelDownloadState
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.PiperVoice
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/**
 * Демо-каталоги моделей + симуляция загрузки: прогресс, пауза, удаление.
 * Скорость ~8 шагов по 40 мс, «2.4 МБ/с».
 */
@Singleton
class MockModelCatalogRepository @Inject constructor(
    private val clock: ClockProvider,
    private val dispatchers: DispatcherProvider,
) : ModelCatalogRepository {

    private val _downloads = MutableStateFlow<Map<String, ModelDownloadState>>(emptyMap())
    private val _installed = MutableStateFlow(AiFixtures.installedModels)

    private val paused = ConcurrentHashMap.newKeySet<String>()
    private val progress = ConcurrentHashMap<String, Float>()

    override fun openAiModels(baseUrl: String, apiKey: String): Flow<List<String>> =
        flow {
            delay(40)
            emit(
                when {
                    baseUrl.contains("openrouter") -> listOf("openai/gpt-4o-mini", "anthropic/claude-3.5-haiku", "qwen/qwen3-1.7b")
                    baseUrl.contains("1234") -> listOf("qwen2.5-7b-instruct", "gemma-3-4b-it")
                    else -> listOf("gpt-4o-mini", "gpt-4o", "o4-mini")
                }
            )
        }

    override fun liteRtCatalog(query: String): Flow<List<LiteRtModelInfo>> =
        flow {
            delay(20)
            val q = query.trim().lowercase()
            emit(
                AiFixtures.liteRtCatalog.filter { model ->
                    q.isEmpty() ||
                        model.name.lowercase().contains(q) ||
                        model.hfRepo.lowercase().contains(q) ||
                        model.paramsLabel.lowercase().contains(q)
                }
            )
        }

    override fun downloadLiteRt(model: LiteRtModelInfo): Flow<ModelDownloadState> =
        simulatedDownload(
            modelId = model.id,
            name = model.name,
            sizeMb = model.sizeMb,
            layer = ModelLayer.LLM,
            path = "/data/user/0/com.potslab.potsy.demo/files/models/litert/${model.fileName}",
        )

    override fun gigaAmCatalog(): Flow<List<GigaAmVariant>> =
        flow {
            delay(20)
            emit(AiFixtures.gigaAmCatalog)
        }

    override fun downloadGigaAm(variant: GigaAmVariant): Flow<ModelDownloadState> =
        simulatedDownload(
            modelId = variant.id,
            name = variant.name,
            sizeMb = variant.sizeMb,
            layer = ModelLayer.STT,
            path = "/data/user/0/com.potslab.potsy.demo/files/models/gigaam/${variant.id}/model.int8.onnx",
        )

    override fun piperCatalog(lang: String?, quality: String?): Flow<List<PiperVoice>> =
        flow {
            delay(20)
            emit(
                AiFixtures.piperCatalog.filter { voice ->
                    (lang.isNullOrBlank() || voice.lang.equals(lang, ignoreCase = true)) &&
                        (quality.isNullOrBlank() || voice.quality.equals(quality, ignoreCase = true))
                }
            )
        }

    override fun downloadPiper(voice: PiperVoice): Flow<ModelDownloadState> =
        simulatedDownload(
            modelId = voice.id,
            name = "Piper: ${voice.name}",
            sizeMb = voice.sizeMb,
            layer = ModelLayer.TTS,
            path = "/data/user/0/com.potslab.potsy.demo/files/models/piper/${voice.id}",
        )

    override fun installedModels(): Flow<List<InstalledModel>> = _installed.asStateFlow()

    override fun deleteModel(modelId: String): Flow<ModelDownloadState> =
        flow {
            delay(30)
            progress.remove(modelId)
            paused.remove(modelId)
            _installed.update { list -> list.filterNot { it.id == modelId } }
            emit(publish(modelId, ModelDownloadState.Deleted(modelId)))
        }

    override fun downloadStates(): Flow<Map<String, ModelDownloadState>> = _downloads.asStateFlow()

    override fun pauseDownload(modelId: String) {
        paused.add(modelId)
    }

    /** Регистрирует локально импортированную модель в списке установленных. */
    fun addImported(model: InstalledModel) {
        _installed.update { list -> list.filterNot { it.id == model.id } + model }
    }

    val installedState: StateFlow<List<InstalledModel>> = _installed.asStateFlow()

    val downloadsState: StateFlow<Map<String, ModelDownloadState>> = _downloads.asStateFlow()

    private fun simulatedDownload(
        modelId: String,
        name: String,
        sizeMb: Int,
        layer: ModelLayer,
        path: String,
    ): Flow<ModelDownloadState> =
        flow {
            publish(modelId, ModelDownloadState.Queued(modelId, name))
            delay(20)
            var p = progress.getOrDefault(modelId, 0f)
            emit(publish(modelId, ModelDownloadState.Downloading(modelId, name, p, sizeMb * p, sizeMb.toFloat())))
            while (p < 1f) {
                if (paused.remove(modelId)) {
                    progress[modelId] = p
                    emit(publish(modelId, ModelDownloadState.Paused(modelId, name, p)))
                    return@flow
                }
                delay(40)
                p = (p + 0.125f).coerceAtMost(1f)
                progress[modelId] = p
                val totalMb = sizeMb.toFloat()
                emit(
                    publish(
                        modelId,
                        ModelDownloadState.Downloading(
                            modelId = modelId,
                            name = name,
                            progress = p,
                            downloadedMb = totalMb * p,
                            totalMb = totalMb,
                            bytesPerSec = 2_400_000,
                            etaSec = ((1f - p) * totalMb / 2.4f).toInt(),
                        ),
                    )
                )
            }
            progress.remove(modelId)
            _installed.update { list ->
                list.filterNot { it.id == modelId } +
                    InstalledModel(
                        id = modelId,
                        name = name,
                        layer = layer,
                        sizeMb = sizeMb,
                        path = path,
                        installedAt = clock.nowMillis(),
                        active = true,
                    )
            }
            emit(publish(modelId, ModelDownloadState.Installed(modelId, name, path)))
        }

    private fun publish(modelId: String, state: ModelDownloadState): ModelDownloadState {
        _downloads.update { it + (modelId to state) }
        return state
    }
}

package com.potslab.potsy.feature.telephony

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.model.AudioRoute

/**
 * Управление маршрутом аудио активного звонка через `AudioManager` (docs/07 §10):
 * телефон (микрофон/спикер), BT-гарнитура (communication device), ESP32 handsfree
 * (звук идёт через BLE-конвейер компаньона; системный маршрут — громкая связь).
 * Честно: в SIM-звонке приложение системный аудиотракт не контролирует.
 */
class AudioRouteController(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun apply(route: AudioRoute): AppResult<Unit> =
        runCatching {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                applyModern(route)
            } else {
                applyLegacy(route)
            }
        }.getOrElse { error -> AppResult.Error("Не удалось переключить маршрут аудио: ${error.message}") }

    fun reset() {
        runCatching {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
            audioManager.mode = AudioManager.MODE_NORMAL
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun applyModern(route: AudioRoute): AppResult<Unit> =
        when (route) {
            AudioRoute.PHONE_MIC -> {
                audioManager.clearCommunicationDevice()
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
                AppResult.Success(Unit)
            }
            AudioRoute.PHONE_SPEAKER -> {
                audioManager.clearCommunicationDevice()
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
                AppResult.Success(Unit)
            }
            AudioRoute.BT_HEADSET -> {
                val device =
                    audioManager.availableCommunicationDevices.firstOrNull { info ->
                        info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            info.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            info.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                            info.type == AudioDeviceInfo.TYPE_BLE_BROADCAST
                    } ?: return AppResult.Error("BT-гарнитура не подключена")
                if (audioManager.setCommunicationDevice(device)) {
                    AppResult.Success(Unit)
                } else {
                    AppResult.Error("Не удалось выбрать BT-гарнитуру")
                }
            }
            AudioRoute.ESP32_HANDSFREE -> {
                audioManager.clearCommunicationDevice()
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
                AppResult.Success(Unit)
            }
        }

    @Suppress("DEPRECATION")
    private fun applyLegacy(route: AudioRoute): AppResult<Unit> =
        when (route) {
            AudioRoute.PHONE_MIC -> {
                audioManager.isSpeakerphoneOn = false
                AppResult.Success(Unit)
            }
            AudioRoute.PHONE_SPEAKER, AudioRoute.ESP32_HANDSFREE -> {
                audioManager.isSpeakerphoneOn = true
                AppResult.Success(Unit)
            }
            AudioRoute.BT_HEADSET -> {
                audioManager.isSpeakerphoneOn = false
                AppResult.Success(Unit)
            }
        }
}

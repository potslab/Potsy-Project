package com.potslab.potsy.core.contracts

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.model.BleEvent
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionDevice
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.Sticker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** BLE-клиент компаньона ESP32-S3 (GATT server на стороне телефона). */
interface CompanionBleClient {
    val state: StateFlow<CompanionLinkState>

    val device: StateFlow<CompanionDevice?>

    val scanResults: StateFlow<List<CompanionDevice>>

    val events: Flow<BleEvent>

    val lastPreview: StateFlow<CompanionScreenPreview>

    suspend fun scan(): List<CompanionDevice>

    /**
     * Режим привязки (Potsy Link v1 §4.4): телефон поднимает GATT server и рекламирует
     * сервис Potsy, устройство подключается и инициирует LE SC pairing с системным
     * passkey-диалогом Android. В mock-реализации — переход в состояние [CompanionLinkState.PAIRING].
     */
    suspend fun startPairing(): AppResult<Unit>

    /** Ввод 6-значного кода с экрана устройства: сверяется с `PAIR_HELLO` и подтверждает привязку. */
    suspend fun submitPairingCode(code: String): AppResult<Unit>

    /** Закрыть окно привязки / остановить рекламу (без отвязки сохранённого устройства). */
    fun stopPairing() {}

    suspend fun pair(deviceId: String, code: String): AppResult<CompanionDevice>

    suspend fun forget()

    fun sendUiState(preview: CompanionScreenPreview)

    suspend fun sendChat(text: String, fromUser: Boolean = false)

    suspend fun sendStickerAlert(sticker: Sticker)

    suspend fun sendCallState(call: CallSession)

    suspend fun updateConfig(
        profile: CompanionButtonProfile,
        brightness: Int,
        screenTimeoutSec: Int,
        theme: String = "cyan",
    )

    suspend fun findDevice()

    suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame>

    suspend fun rebootDevice(): AppResult<Unit>
}

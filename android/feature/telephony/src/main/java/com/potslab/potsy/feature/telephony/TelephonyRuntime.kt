package com.potslab.potsy.feature.telephony

import android.content.Context
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.SystemClockProvider
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.contracts.TelephonyGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Точка доступа фоновых компонентов (CallScreeningService, WorkManager, BroadcastReceiver)
 * к Hilt-графу. Инициализируется в `Application.onCreate` для обоих flavor:
 * demo — mock-шлюз/компаньон, prod — реальные Android-реализации.
 */
object TelephonyRuntime {
    /** Долгоживущая область для фоновых событий телефонии (живёт с процессом). */
    val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var gatewayRef: TelephonyGateway? = null

    @Volatile private var companionRef: CompanionBleClient? = null

    @Volatile private var clockRef: ClockProvider = SystemClockProvider

    @Volatile private var contextRef: Context? = null

    fun init(
        context: Context,
        gateway: TelephonyGateway,
        companion: CompanionBleClient,
        clock: ClockProvider = SystemClockProvider,
    ) {
        contextRef = context.applicationContext
        gatewayRef = gateway
        companionRef = companion
        clockRef = clock
    }

    fun gatewayOrNull(): TelephonyGateway? = gatewayRef

    fun companionOrNull(): CompanionBleClient? = companionRef

    fun clock(): ClockProvider = clockRef

    fun contextOrNull(): Context? = contextRef
}

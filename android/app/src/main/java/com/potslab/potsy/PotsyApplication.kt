package com.potslab.potsy

import android.app.Application
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.feature.telephony.TelephonyRuntime
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent

@HiltAndroidApp
class PotsyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val entryPoint = EntryPointAccessors.fromApplication(this, PotsyRuntimeEntryPoint::class.java)
        TelephonyRuntime.init(
            context = this,
            gateway = entryPoint.telephonyGateway(),
            companion = entryPoint.companionBleClient(),
            clock = entryPoint.clockProvider(),
        )
    }
}

/** Hilt-точка входа для фоновых компонентов телефонии (CallScreening/WorkManager). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface PotsyRuntimeEntryPoint {
    fun telephonyGateway(): TelephonyGateway

    fun companionBleClient(): CompanionBleClient

    fun clockProvider(): ClockProvider
}

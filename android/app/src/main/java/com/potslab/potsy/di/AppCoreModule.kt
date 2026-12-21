package com.potslab.potsy.di

import android.content.Context
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.common.SystemClockProvider
import com.potslab.potsy.core.security.CryptoManager
import com.potslab.potsy.core.security.DataStoreSafeStorage
import com.potslab.potsy.core.security.KeystoreCryptoManager
import com.potslab.potsy.core.security.SafeStorage
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Базовые синглтоны приложения, общие для обоих flavor. */
@Module
@InstallIn(SingletonComponent::class)
object AppCoreModule {

    @Provides
    @Singleton
    fun provideClockProvider(): ClockProvider = SystemClockProvider

    @Provides
    @Singleton
    fun provideDispatcherProvider(): DispatcherProvider = AppDispatchers

    @Provides
    @Singleton
    fun provideAudioLevelBus(dispatchers: DispatcherProvider): AudioLevelBus = AudioLevelBus(dispatchers)

    @Provides
    @Singleton
    fun provideCryptoManager(): CryptoManager = KeystoreCryptoManager()

    @Provides
    @Singleton
    fun provideSafeStorage(@ApplicationContext context: Context, crypto: CryptoManager): SafeStorage =
        DataStoreSafeStorage(context, crypto)
}

package com.potslab.potsy.di

import android.content.Context
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.contracts.TelephonyRepository
import com.potslab.potsy.core.database.PotsyDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Production-граф телефонии: Room + реальные Android-реализации (Режим B). */
@Module
@InstallIn(SingletonComponent::class)
object ProdTelephonyModule {

    @Provides
    @Singleton
    fun providePotsyDatabase(@ApplicationContext context: Context): PotsyDatabase = PotsyDatabase.build(context)

    @Provides
    @Singleton
    fun provideAndroidTelephonyGateway(
        @ApplicationContext context: Context,
        database: PotsyDatabase,
        dispatchers: DispatcherProvider,
        clock: ClockProvider,
    ): AndroidTelephonyGateway = AndroidTelephonyGateway(context, database, dispatchers, clock)

    @Provides
    @Singleton
    fun provideTelephonyGateway(impl: AndroidTelephonyGateway): TelephonyGateway = impl

    @Provides
    @Singleton
    fun provideProductionTelephonyRepository(gateway: AndroidTelephonyGateway, dispatchers: DispatcherProvider, clock: ClockProvider): ProductionTelephonyRepository =
        ProductionTelephonyRepository(gateway, dispatchers, clock)

    @Provides
    @Singleton
    fun provideTelephonyRepository(impl: ProductionTelephonyRepository): TelephonyRepository = impl
}

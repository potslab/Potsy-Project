package com.potslab.potsy.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DemoBindingsModule {
    @Provides
    @Singleton
    @Named("appMode")
    fun provideAppMode(): String = "demo"
}

package com.potslab.potsy.core.mock

import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.common.FixedClockProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/** Тестовые диспетчеры: все потоки на одном тестовом планировщике. */
@OptIn(ExperimentalCoroutinesApi::class)
class TestDispatchers(dispatcher: CoroutineDispatcher = UnconfinedTestDispatcher()) : DispatcherProvider {
    override val main: CoroutineDispatcher = dispatcher
    override val io: CoroutineDispatcher = dispatcher
    override val default: CoroutineDispatcher = dispatcher
}

fun testClock(): FixedClockProvider = FixedClockProvider(1_797_832_800_000L)

fun testClockProvider(): ClockProvider = testClock()

package com.potslab.potsy.feature.telephony

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Лукап контактов/календаря для скрининга входящего звонка с жёстким таймаутом (P2-4).
 * `CallScreeningService.onScreenCall` вызывается на главном потоке, а система ждёт
 * `respondToCall` до ~5 секунд: медленный провайдер контактов не должен срывать ответ.
 *
 * Блок исполняется на отдельном daemon-потоке (блокирующие `ContentResolver.query`
 * не прерываются корутинами), ответ берётся через `Future.get(timeoutMs)`; по
 * таймауту/ошибке возвращается [fallback], поток получает `cancel`/`shutdownNow`.
 */
fun <T> lookupWithTimeout(
    timeoutMs: Long,
    fallback: T,
    block: () -> T,
): T {
    val executor =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "potsy-screening-lookup").apply { isDaemon = true }
        }
    val future = executor.submit<T> { block() }
    return try {
        future.get(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (e: TimeoutException) {
        future.cancel(true)
        fallback
    } catch (e: InterruptedException) {
        future.cancel(true)
        Thread.currentThread().interrupt()
        fallback
    } catch (e: ExecutionException) {
        fallback
    } finally {
        executor.shutdownNow()
    }
}

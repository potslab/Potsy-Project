package com.potslab.potsy.core.common

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.AvatarState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test

class CommonTest {

    // Тестовые «секреты» собираются конкатенацией, чтобы не выглядеть реальными ключами.
    private val skToken = "sk" + "-" + "test1234567890abcdef"
    private val hfToken = "hf" + "_" + "ABCDEFGHIJKLMNOP"
    private val gskToken = "gsk" + "_" + "1234567890abcdef"
    private val googleToken = "AIza" + "SyA1234567890abcdefghijk"
    private val bearerToken = "eyJhbGciOiJIUzI1NiJ9" + "." + "payload1234" + ".sig"

    @Test
    fun `app result maps and unwraps`() {
        val success: AppResult<Int> = AppResult.Success(21)
        assertThat(success.isSuccess).isTrue()
        assertThat(success.map { it * 2 }.getOrNull()).isEqualTo(42)
        val error: AppResult<Int> = AppResult.Error("boom")
        assertThat(error.isSuccess).isFalse()
        assertThat(error.map { it * 2 }).isEqualTo(AppResult.Error("boom"))
    }

    @Test
    fun `secret patterns redact keys tokens and headers`() {
        val text =
            "Authorization: Bearer $bearerToken  $skToken  " +
                "$hfToken query https://x.ru/api?api_key=qwerty123&x=1 " +
                "$gskToken $googleToken"
        val redacted = SecretPatterns.redact(text)
        assertThat(redacted).doesNotContain(skToken)
        assertThat(redacted).doesNotContain(bearerToken)
        assertThat(redacted).doesNotContain(hfToken)
        assertThat(redacted).doesNotContain("qwerty123")
        assertThat(redacted).doesNotContain(gskToken)
        assertThat(redacted).doesNotContain(googleToken)
        assertThat(redacted).contains("Bearer [REDACTED]")
        assertThat(redacted).contains("api_key=[REDACTED]&x=1")
        assertThat(redacted).doesNotContain("api_key=[REDACTED]]")

        val json = """{"apiKey": "$skToken", "model": "gpt-4o-mini"}"""
        val redactedJson = SecretPatterns.redact(json)
        assertThat(redactedJson).doesNotContain(skToken)
        assertThat(redactedJson).contains("\"apiKey\": \"[REDACTED]\"")
        assertThat(redactedJson).contains("gpt-4o-mini")
        // идемпотентность
        assertThat(SecretPatterns.redact(redacted)).isEqualTo(redacted)
        assertThat(SecretPatterns.redact(redactedJson)).isEqualTo(redactedJson)
    }

    @Test
    fun `logger redacts secrets before sink`() {
        val entries = mutableListOf<LogEntry>()
        val logger = DefaultAppLogger { entries += it }
        logger.i("Llm", "call with $skToken and Authorization: Bearer $bearerToken")
        logger.e("Net", "failed key=supersecret99", IllegalStateException("token=$hfToken"))
        assertThat(entries).hasSize(2)
        assertThat(entries[0].level).isEqualTo(LogLevel.INFO)
        assertThat(entries[0].message).doesNotContain(skToken)
        assertThat(entries[0].message).doesNotContain(bearerToken)
        assertThat(entries[0].message).contains("[REDACTED]")
        assertThat(entries[1].message).doesNotContain("supersecret99")
        assertThat(entries[1].throwable?.message).doesNotContain(hfToken)
    }

    @Test
    fun `formatters produce russian durations and timecodes`() {
        assertThat(Formatters.formatDuration(65_000)).isEqualTo("1:05")
        assertThat(Formatters.formatDuration(3_725_000)).isEqualTo("1:02:05")
        assertThat(Formatters.formatDurationHuman(3_720_000)).isEqualTo("1 ч 2 мин")
        assertThat(Formatters.formatDurationHuman(300_000)).isEqualTo("5 мин")
        assertThat(Formatters.formatDurationHuman(42_000)).isEqualTo("42 с")
        assertThat(Formatters.formatTimecode(65_000)).isEqualTo("00:01:05")
        assertThat(Formatters.formatBytes(12 * 1024L)).isEqualTo("12.0 КБ")
        assertThat(Formatters.formatClock(0, 180)).isEqualTo("03:00")
        assertThat(Formatters.formatRelative(1_000_000, 1_000_000 + 5 * 60_000)).isEqualTo("5 мин назад")
        assertThat(Formatters.formatRelative(0, 2 * 24 * 3600_000L)).isEqualTo("2 дн назад")
    }

    @Test
    fun `audio level bus simulates speech in range`() {
        for (state in AvatarState.entries) {
            for (tick in 0L..60L) {
                val level = AudioLevelBus.syntheticLevel(state, tick)
                assertThat(level.rms).isIn(com.google.common.collect.Range.closed(0f, 1f))
                assertThat(level.low).isIn(com.google.common.collect.Range.closed(0f, 1f))
                assertThat(level.mid).isIn(com.google.common.collect.Range.closed(0f, 1f))
                assertThat(level.high).isIn(com.google.common.collect.Range.closed(0f, 1f))
            }
        }
        val listening = AudioLevelBus.syntheticLevel(AvatarState.LISTENING, 10)
        val idle = AudioLevelBus.syntheticLevel(AvatarState.IDLE, 10)
        assertThat(listening.rms).isGreaterThan(idle.rms)
    }

    @Test
    fun `audio level bus simulate publishes updates`() = runBlocking {
        val bus = AudioLevelBus()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val seen = mutableListOf<Float>()
        val latch = CompletableDeferred<Unit>()
        val job: Job =
            bus.simulate(
                scope = scope,
                state = AvatarState.SPEAKING,
                intervalMs = 5,
                listener = {
                    synchronized(seen) { seen += it.rms }
                    if (seen.size >= 3) latch.complete(Unit)
                },
            )
        latch.await()
        job.cancel()
        scope.cancel()
        assertThat(seen.size).isAtLeast(3)
        assertThat(bus.audioLevel.value.rms).isAtLeast(0f)
    }
}

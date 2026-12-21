package com.potslab.potsy.core.common

interface ClockProvider {
    fun nowMillis(): Long

    fun epochSeconds(): Long = nowMillis() / 1000
}

object SystemClockProvider : ClockProvider {
    override fun nowMillis(): Long = System.currentTimeMillis()
}

class FixedClockProvider(
    private var currentMillis: Long,
) : ClockProvider {
    override fun nowMillis(): Long = currentMillis

    fun advance(ms: Long) {
        currentMillis += ms
    }

    fun set(ms: Long) {
        currentMillis = ms
    }
}

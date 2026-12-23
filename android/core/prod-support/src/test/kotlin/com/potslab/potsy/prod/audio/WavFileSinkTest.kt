package com.potslab.potsy.prod.audio

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.engine.openai.WavCodec
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WavFileSinkTest {

    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `writes valid 16k mono pcm16 wav header and patches sizes on close`() {
        val file = File(temp.root, "capture.wav")
        val pcm1 = ByteArray(640) { (it % 128).toByte() }
        val pcm2 = ByteArray(320) { 7 }
        WavFileSink(file).use { sink ->
            sink.write(pcm1)
            sink.write(pcm2)
        }
        val bytes = file.readBytes()
        assertThat(String(bytes, 0, 4, Charsets.US_ASCII)).isEqualTo("RIFF")
        assertThat(String(bytes, 8, 4, Charsets.US_ASCII)).isEqualTo("WAVE")
        val decoded = WavCodec.decode(bytes)
        assertThat(decoded.sampleRate).isEqualTo(16_000)
        assertThat(decoded.pcm).isEqualTo(pcm1 + pcm2)
        // RIFF size = 36 + data
        val riffSize = leInt(bytes, 4)
        assertThat(riffSize).isEqualTo(36 + pcm1.size + pcm2.size)
        assertThat(leInt(bytes, 40)).isEqualTo(pcm1.size + pcm2.size)
        assertThat(leInt(bytes, 24)).isEqualTo(16_000)
        assertThat(leInt(bytes, 28)).isEqualTo(32_000)
    }

    @Test
    fun `empty capture has zero data size`() {
        val file = File(temp.root, "empty.wav")
        WavFileSink(file).use { }
        val decoded = WavCodec.decode(file.readBytes())
        assertThat(decoded.pcm).isEmpty()
        assertThat(decoded.sampleRate).isEqualTo(16_000)
    }

    private fun leInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}

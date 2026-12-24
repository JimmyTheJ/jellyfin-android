package org.jellyfin.mobile.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin

class NightAudioProcessorTest {
    private fun buffer(samples: Int) = ByteBuffer.allocate(samples * 2).order(ByteOrder.nativeOrder())

    @Test
    fun `matches server speech levels and recovers after loud passages across buffer boundaries`() {
        for (rate in listOf(44100, 48000)) {
            val input = buffer(rate * 6)
            repeat(rate * 6) { frame ->
                val angle = 2 * PI * 180 * frame / rate
                val scale = if (frame in 2 * rate until 4 * rate) 25.0 else 0.15
                val sample = 0.025 * (sin(angle) + 0.4 * sin(2 * angle) + 0.2 * sin(4 * angle))
                input.putShort((scale * sample * 32768).roundToInt().toShort())
            }
            input.flip()
            val output = buffer(rate * 6)
            val leveler = NightLeveler(rate, 1)
            while (input.position() < input.capacity()) {
                input.limit(minOf(input.position() + 514, input.capacity()))
                leveler.process(input, output)
            }
            leveler.drain(output)
            assertEquals(input.capacity(), output.position())
            output.flip()
            fun rms(second: Int): Double {
                var power = 0.0
                for (i in second * rate until (second + 1) * rate) {
                    val value = output.getShort(i * 2) / 32768.0
                    power += value * value
                }
                return 10 * log10(power / rate)
            }
            assertEquals(-27.7, rms(1), 0.4)
            assertEquals(-21.8, rms(3), 0.4)
            assertEquals(rms(1), rms(5), 0.4)
            assertTrue(rms(3) - rms(1) < 7)
        }
    }

    @Test
    fun `surround peaks including the first and last frame are limited with shared gain`() {
        val frames = 48017
        val input = buffer(frames * 6)
        repeat(frames) { i ->
            val sample = if (i % 3200 < 480) -32768 else 0
            repeat(6) { channel ->
                input.putShort(when (channel) {
                    2 -> sample / 4
                    4 -> sample
                    else -> 0
                }.toShort())
            }
        }
        input.flip()
        val output = buffer(frames * 6)
        val leveler = NightLeveler(48000, 6)
        leveler.process(input, output)
        leveler.drain(output)
        output.flip()
        assertEquals(input.capacity(), output.remaining())
        repeat(frames) { i ->
            val effect = output.getShort(12 * i + 8).toInt()
            assertTrue(abs(effect) <= 4588)
            if (i % 3200 < 480) assertTrue(effect < 0)
            assertEquals(effect / 4.0, output.getShort(12 * i + 4).toDouble(), 1.0)
            assertEquals(0, output.getShort(12 * i).toInt())
        }
    }

    @Test
    fun `server Night bypasses local leveling even when metadata is present`() {
        val pipeline = AudioNormalizationPipeline()
        pipeline.configure(AudioNormalizationMode.NIGHT_MODE, -3f)
        assertTrue(pipeline.localNight)
        pipeline.configure(AudioNormalizationMode.NIGHT_MODE, -3f, serverNightCompression = true)
        assertTrue(!pipeline.localNight)
        pipeline.configure(AudioNormalizationMode.OFF, null)
        assertTrue(!pipeline.localNight)
    }

    @Test
    fun `live bypass drains pending audio and seek discards stale frames`() {
        var night = true
        val processor = NightAudioProcessor { night }
        processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(StreamMetadata.DEFAULT)
        processor.queueInput(buffer(100))
        assertEquals(0, processor.output.remaining())
        night = false
        processor.queueInput(buffer(2).apply { putShort(32123); putShort(-1234); flip() })
        val output = processor.output
        assertEquals(204, output.remaining())
        assertEquals(32123, output.getShort(200).toInt())
        assertEquals(-1234, output.getShort(202).toInt())
        night = true
        processor.queueInput(buffer(100))
        processor.flush(StreamMetadata.DEFAULT)
        processor.queueInput(buffer(80))
        processor.queueEndOfStream()
        assertEquals(160, processor.output.remaining())
        assertTrue(processor.isEnded)
    }
}

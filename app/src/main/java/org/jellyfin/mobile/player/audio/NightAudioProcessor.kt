package org.jellyfin.mobile.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Stay in the PCM chain so Night can be switched on without reopening a decoded stream. */
internal class NightAudioProcessor(private val enabled: () -> Boolean) : BaseAudioProcessor() {
    private var leveler: NightLeveler? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: StreamMetadata) {
        leveler = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining() + (leveler?.pendingBytes ?: 0))
        if (enabled()) {
            val active = leveler ?: NightLeveler(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
                .also { leveler = it }
            active.process(inputBuffer, output)
        } else {
            leveler?.drain(output)
            leveler = null
            output.put(inputBuffer)
        }
        output.flip()
    }

    override fun onQueueEndOfStream() {
        val active = leveler ?: return
        val output = replaceOutputBuffer(active.pendingBytes)
        active.drain(output)
        output.flip()
        leveler = null
    }
}

/**
 * Match the server's linked RMS compressor. Keep one completed 5 ms block while
 * measuring the next so the limiter can ramp down before a transient arrives.
 * All channels share both gains. No allocations in the sample loop.
 */
internal class NightLeveler(sampleRate: Int, private val channels: Int) {
    private val attack = 4000.0 / (sampleRate * 300.0)
    private val release = 4000.0 / (sampleRate * 320.0)
    private val blockFrames = (sampleRate / 200).coerceAtLeast(1)
    private val recovery = blockFrames / (sampleRate * 0.120)
    private var current = DoubleArray(blockFrames * channels)
    private var previous = DoubleArray(current.size)
    private var count = 0
    private var previousCount = 0
    private var power = 0.0
    private var peak = 0.0
    private var previousLimit = 1.0
    private var limiterGain = 1.0

    val pendingBytes: Int get() = (count + previousCount) * Short.SIZE_BYTES

    fun process(input: ByteBuffer, output: ByteBuffer) {
        while (input.hasRemaining()) {
            var maximum = 0.0
            for (channel in 0 until channels) {
                val sample = input.short / 32768.0
                maximum = maxOf(maximum, abs(sample))
                current[count + channel] = sample
            }
            val delta = maximum * maximum - power
            power += delta * (if (delta > 0) attack else release)
            val gain = compressorGain(power)
            peak = maxOf(peak, maximum * gain)
            for (channel in 0 until channels) current[count + channel] *= gain
            count += channels
            if (count == current.size) finishBlock(output)
        }
    }

    // Threshold 0.003, ratio 10:1, knee 4, makeup 16.5. Interpolate the
    // gain in log space through the knee, with a constant gain below it.
    private fun compressorGain(power: Double): Double {
        val relative = power / (0.003 * 0.003)
        return when {
            relative <= 0.25 -> 16.5
            relative >= 4.0 -> 16.5 * relative.pow(-0.45)
            else -> {
                val position = ln(relative * 4.0) / ln(16.0)
                16.5 * 4.0.pow(-0.45 * position * position)
            }
        }
    }

    private fun finishBlock(output: ByteBuffer) {
        val limit = if (peak > 0.14) 0.14 / peak else 1.0
        emitPrevious(output, limit)
        val spare = previous
        previous = current
        previousCount = count
        previousLimit = limit
        current = spare
        count = 0
        peak = 0.0
    }

    private fun emitPrevious(output: ByteBuffer, nextLimit: Double) {
        // Both ends of the ramp must be safe for the entire block, including frame zero.
        limiterGain = minOf(limiterGain, previousLimit)
        val end = minOf(previousLimit, nextLimit, limiterGain + recovery)
        if (previousCount > 0) {
            val step = (end - limiterGain) / (previousCount / channels)
            for (i in 0 until previousCount step channels) {
                for (channel in 0 until channels) {
                    output.putShort((previous[i + channel] * limiterGain * 32768.0).roundToInt().toShort())
                }
                limiterGain += step
            }
        }
        limiterGain = end
    }

    fun drain(output: ByteBuffer) {
        if (count > 0) finishBlock(output)
        emitPrevious(output, 1.0)
        previousCount = 0
    }
}

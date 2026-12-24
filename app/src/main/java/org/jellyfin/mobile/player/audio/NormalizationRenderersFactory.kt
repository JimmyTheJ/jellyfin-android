package org.jellyfin.mobile.player.audio

import android.content.Context
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink

internal class NormalizationRenderersFactory(
    context: Context,
    private val pipeline: AudioNormalizationPipeline,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParameters: Boolean,
    ): AudioSink {
        // High-resolution float output skips custom processors. Decode to the PCM16 chain.
        val sink = DefaultAudioSink.Builder(context)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParameters)
            .setAudioProcessors(arrayOf(NightAudioProcessor { pipeline.localNight }))
            .build()
        return object : ForwardingAudioSink(sink) {
            // Encoded passthrough and offload bypass PCM processing entirely.
            override fun supportsFormat(format: Format): Boolean =
                (!pipeline.localNight || format.sampleMimeType == MimeTypes.AUDIO_RAW) && super.supportsFormat(format)

            override fun getFormatSupport(format: Format): Int =
                if (pipeline.localNight && format.sampleMimeType != MimeTypes.AUDIO_RAW) {
                    AudioSink.SINK_FORMAT_UNSUPPORTED
                } else {
                    super.getFormatSupport(format)
                }

            override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
                if (pipeline.localNight) AudioOffloadSupport.DEFAULT_UNSUPPORTED else super.getFormatOffloadSupport(format)

            override fun configure(config: AudioSink.AudioSinkConfig) {
                super.configure(config)
                pipeline.encodedOutput = config.format.sampleMimeType != MimeTypes.AUDIO_RAW
            }
        }
    }
}

package dev.teleplex.app.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow

/**
 * Brings quiet recordings up and loud moments down. It listens to about a second at a time, raises
 * slowly so pauses don't start to hiss, and lowers quickly so nothing blares.
 */
internal class Leveler(private val rate: Int, private val channels: Int) {
    private var power = 0.0
    private var gainDb = 0.0
    private var last = 1.0

    /** Changes [count] samples of all channels in place. */
    fun process(samples: ShortArray, count: Int) {
        val step = rate / 100 * channels
        var from = 0
        while (from < count) {
            val to = minOf(count, from + step)
            block(samples, from, to)
            from = to
        }
    }

    private fun block(samples: ShortArray, from: Int, to: Int) {
        val frames = (to - from) / channels
        if (frames == 0) return
        val seconds = frames.toDouble() / rate
        var sum = 0.0
        var peak = 0
        for (i in from until to) {
            val value = samples[i].toInt()
            sum += value.toDouble() * value
            peak = maxOf(peak, abs(value))
        }
        val now = sum / (to - from) / FULL / FULL
        val nowDb = db(now)
        // Silence says nothing about how loud the recording is.
        if (nowDb > SILENCE) {
            power = if (power == 0.0) now else power + (now - power) * (1 - exp(-seconds / if (now > power) 0.15 else 1.2))
            val wanted = (TARGET - db(power)).coerceIn(MOST_DOWN, MOST_UP)
            gainDb = if (wanted < gainDb) maxOf(wanted, gainDb - 60 * seconds) else minOf(wanted, gainDb + 4 * seconds)
        }
        var gain = 10.0.pow(gainDb / 20)
        if (peak * gain > CEILING) gain = CEILING / peak
        // A millisecond's glide keeps the change from clicking.
        val glide = maxOf(1, rate / 1000)
        for (i in from until to) {
            val frame = (i - from) / channels
            val factor = if (frame < glide) last + (gain - last) * frame / glide else gain
            samples[i] = (samples[i] * factor).coerceIn(-CEILING, CEILING).toInt().toShort()
        }
        last = gain
    }

    fun reset() {
        power = 0.0
        gainDb = 0.0
        last = 1.0
    }

    private fun db(power: Double) = if (power <= 0) -120.0 else 10 * log10(power)

    private companion object {
        const val FULL = 32768.0
        const val TARGET = -20.0
        const val SILENCE = -55.0
        const val MOST_UP = 12.0
        const val MOST_DOWN = -10.0
        const val CEILING = 30_000.0
    }
}

@UnstableApi
private class LevelingProcessor(private val on: () -> Boolean) : BaseAudioProcessor() {
    private var leveler: Leveler? = null
    private var samples = ShortArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val output = replaceOutputBuffer(bytes)
        val leveler = leveler
        if (leveler == null || !on()) {
            output.put(inputBuffer)
        } else {
            val count = bytes / 2
            if (samples.size < count) samples = ShortArray(count)
            inputBuffer.asShortBuffer().get(samples, 0, count)
            leveler.process(samples, count)
            output.asShortBuffer().put(samples, 0, count)
            inputBuffer.position(inputBuffer.limit())
            output.position(bytes)
        }
        output.flip()
    }

    override fun onFlush() {
        // Skipping within a video keeps what was learned about its loudness.
        if (leveler == null) leveler = Leveler(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
    }

    override fun onReset() {
        leveler = null
    }
}

/** The usual renderers, with the sound evened out while [on]. */
@UnstableApi
internal class EvenSoundRenderers(context: Context, private val on: () -> Boolean) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(LevelingProcessor(on))).build()
}

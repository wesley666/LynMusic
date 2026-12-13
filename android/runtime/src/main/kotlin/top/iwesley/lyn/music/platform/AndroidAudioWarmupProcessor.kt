package top.iwesley.lyn.music.platform

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.StateFlow

private const val STARTUP_WARMUP_DURATION_US = 150_000L

/** Shared by all players created during one playback gateway's lifetime. */
internal class AndroidStartupWarmup(private val equalizerEnabled: StateFlow<Boolean>) {
    @Volatile private var playbackStarted = false

    val pending: Boolean get() = !playbackStarted && equalizerEnabled.value

    fun onAudioPositionAdvancing() {
        // Even playback without EQ consumes the first start. Prebuffering alone does not.
        playbackStarted = true
    }
}

@UnstableApi
internal class AndroidStartupAudioProcessorChain(
    private val warmupProcessor: AndroidAudioWarmupProcessor,
) : DefaultAudioSink.DefaultAudioProcessorChain(warmupProcessor) {
    // The output clock advances during warm-up. Keep the media clock at the song's start
    // (or resume position) until the first music frame reaches the output.
    override fun getMediaDuration(playoutDuration: Long): Long =
        (super.getMediaDuration(playoutDuration) - warmupProcessor.warmupDurationUs).coerceAtLeast(0L)
}

@UnstableApi
internal class AndroidAudioWarmupProcessor(
    private val shouldWarmUp: () -> Boolean,
) : BaseAudioProcessor() {
    private var enabled = false
    var warmupDurationUs = 0L
        private set

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        enabled = shouldWarmUp()
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioFormat.NOT_SET
        }
    }

    override fun isActive(): Boolean = enabled && super.isActive()

    override fun onFlush(streamMetadata: StreamMetadata) {
        // A seek before playout may discard the prebuffered silence.
        enabled = shouldWarmUp()
        warmupDurationUs = 0L
    }

    override fun onReset() {
        warmupDurationUs = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val format = inputAudioFormat
        val warmupFrames = if (warmupDurationUs == 0L && isActive()) {
            Util.durationUsToSampleCount(STARTUP_WARMUP_DURATION_US, format.sampleRate)
        } else {
            0L
        }
        val warmupBytes = warmupFrames.toInt() * format.bytesPerFrame
        val output = replaceOutputBuffer(warmupBytes + inputBuffer.remaining())
        if (warmupBytes > 0) {
            // Warm up the same AudioTrack and EQ before passing through the original PCM.
            output.put(ByteArray(warmupBytes))
            warmupDurationUs = Util.sampleCountToDurationUs(warmupFrames, format.sampleRate)
        }
        output.put(inputBuffer)
        output.flip()
    }
}

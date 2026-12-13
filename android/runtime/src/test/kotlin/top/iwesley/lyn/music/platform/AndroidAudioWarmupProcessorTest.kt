package top.iwesley.lyn.music.platform

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.util.UnstableApi
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidAudioWarmupProcessorTest {
    private val equalizerEnabled = MutableStateFlow(true)
    private val startup = AndroidStartupWarmup(equalizerEnabled)
    private val mono = AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT)

    @Test
    @Config(sdk = [24, 35])
    fun mono16BitPrepends6615SilentFramesAndPreservesAllSamples() {
        val pipeline = pipeline()
        val input = monoBuffer(11_028)
        val original = input.duplicate()
        val output = pipeline.process(input)
        assertEquals(6_615 * 2 + original.remaining(), output.remaining())
        repeat(6_615) { assertEquals(0, output.short.toInt()) }
        assertEquals(original, output)
        val tail = buffer(6).apply {
            putShort(Short.MIN_VALUE)
            putShort(17)
            putShort(Short.MAX_VALUE)
            flip()
        }
        assertEquals(tail.duplicate(), pipeline.process(tail))
        pipeline.queueEndOfStream()
        assertTrue(pipeline.isEnded)
    }

    @Test
    fun stereoFloatPrepends7200SilentFramesOnlyOnceAcrossBuffers() {
        val pipeline = pipeline(AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        for ((index, count) in listOf(1_200, 1_873, 8_930).withIndex()) {
            val input = buffer(count * 8).apply {
                repeat(count) { putFloat(0.5f).putFloat(-0.75f) }
                flip()
            }
            val original = input.duplicate()
            val output = pipeline.process(input)
            if (index == 0) {
                repeat(7_200 * 2) { assertEquals(0f, output.float) }
            }
            assertEquals(original, output)
            startup.onAudioPositionAdvancing()
        }
    }

    @Test
    fun warmupFollowsSpeedProcessingAndUsesOutputTime() {
        for (rate in listOf(44_100, 48_000)) {
            for (speed in listOf(0.5f, 1f, 1.25f, 2f)) {
                val chain = AndroidStartupAudioProcessorChain(AndroidAudioWarmupProcessor { startup.pending })
                val pipeline = AudioProcessingPipeline(ImmutableList.copyOf(chain.audioProcessors))
                pipeline.configure(AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
                chain.applyPlaybackParameters(PlaybackParameters(speed))
                pipeline.flush(StreamMetadata.DEFAULT)
                val output = pipeline.process(monoBuffer(rate / 2))
                repeat(rate * 150 / 1000) { assertEquals(0, output.short.toInt()) }
                assertEquals(30_000, output.short.toInt())
                assertEquals(0L, chain.getMediaDuration(150_000L))
                // Sonic estimates the conversion from frames actually processed.
                val elapsed = chain.getMediaDuration(250_000L)
                assertTrue(kotlin.math.abs(elapsed - 100_000 * speed) < 2_000, "rate=$rate speed=$speed elapsed=$elapsed")
            }
        }
    }

    @Test
    fun changingSpeedWhilePrebufferedDoesNotQueueAnotherWarmup() {
        val chain = AndroidStartupAudioProcessorChain(AndroidAudioWarmupProcessor { startup.pending })
        val pipeline = AudioProcessingPipeline(ImmutableList.copyOf(chain.audioProcessors))
        pipeline.configure(mono)
        chain.applyPlaybackParameters(PlaybackParameters.DEFAULT)
        pipeline.flush(StreamMetadata.DEFAULT)
        assertEquals(0, pipeline.process(monoBuffer(12_000)).short.toInt())
        for (speed in listOf(2f, 0.5f)) {
            pipeline.queueEndOfStream()
            while (!pipeline.isEnded) {
                val tail = pipeline.getOutput()
                tail.position(tail.limit())
            }
            chain.applyPlaybackParameters(PlaybackParameters(speed))
            pipeline.flush(StreamMetadata.DEFAULT)
            assertEquals(30_000, pipeline.process(monoBuffer(12_000)).short.toInt())
            assertTrue(chain.getMediaDuration(100_000L) > 0L)
        }
        // Discarding the AudioTrack before playback still requires fresh silence.
        pipeline.flush(StreamMetadata.DEFAULT)
        chain.applyPlaybackParameters(PlaybackParameters.DEFAULT)
        pipeline.flush(StreamMetadata.DEFAULT)
        assertEquals(0, pipeline.process(monoBuffer(12_000)).short.toInt())
    }

    @Test
    fun warmupIsExcludedFromMediaTimeUntilTheNextSeek() {
        val chain = AndroidStartupAudioProcessorChain(AndroidAudioWarmupProcessor { startup.pending })
        val pipeline = AudioProcessingPipeline(ImmutableList.copyOf(chain.audioProcessors))
        pipeline.configure(mono)
        pipeline.flush(StreamMetadata.Builder().setPositionOffsetUs(86_000_000L).build())
        assertEquals(100_000L, chain.getMediaDuration(100_000L))
        pipeline.process(monoBuffer(12_000))
        startup.onAudioPositionAdvancing()
        assertEquals(0L, chain.getMediaDuration(100_000L))
        assertEquals(0L, chain.getMediaDuration(150_000L))
        assertEquals(250_000L, chain.getMediaDuration(400_000L))
        pipeline.flush(StreamMetadata.Builder().setPositionOffsetUs(90_000_000L).build())
        assertEquals(400_000L, chain.getMediaDuration(400_000L))
    }

    @Test
    fun discardedPrebufferAndRetryAtNonzeroPositionRetainTheWarmup() {
        val pipeline = pipeline()
        pipeline.process(monoBuffer(12_000))
        assertTrue(startup.pending)
        pipeline.flush(StreamMetadata.Builder().setPositionOffsetUs(86_000_000L).build())
        val retry = pipeline.process(monoBuffer(100))
        assertEquals((6_615 + 100) * 2, retry.remaining())
        repeat(6_615) { assertEquals(0, retry.short.toInt()) }
        assertEquals(monoBuffer(100), retry)
        pipeline.reset()
        val reloaded = pipeline().process(monoBuffer(1))
        assertEquals((6_615 + 1) * 2, reloaded.remaining())
        repeat(6_615) { assertEquals(0, reloaded.short.toInt()) }
        assertEquals(monoBuffer(1), reloaded)
    }

    @Test
    fun resumeSeekTrackChangeAndRecreatedPlayerCannotStartAnotherWarmup() {
        val pipeline = pipeline()
        pipeline.process(monoBuffer(100))
        startup.onAudioPositionAdvancing()
        startup.onAudioPositionAdvancing()
        assertEquals(monoBuffer(1), pipeline.process(monoBuffer(1)))
        pipeline.flush(StreamMetadata.Builder().setPositionOffsetUs(1_000_000L).build())
        assertFalse(pipeline.isOperational)
        pipeline.configure(mono)
        pipeline.flush(StreamMetadata.DEFAULT)
        assertFalse(pipeline.isOperational)
        assertFalse(pipeline().isOperational)
        assertTrue(pipeline(state = AndroidStartupWarmup(equalizerEnabled)).isOperational)
    }

    @Test
    fun firstPlaybackWithEqualizerOffCannotTriggerWarmupWhenEnabledLater() {
        equalizerEnabled.value = false
        assertFalse(pipeline().isOperational)
        startup.onAudioPositionAdvancing()
        equalizerEnabled.value = true
        assertFalse(pipeline().isOperational)
    }

    @Test
    fun unsupportedPcmIsBypassedWithoutConsumingTheFirstStart() {
        assertFalse(pipeline(AudioFormat(48_000, 2, C.ENCODING_PCM_24BIT)).isOperational)
        assertTrue(pipeline().isOperational)
    }

    @Test
    fun warmupLeavesTheSavedPlaybackVolumeAlone() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val preferences = AndroidAppPreferencesStore(context)
        preferences.setPlaybackVolume(0.375f)
        preferences.setEqualizerEnabled(true)
        val state = AndroidStartupWarmup(preferences.equalizerEnabled)
        val pipeline = pipeline(state = state)
        assertEquals(0, pipeline.process(monoBuffer(1)).short.toInt())
        state.onAudioPositionAdvancing()
        pipeline.process(monoBuffer(11_025))
        assertEquals(0.375f, preferences.playbackVolume.value)
        assertEquals(0.375f, AndroidAppPreferencesStore(context).playbackVolume.value)
    }

    private fun pipeline(
        format: AudioFormat = mono,
        state: AndroidStartupWarmup = startup,
    ): AudioProcessingPipeline {
        val processor = AndroidAudioWarmupProcessor { state.pending }
        return AudioProcessingPipeline(ImmutableList.of<AudioProcessor>(processor)).apply {
            assertEquals(format, configure(format))
            flush(StreamMetadata.DEFAULT)
        }
    }

    private fun AudioProcessingPipeline.process(input: ByteBuffer): ByteBuffer {
        queueInput(input)
        assertFalse(input.hasRemaining())
        // Media3 retains the output until the sink consumes it, including at end of stream.
        val output = getOutput()
        return buffer(output.remaining()).apply {
            put(output)
            flip()
        }
    }

    private fun buffer(bytes: Int) = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    private fun monoBuffer(frames: Int) = buffer(frames * 2).apply {
        repeat(frames) { putShort(30_000) }
        flip()
    }
}

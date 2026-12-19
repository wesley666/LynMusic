package top.iwesley.lyn.music.platform

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.Metadata
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.extractor.mp3.Mp3InfoReplayGain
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
import top.iwesley.lyn.music.core.model.ReplayGainInfo

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidReplayGainTest {
    private val enabled = MutableStateFlow(true)
    private val processor = AndroidReplayGainProcessor(enabled)
    private val server = ReplayGainInfo(trackGain = -4.0)

    private fun configure(metadata: Metadata?, fallback: ReplayGainInfo?) {
        processor.setSource(metadata, fallback)
        processor.configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        processor.flush(StreamMetadata.DEFAULT)
        assertTrue(processor.isActive)
    }

    private fun process(value: Int = 10000): Int {
        val input = ByteBuffer.allocateDirect(2).order(ByteOrder.nativeOrder())
        input.putShort(value.toShort()).flip()
        processor.queueInput(input)
        return processor.output.short.toInt()
    }

    @Test
    fun fileThenServerThenUntaggedUseCorrectGainFromFirstBuffer() {
        configure(Metadata(VorbisComment("replaygain_track_gain", "-6 dB")), server)
        repeat(2) { assertEquals(5012, process()) }
        configure(null, server)
        repeat(2) { assertEquals(6310, process()) }
        configure(null, null)
        repeat(2) { assertEquals(10000, process()) }
    }

    @Test
    fun liveSwitchAndSeekUseCurrentTargetEvenWhenInitiallyDisabled() {
        enabled.value = false
        configure(Metadata(TextInformationFrame("TXXX", "REPLAYGAIN_TRACK_GAIN", listOf("-6 dB"))), server)
        assertEquals(10000, process())
        enabled.value = true
        assertEquals(5012, process())
        enabled.value = false
        assertEquals(10000, process())
        enabled.value = true
        assertEquals(5012, process())
        processor.flush(StreamMetadata.DEFAULT)
        assertEquals(5012, process())
    }

    @Test
    fun lamePeakCannotAuthorizeBoostButNegativeGainStillApplies() {
        // LAME stores a peak of 0.8 as 0x00666666. Media3 reads those bits as a tiny float.
        val peak = Float.fromBits(0x00666666)
        val radioGain = 0x2C00 // Radio, automatically determined, in tenths of a dB.
        val boost = checkNotNull(Mp3InfoReplayGain.parse(peak, radioGain or 60, 0))
        configure(Metadata(boost), ReplayGainInfo(6.0, 0.25))
        assertEquals(10000, process())

        val cut = checkNotNull(Mp3InfoReplayGain.parse(peak, radioGain or 0x200 or 60, 0))
        configure(Metadata(cut), server)
        assertEquals(5012, process())

        configure(
            Metadata(
                cut,
                TextInformationFrame("TXXX", "REPLAYGAIN_TRACK_GAIN", listOf("+6 dB")),
                TextInformationFrame("TXXX", "REPLAYGAIN_TRACK_PEAK", listOf("0.8")),
            ),
            server,
        )
        assertEquals(12500, process())
    }

    @Test
    fun media3Converts24BitBeforeGainAndWarmup() {
        processor.setSource(null, ReplayGainInfo(-6.0))
        val chain = AndroidStartupAudioProcessorChain(AndroidAudioWarmupProcessor { true }, processor)
        val pipeline = AudioProcessingPipeline(
            ImmutableList.copyOf<AudioProcessor>(listOf(ToInt16PcmAudioProcessor()) + chain.audioProcessors),
        )
        val output = pipeline.configure(AudioFormat(48_000, 1, C.ENCODING_PCM_24BIT))
        assertEquals(C.ENCODING_PCM_16BIT, output.encoding)
        pipeline.flush(StreamMetadata.DEFAULT)
        val input = ByteBuffer.allocateDirect(3).order(ByteOrder.nativeOrder())
        input.put(0).putShort(10000).flip()
        pipeline.queueInput(input)
        val result = pipeline.getOutput()
        repeat(7200) { assertEquals(0, result.short.toInt()) }
        assertEquals(5012, result.short.toInt())
    }

    @Test
    fun peakCapsBoostAndOutOfRangeSamplesSaturate() {
        configure(null, ReplayGainInfo(trackGain = 6.0, trackPeak = 0.8))
        assertEquals(12500, process())
        assertEquals(32767, process(31000))
        assertEquals(-32768, process(-31000))
        configure(Metadata(VorbisComment("REPLAYGAIN_ALBUM_GAIN", "6")), ReplayGainInfo(-4.0, 0.2))
        assertEquals(10000, process())
    }

    @Test
    fun preferenceReachesSeparateServiceInstanceWithoutChangingUserVolume() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val ui = AndroidAppPreferencesStore(context)
        val service = AndroidAppPreferencesStore(context)
        try {
            assertFalse(service.volumeNormalization.value)
            ui.setPlaybackVolume(0.375f)
            ui.setVolumeNormalization(true)
            assertTrue(service.volumeNormalization.value)
            ui.setVolumeNormalization(false)
            assertFalse(service.volumeNormalization.value)
            assertEquals(0.375f, ui.playbackVolume.value)
        } finally {
            ui.close()
            service.close()
        }
    }
}

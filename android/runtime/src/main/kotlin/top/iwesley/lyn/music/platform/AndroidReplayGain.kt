package top.iwesley.lyn.music.platform

import androidx.media3.common.C
import androidx.media3.common.Metadata
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.extractor.mp3.Mp3InfoReplayGain
import java.nio.ByteBuffer
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow
import top.iwesley.lyn.music.core.model.ReplayGainInfo
import top.iwesley.lyn.music.core.model.ReplayGainTags

@UnstableApi
private fun Metadata.replayGain(): ReplayGainInfo? {
    val tags = ReplayGainTags()
    var lame: Mp3InfoReplayGain? = null
    for (index in 0 until length()) {
        when (val entry = get(index)) {
            is VorbisComment -> tags.put(entry.key, entry.value)
            is TextInformationFrame -> if (entry.id == "TXXX") {
                tags.put(entry.description ?: continue, entry.values.firstOrNull() ?: continue)
            }
            is Mp3InfoReplayGain -> lame = entry
        }
    }
    tags.build()?.let { return it }
    val info = lame ?: return null
    val fields = listOfNotNull(info.field1, info.field2)
    val track = fields.firstOrNull { it.name == Mp3InfoReplayGain.GainField.NAME_RADIO }
    val album = fields.firstOrNull { it.name == Mp3InfoReplayGain.GainField.NAME_AUDIOPHILE }
    if (track == null && album == null) return null
    // Media3 1.11.1 reads LAME's fixed-point peak as a float. Without a reliable peak,
    // the shared gain policy allows attenuation only. Standard tags above keep their peaks.
    return ReplayGainInfo(trackGain = track?.gain?.toDouble(), albumGain = album?.gain?.toDouble())
}

@UnstableApi
internal class AndroidReplayGainProcessor(private val enabled: StateFlow<Boolean>) : BaseAudioProcessor() {
    private var pendingScale = 1.0
    private var scale = 1.0

    fun setSource(metadata: Metadata?, fallback: ReplayGainInfo?) {
        val db = (metadata?.replayGain() ?: fallback)?.targetDb() ?: 0.0
        // At 32768x even the smallest non-zero 16-bit sample saturates.
        pendingScale = 10.0.pow(db / 20).coerceAtMost(32768.0)
    }

    // Media3 converts integer PCM to 16 bits before the custom chain. Keep it active for live toggles.
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: StreamMetadata) {
        scale = pendingScale
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining())
        val multiplier = if (enabled.value) scale else 1.0
        if (multiplier == 1.0) {
            output.put(inputBuffer)
        } else {
            while (inputBuffer.hasRemaining()) {
                val sample = (inputBuffer.short * multiplier).roundToInt().coerceIn(-32768, 32767)
                output.putShort(sample.toShort())
            }
        }
        output.flip()
    }
}

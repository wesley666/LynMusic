package top.iwesley.lyn.music.core.model

import kotlin.math.log10

/** Gains are in dB, peaks are linear amplitudes relative to full scale. */
data class ReplayGainInfo(
    val trackGain: Double? = null,
    val trackPeak: Double? = null,
    val albumGain: Double? = null,
    val albumPeak: Double? = null,
) {
    fun targetDb(): Double {
        val gain = trackGain ?: albumGain ?: return 0.0
        val peak = if (trackGain != null) trackPeak else albumPeak
        if (!gain.isFinite()) return 0.0
        if (gain <= 0) return gain
        if (peak == null || !peak.isFinite() || peak <= 0) return 0.0
        return minOf(gain, -20.0 * log10(peak))
    }

    companion object {
        fun parse(trackGain: String?, trackPeak: String?, albumGain: String?, albumPeak: String?): ReplayGainInfo? {
            val track = trackGain?.gainDb()
            val album = albumGain?.gainDb()
            if (track == null && album == null) return null
            return ReplayGainInfo(track, trackPeak?.peak(), album, albumPeak?.peak())
        }
    }
}

private fun String.gainDb(): Double? {
    val value = trim()
    return (if (value.endsWith("dB", ignoreCase = true)) value.dropLast(2).trimEnd() else value)
        .toDoubleOrNull()?.takeIf { it.isFinite() }
}

private fun String.peak() = trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

/** One set per file. Never mix a file gain with a server peak. */
class ReplayGainTags {
    private var trackGain: Double? = null
    private var trackPeak: Double? = null
    private var albumGain: Double? = null
    private var albumPeak: Double? = null

    fun put(key: String, value: String) {
        when (key.trim().uppercase()) {
            "REPLAYGAIN_TRACK_GAIN" -> trackGain = value.gainDb() ?: trackGain
            "REPLAYGAIN_TRACK_PEAK" -> trackPeak = value.peak() ?: trackPeak
            "REPLAYGAIN_ALBUM_GAIN" -> albumGain = value.gainDb() ?: albumGain
            "REPLAYGAIN_ALBUM_PEAK" -> albumPeak = value.peak() ?: albumPeak
        }
    }

    fun build(): ReplayGainInfo? {
        if (trackGain == null && albumGain == null) return null
        return ReplayGainInfo(trackGain, trackPeak, albumGain, albumPeak)
    }
}

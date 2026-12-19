package top.iwesley.lyn.music.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReplayGainTest {
    @Test
    fun invalidDuplicatesDoNotEraseValidGainsOrPeaks() {
        val tags = ReplayGainTags()
        tags.put("REPLAYGAIN_TRACK_GAIN", "-6 dB")
        tags.put("REPLAYGAIN_TRACK_PEAK", "0.9")
        tags.put("REPLAYGAIN_ALBUM_GAIN", "+3 dB")
        tags.put("REPLAYGAIN_ALBUM_PEAK", "0.8")
        tags.put("replaygain_track_gain", "")
        tags.put("REPLAYGAIN_TRACK_PEAK", "0")
        tags.put("REPLAYGAIN_ALBUM_GAIN", "NaN")
        tags.put("REPLAYGAIN_ALBUM_PEAK", "bad")
        assertEquals(ReplayGainInfo(-6.0, 0.9, 3.0, 0.8), tags.build())
    }

    @Test
    fun lastValidDuplicateWinsIncludingZeroGain() {
        val tags = ReplayGainTags()
        tags.put("REPLAYGAIN_TRACK_GAIN", "bad")
        tags.put("REPLAYGAIN_TRACK_PEAK", "-1")
        assertNull(tags.build())
        tags.put("REPLAYGAIN_TRACK_GAIN", "-3")
        tags.put("REPLAYGAIN_TRACK_GAIN", "0 dB")
        tags.put("REPLAYGAIN_TRACK_PEAK", "0.5")
        tags.put("REPLAYGAIN_TRACK_PEAK", "0.75")
        assertEquals(ReplayGainInfo(0.0, 0.75), tags.build())
    }

    @Test
    fun parsingAndPeakProtection() {
        assertEquals(0.0, ReplayGainInfo.parse(" 0 dB ", null, "-3", "0.7")?.targetDb())
        assertEquals(-3.0, ReplayGainInfo.parse("NaN", "0.5", "-3", "0")?.targetDb())
        assertNull(ReplayGainInfo.parse("Infinity", "1", "bad", null))
        assertEquals(0.0, ReplayGainInfo(6.0, null, -2.0, 0.1).targetDb())
        assertEquals(1.9382, ReplayGainInfo(6.0, 0.8).targetDb(), 0.0001)
        assertEquals(6.0, ReplayGainInfo(6.0, 0.25).targetDb())
        assertEquals(-6.0, ReplayGainInfo(-6.0).targetDb())
        assertEquals(0.0, ReplayGainInfo(0.0, 1.1, -3.0).targetDb())
    }
}

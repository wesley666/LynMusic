package top.iwesley.lyn.music.tv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import top.iwesley.lyn.music.domain.parseCachedLyrics

class TvCenteredLyricsListTest {
    @Test
    fun `plain lrc shows both lines in a single scroll item without shifting subsequent indices`() {
        val raw = """
            [lang:zh-Hant]
            [00:22.40]Sweet little words made for silence
            [00:22.400]寂静中甜蜜
            [00:26.40]无语
            [00:26.40]Not talk
            [00:27.40]Next
        """.trimIndent()
        val lyrics = assertNotNull(parseCachedLyrics("local", raw))

        assertEquals(
            listOf(
                TvCenteredLyricsLine(0, "Sweet little words made for silence", "寂静中甜蜜"),
                TvCenteredLyricsLine(1, "无语", "Not talk"),
                TvCenteredLyricsLine(2, "Next", null),
            ),
            buildTvCenteredLyricsLines(lyrics),
        )
    }

    @Test
    fun `word timed translations keep the existing tv presentation`() {
        val raw = """
            [00:01.00]Hello [00:02.00]world[00:03.00]
            [00:01.00]你[00:01.00]好[00:01.00]
        """.trimIndent()
        val lyrics = assertNotNull(parseCachedLyrics("local", raw))

        assertEquals(listOf(TvCenteredLyricsLine(0, "Hello world", null)), buildTvCenteredLyricsLines(lyrics))
    }

    @Test
    fun `first lyrics target uses immediate positioning`() {
        assertFalse(
            shouldAnimateTvCenteredLyricsScroll(
                previousTargetIndex = null,
                targetIndex = 0,
                isTargetVisible = true,
            ),
        )
    }

    @Test
    fun `adjacent visible lyrics target uses smooth scrolling`() {
        assertTrue(
            shouldAnimateTvCenteredLyricsScroll(
                previousTargetIndex = 4,
                targetIndex = 5,
                isTargetVisible = true,
            ),
        )
    }

    @Test
    fun `visible lyrics target two lines away uses smooth scrolling`() {
        assertTrue(
            shouldAnimateTvCenteredLyricsScroll(
                previousTargetIndex = 4,
                targetIndex = 6,
                isTargetVisible = true,
            ),
        )
    }

    @Test
    fun `distant lyrics target uses immediate positioning`() {
        assertFalse(
            shouldAnimateTvCenteredLyricsScroll(
                previousTargetIndex = 4,
                targetIndex = 7,
                isTargetVisible = true,
            ),
        )
    }

    @Test
    fun `offscreen lyrics target uses immediate positioning`() {
        assertFalse(
            shouldAnimateTvCenteredLyricsScroll(
                previousTargetIndex = 4,
                targetIndex = 5,
                isTargetVisible = false,
            ),
        )
    }
}

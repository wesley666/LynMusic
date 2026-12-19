package top.iwesley.lyn.music.tv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import top.iwesley.lyn.music.core.model.LyricsSearchCandidate
import top.iwesley.lyn.music.core.model.UiText
import top.iwesley.lyn.music.core.model.uiText
import top.iwesley.lyn.music.domain.parseCachedLyrics
import top.iwesley.lyn.music.resources.*

class TvLyricsSearchOverlayTest {
    @Test
    fun `paired plain lrc is line synced even with a translation`() {
        assertEquals(
            uiText(Res.string.lyrics_line_synced_label),
            typeLabel("[00:26.40]Not talk\n[00:26.40]无语"),
        )
    }

    @Test
    fun `word timing and plain text keep their respective labels`() {
        assertEquals(uiText(Res.string.lyrics_word_synced_label), typeLabel("[00:01.00]<00:01.00>你<00:01.30>好"))
        assertEquals(uiText(Res.string.lyrics_plain_text_label), typeLabel("你好"))
    }

    private fun typeLabel(raw: String): UiText {
        val document = assertNotNull(parseCachedLyrics("local", raw))
        val candidate = LyricsSearchCandidate(sourceId = "local", sourceName = "Local", document = document)
        return tvDirectLyricsMetadata(candidate).items.first()
    }
}

package top.iwesley.lyn.music.platform

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.Typeface
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.iwesley.lyn.music.core.model.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidLyricsSharePlatformServiceTest {
    @Test fun defaultSerifWorksBeforeAndAfterFontListLoads() = runBlocking {
        for (key in listOf(DEFAULT_LYRICS_SHARE_FONT_KEY, "serif")) {
            assertSame(Typeface.SERIF, resolveAndroidLyricsShareTypeface(UnsupportedLyricsShareFontLibraryPlatformService, key))
        }
    }

    @Test fun minimumFontMayFitExactlyButOneMorePixelFails() {
        fun fit(maxHeight: Int, base: Float = 50f) = fitAndroidLyricsLayout(
            text = "歌词", widthPx = 800, textColor = 0, baseFontSizePx = base,
            baseLineSpacingExtraPx = 0f, maxTotalHeight = maxHeight, fixedHeight = 120,
            minFontScale = 0.4f, shrinkStep = 0.4f, typeface = Typeface.SERIF,
        )
        val limit = 120 + fit(1960, base = 20f).height
        assertEquals(limit, fit(limit).height + 120)
        assertFailsWith<LyricsShareContentOverflowException> { fit(limit - 1) }
    }

    @Test fun bothTemplatesKeepFullExportResolutionForShortLyrics() = runBlocking {
        val service = AndroidLyricsSharePlatformService(RuntimeEnvironment.getApplication(), MutableAndroidActivityActions())
        for (template in LyricsShareTemplate.entries) {
            val model = LyricsShareCardModel(title = "Title", lyricsLines = listOf("歌词"), template = template)
            val png = service.buildPreview(model).getOrThrow()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
            assertEquals(2160, bounds.outWidth)
            assertTrue(bounds.outHeight in 2560..3920)
        }
    }

    @Test fun bothTemplatesRejectExcessiveLyricsBeforeExport() = runBlocking {
        val service = AndroidLyricsSharePlatformService(RuntimeEnvironment.getApplication(), MutableAndroidActivityActions())
        for (template in LyricsShareTemplate.entries) {
            val model = LyricsShareCardModel(title = "Title", lyricsLines = List(300) { "歌词" }, template = template)
            assertIs<LyricsShareContentOverflowException>(service.buildPreview(model).exceptionOrNull(), template.name)
        }
    }
}

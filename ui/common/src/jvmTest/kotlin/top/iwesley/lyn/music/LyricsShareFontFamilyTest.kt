package top.iwesley.lyn.music

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.FontFamily
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.flow.MutableStateFlow
import top.iwesley.lyn.music.platform.LocalImportedShareFont
import top.iwesley.lyn.music.platform.rememberLyricsShareFontFamily

@OptIn(ExperimentalComposeUiApi::class)
class LyricsShareFontFamilyTest {
    @Test fun reopenedMenuUsesCachedFontOnFirstComposition() = SwingUtilities.invokeAndWait {
        val cached = MutableStateFlow<FontFamily?>(null)
        var visible by mutableStateOf(true)
        val displayed = mutableListOf<FontFamily?>()
        val scene = ImageComposeScene(1, 1) {
            CompositionLocalProvider(LocalImportedShareFont provides { _, _ -> cached }) {
                if (visible) {
                    val family = rememberLyricsShareFontFamily("imported:abcdef", "Custom", "/fonts/custom.ttf")
                    SideEffect { displayed += family }
                }
            }
        }
        var frame = 0L
        fun render() {
            Snapshot.sendApplyNotifications()
            scene.render(++frame * 16_666_667L).close()
        }
        try {
            render()
            assertNull(displayed.first())
            visible = false
            render()
            cached.value = FontFamily.Serif
            displayed.clear()
            visible = true
            render()
            assertSame(FontFamily.Serif, displayed.first())
        } finally {
            scene.close()
        }
    }
}

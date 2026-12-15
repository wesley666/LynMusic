package top.iwesley.lyn.music

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import coil3.compose.AsyncImagePainter
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class ArtworkImagePainterStateTest {
    @kotlin.test.BeforeTest
    fun selectFixtureLanguage() {
        top.iwesley.lyn.music.core.model.AppLanguageRuntime.update(top.iwesley.lyn.music.core.model.AppLanguage.SimplifiedChinese)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `a missing cover clears A before C starts loading`() = SwingUtilities.invokeAndWait {
        var data by mutableStateOf<String?>("A")
        var pending by mutableStateOf(false)
        lateinit var retained: MutableState<Painter?>
        val scene = ImageComposeScene(1, 1) {
            retained = rememberLastSuccessPainter(data, pending)
        }
        var frame = 0L
        fun render() {
            Snapshot.sendApplyNotifications()
            scene.render(++frame * 16_666_667L).close()
        }
        try {
            render()
            retained.value = PreviousPainter
            data = null
            pending = true
            render()
            assertSame(PreviousPainter, retained.value)

            pending = false // B has no cover.
            render()
            pending = true // C is still resolving.
            render()
            assertNull(retained.value)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `confirmed missing data ignores retained painter`() {
        assertSame(
            expected = FallbackPainter,
            actual = resolveDisplayedArtworkPainter(
                state = AsyncImagePainter.State.Empty,
                fallbackPainter = FallbackPainter,
                lastSuccessPainter = PreviousPainter,
                retainPreviousWhileLoading = true,
                targetPending = false,
                dataMissing = true,
            ),
        )
    }

    @Test
    fun `pending missing data can retain previous painter`() {
        assertSame(
            expected = PreviousPainter,
            actual = resolveDisplayedArtworkPainter(
                state = AsyncImagePainter.State.Empty,
                fallbackPainter = FallbackPainter,
                lastSuccessPainter = PreviousPainter,
                retainPreviousWhileLoading = true,
                targetPending = true,
                dataMissing = true,
            ),
        )
    }

    @Test
    fun `loading data can retain previous painter`() {
        assertSame(
            expected = PreviousPainter,
            actual = resolveDisplayedArtworkPainter(
                state = AsyncImagePainter.State.Loading(painter = null),
                fallbackPainter = FallbackPainter,
                lastSuccessPainter = PreviousPainter,
                retainPreviousWhileLoading = true,
                targetPending = false,
                dataMissing = false,
            ),
        )
    }
}

private object FallbackPainter : Painter() {
    override val intrinsicSize: Size = Size.Unspecified

    override fun DrawScope.onDraw() = Unit
}

private object PreviousPainter : Painter() {
    override val intrinsicSize: Size = Size.Unspecified

    override fun DrawScope.onDraw() = Unit
}

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package top.iwesley.lyn.music.mobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import top.iwesley.lyn.music.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import top.iwesley.lyn.music.core.model.*
import top.iwesley.lyn.music.feature.player.PlayerIntent
import top.iwesley.lyn.music.cast.CastSessionStatus
import top.iwesley.lyn.music.feature.player.PlayerTaskSession
import top.iwesley.lyn.music.feature.player.PlayerState
import top.iwesley.lyn.music.resources.ProvideUiResourceLanguage
import top.iwesley.lyn.music.ui.LynMusicTheme

class MobilePlayerCompositionTest {
    @Test
    fun playbackSpeedSelectsOnePresetAndDisappearsWhileCasting() = onUiThread {
        for ((width, height) in listOf(360 to 800, 800 to 1100, 1280 to 800)) {
            Fixture(width, height).use { ui ->
                val wide = width > height && height >= 600
                if (!wide) ui.click("More actions")
                assertTrue(ui.hasLabel("1×"))
                ui.selectSpeedAction("Playback speed")
                assertTrue(ui.speedSelected("1×"))
                assertFalse(ui.speedSelected("1.25×"))
                ui.selectSpeedAction("1.25×")
                assertEquals(PlayerIntent.SetPlaybackSpeed(1.25f), ui.intents.last())
                assertFalse(ui.hasLabel("0.5×"))
                if (!wide) ui.click("More actions")
                assertTrue(ui.hasLabel("1.25×"))
                ui.beginCasting()
                assertFalse(ui.hasLabel("Playback speed"))
            }
        }
    }

    @Test
    fun `collapse button cancels pending share in every supported layout`() = onUiThread {
        for ((width, height) in listOf(480 to 900, 900 to 480, 1280 to 800)) {
            Fixture(width, height).use { ui ->
                ui.startPendingShare()
                assertFalse(ui.presentation.isLyricsShareVisible)
                ui.click("Collapse player")
                assertFalse(ui.presentation.isExpanded)
                assertTrue(PlayerIntent.EndLyricsShare in ui.intents)
                assertFalse(ui.presentation.isLyricsShareVisible)
            }
        }
    }


    @Test
    fun `portrait and landscape controls dispatch the same shared playback actions`() = onUiThread {
        for ((width, height) in listOf(480 to 900, 900 to 480, 800 to 1100, 1280 to 800)) {
            Fixture(width, height).use { ui ->
                ui.intents.clear()
                ui.click("Next song")
                ui.click("Previous song")
                ui.click("Play queue")
                assertEquals(listOf(PlayerIntent.SkipNext, PlayerIntent.SkipPrevious), ui.intents)
                assertEquals(width > height && minOf(width, height) >= 600, ui.hasLabel("Clean mode"))
                ui.click("Song")
                assertEquals(PlayerIntent.PlayQueueIndex(0), ui.intents.last())
                if (width <= height && width < 600) {
                    assertTrue(ui.presentation.isQueueVisible)
                    assertTrue(ui.hasLabel("Jump to current"))
                } else {
                    assertFalse(ui.presentation.isQueueVisible)
                    ui.click("Play queue")
                    assertFalse(ui.hasLabel("Jump to current"))
                }
                ui.capture("player-${width}x${height}-queue")
                ui.click("Close")
                assertFalse(ui.presentation.isQueueVisible)
                ui.capture("player-${width}x${height}")
                ui.click("Collapse player")
                assertEquals(false, ui.presentation.isExpanded)
            }
        }
    }

    @Test
    fun `portrait phone queue stays open across selections from both player entry points`() = onUiThread {
        for (mini in listOf(false, true)) {
            Fixture(360, 800, mini = mini).use { ui ->
                ui.click("Play queue")
                ui.click("Second track")
                assertEquals(PlayerIntent.PlayQueueIndex(1), ui.intents.last())
                assertTrue(ui.presentation.isQueueVisible)
                ui.click("Jump to current")
                ui.click("Song")
                assertEquals(PlayerIntent.PlayQueueIndex(0), ui.intents.last())
                assertTrue(ui.presentation.isQueueVisible)
                ui.click("Sequential playback")
                assertEquals(PlayerIntent.CycleMode, ui.intents.last())
                assertTrue(ui.presentation.isQueueVisible)
                ui.click("Close")
                assertFalse(ui.presentation.isQueueVisible)
                assertEquals(!mini, ui.presentation.isExpanded)
            }
        }
    }

    @Test
    fun `landscape clean mode hides playback controls and keeps the lyrics surface`() = onUiThread {
        Fixture(1280, 800).use { ui ->
            ui.click("Clean mode")
            assertFalse(ui.hasLabel("Collapse player"))
            assertFalse(ui.hasLabel("Next song"))
            assertTrue(ui.hasLabel("Test lyric"))
            ui.capture("landscape-clean")
        }
    }

    @Test
    fun `mini player expands and opens the owned queue`() = onUiThread {
        for ((width, height) in listOf(480 to 900, 900 to 480, 1280 to 800)) {
            Fixture(width, height, mini = true).use { ui ->
                ui.intents.clear()
                ui.click(if (ui.hasLabel("Test lyric")) "Test lyric" else "Song")
                assertTrue(ui.presentation.isExpanded)
                ui.click("Play queue")
                assertTrue(ui.presentation.isQueueVisible)
                ui.click("Close")
                ui.capture("mini-${width}x${height}")
            }
        }
    }

    private fun onUiThread(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait { try { block() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }

    private class Fixture(width: Int, height: Int, mini: Boolean = false) : AutoCloseable {
        private val layoutProfile = buildLayoutProfile(width.dp, height.dp)
        val intents = mutableListOf<PlayerIntent>()
        private val platform = PlatformDescriptor(
            ANDROID_PLATFORM_NAME,
            PlatformCapabilities(false, false, false, false, false),
        )
        private var state by mutableStateOf(PlayerState(
            snapshot = PlaybackSnapshot(
                queue = listOf(
                    Track("song", "local", "Song", mediaLocator = "", relativePath = ""),
                    Track("second", "local", "Second track", mediaLocator = "", relativePath = ""),
                ),
                currentIndex = 0,
                durationMs = 180_000L,
            ),
            lyrics = LyricsDocument(listOf(LyricsLine(0L, "Test lyric")), sourceId = "local", rawPayload = "Test lyric"),
            highlightedLineIndex = 0,
            lyricsTrackId = "song",
            lyricsVersion = "v1",
        ))
        private fun dispatch(intent: PlayerIntent) {
            intents += intent
            presentation.onPlaybackIntent(intent, keepQueueOpenOnSelection = layoutProfile.isPhonePortrait)
            when (intent) {
                is PlayerIntent.SetPlaybackSpeed -> state = state.copy(snapshot = state.snapshot.copy(playbackSpeed = intent.speed))
                is PlayerIntent.PlayQueueIndex -> state = state.copy(snapshot = state.snapshot.copy(currentIndex = intent.index))
                PlayerIntent.BeginLyricsShare -> state = state.copy(
                    lyricsShareSession = PlayerTaskSession(1, "song"), isLyricsShareInitializing = true,
                )
                PlayerIntent.EndLyricsShare -> state = state.copy(
                    lyricsShareSession = null, isLyricsShareInitializing = false,
                )
                else -> Unit
            }
        }
        val presentation = PlayerPresentation({ state }, ::dispatch).apply { if (!mini) expand() }
        private var frame = 0L
        private val scene = ImageComposeScene(width, height) {
            ProvideUiResourceLanguage("en") {
                CompositionLocalProvider(LocalPlayerPresentation provides presentation, LocalPlatformDescriptor provides platform) {
                    LynMusicTheme {
                      Box {
                        if (mini) {
                            MiniPlayerBarVisibility(
                                visible = true, state = state, onPlayerIntent = ::dispatch,
                                isFavorite = false, onToggleFavorite = {}, onOpenAddToPlaylist = {},
                                onOpenQueue = { presentation.showQueue(true) },
                                compact = minOf(width, height) < 600 || width <= height, mobile = minOf(width, height) < 600 || width <= height, mobilePortraitMiniPlayer = minOf(width, height) < 600 || width <= height,
                            )
                        } else PlayerDrawerHost(
                            visible = true,
                            platform = platform,
                            logger = NoopDiagnosticLogger,
                            state = state,
                            appDisplayScalePreset = AppDisplayScalePreset.Default,
                            showCompactPlayerLyrics = false,
                            playerArtworkStyle = PlayerArtworkStyle.VINYL,
                            showEqualizerEntry = false,
                            onOpenEqualizer = {},
                            lyricsShareThemeTokens = CLASSIC_APP_THEME_TOKENS,
                            lyricsShareTextPalette = AppThemeTextPalette.White,
                            onPlayerIntent = ::dispatch,
                            isFavorite = false,
                            onToggleFavorite = {},
                            onOpenAddToPlaylist = {},
                            onOpenQueue = { presentation.showQueue(true) },
                            onOpenLibraryNavigationTarget = {},
                        )
                        PlayerQueue(state, layoutProfile = layoutProfile, onPlayerIntent = ::dispatch)
                      }
                    }
                }
            }
        }

        init { render() }

        fun startPendingShare() {
            presentation.openShare()
            render()
        }

        private fun render() {
            repeat(24) {
                Snapshot.sendApplyNotifications()
                scene.render(++frame * 16_666_667L).close()
            }
        }

        private fun nodes(): List<SemanticsNode> {
            fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
            return scene.semanticsOwners.flatMap { walk(it.rootSemanticsNode) }
        }

        private fun SemanticsNode.matches(label: String): Boolean =
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

        fun hasLabel(label: String): Boolean = nodes().any { it.matches(label) }

        fun beginCasting() {
            state = state.copy(castState = state.castState.copy(status = CastSessionStatus.Connecting))
            render()
        }

        fun speedSelected(label: String): Boolean =
            nodes().last { it.matches(label) }.config[SemanticsProperties.Selected]

        fun selectSpeedAction(label: String) {
            val action = nodes().last { it.matches(label) }.config[SemanticsActions.OnClick].action
            assertTrue(action?.invoke() == true)
            render()
        }

        fun click(label: String) {
            val node = nodes().lastOrNull { it.matches(label) } ?: error("Missing mobile control: $label")
            scene.sendPointerEvent(PointerEventType.Press, node.boundsInRoot.center)
            scene.sendPointerEvent(PointerEventType.Release, node.boundsInRoot.center)
            render()
        }

        fun capture(name: String) {
            val file = File("build/reports/split-ui/$name.png")
            file.parentFile.mkdirs()
            scene.render(++frame * 16_666_667L).use { image ->
                image.encodeToData()!!.use { file.writeBytes(it.bytes) }
            }
        }

        override fun close() = scene.close()
    }
}

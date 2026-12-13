@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package top.iwesley.lyn.music.mobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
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
    fun toolbarAppearsOnlyOnPortraitPhonesAndKeepsUnavailableSlots() = onUiThread {
        val double = PlayerToolbarPreferences(PlayerToolbarMode.DOUBLE)
        Fixture(360, 800).use { assertFalse(it.hasLabel("Offline downloads")) }
        for ((width, height) in listOf(800 to 360, 800 to 1100, 1280 to 800)) {
            Fixture(width, height, toolbar = double).use { assertFalse(it.hasLabel("Offline downloads")) }
        }
        Fixture(360, 800, mini = true, toolbar = double).use { assertFalse(it.hasLabel("Offline downloads")) }
        Fixture(360, 800, toolbar = double).use { ui ->
            val labels = listOf("Offline downloads", "Add to playlist", "Playback speed", "Sleep timer", "Cast")
            val centers = labels.map(ui::center)
            ui.capture("player-toolbar-double")
            assertTrue(centers.first().y > ui.center("Next song").y)
            centers.forEachIndexed { index, button ->
                assertEquals(42f + index * 69f, button.x, 0.5f)
            }
            assertTrue(ui.disabled("Offline downloads"))
            ui.click("Playback speed")
            ui.performAction("1.5×")
            assertEquals(PlayerIntent.SetPlaybackSpeed(1.5f), ui.intents.last())
            assertTrue(ui.hasLabel("1.5×"))
            ui.beginCasting()
            assertTrue(ui.disabled("Playback speed"))
            assertEquals(centers, labels.map(ui::center))
            ui.click("More actions")
            assertTrue(ui.hasLabel("Lyrics style"))
            assertTrue(ui.hasLabel("Album"))
        }
    }

    @Test
    fun toolbarCentersPlayAndPauseWithoutSqueezingTheQueue() = onUiThread {
        for (width in listOf(320, 360, 393)) {
            for (mode in PlayerToolbarMode.entries) {
                Fixture(width, 800, toolbar = PlayerToolbarPreferences(mode)).use { ui ->
                    val center = width / 2f
                    assertEquals(center, ui.center("Play").x, 0.5f)
                    assertEquals((42f + center) / 2f, ui.center("Previous song").x, 0.5f)
                    assertEquals(width.toFloat(), ui.center("Previous song").x + ui.center("Next song").x, 1f)
                    assertEquals(width - 42f, ui.center("Play queue").x, 0.5f)
                    assertTrue(ui.controlWidth("Play queue") >= 32f)
                    if (mode == PlayerToolbarMode.DOUBLE) {
                        assertEquals(42f, ui.center("Offline downloads").x, 0.5f)
                        assertEquals(ui.center("Previous song").x, ui.center("Add to playlist").x, 1f)
                        assertEquals(center, ui.center("Playback speed").x, 0.5f)
                        assertEquals(ui.center("Next song").x, ui.center("Sleep timer").x, 1f)
                        assertEquals(ui.center("Play queue").x, ui.center("Cast").x, 1f)
                    }
                    ui.click("Play")
                    assertEquals(PlayerIntent.TogglePlayPause, ui.intents.last())
                    assertEquals(center, ui.center("Pause").x, 0.5f)
                    ui.click("Play queue")
                    assertTrue(ui.presentation.isQueueVisible)
                }
            }
        }
    }

    @Test
    fun toolbarDistributesOneToFiveActionsAndFitsLongSpeedAtLargeScale() = onUiThread {
        val options = listOf("Playback speed", "Cast", "Sleep timer", "Offline downloads", "Add to playlist")
        val actions = listOf(
            PlayerToolbarAction.SPEED, PlayerToolbarAction.CAST, PlayerToolbarAction.SLEEP_TIMER,
            PlayerToolbarAction.DOWNLOAD, PlayerToolbarAction.ADD_TO_PLAYLIST,
        )
        val large = Density(1.2f, 1.5f)
        val originalQueueWidth = Fixture(360, 800, density = large).use { ui ->
            ui.capture("player-toolbar-simple-scaled")
            assertEquals(180f, ui.center("Play").x, 0.5f)
            assertTrue(ui.controlWidth("Play queue") >= 38f)
            ui.controlWidth("Play queue")
        }
        for (count in 1..MAX_PLAYER_TOOLBAR_ACTIONS) {
            val toolbar = PlayerToolbarPreferences(PlayerToolbarMode.DOUBLE, actions.take(count))
            Fixture(360, 800, toolbar = toolbar, density = large).use { ui ->
                assertEquals(originalQueueWidth, ui.controlWidth("Play queue"))
                val centers = options.take(count).map(ui::center)
                assertEquals(180f, ui.center("Play").x, 0.5f)
                val middle = (centers[(count - 1) / 2].x + centers[count / 2].x) / 2f
                assertEquals(180f, middle, 0.5f)
                val cellWidth = (360 - 2 * 29f) / count
                centers.forEachIndexed { index, center ->
                    val expected = if (count == 5) {
                        val edge = 42f * large.density
                        edge + index * (360 - 2 * edge) / 4
                    } else {
                        29f + (index + 0.5f) * cellWidth
                    }
                    assertEquals(expected, center.x, 1f)
                }
                if (count == 5) {
                    ui.click("Playback speed")
                    ui.performAction("1.75×")
                    assertFalse(ui.overflows("1.75×"))
                    ui.capture("player-toolbar-scaled")
                }
            }
        }
    }

    @Test
    fun toolbarUsesCustomOrderAndFitsSmallScreens() = onUiThread {
        val actions = listOf(PlayerToolbarAction.EQUALIZER, PlayerToolbarAction.ALBUM, PlayerToolbarAction.LYRICS_STYLE)
        Fixture(320, 568, toolbar = PlayerToolbarPreferences(PlayerToolbarMode.DOUBLE, actions)).use { ui ->
            assertFalse(ui.hasLabel("Sleep timer"))
            ui.capture("player-toolbar-small")
            assertTrue(ui.disabled("Equalizer"))
            assertTrue(ui.disabled("Album"))
            assertTrue(ui.center("Equalizer").x < ui.center("Album").x)
            assertTrue(ui.center("Album").x < ui.center("Lyrics style").x)
            assertTrue(ui.center("Lyrics style").y <= 568f - 24f)
            ui.click("Lyrics style")
            assertTrue(ui.presentation.isLyricsStyleVisible)
        }
        assertEquals(148.dp, resolvePlayerInfoVinylSize(
            320.dp, 180.dp, compact = true, hasCompactLyrics = false, isPhonePortrait = true, hasShortcuts = true,
        ))
    }

    @Test
    fun toolbarReusesTrackActionsAndRefreshesDownloadStatus() = onUiThread {
        val shortcuts = listOf(
            PlayerToolbarAction.ARTIST, PlayerToolbarAction.ALBUM, PlayerToolbarAction.EQUALIZER,
            PlayerToolbarAction.ADD_TO_PLAYLIST, PlayerToolbarAction.DOWNLOAD,
        )
        val toolbar = PlayerToolbarPreferences(PlayerToolbarMode.DOUBLE, shortcuts)
        Fixture(360, 800, toolbar = toolbar, equalizer = true).use { ui ->
            ui.setRemoteTrack(OfflineDownloadStatus.Downloading)
            assertEquals("Downloading", ui.description("Offline downloads"))
            ui.click("Artist")
            assertTrue(ui.navigation is LibraryNavigationTarget.Artist)
            ui.click("Album")
            assertTrue(ui.navigation is LibraryNavigationTarget.Album)
            ui.click("Equalizer")
            assertTrue(ui.equalizerOpened)
            ui.click("Add to playlist")
            assertTrue(ui.playlistOpened)
            ui.setRemoteTrack(OfflineDownloadStatus.Completed)
            assertEquals("Available offline", ui.description("Offline downloads"))
            ui.click("Offline downloads")
            assertTrue(ui.hasLabel("Delete downloaded music"))
        }
    }

    @Test
    fun toolbarStaysAvailableOnLyricsAndOpensCastAndTimer() = onUiThread {
        val toolbar = PlayerToolbarPreferences(PlayerToolbarMode.DOUBLE,
            listOf(PlayerToolbarAction.CAST, PlayerToolbarAction.SLEEP_TIMER))
        Fixture(360, 800, toolbar = toolbar).use { ui ->
            ui.tap(Offset(180f, 280f))
            assertTrue(ui.hasLabel("Test lyric"))
            ui.click("Cast")
            assertTrue(PlayerIntent.BeginCastDiscovery in ui.intents)
            ui.click("Sleep timer")
            assertTrue(ui.hasLabel("Select stop time"))
        }
    }

    @Test
    fun toolbarDismissDiscardsDraft() = onUiThread {
        val toolbar = PlayerToolbarPreferences(PlayerToolbarMode.DOUBLE, listOf(PlayerToolbarAction.SPEED))
        Fixture(400, 900, settings = true, toolbar = toolbar).use { ui ->
            ui.click("Customize shortcuts")
            ui.performAction("Add Cast")
            ui.tap(Offset(24f, 20f))
            assertFalse(ui.hasLabel("Restore defaults"))
            ui.click("Customize shortcuts")
            assertTrue(ui.disabled("Remove Playback speed"))
            assertEquals(toolbar, ui.savedToolbar)
        }
    }

    @Test
    fun toolbarEditorEnforcesLimitsSavesOrderAndRestoresDefaults() = onUiThread {
        Fixture(400, 900, settings = true).use { ui ->
            assertFalse(ui.hasLabel("Customize shortcuts"))
            ui.click("Two rows")
            ui.click("Customize shortcuts")
            assertTrue(ui.disabled("Add Album"))
            ui.capture("player-toolbar-editor")
            ui.performAction("Remove Cast")
            ui.performAction("Add Album")
            ui.dragHandle("Album", -104f)
            assertEquals(PlayerToolbarPreferences.DEFAULT_ACTIONS, ui.savedToolbar.actions)
            ui.performAction("Done")
            assertEquals(listOf("download", "add_to_playlist", "album", "speed", "sleep_timer"),
                ui.savedToolbar.actions.map { it.id })
            ui.click("Single row")
            ui.click("Two rows")
            ui.click("Customize shortcuts")
            for (name in listOf("Offline downloads", "Album", "Sleep timer", "Playback speed")) {
                ui.performAction("Remove $name")
            }
            assertTrue(ui.disabled("Remove Add to playlist"))
            ui.performAction("Restore defaults")
            ui.performAction("Done")
            assertEquals(PlayerToolbarPreferences.DEFAULT_ACTIONS, ui.savedToolbar.actions)
        }
    }

    @Test
    fun playbackSpeedSelectsOnePresetAndDisappearsWhileCasting() = onUiThread {
        for ((width, height) in listOf(360 to 800, 800 to 1100, 1280 to 800)) {
            Fixture(width, height).use { ui ->
                val wide = width > height && height >= 600
                if (!wide) ui.click("More actions")
                assertTrue(ui.hasLabel("1×"))
                ui.performAction("Playback speed")
                assertTrue(ui.speedSelected("1×"))
                assertFalse(ui.speedSelected("1.25×"))
                ui.performAction("1.25×")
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

    private class Fixture(
        width: Int,
        height: Int,
        mini: Boolean = false,
        settings: Boolean = false,
        equalizer: Boolean = false,
        density: Density = Density(1f),
        toolbar: PlayerToolbarPreferences = PlayerToolbarPreferences(),
    ) : AutoCloseable {
        private val layoutProfile = buildLayoutProfile(width.dp, height.dp)
        var savedToolbar by mutableStateOf(toolbar)
        var playlistOpened = false
        var equalizerOpened = false
        var navigation: LibraryNavigationTarget? = null
        private var offlineState by mutableStateOf(OfflineDownloadUiState())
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
                PlayerIntent.TogglePlayPause -> state = state.copy(snapshot = state.snapshot.copy(isPlaying = !state.snapshot.isPlaying))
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
                CompositionLocalProvider(
                    LocalPlayerPresentation provides presentation,
                    LocalPlatformDescriptor provides platform,
                    LocalDensity provides density,
                    LocalOfflineDownloadUiState provides offlineState,
                ) {
                    LynMusicTheme {
                      Box {
                        if (settings) {
                            PlayerToolbarSettings(savedToolbar) { savedToolbar = it }
                        } else if (mini) {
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
                            playerToolbar = toolbar,
                            showEqualizerEntry = equalizer,
                            onOpenEqualizer = { equalizerOpened = true },
                            lyricsShareThemeTokens = CLASSIC_APP_THEME_TOKENS,
                            lyricsShareTextPalette = AppThemeTextPalette.White,
                            onPlayerIntent = ::dispatch,
                            isFavorite = false,
                            onToggleFavorite = {},
                            onOpenAddToPlaylist = { playlistOpened = true },
                            onOpenQueue = { presentation.showQueue(true) },
                            onOpenLibraryNavigationTarget = { navigation = it },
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

        fun center(label: String) = nodes().last { it.matches(label) }.boundsInRoot.center

        fun controlWidth(label: String) = nodes().last { it.matches(label) }.boundsInRoot.width

        fun overflows(label: String): Boolean {
            val node = nodes().last { it.matches(label) && it.config.contains(SemanticsActions.GetTextLayoutResult) }
            val results = mutableListOf<TextLayoutResult>()
            assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) == true)
            return results.single().hasVisualOverflow
        }

        fun disabled(label: String): Boolean =
            nodes().last { it.matches(label) }.config.contains(SemanticsProperties.Disabled)

        fun dragHandle(label: String, distance: Float) {
            val start = nodes().last { it.matches(label) && it.config.contains(SemanticsActions.CustomActions) }
                .boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, start, type = PointerType.Touch, timeMillis = frame * 16L)
            repeat(8) { step ->
                scene.sendPointerEvent(PointerEventType.Move, start + Offset(0f, distance * (step + 1) / 8),
                    type = PointerType.Touch, timeMillis = ++frame * 16L)
                Snapshot.sendApplyNotifications()
                scene.render(frame * 16_666_667L).close()
            }
            scene.sendPointerEvent(PointerEventType.Release, start + Offset(0f, distance),
                type = PointerType.Touch, timeMillis = ++frame * 16L)
            render()
        }

        fun description(label: String) = nodes().last { it.matches(label) }.config[SemanticsProperties.StateDescription]

        fun setRemoteTrack(status: OfflineDownloadStatus) {
            val track = Track(
                "song", "remote", "Song", artistName = "Singer", albumTitle = "Record",
                mediaLocator = buildWebDavLocator("remote", "song.mp3"), relativePath = "song.mp3",
            )
            state = state.copy(snapshot = state.snapshot.copy(queue = listOf(track)))
            offlineState = OfflineDownloadUiState(
                downloadsByTrackId = mapOf(track.id to OfflineDownload(track.id, "remote", track.mediaLocator, status = status)),
                onIntent = {},
            )
            render()
        }

        fun beginCasting() {
            state = state.copy(castState = state.castState.copy(status = CastSessionStatus.Connecting))
            render()
        }

        fun speedSelected(label: String): Boolean =
            nodes().last { it.matches(label) }.config[SemanticsProperties.Selected]

        fun performAction(label: String) {
            val action = nodes().last { it.matches(label) }.config[SemanticsActions.OnClick].action
            assertTrue(action?.invoke() == true)
            render()
        }

        fun click(label: String) {
            val node = nodes().lastOrNull { it.matches(label) } ?: error("Missing mobile control: $label")
            tap(node.boundsInRoot.center)
        }

        fun tap(point: Offset) {
            scene.sendPointerEvent(PointerEventType.Press, point)
            scene.sendPointerEvent(PointerEventType.Release, point)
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

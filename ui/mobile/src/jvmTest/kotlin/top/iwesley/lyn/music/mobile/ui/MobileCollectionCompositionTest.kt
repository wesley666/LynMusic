@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package top.iwesley.lyn.music.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.*
import kotlinx.coroutines.flow.emptyFlow
import top.iwesley.lyn.music.*
import top.iwesley.lyn.music.core.model.*
import top.iwesley.lyn.music.feature.favorites.*
import top.iwesley.lyn.music.feature.importing.*
import top.iwesley.lyn.music.feature.library.*
import top.iwesley.lyn.music.feature.my.MyState
import top.iwesley.lyn.music.feature.online.*
import top.iwesley.lyn.music.feature.player.PlayerIntent
import top.iwesley.lyn.music.feature.playlists.*
import top.iwesley.lyn.music.feature.settings.SettingsState
import top.iwesley.lyn.music.feature.tags.MusicTagsState
import top.iwesley.lyn.music.resources.ProvideUiResourceLanguage
import top.iwesley.lyn.music.ui.LynMusicTheme

class MobileCollectionCompositionTest {
    @Test
    fun `phone and tablet page menus navigate from library and favorites into details`() = onUiThread {
        for (width in listOf(480, 1280)) {
            for (tab in listOf(AppTab.Library, AppTab.Favorites)) {
                for (label in listOf("View artist", "View album")) Fixture(tab, width = width).use { ui ->
                    ui.click("More actions for First track")
                    ui.click(label)
                    val expected = if (label == "View artist") LibraryNavigationTarget.Artist(libraryArtistId("Fixture artist"), artistName = "Fixture artist")
                        else LibraryNavigationTarget.Album(libraryAlbumId("Fixture artist", "Fixture album"))
                    assertEquals(expected, ui.lastNavigationTarget)
                    assertEquals(tab, ui.selectedTab)
                    ui.assertVisible("Back")
                    assertTrue(ui.playerIntents.isEmpty())
                    assertTrue(ui.favoriteIntents.isEmpty())
                    ui.capture("navigation-$width-${tab.name}-${label.substringAfterLast(' ')}")
                }
            }
        }
    }

    @Test
    fun `library keeps playback order and album folder navigation`() = onUiThread {
        for (width in listOf(480, 1280)) Fixture(width = width).use { ui ->
            ui.click("Second track")
            ui.assertPlayback(listOf("one", "two"), 1)
            ui.click("Album")
            ui.click("Fixture album")
            ui.assertVisible("First track")
            ui.capture("library-album-$width")
            ui.click("Back")
            ui.click("Folder")
            ui.click("Fixture source")
            ui.click("Record")
            ui.click("Second track")
            ui.assertPlayback(listOf("one", "two"), 1)
            ui.click("Back")
            ui.assertVisible("Record")
        }
    }

    @Test
    fun `favorites routes playback and removal through shared intents`() = onUiThread {
        Fixture(AppTab.Favorites).use { ui ->
            ui.click("First track")
            ui.assertPlayback(listOf("one"), 0)
            ui.click("More actions for First track")
            ui.click("Remove from favorites")
            assertEquals("one", (ui.favoriteIntents.last() as FavoritesIntent.ToggleFavorite).track.id)
            ui.capture("favorites")
        }
    }

    @Test
    fun `playlist selection opens loaded detail and retains import dialog`() = onUiThread {
        Fixture(AppTab.Playlists).use { ui ->
            ui.click("Fixture playlist")
            assertEquals(PlaylistsIntent.SelectPlaylist("playlist"), ui.playlistIntents.last())
            ui.click("Second track")
            ui.assertPlayback(listOf("one", "two"), 1)
            ui.capture("playlist-detail")
            ui.click("More actions for Fixture playlist")
            ui.click("Import playlist")
            ui.assertVisible("Import playlist")
            ui.click("Close")
            ui.assertVisible("Second track")
        }
    }

    @Test
    fun `sources routes edit rescan and confirmed deletion independently`() = onUiThread {
        Fixture(AppTab.Sources).use { ui ->
            ui.click("Edit source")
            assertEquals(ImportIntent.OpenRemoteSourceEditor("source"), ui.importIntents.last())
            ui.click("Rescan source")
            assertEquals(ImportIntent.RescanSource("source"), ui.importIntents.last())
            ui.click("Delete source")
            assertTrue(ui.importIntents.none { it is ImportIntent.DeleteSource })
            ui.click("Cancel")
            assertTrue(ui.importIntents.none { it is ImportIntent.DeleteSource })
            ui.capture("sources")
            ui.click("Delete source")
            ui.click("Delete")
            assertEquals(ImportIntent.DeleteSource("source"), ui.importIntents.last())
        }
    }

    @Test
    fun `my phone portrait previews start the full queues and keep album navigation`() = onUiThread {
        val songs = (1..12).map {
            Track("id-$it", "source", "Song $it", artistName = "Artist $it",
                mediaLocator = "/$it.mp3", relativePath = "$it.mp3")
        }
        val state = MyState(
            isLoadingContent = false,
            dailyRecommendationTracks = songs.map { it.copy(title = "Pick ${it.id}") },
            recentTracks = songs.map { RecentTrack(it, 2, 1L) },
            recentAlbums = songs.map { RecentAlbum(Album(it.id, "Album ${it.id}", it.artistName), 2, 1L) },
        )
        Fixture(AppTab.My, width = 390, height = 1000, myState = state).use { ui ->
            ui.capture("my-phone")
            ui.assertVisible("All")
            ui.assertAbsent("Song 6")
            ui.click("Pick id-2")
            ui.assertPlayback(songs.map { it.id }, 1)
            ui.click("Song 5")
            ui.assertPlayback(songs.map { it.id }, 4)
            for ((section, expected) in listOf(
                "Daily recommendations" to "Play all",
                "Recently played songs" to "Song 6",
                "Recently played albums" to "Album id-6",
            )) {
                ui.clickAll(section)
                ui.assertVisible(expected)
                ui.click("Back")
            }
            ui.click("Album id-2")
            assertEquals(LibraryNavigationTarget.Album("id-2"), ui.lastNavigationTarget)
        }
    }

    @Test
    fun `my detail songs use the live queue and menu without changing playback`() = onUiThread {
        Fixture(AppTab.My, width = 390).use { ui ->
            val songs = ui.home.recentTracks.map { it.track }
            ui.updateMyState(ui.home.copy(dailyRecommendationTracks = songs))
            ui.clickAll("Daily recommendations")
            ui.capture("my-daily")
            ui.click("Play all")
            ui.assertPlayback(listOf("one", "two"), 0)
            ui.click("Second track")
            ui.assertPlayback(listOf("one", "two"), 1)
            ui.click("Back")
            ui.clickAll("Recently played songs")
            ui.updateMyState(ui.home.copy(recentTracks = ui.home.recentTracks.reversed()))
            ui.capture("my-recent")
            ui.click("First track")
            ui.assertPlayback(listOf("two", "one"), 1)
            ui.click("More actions for Second track")
            ui.click("View artist")
            ui.assertVisible("Back")
            ui.click("Back")
            ui.assertVisible("Recently played songs")
            assertEquals(3, ui.playerIntents.size)
        }
    }

    @Test
    fun `my album grid keeps its scroll and nested album across tab changes`() = onUiThread {
        val albums = (1..30).map { RecentAlbum(Album("$it", "Album $it", "Artist", 12), 3, 1L) }
        val state = MyState(isLoadingContent = false, recentAlbums = albums)
        Fixture(AppTab.My, width = 390, height = 810, myState = state).use { ui ->
            ui.clickAll("Recently played albums")
            ui.capture("my-albums")
            assertEquals(ui.top("Album 1"), ui.top("Album 2"))
            assertTrue(ui.left("Album 1") < ui.left("Album 2"))
            ui.scrollDown(530f)
            ui.assertAbsent("Album 1")
            val position = ui.top("Album 7")
            ui.click("Album 7")
            ui.switchTo(AppTab.Library)
            ui.assertAbsent("Back")
            ui.switchTo(AppTab.My)
            ui.assertVisible("First track")
            ui.click("Back")
            assertEquals(position, ui.top("Album 7"))
            ui.click("Back")
            ui.switchTo(AppTab.Favorites)
            ui.switchTo(AppTab.My)
            ui.assertAbsent("Back")
            ui.assertVisible("All")
        }
    }

    @Test
    fun `my daily loading and empty states disable play all until songs arrive`() = onUiThread {
        Fixture(AppTab.My, width = 320).use { ui ->
            val song = ui.home.recentTracks.first().track.copy(title = "Long title ".repeat(10))
            val loading = ui.home.copy(isGeneratingDailyRecommendation = true, dailyRecommendationTracks = listOf(song))
            ui.updateMyState(loading)
            ui.clickAll("Daily recommendations")
            ui.assertVisible("Generating daily recommendations")
            ui.click("Play all")
            ui.updateMyState(MyState(isLoadingContent = false))
            ui.assertVisible("No daily recommendations yet")
            ui.click("Play all")
            assertTrue(ui.playerIntents.isEmpty())
            ui.updateMyState(loading.copy(isGeneratingDailyRecommendation = false))
            ui.assertVisible("More actions for ${song.title}")
            ui.click("Play all")
            ui.assertPlayback(listOf(song.id), 0)
        }
    }

    @Test
    fun `switching tabs retains my player destination but cancels pending player expansion`() = onUiThread {
        Fixture(AppTab.My, width = 390).use { ui ->
            ui.clickAll("Recently played songs")
            ui.openAlbumFromPlayer()
            ui.switchTo(AppTab.Library)
            ui.switchTo(AppTab.My)
            ui.click("Back")
            ui.assertVisible("Recently played songs")
            ui.assertVisible("Back")
            assertEquals(0, ui.playerRestores)
        }
    }

    @Test
    fun `my landscape and tablet song lists keep their layout and navigation`() = onUiThread {
        for ((width, height) in listOf(800 to 390, 700 to 1000, 1280 to 800)) {
            Fixture(AppTab.My, width, height).use { ui ->
                ui.openMyPage(MyDetailPage.RecentTracks)
                ui.assertVisible("Second track")
                ui.assertAbsent("More actions for Second track")
                ui.switchTo(AppTab.Library)
                ui.switchTo(AppTab.My)
                ui.click("Back")
                ui.assertAbsent("Back")
                ui.assertVisible("View all >")
            }
        }
    }

    @Test
    fun `my phone recent song menu opens without starting playback`() = onUiThread {
        Fixture(AppTab.My, width = 360).use { ui ->
            ui.click("More actions for Second track")
            ui.assertVisible("View artist")
            ui.assertVisible("View album")
            ui.assertVisible("Add to playlist")
            ui.click("View album")
            ui.assertVisible("Back")
            assertEquals(AppTab.My, ui.selectedTab)
            assertTrue(ui.playerIntents.isEmpty())
        }
    }

    @Test
    fun `my recent albums follow new plays at the start and preserve a scrolled position`() = onUiThread {
        fun album(id: Int) = RecentAlbum(Album("$id", "Album $id"), 1, 1L)
        val albums = (1..7).map(::album)
        val state = MyState(isLoadingContent = false, recentAlbums = albums)
        Fixture(AppTab.My, width = 390, myState = state).use { ui ->
            val start = ui.left("Album 1")
            ui.updateMyState(state.copy(recentAlbums = listOf(album(8)) + albums))
            assertEquals(start, ui.left("Album 8"))

            ui.scrollAlbums(190f)
            val position = ui.left("Album 2")
            assertTrue(position > start)
            ui.updateMyState(state.copy(recentAlbums = listOf(album(9), album(8)) + albums))
            assertEquals(position, ui.left("Album 2"))
        }
    }

    @Test
    fun `my recent song menu stays with the selected song after reordering`() = onUiThread {
        Fixture(AppTab.My, width = 360).use { ui ->
            ui.click("More actions for Second track")
            ui.updateMyState(ui.home.copy(recentTracks = ui.home.recentTracks.reversed()))
            ui.click("Song information")
            ui.assertVisible("Record/two.mp3")
            assertTrue(ui.playerIntents.isEmpty())
        }
    }

    @Test
    fun `my tablet and landscape keep the original preview layout`() = onUiThread {
        for ((width, height) in listOf(600 to 1000, 800 to 390)) {
            Fixture(AppTab.My, width, height).use { ui ->
                ui.assertVisible("View all >")
                ui.assertAbsent("All")
                ui.assertAbsent("More actions for First track")
            }
        }
    }

    @Test
    fun `my recent album opens details without changing the entry tab`() = onUiThread {
        Fixture(AppTab.My, height = 1600).use { ui ->
            ui.click("Second track")
            ui.assertPlayback(listOf("one", "two"), 1)
            ui.capture("my")
            ui.click("Fixture album")
            assertEquals(LibraryNavigationTarget.Album(libraryAlbumId("Fixture artist", "Fixture album")), ui.lastNavigationTarget)
            assertEquals(AppTab.My, ui.selectedTab)
            ui.assertVisible("First track")
            ui.assertVisible("Back")
        }
    }

    private fun onUiThread(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait { try { block() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }

    private class Fixture(
        initialTab: AppTab = AppTab.Library,
        private val width: Int = 480,
        height: Int = 1000,
        myState: MyState? = null,
    ) : AutoCloseable {
        var selectedTab by mutableStateOf(initialTab)
        var lastNavigationTarget: LibraryNavigationTarget? = null
        private var navigationTarget by mutableStateOf<LibraryNavigationTarget?>(null)
        val playerIntents = mutableListOf<PlayerIntent>()
        val favoriteIntents = mutableListOf<FavoritesIntent>()
        val playlistIntents = mutableListOf<PlaylistsIntent>()
        val importIntents = mutableListOf<ImportIntent>()
        private val platform = PlatformDescriptor(ANDROID_PLATFORM_NAME, PlatformCapabilities(true, true, true, true, false))
        private val tracks = listOf("one" to "First track", "two" to "Second track").map { (id, title) ->
            Track(id = id, sourceId = "source", title = title, artistName = "Fixture artist",
                albumTitle = "Fixture album", durationMs = 180_000,
                mediaLocator = "/fixture/$id.mp3", relativePath = "Record/$id.mp3")
        }
        private val albums = deriveVisibleAlbums(tracks)
        var home by mutableStateOf(myState ?: MyState(isLoadingContent = false,
            recentTracks = tracks.map { RecentTrack(it, 1, 1L) },
            recentAlbums = albums.map { RecentAlbum(it, 1, 1L) }))
            private set
        private val artists = deriveVisibleArtists(tracks)
        private val library = LibraryState(isLoadingContent = false, tracks = tracks, filteredTracks = tracks,
            albums = albums, filteredAlbums = albums, artists = artists, filteredArtists = artists,
            visibleAlbumCount = 1, visibleArtistCount = 1, sourceLabelsById = mapOf("source" to "Fixture source"))
        private val playlist = PlaylistSummary("playlist", "Fixture playlist", trackCount = 2)
        private var playlists by mutableStateOf(PlaylistsState(isLoadingContent = false, playlists = listOf(playlist)))
        private lateinit var detailNavigation: MusicDetailNavigation
        var playerRestores = 0
            private set
        private val detailQueries = TestMusicDetailQueries(tracks = { tracks })
        private fun playlistIntent(intent: PlaylistsIntent) {
            playlistIntents += intent
            when (intent) {
                is PlaylistsIntent.SelectPlaylist -> playlists = playlists.copy(selectedPlaylistId = intent.playlistId,
                    selectedPlaylist = intent.playlistId?.let { PlaylistDetail(it, "Fixture playlist", tracks = tracks.map(::PlaylistTrackEntry)) })
                PlaylistsIntent.BackToList -> playlists = playlists.copy(selectedPlaylistId = null, selectedPlaylist = null)
                else -> Unit
            }
        }
        private var frame = 0L
        private val scene = ImageComposeScene(width, height) {
            ProvideUiResourceLanguage("en") {
                val details = rememberTabDetailNavigation(selectedTab, detailQueries) { playerRestores++ }
                detailNavigation = details
                BindPlaylistDetailNavigation(details, playlists, OnlinePlaylistsState(),
                    ImportState(capabilities = platform.capabilities), false, ::playlistIntent, {})
                CompositionLocalProvider(LocalMusicDetailNavigation provides details, LocalPlatformDescriptor provides platform) {
                    LynMusicTheme {
                        MobilePageContent(
                            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                            selectedTab = selectedTab,
                            onTabSelected = { detailNavigation.leaveTab(); selectedTab = it },
                            platform = platform,
                            myState = home,
                            libraryState = library,
                            onlineLibraryState = OnlineLibraryState(),
                            playlistsState = playlists,
                            onlinePlaylistsState = OnlinePlaylistsState(),
                            favoritesState = FavoritesState(isLoadingContent = false,
                                tracks = tracks.take(1), filteredTracks = tracks.take(1), favoriteTrackIds = setOf("one")),
                            onlineFavoritesState = OnlineFavoritesState(),
                            musicTagsState = MusicTagsState(), musicTagsEffects = emptyFlow(), onMusicTagsIntent = {},
                            importState = ImportState(capabilities = platform.capabilities, sources = listOf(
                                SourceWithStatus(ImportSource("source", ImportSourceType.WEBDAV, "Fixture source", "https://example.invalid/music"),
                                    ImportIndexState("source", 2)))),
                            settingsState = SettingsState(),
                            onMyIntent = {}, onLibraryIntent = {}, onOnlineLibraryIntent = {},
                            onPlaylistsIntent = ::playlistIntent,
                            onOnlinePlaylistsIntent = {}, onFavoritesIntent = { favoriteIntents += it },
                            onOnlineFavoritesIntent = {}, onImportIntent = { importIntents += it },
                            onPlayerIntent = { playerIntents += it }, onSettingsIntent = {},
                            onOpenBackgroundRunSettings = {},
                            libraryNavigationTarget = null,
                            onLibraryNavigationHandled = { navigationTarget = null },
                            onOpenLibraryNavigationTarget = {
                                lastNavigationTarget = it
                                detailNavigation.open(it)
                            },
                            compact = width < 1000,
                            mobileLibraryHub = width < 1000,
                            phoneLibraryNavigation = width < 1000,
                        )
                    }
                }
            }
        }
        init { render() }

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
        private fun matches(node: SemanticsNode, label: String) =
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

        fun assertVisible(label: String) {
            assertTrue(nodes().any { matches(it, label) }, "Missing: $label")
        }
        fun assertAbsent(label: String) {
            assertFalse(nodes().any { matches(it, label) }, "Unexpected: $label")
        }
        fun updateMyState(state: MyState) {
            home = state
            render()
        }
        fun left(label: String) = nodes().single { matches(it, label) }.boundsInRoot.left
        fun top(label: String) = nodes().single { matches(it, label) }.boundsInRoot.top
        fun switchTo(tab: AppTab) {
            detailNavigation.leaveTab()
            selectedTab = tab
            render()
        }
        fun openMyPage(page: MyDetailPage) {
            detailNavigation.openMyPage(page)
            render()
        }
        fun openAlbumFromPlayer() {
            detailNavigation.open(LibraryNavigationTarget.Album(albums.first().id), fromPlayer = true)
            render()
        }
        fun scrollDown(distance: Float) {
            val list = nodes().single { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
            assertTrue(list.config[SemanticsActions.ScrollBy].action!!.invoke(0f, distance))
            render()
        }
        fun scrollAlbums(distance: Float) {
            val row = nodes().single { it.config.contains(SemanticsProperties.HorizontalScrollAxisRange) }
            assertTrue(row.config[SemanticsActions.ScrollBy].action!!.invoke(distance, 0f))
            render()
        }
        fun clickAll(section: String) {
            val node = nodes().single { matches(it, "All") && it.config.getOrNull(SemanticsActions.OnClick)?.label == section }
            node.config[SemanticsActions.OnClick].action!!.invoke()
            render()
        }
        fun click(label: String) {
            val node = nodes().lastOrNull { matches(it, label) }
                ?: error("Missing: $label; labels=" + nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() })
            scene.sendPointerEvent(PointerEventType.Press, node.boundsInRoot.center)
            scene.sendPointerEvent(PointerEventType.Release, node.boundsInRoot.center)
            render()
        }
        fun assertPlayback(ids: List<String>, index: Int) {
            val intent = playerIntents.last() as PlayerIntent.PlayTracks
            assertEquals(ids, intent.tracks.map { it.id })
            assertEquals(index, intent.startIndex)
        }
        fun capture(name: String) {
            scene.sendPointerEvent(PointerEventType.Move, androidx.compose.ui.geometry.Offset.Zero)
            render()
            val file = File("build/reports/collection-ui/$name.png")
            file.parentFile.mkdirs()
            scene.render(++frame * 16_666_667L).use { image -> image.encodeToData()!!.use { file.writeBytes(it.bytes) } }
        }
        override fun close() = scene.close()
    }
}

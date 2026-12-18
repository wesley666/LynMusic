@file:OptIn(org.jetbrains.compose.resources.ExperimentalResourceApi::class)

package top.iwesley.lyn.music.mobile.ui

import android.app.Application
import android.os.IBinder
import android.os.Looper
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.assertIsSelected
import org.junit.Rule
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.ClassName
import org.robolectric.shadows.ShadowApplication
import top.iwesley.lyn.music.testing.startPredictiveBackGesture
import top.iwesley.lyn.music.testing.topBackCallback
import top.iwesley.lyn.music.feature.details.AlbumDetailData
import top.iwesley.lyn.music.feature.details.MusicDetailQueries
import top.iwesley.lyn.music.core.model.Album
import top.iwesley.lyn.music.core.model.AppTab
import top.iwesley.lyn.music.core.model.RecentAlbum
import top.iwesley.lyn.music.core.model.RecentTrack
import top.iwesley.lyn.music.feature.my.MyState
import top.iwesley.lyn.music.resources.ProvideUiResourceLanguage
import top.iwesley.lyn.music.ui.LynMusicTheme
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36], application = Application::class, shadows = [RecordingActivityClient::class])
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MusicDetailAndroidBackTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun myListRestoresScrollAndOnlyPopsOnCompletedBackGesture() {
        Fixture(AppTab.My).use { ui ->
            ui.navigation.openMyPage(MyDetailPage.DailyRecommendation)
            ui.frames()
            val page = ui.navigation.top
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(25)
            ui.frames()
            compose.onNodeWithText("Song 26").assertIsDisplayed()
            ui.recreate()
            assertEquals(page, ui.navigation.top)
            compose.onNodeWithText("Song 26").assertIsDisplayed()
            val gesture = assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_LEFT))
            gesture.moveBy(160f, 0f)
            gesture.cancel()
            ui.frames()
            assertEquals(page, ui.navigation.top)
            compose.onNodeWithText("Song 26").assertIsDisplayed()
            assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_RIGHT)).close()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            assertFalse(ui.activity.isFinishing)
        }
    }

    @Test fun myDetailsRestoreScrollWhenContentArrivesAfterRecreation() {
        for (page in MyDetailPage.entries) Fixture(AppTab.My).use { ui ->
            ui.navigation.openMyPage(page)
            ui.frames()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(25)
            ui.frames()
            val item = if (page == MyDetailPage.RecentAlbums) "Album 24" else "Song 26"
            compose.onNodeWithText(item).assertIsDisplayed()

            ui.recreate(loadingMy = true)
            compose.onNodeWithText(item).assertDoesNotExist()
            ui.myLoading.value = false
            ui.frames()
            compose.onNodeWithText(item).assertIsDisplayed()
        }
    }

    @Test fun folderStackAndScrollPositionRestoreAfterActivityRecreation() {
        Fixture().use { ui ->
            val tree = top.iwesley.lyn.music.deriveLibraryFolderTree(ui.folderLibrary.filteredTracks,
                ui.folderLibrary.sourceLabelsById)
            for (path in listOf("", "Parent", "Parent/Child")) ui.navigation.openFolder(
                tree.nodesByKey.getValue(top.iwesley.lyn.music.LibraryFolderKey("local", path)),
                top.iwesley.lyn.music.feature.library.LibrarySourceFilter.ALL)
            ui.frames()
            val original = ui.navigation.top
            compose.runOnIdle { ui.navigation.folderEntry(original).list.requestScrollToItem(23, 11) }
            ui.frames()
            assertEquals(23, ui.navigation.folderEntry(original).list.firstVisibleItemIndex)
            ui.recreate()
            assertEquals(original, ui.navigation.top)
            assertEquals(listOf(null, "", "Parent", "Parent/Child"),
                ui.navigation.backStack.map { (it as MusicDetailRoute).folderPath })
            assertEquals(23, ui.navigation.folderEntry(original).list.firstVisibleItemIndex)
            assertEquals(11, ui.navigation.folderEntry(original).list.firstVisibleItemScrollOffset)
            assertEquals(LibraryBrowserRootView.Folders, ui.navigation.libraryRootView)
            ui.navigation.requestBack(); ui.frames()
            assertEquals("Parent", ui.navigation.top.folderPath)
        }
    }
    @Test fun folderBackGesturesCancelAndPopOneDirectoryAtATimeOnBothEdges() {
        for (edge in listOf(BackEvent.EDGE_LEFT, BackEvent.EDGE_RIGHT)) Fixture().use { ui ->
            val tree = top.iwesley.lyn.music.deriveLibraryFolderTree(ui.folderLibrary.filteredTracks,
                ui.folderLibrary.sourceLabelsById)
            for (path in listOf("", "Parent", "Parent/Child")) ui.navigation.openFolder(
                tree.nodesByKey.getValue(top.iwesley.lyn.music.LibraryFolderKey("local", path)),
                top.iwesley.lyn.music.feature.library.LibrarySourceFilter.ALL)
            ui.frames()
            for (expectedParent in listOf("Parent", "", null)) {
                val original = ui.navigation.top
                val cancelled = assertNotNull(ui.activity.startPredictiveBackGesture(edge))
                cancelled.moveBy(if (edge == BackEvent.EDGE_LEFT) 160f else -160f, 0f)
                cancelled.cancel()
                ui.frames()
                assertEquals(original, ui.navigation.top)
                assertNotNull(ui.activity.startPredictiveBackGesture(edge)).close()
                ui.frames()
                assertEquals(expectedParent, ui.navigation.top.folderPath)
                assertFalse(ui.activity.isFinishing)
                assertEquals(0, RecordingActivityClient.backRequests)
            }
            assertFalse(ui.navigation.hasDetails)
        }
    }
    @Test fun playlistDetailUsesBothSystemBackEdgesWithoutFinishingTheActivity() {
        for (edge in listOf(BackEvent.EDGE_LEFT, BackEvent.EDGE_RIGHT)) Fixture().use { ui ->
            ui.navigation.openPlaylist(top.iwesley.lyn.music.core.model.PlaylistSummary("playlist", "Playlist"),
                null, top.iwesley.lyn.music.feature.library.LibrarySourceFilter.ALL)
            ui.frames()
            val original = ui.navigation.top
            val cancelled = assertNotNull(ui.activity.startPredictiveBackGesture(edge))
            cancelled.moveBy(if (edge == BackEvent.EDGE_LEFT) 160f else -160f, 0f)
            cancelled.cancel()
            ui.frames()
            assertEquals(original, ui.navigation.top)
            val completed = assertNotNull(ui.activity.startPredictiveBackGesture(edge))
            completed.close()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            assertFalse(ui.activity.isFinishing)
            assertEquals(0, RecordingActivityClient.backRequests)
        }
    }
    @Test fun lastDetailGestureDoesNotFinishActivity() {
        Fixture().use { ui ->
            ui.navigation.open(LibraryNavigationTarget.Album("album"))
            ui.frames()
            val gesture = assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_RIGHT))
            gesture.moveBy(-200f, 0f)
            ui.frames(2)
            assertTrue(ui.navigation.hasDetails)
            gesture.close()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            assertFalse(ui.activity.isFinishing)
            assertEquals(0, RecordingActivityClient.backRequests)
        }
    }

    @Test fun retiredGestureCompletionDoesNotFallThroughToActivity() {
        Fixture().use { ui ->
            ui.navigation.open(LibraryNavigationTarget.Album("album"))
            ui.frames()
            val callback = ui.animationCallback()
            val gesture = assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_RIGHT))
            gesture.moveBy(-200f, 0f)
            gesture.close()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            // A native gesture can retain the callback after its registration was removed.
            callback.onBackInvoked()
            ui.frames()
            assertFalse(ui.activity.isFinishing)
            assertEquals(0, RecordingActivityClient.backRequests)
        }
    }

    @Test fun rootStillAllowsTheNextSystemBack() {
        Fixture().use { ui ->
            ui.topCallback().onBackInvoked()
            assertEquals(1, RecordingActivityClient.backRequests)
        }
    }

    @Test fun bothEdgesCancelAndThenCompleteWithoutLeavingTheActivity() {
        for (edge in listOf(BackEvent.EDGE_LEFT, BackEvent.EDGE_RIGHT)) Fixture().use { ui ->
            ui.navigation.open(LibraryNavigationTarget.Album("album"))
            ui.frames()
            val original = ui.navigation.top
            val cancelled = assertNotNull(ui.activity.startPredictiveBackGesture(edge))
            cancelled.moveBy(if (edge == BackEvent.EDGE_LEFT) 160f else -160f, 0f)
            ui.frames(2)
            cancelled.cancel()
            ui.frames()
            assertEquals(original, ui.navigation.top)
            val completed = assertNotNull(ui.activity.startPredictiveBackGesture(edge))
            completed.close()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            assertFalse(ui.activity.isFinishing)
            assertEquals(0, RecordingActivityClient.backRequests)
            ui.topCallback().onBackInvoked()
            assertEquals(1, RecordingActivityClient.backRequests)
        }
    }

    @Test fun artistPagerKeepsItsTabWhenEitherSystemBackEdgeIsCancelled() {
        for (edge in listOf(BackEvent.EDGE_LEFT, BackEvent.EDGE_RIGHT)) Fixture().use { ui ->
            ui.navigation.open(LibraryNavigationTarget.Artist("artist", artistName = "Artist"))
            ui.frames()
            val route = ui.navigation.top
            compose.onNodeWithTag("artist-pager").performTouchInput { swipeLeft() }
            ui.frames()
            compose.onNodeWithTag("artist-tab-Albums").assertIsSelected()
            assertEquals(ArtistDetailTab.Albums, ui.navigation.entry(route).selectedArtistTab)
            val cancelled = assertNotNull(ui.activity.startPredictiveBackGesture(edge))
            cancelled.moveBy(if (edge == BackEvent.EDGE_LEFT) 160f else -160f, 0f)
            ui.frames(2)
            cancelled.cancel()
            ui.frames()
            assertEquals(route, ui.navigation.top)
            compose.onNodeWithTag("artist-tab-Albums").assertIsSelected()
            assertNotNull(ui.activity.startPredictiveBackGesture(edge)).close()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            assertFalse(ui.activity.isFinishing)
            assertEquals(0, RecordingActivityClient.backRequests)
        }
    }

    @Test fun nestedPopRetiresItsCallbackAndANewGestureCanPopTheLastDetail() {
        Fixture().use { ui ->
            ui.navigation.open(LibraryNavigationTarget.Album("album"))
            ui.navigation.open(LibraryNavigationTarget.Artist("artist"))
            ui.frames()
            val oldCallback = ui.animationCallback()
            assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_LEFT)).close()
            ui.frames()
            assertEquals("album", ui.navigation.top.kind)
            oldCallback.onBackInvoked()
            ui.frames()
            assertEquals("album", ui.navigation.top.kind)
            assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_RIGHT)).close()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            assertFalse(ui.activity.isFinishing)
            assertEquals(0, RecordingActivityClient.backRequests)
        }
    }

    @Test fun clearDuringGestureCannotFinishActivityOrPopANewDetail() {
        Fixture().use { ui ->
            ui.navigation.open(LibraryNavigationTarget.Album("old"))
            ui.frames()
            val callback = ui.animationCallback()
            val gesture = assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_LEFT))
            gesture.moveBy(160f, 0f)
            ui.frames(2)
            ui.navigation.clear()
            ui.navigation.open(LibraryNavigationTarget.Artist("new"))
            ui.frames()
            gesture.cancel()
            callback.onBackInvoked()
            callback.onBackProgressed(BackEvent(160f, 200f, 0.8f, BackEvent.EDGE_LEFT))
            callback.onBackCancelled()
            ui.frames()
            assertEquals("new", ui.navigation.top.entityId)
            assertFalse(ui.activity.isFinishing)
            assertEquals(0, RecordingActivityClient.backRequests)
        }
    }

    @Test fun ordinaryButtonBackWithoutPreviewStillWorks() {
        Fixture().use { ui ->
            ui.navigation.open(LibraryNavigationTarget.Album("album"))
            ui.frames()
            val old = ui.animationCallback()
            old.onBackInvoked()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            old.onBackInvoked()
            ui.frames()
            assertFalse(ui.activity.isFinishing)
            ui.topCallback().onBackInvoked()
            assertEquals(1, RecordingActivityClient.backRequests)
        }
    }

    @Test fun foregroundBackCallbackConsumesGestureBeforeDetails() {
        Fixture().use { ui ->
            ui.navigation.open(LibraryNavigationTarget.Album("album"))
            ui.frames()
            val route = ui.navigation.top
            var dismissals = 0
            val overlay = object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { dismissals++; isEnabled = false }
            }
            ui.activity.onBackPressedDispatcher.addCallback(overlay)
            assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_LEFT)).close()
            ui.frames()
            assertEquals(1, dismissals)
            assertEquals(route, ui.navigation.top)
            overlay.remove()
            assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_LEFT)).close()
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            assertFalse(ui.activity.isFinishing)
        }
    }

    @Test fun tagsSystemBackRequestsTheEditorsExitInsteadOfPoppingItsRoute() {
        Fixture().use { ui ->
            ui.navigation.openMusicTags("track", "local")
            ui.frames()
            val route = ui.navigation.top
            assertNotNull(ui.activity.startPredictiveBackGesture(BackEvent.EDGE_LEFT)).close()
            ui.frames()
            assertEquals(1, ui.tagBackRequests)
            assertEquals(route, ui.navigation.top)
            assertFalse(ui.activity.isFinishing)
            // The editor pops only after its own discard confirmation completes.
            ui.navigation.pop(route.entryId)
            ui.frames()
            assertFalse(ui.navigation.hasDetails)
            assertEquals(0, RecordingActivityClient.backRequests)
        }
    }

    private inner class Fixture(private val tab: AppTab = AppTab.Library) : AutoCloseable {
        val folderLibrary = top.iwesley.lyn.music.feature.library.LibraryState(isLoadingContent = false,
            filteredTracks = (0 until 60).map { top.iwesley.lyn.music.core.model.Track("folder-song-$it", "local", "Song $it",
                mediaLocator = "", relativePath = "Parent/Child/${it.toString().padStart(3, '0')}.mp3") },
            sourceLabelsById = mapOf("local" to "Local"))
        val myLoading = mutableStateOf(false)
        private val myContent by lazy {
            MyState(
                isLoadingContent = false,
                dailyRecommendationTracks = folderLibrary.filteredTracks,
                recentTracks = folderLibrary.filteredTracks.map { RecentTrack(it, 1, 1L) },
                recentAlbums = List(60) { RecentAlbum(Album("album-$it", "Album $it"), 1, 1L) },
            )
        }
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        private val queries = TestMusicDetailQueries(album = { flowOf(AlbumDetailData("Album")) })
        val activity get() = controller.get()
        lateinit var navigation: MusicDetailNavigation
        var tagBackRequests = 0

        init {
            RecordingActivityClient.backRequests = 0
            org.jetbrains.compose.resources.setResourceReaderAndroidContext(RuntimeEnvironment.getApplication())
            ShadowApplication.setEnableOnBackInvokedCallback(true)
            controller.setup().visible().windowFocusChanged(true)
            setContent()
            frames()
        }

        private fun setContent() {
            activity.setContent {
                navigation = rememberTabDetailNavigation(tab, queries) {}
                CompositionLocalProvider(
                    LocalMusicDetailNavigation provides navigation,
                    LocalPlayerPresentation provides androidx.compose.runtime.remember { PlayerPresentation() },
                ) {
                    ProvideUiResourceLanguage("en") {
                        LynMusicTheme {
                            MusicDetailHost(onPlayerIntent = {}, myPage = { route ->
                                MyDetailContent(
                                    MyDetailPage.valueOf(route.entityId),
                                    if (myLoading.value) MyState() else myContent,
                                    onBack = { navigation.pop(route.entryId) },
                                    onPlayerIntent = {},
                                    onOpenAlbum = {},
                                )
                            }, musicTags = {
                                MusicDetailBackHandler(enabled = true) { tagBackRequests++ }
                                Text("Tags")
                            }, folder = { route ->
                                FolderDetailPage(route, navigation, folderLibrary,
                                    top.iwesley.lyn.music.feature.favorites.FavoritesState(),
                                    top.iwesley.lyn.music.feature.importing.ImportState(capabilities =
                                        top.iwesley.lyn.music.core.model.PlatformCapabilities(true, true, true, true, false)),
                                    {}, {}, showDuration = false)
                            }) { Text("Root") }
                        }
                    }
                }
            }
        }

        fun recreate(loadingMy: Boolean = false) {
            controller.recreate().visible().windowFocusChanged(true)
            myLoading.value = loadingMy
            setContent()
            frames()
        }

        fun frames(count: Int = 30) {
            compose.waitForIdle()
            repeat(count) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            }
            compose.waitForIdle()
        }

        fun topCallback(): OnBackInvokedCallback = activity.topBackCallback()

        fun animationCallback(): OnBackAnimationCallback = topCallback() as OnBackAnimationCallback

        override fun close() { controller.pause().stop().destroy() }
    }
}

@Implements(className = "android.app.ActivityClient", isInAndroidSdk = false)
class RecordingActivityClient {
    @Implementation
    fun onBackPressed(token: IBinder?, @ClassName("android.app.IRequestFinishCallback") callback: Any?) {
        backRequests++
    }

    companion object { var backRequests = 0 }
}

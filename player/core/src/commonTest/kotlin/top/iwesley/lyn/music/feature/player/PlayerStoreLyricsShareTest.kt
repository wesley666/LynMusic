package top.iwesley.lyn.music.feature.player

import top.iwesley.lyn.music.testing.UiResourceTest

import top.iwesley.lyn.music.resources.*

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import top.iwesley.lyn.music.testing.assertLocalizedEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import top.iwesley.lyn.music.core.model.DEFAULT_LYRICS_SHARE_FONT_KEY
import top.iwesley.lyn.music.core.model.LyricsDocument
import top.iwesley.lyn.music.core.model.LyricsLine
import top.iwesley.lyn.music.core.model.LyricsSearchApplyMode
import top.iwesley.lyn.music.core.model.LyricsSearchCandidate
import top.iwesley.lyn.music.core.model.LyricsShareCardModel
import top.iwesley.lyn.music.core.model.LyricsShareFontKind
import top.iwesley.lyn.music.core.model.LyricsShareFontLibraryPlatformService
import top.iwesley.lyn.music.core.model.LyricsShareFontOption
import top.iwesley.lyn.music.core.model.LyricsShareFontPreferencesStore
import top.iwesley.lyn.music.core.model.LyricsSharePlatformService
import top.iwesley.lyn.music.core.model.LyricsShareSaveResult
import top.iwesley.lyn.music.core.model.LyricsShareTemplate
import top.iwesley.lyn.music.core.model.PlaybackMode
import top.iwesley.lyn.music.core.model.PlaybackSnapshot
import top.iwesley.lyn.music.core.model.Track
import top.iwesley.lyn.music.core.model.AppLanguage
import top.iwesley.lyn.music.core.model.AppLanguageRuntime
import top.iwesley.lyn.music.core.model.resolveUiText
import top.iwesley.lyn.music.core.model.uiText
import top.iwesley.lyn.music.core.model.WorkflowSongCandidate
import top.iwesley.lyn.music.core.model.trackArtworkCacheKey
import top.iwesley.lyn.music.data.repository.AppliedLyricsResult
import top.iwesley.lyn.music.data.repository.LyricsRepository
import top.iwesley.lyn.music.data.repository.PlaybackHydrationResult
import top.iwesley.lyn.music.data.repository.PlaybackRepository
import top.iwesley.lyn.music.data.repository.ResolvedLyricsResult

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerStoreLyricsShareTest : UiResourceTest() {
    @Test
    fun `share only accepts selections after its imported font and default selection are ready`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val fontReady = CompletableDeferred<Result<String?>>()
            val service = FakeLyricsSharePlatformService()
            val store = delayedFontShareStore(scope, service, resolvePath = { fontReady.await() })
            advanceUntilIdle()
            store.dispatch(PlayerIntent.BeginLyricsShare)
            runCurrent()
            assertTrue(store.state.value.lyricsShareSession != null)
            assertTrue(store.state.value.isLyricsShareInitializing)

            // A stale callback cannot edit or export the session while initialization owns its defaults.
            val template = store.state.value.selectedLyricsShareTemplate
            store.dispatch(PlayerIntent.ToggleLyricsLineSelection(2))
            store.dispatch(PlayerIntent.ClearLyricsSelection)
            store.dispatch(PlayerIntent.LyricsShareTemplateChanged(LyricsShareTemplate.ARTWORK_TINT))
            store.dispatch(PlayerIntent.CopyLyricsShareText)
            store.dispatch(PlayerIntent.CopyLyricsShareImage)
            store.dispatch(PlayerIntent.SaveLyricsShareImage)
            store.dispatch(PlayerIntent.RequestLyricsShareFonts)
            runCurrent()
            assertTrue(store.state.value.selectedLyricsLineIndices.isEmpty())
            assertEquals(template, store.state.value.selectedLyricsShareTemplate)
            assertEquals(0, service.buildPreviewCalls)
            assertEquals(0, service.copyTextCalls)
            assertEquals(0, service.copyImageCalls)
            assertEquals(0, service.saveImageCalls)
            assertEquals(0, service.listAvailableFontFamiliesCalls)

            fontReady.complete(Result.success("/tmp/abcdef123456__Font.ttf"))
            advanceUntilIdle()
            assertFalse(store.state.value.isLyricsShareInitializing)
            assertEquals(setOf(0), store.state.value.selectedLyricsLineIndices)
            assertTrue(store.state.value.hasFreshSharePreview)

            store.dispatch(PlayerIntent.ClearLyricsSelection)
            store.dispatch(PlayerIntent.ToggleLyricsLineSelection(2))
            advanceUntilIdle()
            assertEquals(setOf(2), store.state.value.selectedLyricsLineIndices)
            assertEquals(listOf("第三句"), service.lastPreviewModel?.lyricsLines)
            assertTrue(store.state.value.hasFreshSharePreview)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `closing share during font initialization rejects late state and preference writes`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val fontReady = CompletableDeferred<Result<String?>>()
            val preferences = FakeLyricsShareFontPreferencesStore("imported:abcdef123456")
            val service = FakeLyricsSharePlatformService()
            val store = delayedFontShareStore(scope, service, preferences) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { fontReady.await() }
            }
            advanceUntilIdle()
            store.dispatch(PlayerIntent.BeginLyricsShare)
            runCurrent()
            store.dispatch(PlayerIntent.EndLyricsShare)
            assertNull(store.state.value.lyricsShareSession)
            assertFalse(store.state.value.isLyricsShareInitializing)

            preferences.setSelectedLyricsShareFontKey("serif")
            fontReady.complete(Result.success(null))
            advanceUntilIdle()
            assertNull(store.state.value.lyricsShareSession)
            assertFalse(store.state.value.isLyricsShareInitializing)
            assertTrue(store.state.value.selectedLyricsLineIndices.isEmpty())
            assertEquals("serif", preferences.selectedLyricsShareFontKey.value)
            assertEquals(0, service.buildPreviewCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reopened share keeps its selection when the previous initialization finishes late`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val oldFontReady = CompletableDeferred<Result<String?>>()
            val preferences = FakeLyricsShareFontPreferencesStore("imported:abcdef123456")
            val service = FakeLyricsSharePlatformService()
            var requests = 0
            val store = delayedFontShareStore(scope, service, preferences) {
                if (++requests == 1) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { oldFontReady.await() }
                } else {
                    Result.success("/tmp/abcdef123456__Font.ttf")
                }
            }
            advanceUntilIdle()
            store.dispatch(PlayerIntent.BeginLyricsShare)
            runCurrent()
            val previous = store.state.value.lyricsShareSession
            store.dispatch(PlayerIntent.EndLyricsShare)
            store.dispatch(PlayerIntent.BeginLyricsShare)
            runCurrent()
            val current = store.state.value.lyricsShareSession
            assertTrue(current != null && current != previous)
            assertFalse(store.state.value.isLyricsShareInitializing)
            store.dispatch(PlayerIntent.ClearLyricsSelection)
            store.dispatch(PlayerIntent.ToggleLyricsLineSelection(2))
            runCurrent()

            oldFontReady.complete(Result.success(null))
            advanceUntilIdle()
            assertEquals(current, store.state.value.lyricsShareSession)
            assertEquals(setOf(2), store.state.value.selectedLyricsLineIndices)
            assertEquals("imported:abcdef123456", preferences.selectedLyricsShareFontKey.value)
            assertEquals(listOf("第三句"), service.lastPreviewModel?.lyricsLines)
            assertTrue(store.state.value.hasFreshSharePreview)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `opening search while share initializes cancels the pending share`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val fontReady = CompletableDeferred<Result<String?>>()
            val store = delayedFontShareStore(scope) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { fontReady.await() }
            }
            advanceUntilIdle()
            store.dispatch(PlayerIntent.BeginLyricsShare)
            runCurrent()
            store.dispatch(PlayerIntent.BeginManualLyricsSearch)
            val searchSession = store.state.value.manualLyricsSearchSession
            assertTrue(searchSession != null)
            assertNull(store.state.value.lyricsShareSession)
            assertFalse(store.state.value.isLyricsShareInitializing)

            fontReady.complete(Result.success("/tmp/abcdef123456__Font.ttf"))
            advanceUntilIdle()
            assertEquals(searchSession, store.state.value.manualLyricsSearchSession)
            assertNull(store.state.value.lyricsShareSession)
        } finally {
            scope.cancel()
        }
    }

    private fun delayedFontShareStore(
        scope: CoroutineScope,
        service: FakeLyricsSharePlatformService = FakeLyricsSharePlatformService(),
        preferences: FakeLyricsShareFontPreferencesStore = FakeLyricsShareFontPreferencesStore("imported:abcdef123456"),
        resolvePath: suspend (String) -> Result<String?>,
    ): PlayerStore {
        val track = sampleTrack("song", "Song")
        return PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(queue = listOf(track), currentIndex = 0, positionMs = 1_500L),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = service,
            lyricsShareFontLibraryPlatformService = FakeLyricsShareFontLibraryPlatformService(resolvePath = resolvePath),
            lyricsShareFontPreferencesStore = preferences,
        )
    }

    @Test
    fun `closing and reopening share rejects a previous sessions late preview`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val delayed = CompletableDeferred<Result<ByteArray>>()
        val service = FakeLyricsSharePlatformService(previewResults = ArrayDeque(listOf(
            PreviewResponse.NonCooperative(delayed),
            PreviewResponse.Immediate(Result.success(byteArrayOf(7, 8, 9))),
        )))
        val track = sampleTrack("song", "Song")
        val store = PlayerStore(FakeLyricsSharePlaybackRepository(PlaybackSnapshot(queue = listOf(track), currentIndex = 0, positionMs = 1_500L)),
            FakeLyricsShareRepository(syncedLyrics()), scope, lyricsSharePlatformService = service)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        val previous = store.state.value.lyricsShareSession
        runCurrent()
        assertTrue(store.state.value.isShareRendering)
        store.dispatch(PlayerIntent.EndLyricsShare)
        assertNull(store.state.value.lyricsShareSession)
        assertFalse(store.state.value.isShareRendering)
        store.dispatch(PlayerIntent.BeginLyricsShare)
        runCurrent()
        assertTrue(previous != store.state.value.lyricsShareSession)
        delayed.complete(Result.success(byteArrayOf(1, 2, 3)))
        advanceUntilIdle()
        assertLocalizedEquals(listOf<Byte>(7, 8, 9), store.state.value.sharePreviewBytes?.toList())
        assertTrue(store.state.value.hasFreshSharePreview)
        scope.cancel()
    }

    @Test
    fun builtinFontLanguageChangesBeforeLazyLoadKeepSelectionAndPreviewRequests() = runTest {
        val previousLanguage = AppLanguageRuntime.appLanguage.value
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val track = sampleTrack("track-1", "用户歌曲")
            val snapshot = PlaybackSnapshot(queue = listOf(track), currentIndex = 0, positionMs = 1_500L)
            val playback = FakeLyricsSharePlaybackRepository(snapshot)
            val preferences = FakeLyricsShareFontPreferencesStore("sans-serif")
            val service = FakeLyricsSharePlatformService()
            val store = PlayerStore(
                playbackRepository = playback, lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
                storeScope = scope, lyricsSharePlatformService = service, lyricsShareFontPreferencesStore = preferences,
            )
            advanceUntilIdle()
            store.dispatch(PlayerIntent.BeginLyricsShare)
            advanceUntilIdle()
            val state = store.state.value
            assertTrue(state.availableLyricsShareFonts.isEmpty())
            assertEquals("sans-serif", state.selectedLyricsShareFontKey)
            assertEquals(1, service.buildPreviewCalls)
            listOf(AppLanguage.English, AppLanguage.SimplifiedChinese, AppLanguage.TraditionalChinese, AppLanguage.English)
                .forEach { language ->
                    AppLanguageRuntime.update(language)
                    advanceUntilIdle()
                    assertEquals(state, store.state.value)
                    assertEquals(snapshot, playback.snapshot.value)
                    assertEquals("sans-serif", preferences.selectedLyricsShareFontKey.value)
                    assertEquals(0, service.listAvailableFontFamiliesCalls)
                    assertEquals(1, service.buildPreviewCalls)
                }
        } finally {
            AppLanguageRuntime.update(previousLanguage)
            scope.cancel()
        }
    }

    @Test
    fun normalizedFontDescriptorsFollowLanguageWithoutReloadingOrChangingShareState() = runTest {
        val previousLanguage = AppLanguageRuntime.appLanguage.value
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val track = sampleTrack("track-1", "第一首")
            val snapshot = PlaybackSnapshot(queue = listOf(track), currentIndex = 0, positionMs = 1_500L)
            val playback = FakeLyricsSharePlaybackRepository(snapshot)
            val preferences = FakeLyricsShareFontPreferencesStore()
            val serif = LyricsShareFontOption(
                fontKey = " serif ", displayName = "", previewText = "你好 Hello", isPrioritized = true,
                displayNameText = uiText(Res.string.font_serif),
            )
            val imported = LyricsShareFontOption(
                fontKey = " imported:abc123 ", displayName = " 用户字体 ", previewText = "",
                kind = LyricsShareFontKind.IMPORTED, fontFilePath = " /tmp/用户字体.ttf ",
            )
            val service = FakeLyricsSharePlatformService(fontListResult = Result.success(listOf(
                serif, imported, serif.copy(fontKey = "SERIF"), serif.copy(fontKey = " "),
            )))
            val store = PlayerStore(
                playbackRepository = playback, lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
                storeScope = scope, lyricsSharePlatformService = service, lyricsShareFontPreferencesStore = preferences,
            )
            advanceUntilIdle()
            store.dispatch(PlayerIntent.BeginLyricsShare)
            advanceUntilIdle()
            store.dispatch(PlayerIntent.RequestLyricsShareFonts)
            advanceUntilIdle()
            val state = store.state.value
            val fonts = state.availableLyricsShareFonts
            assertEquals(listOf("serif", "imported:abc123"), fonts.map { it.fontKey })
            assertEquals(serif.displayNameText, fonts.first().displayNameText)
            assertTrue(fonts.first().isPrioritized)
            assertEquals("你好 Hello", fonts.first().previewText)
            assertEquals("用户字体", fonts.last().displayName)
            assertEquals("/tmp/用户字体.ttf", fonts.last().fontFilePath)
            assertEquals("serif", state.selectedLyricsShareFontKey)
            val selectedPreference = preferences.selectedLyricsShareFontKey.value
            val previewCount = service.buildPreviewCalls
            listOf(
                AppLanguage.English to "Serif", AppLanguage.SimplifiedChinese to "衬线",
                AppLanguage.TraditionalChinese to "襯線", AppLanguage.English to "Serif",
            ).forEach { (language, name) ->
                AppLanguageRuntime.update(language)
                advanceUntilIdle()
                assertEquals(name, resolveUiText(requireNotNull(fonts.first().displayNameText), AppLanguageRuntime.effectiveLanguage.value))
                assertEquals(state, store.state.value)
                assertEquals(snapshot, playback.snapshot.value)
                assertEquals(selectedPreference, preferences.selectedLyricsShareFontKey.value)
                assertEquals(1, service.listAvailableFontFamiliesCalls)
                assertEquals(previewCount, service.buildPreviewCalls)
            }
        } finally {
            AppLanguageRuntime.update(previousLanguage)
            scope.cancel()
        }
    }

    @Test
    fun `open lyrics share preselects highlighted line and builds preview`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val lyrics = syncedLyrics()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeLyricsSharePlaybackRepository(
            PlaybackSnapshot(
                queue = listOf(track),
                currentIndex = 0,
                mode = PlaybackMode.ORDER,
                positionMs = 1_500L,
            ),
        )
        val shareService = FakeLyricsSharePlatformService()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = FakeLyricsShareRepository(lyrics),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()

        val state = store.state.value
        assertTrue((state.lyricsShareSession != null))
        assertFalse(state.supportsLyricsShareFontSelection)
        assertLocalizedEquals(setOf(0), state.selectedLyricsLineIndices)
        assertLocalizedEquals(listOf("第一句"), state.shareCardModel?.lyricsLines)
        assertLocalizedEquals(trackArtworkCacheKey(track), state.shareCardModel?.artworkCacheKey)
        assertLocalizedEquals(trackArtworkCacheKey(track), shareService.lastPreviewModel?.artworkCacheKey)
        assertLocalizedEquals(1, shareService.buildPreviewCalls)
        assertLocalizedEquals(FakeLyricsSharePlatformService.previewBytes.toList(), state.sharePreviewBytes?.toList())
        assertLocalizedEquals(setOf(0), state.sharePreviewSelection)
        assertTrue(state.hasFreshSharePreview)
        scope.cancel()
    }

    @Test
    fun `open lyrics share skips structure tag and preselects next visible line`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService()
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(structuredTagLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()

        val state = store.state.value
        assertLocalizedEquals(setOf(1), state.selectedLyricsLineIndices)
        assertLocalizedEquals(listOf("第一句"), state.shareCardModel?.lyricsLines)
        assertLocalizedEquals(1, shareService.buildPreviewCalls)
        scope.cancel()
    }

    @Test
    fun `toggling structure tag line is ignored for lyrics share selection`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService()
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(structuredTagLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.ToggleLyricsLineSelection(0))
        advanceUntilIdle()

        val state = store.state.value
        assertLocalizedEquals(setOf(1), state.selectedLyricsLineIndices)
        assertLocalizedEquals(listOf("第一句"), state.shareCardModel?.lyricsLines)
        assertLocalizedEquals(1, shareService.buildPreviewCalls)
        scope.cancel()
    }

    @Test
    fun `toggling lyrics selection rebuilds preview`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val lyrics = syncedLyrics()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService()
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(lyrics),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.ToggleLyricsLineSelection(1))
        advanceUntilIdle()

        assertLocalizedEquals(setOf(0, 1), store.state.value.selectedLyricsLineIndices)
        assertLocalizedEquals(listOf("第一句", "第二句"), store.state.value.shareCardModel?.lyricsLines)
        assertLocalizedEquals(2, shareService.buildPreviewCalls)
        assertLocalizedEquals(setOf(0, 1), store.state.value.sharePreviewSelection)
        assertTrue(store.state.value.hasFreshSharePreview)
        scope.cancel()
    }

    @Test
    fun `toggling lyrics selection keeps previous preview visible while next preview renders`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val lyrics = syncedLyrics()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val delayedPreview = CompletableDeferred<Result<ByteArray>>()
        val shareService = FakeLyricsSharePlatformService(
            previewResults = ArrayDeque(
                listOf(
                    PreviewResponse.Immediate(Result.success(FakeLyricsSharePlatformService.previewBytes)),
                    PreviewResponse.Deferred(delayedPreview),
                ),
            ),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(lyrics),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()

        val previousPreview = store.state.value.sharePreviewBytes
        store.dispatch(PlayerIntent.ToggleLyricsLineSelection(1))
        runCurrent()

        assertTrue(store.state.value.isShareRendering)
        assertLocalizedEquals(previousPreview?.toList(), store.state.value.sharePreviewBytes?.toList())
        assertLocalizedEquals(setOf(0), store.state.value.sharePreviewSelection)
        assertFalse(store.state.value.hasFreshSharePreview)

        delayedPreview.complete(Result.success(byteArrayOf(0x09, 0x08, 0x07, 0x06)))
        advanceUntilIdle()

        assertLocalizedEquals(setOf(0, 1), store.state.value.sharePreviewSelection)
        assertLocalizedEquals(byteArrayOf(0x09, 0x08, 0x07, 0x06).toList(), store.state.value.sharePreviewBytes?.toList())
        assertTrue(store.state.value.hasFreshSharePreview)
        scope.cancel()
    }

    @Test
    fun `switching lyrics share template rebuilds preview with selected template`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService(
            previewResults = ArrayDeque(
                listOf(
                    PreviewResponse.Immediate(Result.success(FakeLyricsSharePlatformService.previewBytes)),
                    PreviewResponse.Immediate(Result.success(byteArrayOf(0x05, 0x06, 0x07))),
                ),
            ),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.LyricsShareTemplateChanged(LyricsShareTemplate.ARTWORK_TINT))
        advanceUntilIdle()

        val state = store.state.value
        assertLocalizedEquals(LyricsShareTemplate.ARTWORK_TINT, state.selectedLyricsShareTemplate)
        assertLocalizedEquals(LyricsShareTemplate.ARTWORK_TINT, state.sharePreviewTemplate)
        assertLocalizedEquals(LyricsShareTemplate.ARTWORK_TINT, shareService.lastPreviewModel?.template)
        assertLocalizedEquals(byteArrayOf(0x05, 0x06, 0x07).toList(), state.sharePreviewBytes?.toList())
        assertTrue(state.hasFreshSharePreview)
        assertLocalizedEquals(2, shareService.buildPreviewCalls)
        scope.cancel()
    }

    @Test
    fun `open lyrics share keeps font list unloaded until explicitly requested`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val fontPreferencesStore = FakeLyricsShareFontPreferencesStore()
        val shareService = FakeLyricsSharePlatformService(
            fontListResult = Result.success(
                listOf(
                    LyricsShareFontOption(
                        fontKey = "imported:abc123",
                        displayName = "Imported Font",
                        previewText = "你好 Hello",
                        kind = LyricsShareFontKind.IMPORTED,
                        fontFilePath = "/tmp/abc123__Imported Font.ttf",
                    ),
                    LyricsShareFontOption(fontKey = "PingFang SC", displayName = "PingFang SC", previewText = "你好"),
                    LyricsShareFontOption(fontKey = "Serif", displayName = "Serif", previewText = "Hello"),
                    LyricsShareFontOption(fontKey = "pingfang sc", displayName = "pingfang sc", previewText = "不同预览"),
                    LyricsShareFontOption(fontKey = "Arial", displayName = "Arial", previewText = "Hello"),
                ),
            ),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = fontPreferencesStore,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()

        val state = store.state.value
        assertTrue(state.supportsLyricsShareFontSelection)
        assertTrue(state.availableLyricsShareFonts.isEmpty())
        assertNull(state.lyricsShareFontsError)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, state.selectedLyricsShareFontKey)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, state.shareCardModel?.fontKey)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, shareService.lastPreviewModel?.fontKey)
        assertLocalizedEquals(0, shareService.listAvailableFontFamiliesCalls)
        assertLocalizedEquals(1, shareService.buildPreviewCalls)
        scope.cancel()
    }

    @Test
    fun `open lyrics share resolves imported font display name without loading full font list`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val importedFontKey = "imported:abcdef123456"
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val fontPreferencesStore = FakeLyricsShareFontPreferencesStore(importedFontKey)
        val shareService = FakeLyricsSharePlatformService()
        val fontLibrary = FakeLyricsShareFontLibraryPlatformService(
            resolvedPaths = mapOf(importedFontKey to "/tmp/abcdef123456__霞鹜文楷.ttf"),
            listResult = Result.success(
                listOf(
                    LyricsShareFontOption(
                        fontKey = importedFontKey,
                        displayName = "霞鹜文楷",
                        kind = LyricsShareFontKind.IMPORTED,
                    ),
                ),
            ),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontLibraryPlatformService = fontLibrary,
            lyricsShareFontPreferencesStore = fontPreferencesStore,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()

        val state = store.state.value
        assertLocalizedEquals(importedFontKey, state.selectedLyricsShareFontKey)
        assertLocalizedEquals("霞鹜文楷", state.selectedLyricsShareFontDisplayName)
        assertLocalizedEquals("/tmp/abcdef123456__霞鹜文楷.ttf", state.selectedLyricsShareFontFilePath)
        assertLocalizedEquals(importedFontKey, state.shareCardModel?.fontKey)
        assertLocalizedEquals(importedFontKey, shareService.lastPreviewModel?.fontKey)
        assertLocalizedEquals(importedFontKey, fontPreferencesStore.selectedLyricsShareFontKey.value)
        assertLocalizedEquals(0, shareService.listAvailableFontFamiliesCalls)
        assertLocalizedEquals(1, fontLibrary.resolveImportedFontPathCalls)
        assertLocalizedEquals(1, fontLibrary.listImportedFontsCalls)
        scope.cancel()
    }

    @Test
    fun `open lyrics share clears missing imported font and falls back to default font`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val importedFontKey = "imported:missing123456"
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val fontPreferencesStore = FakeLyricsShareFontPreferencesStore(importedFontKey)
        val shareService = FakeLyricsSharePlatformService()
        val fontLibrary = FakeLyricsShareFontLibraryPlatformService()
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontLibraryPlatformService = fontLibrary,
            lyricsShareFontPreferencesStore = fontPreferencesStore,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()

        val state = store.state.value
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, state.selectedLyricsShareFontKey)
        assertNull(state.selectedLyricsShareFontDisplayName)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, state.shareCardModel?.fontKey)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, shareService.lastPreviewModel?.fontKey)
        assertNull(fontPreferencesStore.selectedLyricsShareFontKey.value)
        assertLocalizedEquals(0, shareService.listAvailableFontFamiliesCalls)
        assertLocalizedEquals(1, fontLibrary.resolveImportedFontPathCalls)
        assertLocalizedEquals(0, fontLibrary.listImportedFontsCalls)
        scope.cancel()
    }

    @Test
    fun `open lyrics share falls back to imported font file name when imported font list fails`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val importedFontKey = "imported:abcdef123456"
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val fontPreferencesStore = FakeLyricsShareFontPreferencesStore(importedFontKey)
        val shareService = FakeLyricsSharePlatformService()
        val fontLibrary = FakeLyricsShareFontLibraryPlatformService(
            resolvedPaths = mapOf(importedFontKey to "/tmp/abcdef123456__文件名.otf"),
            listResult = Result.failure(IllegalStateException("字体列表读取失败")),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontLibraryPlatformService = fontLibrary,
            lyricsShareFontPreferencesStore = fontPreferencesStore,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()

        val state = store.state.value
        assertLocalizedEquals(importedFontKey, state.selectedLyricsShareFontKey)
        assertLocalizedEquals("文件名", state.selectedLyricsShareFontDisplayName)
        assertLocalizedEquals(importedFontKey, state.shareCardModel?.fontKey)
        assertLocalizedEquals(importedFontKey, shareService.lastPreviewModel?.fontKey)
        assertLocalizedEquals(0, shareService.listAvailableFontFamiliesCalls)
        assertLocalizedEquals(1, fontLibrary.resolveImportedFontPathCalls)
        assertLocalizedEquals(1, fontLibrary.listImportedFontsCalls)
        scope.cancel()
    }

    @Test
    fun `request lyrics share fonts loads font list and applies default serif selection`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val fontPreferencesStore = FakeLyricsShareFontPreferencesStore()
        val shareService = FakeLyricsSharePlatformService(
            fontListResult = Result.success(
                listOf(
                    LyricsShareFontOption(
                        fontKey = "imported:abc123",
                        displayName = "Imported Font",
                        previewText = "你好 Hello",
                        kind = LyricsShareFontKind.IMPORTED,
                        fontFilePath = "/tmp/abc123__Imported Font.ttf",
                    ),
                    LyricsShareFontOption(fontKey = "PingFang SC", displayName = "PingFang SC", previewText = "你好"),
                    LyricsShareFontOption(fontKey = "Serif", displayName = "Serif", previewText = "Hello"),
                    LyricsShareFontOption(fontKey = "pingfang sc", displayName = "pingfang sc", previewText = "不同预览"),
                    LyricsShareFontOption(fontKey = "Arial", displayName = "Arial", previewText = "Hello"),
                ),
            ),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = fontPreferencesStore,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        val state = store.state.value
        assertLocalizedEquals(listOf("imported:abc123", "PingFang SC", "Serif", "Arial"), state.availableLyricsShareFonts.map { it.fontKey })
        assertLocalizedEquals(listOf("你好 Hello", "你好", "Hello", "Hello"), state.availableLyricsShareFonts.map { it.previewText })
        assertLocalizedEquals("/tmp/abc123__Imported Font.ttf", state.availableLyricsShareFonts.first().fontFilePath)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, state.selectedLyricsShareFontKey)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, state.shareCardModel?.fontKey)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, shareService.lastPreviewModel?.fontKey)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, fontPreferencesStore.selectedLyricsShareFontKey.value)
        assertLocalizedEquals(1, shareService.listAvailableFontFamiliesCalls)
        assertLocalizedEquals(1, shareService.buildPreviewCalls)
        scope.cancel()
    }

    @Test
    fun `request lyrics share fonts exposes loading state while lookup is in progress`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val delayedFonts = CompletableDeferred<Result<List<LyricsShareFontOption>>>()
        val shareService = FakeDeferredFontLookupLyricsSharePlatformService(delayedFonts)
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = FakeLyricsShareFontPreferencesStore(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        runCurrent()

        assertTrue(store.state.value.isLyricsShareFontsLoading)
        assertNull(store.state.value.lyricsShareFontsError)
        assertLocalizedEquals(1, shareService.listAvailableFontFamiliesCalls)

        delayedFonts.complete(
            Result.success(
                listOf(
                    LyricsShareFontOption(fontKey = "Serif", displayName = "Serif", previewText = "Hello"),
                    LyricsShareFontOption(fontKey = "PingFang SC", displayName = "PingFang SC", previewText = "你好"),
                ),
            ),
        )
        advanceUntilIdle()

        assertFalse(store.state.value.isLyricsShareFontsLoading)
        assertLocalizedEquals(listOf("Serif", "PingFang SC"), store.state.value.availableLyricsShareFonts.map { it.fontKey })
        scope.cancel()
    }

    @Test
    fun `changing lyrics share font rebuilds preview and persists selection`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val fontPreferencesStore = FakeLyricsShareFontPreferencesStore()
        val shareService = FakeLyricsSharePlatformService(
            fontListResult = Result.success(
                listOf(
                    LyricsShareFontOption("Serif", "Hello"),
                    LyricsShareFontOption("PingFang SC", "你好"),
                ),
            ),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = fontPreferencesStore,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.LyricsShareFontChanged("PingFang SC"))
        advanceUntilIdle()

        val state = store.state.value
        assertLocalizedEquals("PingFang SC", state.selectedLyricsShareFontKey)
        assertLocalizedEquals("PingFang SC", state.shareCardModel?.fontKey)
        assertLocalizedEquals("PingFang SC", state.sharePreviewFontKey)
        assertLocalizedEquals("PingFang SC", shareService.lastPreviewModel?.fontKey)
        assertLocalizedEquals("PingFang SC", fontPreferencesStore.selectedLyricsShareFontKey.value)
        assertLocalizedEquals(2, shareService.buildPreviewCalls)
        assertTrue(state.hasFreshSharePreview)
        scope.cancel()
    }

    @Test
    fun `invalid saved lyrics share font falls back to serif then first available`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())

        val serifPrefs = FakeLyricsShareFontPreferencesStore("Missing Font")
        val serifStore = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = FakeLyricsSharePlatformService(
                fontListResult = Result.success(
                    listOf(
                        LyricsShareFontOption(fontKey = "PingFang SC", displayName = "PingFang SC"),
                        LyricsShareFontOption(fontKey = "Serif", displayName = "Serif"),
                    ),
                ),
            ),
            lyricsShareFontPreferencesStore = serifPrefs,
        )

        advanceUntilIdle()
        serifStore.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        serifStore.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        assertLocalizedEquals("Serif", serifStore.state.value.selectedLyricsShareFontKey)
        assertLocalizedEquals("Serif", serifPrefs.selectedLyricsShareFontKey.value)

        val firstAvailablePrefs = FakeLyricsShareFontPreferencesStore("Missing Font")
        val firstAvailableStore = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = FakeLyricsSharePlatformService(
                fontListResult = Result.success(
                    listOf(
                        LyricsShareFontOption(fontKey = "PingFang SC", displayName = "PingFang SC"),
                        LyricsShareFontOption(fontKey = "Arial", displayName = "Arial"),
                    ),
                ),
            ),
            lyricsShareFontPreferencesStore = firstAvailablePrefs,
        )

        advanceUntilIdle()
        firstAvailableStore.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        firstAvailableStore.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        assertLocalizedEquals("PingFang SC", firstAvailableStore.state.value.selectedLyricsShareFontKey)
        assertLocalizedEquals("PingFang SC", firstAvailablePrefs.selectedLyricsShareFontKey.value)
        scope.cancel()
    }

    @Test
    fun `invalidating lyrics share font cache reloads fonts on next request`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeReloadableLyricsSharePlatformService(
            initialFontListResult = Result.success(
                listOf(
                    LyricsShareFontOption(fontKey = "Serif", displayName = "Serif"),
                ),
            ),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = FakeLyricsShareFontPreferencesStore(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        assertLocalizedEquals(listOf("Serif"), store.state.value.availableLyricsShareFonts.map { it.fontKey })
        assertLocalizedEquals("Serif", store.state.value.selectedLyricsShareFontKey)
        assertLocalizedEquals("Serif", store.state.value.selectedLyricsShareFontDisplayName)

        shareService.fontListResult = Result.success(
            listOf(
                LyricsShareFontOption(fontKey = "Serif", displayName = "Serif"),
                LyricsShareFontOption(fontKey = "New Font", displayName = "New Font"),
            ),
        )
        store.dispatch(PlayerIntent.InvalidateLyricsShareFontCache)
        advanceUntilIdle()

        assertTrue(store.state.value.availableLyricsShareFonts.isEmpty())
        assertLocalizedEquals("Serif", store.state.value.selectedLyricsShareFontKey)
        assertLocalizedEquals("Serif", store.state.value.selectedLyricsShareFontDisplayName)

        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        assertLocalizedEquals(listOf("Serif", "New Font"), store.state.value.availableLyricsShareFonts.map { it.fontKey })
        assertLocalizedEquals(2, shareService.listAvailableFontFamiliesCalls)
        scope.cancel()
    }

    @Test
    fun `invalidating lyrics share font cache ignores stale in-flight font lookup result`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val delayedFonts = CompletableDeferred<Result<List<LyricsShareFontOption>>>()
        val shareService = FakeDeferredFontLookupLyricsSharePlatformService(delayedFonts)
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = FakeLyricsShareFontPreferencesStore(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        runCurrent()

        assertTrue(store.state.value.isLyricsShareFontsLoading)

        store.dispatch(PlayerIntent.InvalidateLyricsShareFontCache)
        runCurrent()

        assertTrue(store.state.value.availableLyricsShareFonts.isEmpty())
        assertFalse(store.state.value.isLyricsShareFontsLoading)

        delayedFonts.complete(
            Result.success(
                listOf(
                    LyricsShareFontOption(fontKey = "Stale Font", displayName = "Stale Font"),
                ),
            ),
        )
        advanceUntilIdle()

        assertTrue(store.state.value.availableLyricsShareFonts.isEmpty())
        assertFalse(store.state.value.isLyricsShareFontsLoading)
        assertLocalizedEquals(DEFAULT_LYRICS_SHARE_FONT_KEY, store.state.value.selectedLyricsShareFontKey)
        assertNull(store.state.value.selectedLyricsShareFontDisplayName)
        assertLocalizedEquals(1, shareService.listAvailableFontFamiliesCalls)
        scope.cancel()
    }

    @Test
    fun `empty font whitelist result keeps lyrics share available without showing fonts`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService(
            fontListResult = Result.success(emptyList()),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = FakeLyricsShareFontPreferencesStore(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        val state = store.state.value
        assertTrue(state.availableLyricsShareFonts.isEmpty())
        assertFalse(state.isLyricsShareFontsLoading)
        assertLocalizedEquals("读取系统字体失败", state.lyricsShareFontsError)
        assertNull(state.shareMessage)
        assertTrue(state.sharePreviewBytes?.isNotEmpty() == true)
        assertLocalizedEquals(1, shareService.listAvailableFontFamiliesCalls)
        scope.cancel()
    }

    @Test
    fun `font list failure does not block lyrics share preview save or copy`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService(
            fontListResult = Result.failure(IllegalStateException("font lookup boom")),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = FakeLyricsShareFontPreferencesStore(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        assertLocalizedEquals("读取系统字体失败", store.state.value.lyricsShareFontsError)
        assertNull(store.state.value.shareMessage)
        assertTrue(store.state.value.sharePreviewBytes?.isNotEmpty() == true)
        assertTrue(store.state.value.availableLyricsShareFonts.isEmpty())
        assertFalse(store.state.value.isLyricsShareFontsLoading)

        store.dispatch(PlayerIntent.CopyLyricsShareImage)
        advanceUntilIdle()
        assertLocalizedEquals(1, shareService.copyImageCalls)
        assertLocalizedEquals("图片已复制", store.state.value.shareMessage)

        store.dispatch(PlayerIntent.SaveLyricsShareImage)
        advanceUntilIdle()
        assertLocalizedEquals(1, shareService.saveImageCalls)
        assertLocalizedEquals("图片已保存到文件", store.state.value.shareMessage)
        scope.cancel()
    }

    @Test
    fun `request lyrics share fonts clears previous error and reloads successfully`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val fontPreferencesStore = FakeLyricsShareFontPreferencesStore()
        val shareService = FakeReloadableLyricsSharePlatformService(
            initialFontListResult = Result.failure(IllegalStateException("font lookup boom")),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
            lyricsShareFontPreferencesStore = fontPreferencesStore,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        assertLocalizedEquals("读取系统字体失败", store.state.value.lyricsShareFontsError)

        shareService.fontListResult = Result.success(
            listOf(
                LyricsShareFontOption(fontKey = "Serif", displayName = "Serif", previewText = "Hello"),
                LyricsShareFontOption(fontKey = "PingFang SC", displayName = "PingFang SC", previewText = "你好"),
            ),
        )
        store.dispatch(PlayerIntent.RequestLyricsShareFonts)
        advanceUntilIdle()

        assertLocalizedEquals(listOf("Serif", "PingFang SC"), store.state.value.availableLyricsShareFonts.map { it.fontKey })
        assertLocalizedEquals("Serif", store.state.value.selectedLyricsShareFontKey)
        assertNull(store.state.value.lyricsShareFontsError)
        assertLocalizedEquals(2, shareService.listAvailableFontFamiliesCalls)
        scope.cancel()
    }

    @Test
    fun `track change dismisses lyrics share and clears preview`() = runTest {
        val firstTrack = sampleTrack("track-1", "第一首")
        val secondTrack = sampleTrack("track-2", "第二首")
        val lyrics = syncedLyrics()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeLyricsSharePlaybackRepository(
            PlaybackSnapshot(
                queue = listOf(firstTrack),
                currentIndex = 0,
                positionMs = 1_500L,
            ),
        )
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = FakeLyricsShareRepository(lyrics),
            storeScope = scope,
            lyricsSharePlatformService = FakeLyricsSharePlatformService(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.LyricsShareTemplateChanged(LyricsShareTemplate.ARTWORK_TINT))
        advanceUntilIdle()

        playbackRepository.updateSnapshot(
            PlaybackSnapshot(
                queue = listOf(secondTrack),
                currentIndex = 0,
                positionMs = 0L,
            ),
        )
        advanceUntilIdle()

        val state = store.state.value
        assertFalse((state.lyricsShareSession != null))
        assertTrue(state.selectedLyricsLineIndices.isEmpty())
        assertLocalizedEquals(LyricsShareTemplate.ARTWORK_TINT, state.selectedLyricsShareTemplate)
        assertNull(state.shareCardModel)
        assertNull(state.sharePreviewBytes)
        scope.cancel()
    }

    @Test
    fun `save and copy require at least one selected lyric line`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val lyrics = pureTextLyrics()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService()
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(lyrics),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.SaveLyricsShareImage)
        advanceUntilIdle()

        assertLocalizedEquals("请先选择至少一句歌词", store.state.value.shareMessage)
        assertLocalizedEquals(0, shareService.saveImageCalls)

        store.dispatch(PlayerIntent.CopyLyricsShareImage)
        advanceUntilIdle()

        assertLocalizedEquals("请先选择至少一句歌词", store.state.value.shareMessage)
        assertLocalizedEquals(0, shareService.copyImageCalls)

        store.dispatch(PlayerIntent.CopyLyricsShareText)
        advanceUntilIdle()

        assertLocalizedEquals("请先选择至少一句歌词", store.state.value.shareMessage)
        assertLocalizedEquals(0, shareService.copyTextCalls)
        scope.cancel()
    }

    @Test
    fun `copy lyrics share text copies selected lyric lines only`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService()
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_000L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(structuredTagLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.ToggleLyricsLineSelection(0))
        store.dispatch(PlayerIntent.ToggleLyricsLineSelection(3))
        advanceUntilIdle()
        store.dispatch(PlayerIntent.CopyLyricsShareText)
        advanceUntilIdle()

        assertLocalizedEquals(1, shareService.copyTextCalls)
        assertLocalizedEquals("第一句\n第二句", shareService.lastCopiedText)
        assertLocalizedEquals("文字已复制", store.state.value.shareMessage)
        assertLocalizedEquals(0, shareService.copyImageCalls)
        scope.cancel()
    }

    @Test
    fun `copy lyrics share text failure surfaces message`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService(
            copyTextResult = Result.failure(IllegalStateException("clipboard unavailable")),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.CopyLyricsShareText)
        advanceUntilIdle()

        assertLocalizedEquals(1, shareService.copyTextCalls)
        assertLocalizedEquals("复制文字失败: clipboard unavailable", store.state.value.shareMessage)
        scope.cancel()
    }

    @Test
    fun `preview failure surfaces visible error`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService(
            previewResult = Result.failure(IllegalStateException("boom")),
        )
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()

        assertTrue(store.state.value.sharePreviewError?.let { top.iwesley.lyn.music.core.model.resolveUiText(it, top.iwesley.lyn.music.core.model.AppLanguage.SimplifiedChinese) }?.contains("boom") == true)
        assertNull(store.state.value.sharePreviewBytes)
        scope.cancel()
    }

    @Test
    fun `save and copy use generated preview bytes`() = runTest {
        val track = sampleTrack("track-1", "第一首")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val shareService = FakeLyricsSharePlatformService()
        val store = PlayerStore(
            playbackRepository = FakeLyricsSharePlaybackRepository(
                PlaybackSnapshot(
                    queue = listOf(track),
                    currentIndex = 0,
                    positionMs = 1_500L,
                ),
            ),
            lyricsRepository = FakeLyricsShareRepository(syncedLyrics()),
            storeScope = scope,
            lyricsSharePlatformService = shareService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginLyricsShare)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.CopyLyricsShareImage)
        advanceUntilIdle()
        assertLocalizedEquals(1, shareService.copyImageCalls)
        assertLocalizedEquals("图片已复制", store.state.value.shareMessage)

        store.dispatch(PlayerIntent.SaveLyricsShareImage)
        advanceUntilIdle()
        assertLocalizedEquals(1, shareService.saveImageCalls)
        assertLocalizedEquals("图片已保存到文件", store.state.value.shareMessage)
        scope.cancel()
    }

    private fun sampleTrack(id: String, title: String): Track {
        return Track(
            id = id,
            sourceId = "local-1",
            title = title,
            artistName = "歌手 A",
            albumTitle = "专辑 A",
            durationMs = 180_000L,
            mediaLocator = "file:///music/$id.mp3",
            relativePath = "$title.mp3",
            artworkLocator = "file:///music/$id.jpg",
        )
    }

    private fun syncedLyrics(): LyricsDocument {
        return LyricsDocument(
            lines = listOf(
                LyricsLine(timestampMs = 1_000L, text = "第一句"),
                LyricsLine(timestampMs = 2_000L, text = "第二句"),
                LyricsLine(timestampMs = 3_000L, text = "第三句"),
            ),
            sourceId = "lyrics-1",
            rawPayload = "[00:01.00]第一句\n[00:02.00]第二句\n[00:03.00]第三句",
        )
    }

    private fun pureTextLyrics(): LyricsDocument {
        return LyricsDocument(
            lines = listOf(
                LyricsLine(timestampMs = null, text = "纯文本第一句"),
                LyricsLine(timestampMs = null, text = ""),
                LyricsLine(timestampMs = null, text = "纯文本第二句"),
            ),
            sourceId = "lyrics-2",
            rawPayload = "纯文本第一句\n\n纯文本第二句",
        )
    }

    private fun structuredTagLyrics(): LyricsDocument {
        return LyricsDocument(
            lines = listOf(
                LyricsLine(timestampMs = 1_000L, text = "[Verse]"),
                LyricsLine(timestampMs = 2_000L, text = "第一句"),
                LyricsLine(timestampMs = 3_000L, text = "[Chorus]"),
                LyricsLine(timestampMs = 4_000L, text = "第二句"),
            ),
            sourceId = "lyrics-3",
            rawPayload = "[00:01.00][Verse]\n[00:02.00]第一句\n[00:03.00][Chorus]\n[00:04.00]第二句",
        )
    }
}

private class FakeLyricsSharePlaybackRepository(
    initialSnapshot: PlaybackSnapshot,
) : PlaybackRepository {
    private val mutableSnapshot = MutableStateFlow(initialSnapshot)

    override val snapshot: StateFlow<PlaybackSnapshot> = mutableSnapshot.asStateFlow()

    fun updateSnapshot(snapshot: PlaybackSnapshot) {
        mutableSnapshot.value = snapshot
    }

    override suspend fun hydratePersistedQueueIfNeeded() = PlaybackHydrationResult.Empty

    override suspend fun playTracks(tracks: List<Track>, startIndex: Int) = Unit

    override suspend fun playTransientTracks(tracks: List<Track>, startIndex: Int) = Unit

    override suspend fun prepareExternalPlaybackQueue(tracks: List<Track>, startIndex: Int): PlaybackSnapshot? = null

    override suspend fun playQueueIndex(index: Int) = Unit

    override suspend fun togglePlayPause() = Unit

    override suspend fun pause() = Unit

    override suspend fun skipNext() = Unit

    override suspend fun skipPrevious() = Unit

    override suspend fun seekTo(positionMs: Long) = Unit

    override suspend fun setVolume(volume: Float) = Unit

    override suspend fun cycleMode() = Unit

    override suspend fun overrideCurrentTrackArtwork(artworkLocator: String?, expectedTrackId: String?) = Unit

    override suspend fun close() = Unit
}

private class FakeLyricsShareRepository(
    private val document: LyricsDocument,
) : LyricsRepository {
    override suspend fun getLyrics(track: Track): ResolvedLyricsResult {
        return ResolvedLyricsResult(document = document, artworkLocator = track.artworkLocator)
    }

    override suspend fun searchLyricsCandidates(
        track: Track,
        includeTrackProvidedCandidate: Boolean,
    ): List<LyricsSearchCandidate> = emptyList()

    override suspend fun applyLyricsCandidate(
        trackId: String,
        candidate: LyricsSearchCandidate,
        mode: LyricsSearchApplyMode,
    ): AppliedLyricsResult {
        error("Not used in lyrics share tests")
    }

    override suspend fun searchWorkflowSongCandidates(track: Track): List<WorkflowSongCandidate> = emptyList()

    override suspend fun resolveWorkflowSongCandidate(track: Track, candidate: WorkflowSongCandidate): ResolvedLyricsResult {
        error("Not used in lyrics share tests")
    }

    override suspend fun applyWorkflowSongCandidate(
        trackId: String,
        candidate: WorkflowSongCandidate,
        mode: LyricsSearchApplyMode,
    ): AppliedLyricsResult {
        error("Not used in lyrics share tests")
    }
}

private class FakeLyricsSharePlatformService(
    private val previewResult: Result<ByteArray> = Result.success(previewBytes),
    private val previewResults: ArrayDeque<PreviewResponse> = ArrayDeque(),
    private val saveResult: Result<LyricsShareSaveResult> = Result.success(LyricsShareSaveResult(top.iwesley.lyn.music.core.model.uiText(Res.string.lyrics_image_saved_file))),
    private val copyResult: Result<Unit> = Result.success(Unit),
    private val copyTextResult: Result<Unit> = Result.success(Unit),
    private val fontListResult: Result<List<LyricsShareFontOption>> = Result.success(emptyList()),
) : LyricsSharePlatformService {
    var buildPreviewCalls: Int = 0
        private set
    var saveImageCalls: Int = 0
        private set
    var copyImageCalls: Int = 0
        private set
    var copyTextCalls: Int = 0
        private set
    var lastCopiedText: String? = null
        private set
    var listAvailableFontFamiliesCalls: Int = 0
        private set
    var lastPreviewModel: LyricsShareCardModel? = null
        private set

    override suspend fun buildPreview(model: LyricsShareCardModel): Result<ByteArray> {
        buildPreviewCalls += 1
        lastPreviewModel = model
        return previewResults.removeFirstOrNull()?.await() ?: previewResult
    }

    override suspend fun listAvailableFontFamilies(): Result<List<LyricsShareFontOption>> {
        listAvailableFontFamiliesCalls += 1
        return fontListResult
    }

    override suspend fun saveImage(pngBytes: ByteArray, suggestedName: String): Result<LyricsShareSaveResult> {
        saveImageCalls += 1
        assertLocalizedEquals(previewBytes.toList(), pngBytes.toList())
        return saveResult
    }

    override suspend fun copyImage(pngBytes: ByteArray): Result<Unit> {
        copyImageCalls += 1
        assertLocalizedEquals(previewBytes.toList(), pngBytes.toList())
        return copyResult
    }

    override suspend fun copyText(text: String): Result<Unit> {
        copyTextCalls += 1
        lastCopiedText = text
        return copyTextResult
    }

    companion object {
        val previewBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04)
    }
}

private class FakeReloadableLyricsSharePlatformService(
    initialFontListResult: Result<List<LyricsShareFontOption>>,
    private val previewResult: Result<ByteArray> = Result.success(FakeLyricsSharePlatformService.previewBytes),
) : LyricsSharePlatformService {
    var fontListResult: Result<List<LyricsShareFontOption>> = initialFontListResult
    var buildPreviewCalls: Int = 0
        private set
    var listAvailableFontFamiliesCalls: Int = 0
        private set

    override suspend fun buildPreview(model: LyricsShareCardModel): Result<ByteArray> {
        buildPreviewCalls += 1
        return previewResult
    }

    override suspend fun saveImage(pngBytes: ByteArray, suggestedName: String): Result<LyricsShareSaveResult> {
        return Result.success(LyricsShareSaveResult(top.iwesley.lyn.music.core.model.uiText(Res.string.lyrics_image_saved_file)))
    }

    override suspend fun copyImage(pngBytes: ByteArray): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun copyText(text: String): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun listAvailableFontFamilies(): Result<List<LyricsShareFontOption>> {
        listAvailableFontFamiliesCalls += 1
        return fontListResult
    }
}

private class FakeDeferredFontLookupLyricsSharePlatformService(
    private val fontListDeferred: CompletableDeferred<Result<List<LyricsShareFontOption>>>,
    private val previewResult: Result<ByteArray> = Result.success(FakeLyricsSharePlatformService.previewBytes),
) : LyricsSharePlatformService {
    var listAvailableFontFamiliesCalls: Int = 0
        private set

    override suspend fun buildPreview(model: LyricsShareCardModel): Result<ByteArray> = previewResult

    override suspend fun saveImage(pngBytes: ByteArray, suggestedName: String): Result<LyricsShareSaveResult> {
        return Result.success(LyricsShareSaveResult(top.iwesley.lyn.music.core.model.uiText(Res.string.lyrics_image_saved_file)))
    }

    override suspend fun copyImage(pngBytes: ByteArray): Result<Unit> = Result.success(Unit)

    override suspend fun copyText(text: String): Result<Unit> = Result.success(Unit)

    override suspend fun listAvailableFontFamilies(): Result<List<LyricsShareFontOption>> {
        listAvailableFontFamiliesCalls += 1
        return fontListDeferred.await()
    }
}

private class FakeLyricsShareFontPreferencesStore(
    initialFontKey: String? = null,
) : LyricsShareFontPreferencesStore {
    private val mutableSelectedLyricsShareFontKey = MutableStateFlow(initialFontKey)

    override val selectedLyricsShareFontKey: StateFlow<String?> = mutableSelectedLyricsShareFontKey.asStateFlow()

    override suspend fun setSelectedLyricsShareFontKey(value: String?) {
        mutableSelectedLyricsShareFontKey.value = value
    }
}

private class FakeLyricsShareFontLibraryPlatformService(
    private val resolvedPaths: Map<String, String?> = emptyMap(),
    private val listResult: Result<List<LyricsShareFontOption>> = Result.success(emptyList()),
    private val resolvePath: (suspend (String) -> Result<String?>)? = null,
) : LyricsShareFontLibraryPlatformService {
    var listImportedFontsCalls: Int = 0
        private set
    var resolveImportedFontPathCalls: Int = 0
        private set

    override suspend fun listImportedFonts(): Result<List<LyricsShareFontOption>> {
        listImportedFontsCalls += 1
        return listResult
    }

    override suspend fun importFont(): Result<LyricsShareFontOption?> {
        return Result.success(null)
    }

    override suspend fun deleteImportedFont(fontKey: String): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun resolveImportedFontPath(fontKey: String): Result<String?> {
        resolveImportedFontPathCalls += 1
        return resolvePath?.invoke(fontKey) ?: Result.success(resolvedPaths[fontKey])
    }
}

private sealed interface PreviewResponse {
    data class NonCooperative(val deferred: CompletableDeferred<Result<ByteArray>>) : PreviewResponse {
        override suspend fun await(): Result<ByteArray> = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { deferred.await() }
    }

    suspend fun await(): Result<ByteArray>

    data class Immediate(
        private val result: Result<ByteArray>,
    ) : PreviewResponse {
        override suspend fun await(): Result<ByteArray> = result
    }

    data class Deferred(
        private val deferred: CompletableDeferred<Result<ByteArray>>,
    ) : PreviewResponse {
        override suspend fun await(): Result<ByteArray> = deferred.await()
    }
}

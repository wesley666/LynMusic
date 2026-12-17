package top.iwesley.lyn.music.feature.player

import top.iwesley.lyn.music.testing.UiResourceTest

import top.iwesley.lyn.music.core.model.ArtworkWritePolicy
import top.iwesley.lyn.music.core.model.ArtworkCacheResult

import top.iwesley.lyn.music.resources.*

import top.iwesley.lyn.music.core.model.AppLanguage
import top.iwesley.lyn.music.core.model.AppLanguageRuntime
import top.iwesley.lyn.music.core.model.uiText
import top.iwesley.lyn.music.core.model.resolveUiText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import top.iwesley.lyn.music.testing.assertLocalizedEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import top.iwesley.lyn.music.cast.CastDevice
import top.iwesley.lyn.music.cast.CastGateway
import top.iwesley.lyn.music.cast.CastMediaRequest
import top.iwesley.lyn.music.cast.CastMediaUrlResolver
import top.iwesley.lyn.music.cast.CastPlaybackState
import top.iwesley.lyn.music.cast.CastProxySession
import top.iwesley.lyn.music.cast.CastSessionForegroundCallbacks
import top.iwesley.lyn.music.cast.CastSessionForegroundPlatformService
import top.iwesley.lyn.music.cast.CastSessionForegroundState
import top.iwesley.lyn.music.cast.CastSessionState
import top.iwesley.lyn.music.cast.CastSessionStatus
import top.iwesley.lyn.music.core.model.ArtworkCacheStore
import top.iwesley.lyn.music.core.model.LyricsSearchApplyMode
import top.iwesley.lyn.music.core.model.LyricsDocument
import top.iwesley.lyn.music.core.model.LyricsLine
import top.iwesley.lyn.music.core.model.LyricsSearchCandidate
import top.iwesley.lyn.music.core.model.PlaybackLoadToken
import top.iwesley.lyn.music.core.model.PlaybackMode
import top.iwesley.lyn.music.core.model.PlaybackSnapshot
import top.iwesley.lyn.music.core.model.Track
import top.iwesley.lyn.music.core.model.WorkflowSongCandidate
import top.iwesley.lyn.music.core.model.buildNavidromeSongLocator
import top.iwesley.lyn.music.data.repository.AppliedLyricsResult
import top.iwesley.lyn.music.data.repository.LyricsRepository
import top.iwesley.lyn.music.data.repository.PlaybackHydrationResult
import top.iwesley.lyn.music.data.repository.PlaybackRepository
import top.iwesley.lyn.music.data.repository.ResolvedLyricsResult

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerStoreQueueTest : UiResourceTest() {
    @Test
    fun `play next validates the current song and availability and reports each successful selection`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val initial = sampleSnapshot()
        val repository = FakeQueuePlaybackRepository(initial)
        val cast = FakePlayerCastGateway()
        val store = PlayerStore(repository, NoopQueueLyricsRepository(), scope, castGateway = cast)
        try {
            advanceUntilIdle()
            store.dispatch(PlayerIntent.PlayNext(initial.queue.first()))
            advanceUntilIdle()
            for (snapshot in listOf(PlaybackSnapshot(), initial.copy(isHydratingPlayback = true))) {
                repository.updateSnapshot(snapshot)
                advanceUntilIdle()
                assertLocalizedEquals(null, store.state.value.playNextAnchorId)
                store.dispatch(PlayerIntent.PlayNext(initial.queue.last()))
                advanceUntilIdle()
            }
            repository.updateSnapshot(initial)
            cast.updateStatus(CastSessionStatus.Connecting)
            advanceUntilIdle()
            store.dispatch(PlayerIntent.PlayNext(initial.queue.last()))
            advanceUntilIdle()
            assertTrue(repository.playNextCalls.isEmpty())
            assertTrue(store.state.value.operationNotices.isEmpty())

            cast.stopCast()
            advanceUntilIdle()
            initial.queue.drop(1).forEach { store.dispatch(PlayerIntent.PlayNext(it)) }
            advanceUntilIdle()
            assertLocalizedEquals(listOf("track-2", "track-3"), repository.playNextCalls.map { it.first })
            assertLocalizedEquals(2, store.state.value.operationNotices.map { it.id }.distinct().size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `play next keeps the second casting occurrence selected when the paused local track moves`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val (x, z, w) = sampleSnapshot().queue
        val initial = PlaybackSnapshot(queue = listOf(x, z, z, w), currentIndex = 0)
        val repository = FakeQueuePlaybackRepository(initial)
        val cast = FakePlayerCastGateway()
        val resolver = FakeCastMediaUrlResolver()
        val store = PlayerStore(repository, NoopQueueLyricsRepository(), scope,
            castGateway = cast, castMediaUrlResolver = resolver)
        try {
            advanceUntilIdle()
            store.dispatch(PlayerIntent.CastToDevice("device-1"))
            advanceUntilIdle()
            store.dispatch(PlayerIntent.PlayQueueIndex(2))
            advanceUntilIdle()
            assertLocalizedEquals(z.id, store.state.value.playNextAnchorId)
            store.dispatch(PlayerIntent.PlayNext(z))
            store.dispatch(PlayerIntent.PlayNext(x))
            advanceUntilIdle()
            assertLocalizedEquals(listOf(Triple(x.id, 2, z.id)), repository.playNextCalls)
            val changed = listOf(z, z, x, w)
            repository.updateSnapshot(initial.copy(queue = changed, orderedQueue = changed, currentIndex = 2))
            advanceUntilIdle()
            assertLocalizedEquals(1, store.state.value.castQueueIndex)
            assertLocalizedEquals(z.id, store.state.value.effectiveSnapshot.currentTrack?.id)
            assertLocalizedEquals(x.id, store.state.value.snapshot.currentTrack?.id)
            assertLocalizedEquals(2, resolver.resolveCallCount)
            store.dispatch(PlayerIntent.SkipNext)
            advanceUntilIdle()
            assertLocalizedEquals(x.title, cast.lastRequest?.title)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cast skip follows its resolved song when play next inserts before it`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val initial = sampleSnapshot()
        val (a, b, c) = initial.queue
        val repository = FakeQueuePlaybackRepository(initial)
        val cast = FakePlayerCastGateway()
        val resolver = FakeCastMediaUrlResolver()
        val store = PlayerStore(repository, NoopQueueLyricsRepository(), scope,
            castGateway = cast, castMediaUrlResolver = resolver)
        try {
            advanceUntilIdle()
            store.dispatch(PlayerIntent.CastToDevice("device-1"))
            advanceUntilIdle()
            val pending = CompletableDeferred<CastProxySession>()
            resolver.pending = pending
            store.dispatch(PlayerIntent.SkipNext)
            runCurrent()
            assertLocalizedEquals(2, resolver.resolveCallCount)
            val inserted = sampleTrack("track-4", "Fourth Song")
            store.dispatch(PlayerIntent.PlayNext(inserted))
            runCurrent()
            assertLocalizedEquals(listOf(Triple(inserted.id, 0, a.id)), repository.playNextCalls)
            val edited = listOf(a, inserted, b, c)
            repository.updateSnapshot(initial.copy(queue = edited, orderedQueue = edited))
            runCurrent()
            val activeSession = FakeCastProxySession()
            pending.complete(activeSession)
            advanceUntilIdle()
            assertLocalizedEquals(b.title, cast.lastRequest?.title)
            assertLocalizedEquals(2, store.state.value.castQueueIndex)
            assertLocalizedEquals(b.id, store.state.value.effectiveSnapshot.currentTrack?.id)

            // A replacement queue can also remove the song being resolved entirely.
            val removed = CompletableDeferred<CastProxySession>()
            resolver.pending = removed
            store.dispatch(PlayerIntent.SkipNext)
            runCurrent()
            assertLocalizedEquals(3, resolver.resolveCallCount)
            repository.updateSnapshot(initial.copy(queue = edited.dropLast(1), orderedQueue = edited.dropLast(1)))
            runCurrent()
            val discarded = FakeCastProxySession()
            removed.complete(discarded)
            advanceUntilIdle()
            assertLocalizedEquals(1, discarded.closeCallCount)
            assertLocalizedEquals(0, activeSession.closeCallCount)
            assertLocalizedEquals(b.title, cast.lastRequest?.title)
            assertLocalizedEquals(b.id, store.state.value.effectiveSnapshot.currentTrack?.id)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun playbackSpeedIsLocalAndCannotChangeDuringCasting() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = FakeQueuePlaybackRepository(sampleSnapshot())
        val cast = FakePlayerCastGateway()
        val store = PlayerStore(repository, NoopQueueLyricsRepository(), scope, castGateway = cast,
            castMediaUrlResolver = FakeCastMediaUrlResolver())
        try {
            advanceUntilIdle()
            store.dispatch(PlayerIntent.SetPlaybackSpeed(1.5f))
            advanceUntilIdle()
            assertLocalizedEquals(1.5f, store.state.value.effectiveSnapshot.playbackSpeed)
            for (status in listOf(CastSessionStatus.Connecting, CastSessionStatus.Casting)) {
                cast.updateStatus(status)
                advanceUntilIdle()
                assertFalse(store.state.value.castState.canChangePlaybackSpeed)
                store.dispatch(PlayerIntent.SetPlaybackSpeed(2f))
                advanceUntilIdle()
                assertLocalizedEquals(1.5f, repository.snapshot.value.playbackSpeed)
            }
            assertLocalizedEquals(1f, store.state.value.effectiveSnapshot.playbackSpeed)
            cast.stopCast()
            advanceUntilIdle()
            assertTrue(store.state.value.castState.canChangePlaybackSpeed)
            assertLocalizedEquals(1.5f, store.state.value.effectiveSnapshot.playbackSpeed)
        } finally {
            scope.cancel()
        }
    }


    @Test
    fun `leaving a host does not cancel service owned playback restoration`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = sampleSnapshot().copy(isHydratingPlayback = false),
            deferHydratedSnapshotPublication = true,
        )
        val store = PlayerStore(repository, NoopQueueLyricsRepository(), scope)
        val firstHost = async { store.restorePlayback() }
        runCurrent()
        assertFalse(firstHost.isCompleted)
        firstHost.cancel()
        val secondHost = async { store.restorePlayback() }
        runCurrent()
        repository.publishHydratedSnapshot()
        advanceUntilIdle()
        assertTrue(secondHost.await().hasCurrentPlayback)
        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `ending discovery preserves active casting and allows a new discovery session`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val gateway = FakePlayerCastGateway()
        val store = PlayerStore(FakeQueuePlaybackRepository(sampleSnapshot()), NoopQueueLyricsRepository(), scope, castGateway = gateway, castMediaUrlResolver = FakeCastMediaUrlResolver())
        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginCastDiscovery)
        advanceUntilIdle()
        val initialSession = store.state.value.castDiscoverySession
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        assertLocalizedEquals(CastSessionStatus.Casting, store.state.value.castState.status)
        store.dispatch(PlayerIntent.EndCastDiscovery)
        advanceUntilIdle()
        assertLocalizedEquals(1, gateway.stopDiscoveryCallCount)
        assertLocalizedEquals(0, gateway.stopCastCallCount)
        assertLocalizedEquals(CastSessionStatus.Casting, store.state.value.castState.status)
        assertLocalizedEquals(null, store.state.value.castDiscoverySession)
        store.dispatch(PlayerIntent.BeginCastDiscovery)
        advanceUntilIdle()
        assertTrue(initialSession != store.state.value.castDiscoverySession)
        assertLocalizedEquals(2, gateway.startDiscoveryCallCount)
        store.dispatch(PlayerIntent.BeginManualLyricsSearch)
        assertLocalizedEquals("track-1", store.state.value.manualLyricsSearchSession?.trackId)
        store.dispatch(PlayerIntent.PlayQueueIndex(1))
        advanceUntilIdle()
        assertLocalizedEquals(null, store.state.value.manualLyricsSearchSession)
        store.dispatch(PlayerIntent.BeginManualLyricsSearch)
        assertLocalizedEquals("track-2", store.state.value.manualLyricsSearchSession?.trackId)
        assertLocalizedEquals("Second Song", store.state.value.manualLyricsTitle)
        scope.cancel()
    }

    @Test
    fun `hanging artwork does not delay lyrics or next track cached lyrics`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playback = FakeQueuePlaybackRepository(sampleSnapshot())
        val lyrics = DeferredQueueLyricsRepository()
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val cache = object : ArtworkCacheStore {
            override suspend fun cache(locator: String, cacheKey: String, policy: ArtworkWritePolicy): ArtworkCacheResult? {
                kotlin.test.assertEquals(ArtworkWritePolicy.KeepExisting, policy)
                started.complete(Unit)
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
                return ArtworkCacheResult(locator, true)
            }
        }
        val store = PlayerStore(playback, lyrics, scope, artworkCacheStore = cache)
        runCurrent()
        lyrics.complete("track-1", resolvedLyricsResult("source", "first", "https://cover/slow"))
        runCurrent()
        kotlin.test.assertTrue(started.isCompleted)
        assertLocalizedEquals("first", store.state.value.lyrics?.rawPayload)
        assertFalse(store.state.value.isLyricsLoading)
        playback.playQueueIndex(1)
        runCurrent()
        kotlin.test.assertTrue("track-2" in lyrics.requestedTrackIds)
        lyrics.complete("track-2", resolvedLyricsResult("source", "second"))
        runCurrent()
        assertLocalizedEquals("second", store.state.value.lyrics?.rawPayload)
        gate.complete(Unit)
        runCurrent()
        kotlin.test.assertNull(playback.lastArtworkOverride)
        scope.cancel()
    }

    @Test
    fun `manual artwork invalidation prevents late automatic override`() = runTest {
        val playback = FakeQueuePlaybackRepository(sampleSnapshot())
        val gate = CompletableDeferred<Unit>()
        val cache = object : ArtworkCacheStore {
            override suspend fun cache(locator: String, cacheKey: String, policy: ArtworkWritePolicy): ArtworkCacheResult? {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
                return ArtworkCacheResult(locator, true)
            }
        }
        val updater = PlaybackArtworkUpdater(backgroundScope, cache, playback, top.iwesley.lyn.music.core.model.NoopDiagnosticLogger)
        updater.submit(sampleSnapshot().currentTrack!!, "automatic", 1L) { true }
        runCurrent()
        updater.cancel()
        playback.overrideCurrentTrackArtwork("manual", "track-1")
        gate.complete(Unit)
        runCurrent()
        assertLocalizedEquals("manual", playback.lastArtworkOverride)
    }

    @Test
    fun `manual artwork invalidates artwork from lyrics still loading`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playback = FakeQueuePlaybackRepository(sampleSnapshot())
        val pending = DeferredQueueLyricsRepository()
        val lyrics = object : LyricsRepository by pending {
            override suspend fun applyLyricsCandidate(trackId: String, candidate: LyricsSearchCandidate, mode: LyricsSearchApplyMode) =
                AppliedLyricsResult(document = null, artworkLocator = "manual")
        }
        var downloads = 0
        val cache = object : ArtworkCacheStore {
            override suspend fun cache(locator: String, cacheKey: String, policy: ArtworkWritePolicy): ArtworkCacheResult? {
                downloads++
                return ArtworkCacheResult(locator, true)
            }
        }
        val store = PlayerStore(playback, lyrics, scope, artworkCacheStore = cache)
        runCurrent()
        store.dispatch(PlayerIntent.BeginManualLyricsSearch)
        store.dispatch(PlayerIntent.ApplyManualLyricsCandidate(
            LyricsSearchCandidate(sourceId = "manual", sourceName = "Manual", document = resolvedLyricsResult("manual", "line").document, artworkLocator = "manual"),
            mode = LyricsSearchApplyMode.ARTWORK_ONLY,
        ))
        runCurrent()
        pending.complete("track-1", resolvedLyricsResult("auto", "loaded", "automatic"))
        runCurrent()
        assertLocalizedEquals("loaded", store.state.value.lyrics?.rawPayload)
        assertLocalizedEquals("manual", playback.lastArtworkOverride)
        kotlin.test.assertEquals(0, downloads)
        scope.cancel()
    }

    @Test
    fun `artwork download failure leaves published lyrics available`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playback = FakeQueuePlaybackRepository(sampleSnapshot())
        val lyrics = DeferredQueueLyricsRepository()
        val cache = object : ArtworkCacheStore {
            override suspend fun cache(locator: String, cacheKey: String, policy: ArtworkWritePolicy): ArtworkCacheResult? =
                error("Offline artwork")
        }
        val store = PlayerStore(playback, lyrics, scope, artworkCacheStore = cache)
        runCurrent()
        lyrics.complete("track-1", resolvedLyricsResult("source", "saved lyrics", "unreachable"))
        runCurrent()
        assertLocalizedEquals("saved lyrics", store.state.value.lyrics?.rawPayload)
        assertFalse(store.state.value.isLyricsLoading)
        kotlin.test.assertNull(playback.lastArtworkOverride)
        scope.cancel()
    }

    @Test
    fun `local track without album or cover uses candidate locator as cache key`() = runTest {
        val track = sampleSnapshot().currentTrack!!.copy(albumId = null, albumTitle = null, artworkLocator = null)
        val playback = FakeQueuePlaybackRepository(sampleSnapshot().copy(queue = listOf(track), currentIndex = 0))
        var receivedKey: String? = null
        val cache = object : ArtworkCacheStore {
            override suspend fun cache(locator: String, cacheKey: String, policy: ArtworkWritePolicy): ArtworkCacheResult {
                receivedKey = cacheKey
                kotlin.test.assertEquals(ArtworkWritePolicy.KeepExisting, policy)
                return ArtworkCacheResult("/cache/new.jpg", true)
            }
            override suspend fun hasCached(cacheKey: String): Boolean = error("No updater preflight")
            override suspend fun hasReplaceableNavidromePlaceholderCached(cacheKey: String): Boolean = error("No updater preflight")
        }
        val updater = PlaybackArtworkUpdater(backgroundScope, cache, playback, top.iwesley.lyn.music.core.model.NoopDiagnosticLogger)
        updater.submit(track, "https://cover/candidate", 1) { true }
        runCurrent()
        kotlin.test.assertEquals("https://cover/candidate", receivedKey)
        kotlin.test.assertEquals("https://cover/candidate", playback.lastArtworkOverride)
    }

    @Test
    fun `local artwork is preserved even if it matches placeholder classifier`() = runTest {
        val snapshot = sampleSnapshot().let { original -> original.copy(queue = original.queue.map { it.copy(artworkLocator = "local.webp") }) }
        val playback = FakeQueuePlaybackRepository(snapshot)
        val cache = FakePlayerArtworkCacheStore(setOf("album:local-1:artist a:album a"), setOf("album:local-1:artist a:album a"))
        val updater = PlaybackArtworkUpdater(backgroundScope, cache, playback, top.iwesley.lyn.music.core.model.NoopDiagnosticLogger)
        updater.submit(snapshot.currentTrack!!, "candidate", 1) { true }
        runCurrent()
        kotlin.test.assertTrue(cache.checkedPlaceholderKeys.isEmpty())
        kotlin.test.assertNull(playback.lastArtworkOverride)
    }

    @Test
    fun `UI language changes do not reset playback state`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val snapshot = sampleSnapshot().copy(isPlaying = true, positionMs = 42_000L)
        val repository = FakeQueuePlaybackRepository(initialSnapshot = snapshot)
        val store = PlayerStore(repository, NoopQueueLyricsRepository(), scope)
        advanceUntilIdle()
        val before = store.state.value
        for (language in top.iwesley.lyn.music.core.model.AppLanguage.entries) {
            top.iwesley.lyn.music.core.model.AppLanguageRuntime.update(language)
            advanceUntilIdle()
            kotlin.test.assertEquals(before, store.state.value)
        }
        scope.cancel()
    }

    @Test
    fun `restoration reports restored paused playback when enabled`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val restoredSnapshot = sampleSnapshot().copy(isPlaying = false, isHydratingPlayback = false)
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = restoredSnapshot,
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        advanceUntilIdle()

        assertTrue(restoration.await().hasCurrentPlayback)
        assertLocalizedEquals(false, store.state.value.snapshot.isPlaying)
        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `restoration reports playback that existed before the activity lifecycle`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val existingSnapshot = sampleSnapshot().copy(
            isPlaying = true,
            isHydratingPlayback = false,
        )
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = existingSnapshot,
            hydrationResult = PlaybackHydrationResult.ExistingPlayback,
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        advanceUntilIdle()

        assertTrue(restoration.await().hasCurrentPlayback)
        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `startup hydration waits for delayed repository snapshot before reporting completion`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = sampleSnapshot().copy(isHydratingPlayback = false),
            deferHydratedSnapshotPublication = true,
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        runCurrent()

        assertFalse(restoration.isCompleted)

        playbackRepository.publishHydratedSnapshot()
        advanceUntilIdle()

        assertTrue(restoration.await().hasCurrentPlayback)
        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `restoration reports playable content without any presentation preference`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = sampleSnapshot(),
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        advanceUntilIdle()

        assertTrue(restoration.await().hasCurrentPlayback)
        scope.cancel()
    }

    @Test
    fun `startup hydration reports no restored playback when no track is restored`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = PlaybackSnapshot(isHydratingPlayback = false),
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        advanceUntilIdle()

        assertFalse(restoration.await().hasCurrentPlayback)
        scope.cancel()
    }

    @Test
    fun `manual playback after startup hydration does not report restored playback`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = PlaybackSnapshot(isHydratingPlayback = false),
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        advanceUntilIdle()
        store.dispatch(PlayerIntent.PlayTracks(sampleSnapshot().queue, 0))
        advanceUntilIdle()

        assertFalse(restoration.await().hasCurrentPlayback)
        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `playback that supersedes startup hydration does not report restored playback`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = sampleSnapshot().copy(isHydratingPlayback = false),
            hydrationResult = PlaybackHydrationResult.SupersededByPlayback,
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        advanceUntilIdle()

        assertFalse(restoration.await().hasCurrentPlayback)
        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `failed startup hydration does not report restored playback`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = sampleSnapshot().copy(isHydratingPlayback = false),
            hydrationResult = PlaybackHydrationResult.Failed,
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        advanceUntilIdle()

        assertFalse(restoration.await().hasCurrentPlayback)
        scope.cancel()
    }

    @Test
    fun `stale restored token is rejected after delayed snapshot publication`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        var restoreIsCurrent = true
        val playbackRepository = FakeQueuePlaybackRepository(
            initialSnapshot = PlaybackSnapshot(isHydratingPlayback = true),
            hydratedSnapshot = sampleSnapshot().copy(isHydratingPlayback = false),
            deferHydratedSnapshotPublication = true,
            hydrationResult = PlaybackHydrationResult.Restored(
                PlaybackLoadToken(requestId = 1L) { restoreIsCurrent },
            ),
        )
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        val restoration = async { store.restorePlayback() }
        runCurrent()

        restoreIsCurrent = false
        playbackRepository.publishHydratedSnapshot()
        advanceUntilIdle()

        assertFalse(restoration.await().hasCurrentPlayback)
        scope.cancel()
    }

    @Test
    fun `play queue index jumps within current queue and closes drawer`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        advanceUntilIdle()
        advanceUntilIdle()
        store.dispatch(PlayerIntent.PlayQueueIndex(1))
        advanceUntilIdle()

        assertLocalizedEquals(1, playbackRepository.lastPlayQueueIndex)
        assertLocalizedEquals(null, playbackRepository.lastPlayTracks)
        assertLocalizedEquals("track-2", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `playback error updates transient message once per track and error`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        advanceUntilIdle()
        playbackRepository.updateSnapshot(sampleSnapshot().copy(errorMessage = "访问歌曲失败"))
        advanceUntilIdle()

        assertLocalizedEquals("操作失败：访问歌曲失败", store.state.value.message)

        store.dispatch(PlayerIntent.ClearMessage)
        advanceUntilIdle()
        playbackRepository.updateSnapshot(sampleSnapshot().copy(positionMs = 1_000L, errorMessage = "访问歌曲失败"))
        advanceUntilIdle()

        assertLocalizedEquals(null, store.state.value.message)
        scope.cancel()
    }

    @Test
    fun describedPlaybackErrorFollowsLanguageWithoutResettingPlaybackOrRepeatingToast() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = FakeQueuePlaybackRepository(sampleSnapshot())
        try {
            val store = PlayerStore(repository, NoopQueueLyricsRepository(), scope)
            advanceUntilIdle()
            val text = uiText(Res.string.playback_vlc_unavailable)
            val snapshot = sampleSnapshot().copy(errorMessage = "仅用于诊断", errorText = text)
            repository.updateSnapshot(snapshot)
            advanceUntilIdle()
            val before = store.state.value
            kotlin.test.assertEquals(text, before.message)
            for (language in listOf(AppLanguage.English, AppLanguage.SimplifiedChinese, AppLanguage.TraditionalChinese)) {
                AppLanguageRuntime.update(language)
                advanceUntilIdle()
                kotlin.test.assertEquals(resolveUiText(text, language), resolveUiText(checkNotNull(store.state.value.message), language))
                kotlin.test.assertEquals(before, store.state.value)
            }
            store.dispatch(PlayerIntent.ClearMessage)
            advanceUntilIdle()
            repository.updateSnapshot(snapshot.copy(positionMs = 1_000L))
            advanceUntilIdle()
            kotlin.test.assertEquals(null, store.state.value.message)
            repository.updateSnapshot(snapshot.copy(currentIndex = 1))
            advanceUntilIdle()
            kotlin.test.assertEquals(text, store.state.value.message)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `same playback error is shown again for a different track`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        advanceUntilIdle()
        playbackRepository.updateSnapshot(sampleSnapshot().copy(errorMessage = "无法播放当前歌曲"))
        advanceUntilIdle()
        store.dispatch(PlayerIntent.ClearMessage)
        advanceUntilIdle()

        playbackRepository.updateSnapshot(sampleSnapshot().copy(currentIndex = 1, errorMessage = "无法播放当前歌曲"))
        advanceUntilIdle()

        assertLocalizedEquals("操作失败：无法播放当前歌曲", store.state.value.message)
        scope.cancel()
    }

    @Test
    fun `seek intent shows message and does not call repository when track cannot seek`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot().copy(canSeek = false))
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        advanceUntilIdle()
        store.dispatch(PlayerIntent.SeekTo(12_345L))
        advanceUntilIdle()

        assertLocalizedEquals("歌曲可能正在转码，不支持快进。", store.state.value.message)
        assertLocalizedEquals(emptyList(), playbackRepository.seekCalls)
        scope.cancel()
    }

    @Test
    fun `seek intent calls repository when track can seek`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot().copy(canSeek = true))
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        advanceUntilIdle()
        store.dispatch(PlayerIntent.SeekTo(12_345L))
        advanceUntilIdle()

        assertLocalizedEquals(null, store.state.value.message)
        assertLocalizedEquals(listOf(12_345L), playbackRepository.seekCalls)
        scope.cancel()
    }

    @Test
    fun `invalid queue index leaves playback state unchanged`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        advanceUntilIdle()
        advanceUntilIdle()
        store.dispatch(PlayerIntent.PlayQueueIndex(99))
        advanceUntilIdle()

        assertLocalizedEquals(null, playbackRepository.lastPlayTracks)
        assertLocalizedEquals(null, playbackRepository.lastPlayQueueIndex)
        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `sleep timer counts down and pauses playback when finished`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        runCurrent()
        store.dispatch(PlayerIntent.StartSleepTimer(1))
        runCurrent()

        assertLocalizedEquals(1, store.state.value.sleepTimer.durationMinutes)
        assertLocalizedEquals(60_000L, store.state.value.sleepTimer.remainingMs)

        advanceTimeBy(1_000L)
        runCurrent()

        assertLocalizedEquals(59_000L, store.state.value.sleepTimer.remainingMs)

        advanceTimeBy(59_000L)
        runCurrent()

        assertLocalizedEquals(1, playbackRepository.pauseCallCount)
        assertFalse(store.state.value.sleepTimer.isActive)
        scope.cancel()
    }

    @Test
    fun `starting a new sleep timer replaces the previous one`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        runCurrent()
        store.dispatch(PlayerIntent.StartSleepTimer(1))
        runCurrent()
        advanceTimeBy(30_000L)
        runCurrent()
        store.dispatch(PlayerIntent.StartSleepTimer(2))
        runCurrent()
        advanceTimeBy(30_000L)
        runCurrent()

        assertLocalizedEquals(2, store.state.value.sleepTimer.durationMinutes)
        assertLocalizedEquals(90_000L, store.state.value.sleepTimer.remainingMs)
        assertLocalizedEquals(0, playbackRepository.pauseCallCount)
        scope.cancel()
    }

    @Test
    fun `cancel sleep timer prevents automatic pause`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        runCurrent()
        store.dispatch(PlayerIntent.StartSleepTimer(1))
        runCurrent()
        store.dispatch(PlayerIntent.CancelSleepTimer)
        runCurrent()
        advanceTimeBy(60_000L)
        runCurrent()

        assertFalse(store.state.value.sleepTimer.isActive)
        assertLocalizedEquals(0, playbackRepository.pauseCallCount)
        scope.cancel()
    }

    @Test
    fun `manual apply uses repository returned artwork locator`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val lyricsRepository = RecordingQueueLyricsRepository(
            applyResult = AppliedLyricsResult(
                document = LyricsDocument(
                    lines = listOf(LyricsLine(timestampMs = null, text = "manual line")),
                    sourceId = "direct-source",
                    rawPayload = "manual line",
                ),
                artworkLocator = "/tmp/cache/manual.jpg",
            ),
        )
        val store = PlayerStore(playbackRepository, lyricsRepository, scope)

        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginManualLyricsSearch)
        store.dispatch(
            PlayerIntent.ApplyManualLyricsCandidate(
                LyricsSearchCandidate(
                    sourceId = "direct-source",
                    sourceName = "Direct",
                    document = LyricsDocument(
                        lines = listOf(LyricsLine(timestampMs = null, text = "candidate line")),
                        sourceId = "direct-source",
                        rawPayload = "candidate line",
                    ),
                    artworkLocator = "https://img.example.com/raw.jpg",
                ),
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals("/tmp/cache/manual.jpg", playbackRepository.lastArtworkOverride)
        assertLocalizedEquals("/tmp/cache/manual.jpg", store.state.value.snapshot.currentTrack?.artworkLocator)
        scope.cancel()
    }

    @Test
    fun `playback snapshot keeps up while previous automatic lyrics request is still pending`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val lyricsRepository = DeferredQueueLyricsRepository()
        val store = PlayerStore(playbackRepository, lyricsRepository, scope)

        advanceUntilIdle()
        assertLocalizedEquals(listOf("track-1"), lyricsRepository.requestedTrackIds)
        assertLocalizedEquals(false, store.state.value.hasLyricsLookupCompleted)

        playbackRepository.updateSnapshot(sampleSnapshot().copy(currentIndex = 2))
        advanceUntilIdle()

        assertLocalizedEquals("track-3", store.state.value.snapshot.currentTrack?.id)
        assertLocalizedEquals(true, store.state.value.isLyricsLoading)
        assertLocalizedEquals(false, store.state.value.hasLyricsLookupCompleted)
        assertLocalizedEquals(listOf("track-1", "track-3"), lyricsRepository.requestedTrackIds)

        lyricsRepository.complete(
            trackId = "track-1",
            result = resolvedLyricsResult(
                sourceId = "source-track-1",
                line = "lyrics for track-1",
                artworkLocator = "/tmp/track-1.jpg",
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals("track-3", store.state.value.snapshot.currentTrack?.id)
        assertLocalizedEquals(null, store.state.value.lyrics)
        assertLocalizedEquals(false, store.state.value.hasLyricsLookupCompleted)
        assertLocalizedEquals(null, playbackRepository.lastArtworkOverride)

        lyricsRepository.complete(
            trackId = "track-3",
            result = resolvedLyricsResult(
                sourceId = "source-track-3",
                line = "lyrics for track-3",
                artworkLocator = "/tmp/track-3.jpg",
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals("track-3", store.state.value.snapshot.currentTrack?.id)
        assertLocalizedEquals("lyrics for track-3", store.state.value.lyrics?.rawPayload)
        assertLocalizedEquals(true, store.state.value.hasLyricsLookupCompleted)
        assertLocalizedEquals("/tmp/track-3.jpg", playbackRepository.lastArtworkOverride)
        scope.cancel()
    }

    @Test
    fun `automatic lyrics marks lookup completed when no result is returned`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val store = PlayerStore(playbackRepository, NoopQueueLyricsRepository(), scope)

        advanceUntilIdle()

        assertLocalizedEquals(false, store.state.value.isLyricsLoading)
        assertLocalizedEquals(true, store.state.value.hasLyricsLookupCompleted)
        assertLocalizedEquals(null, store.state.value.lyrics)
        scope.cancel()
    }

    @Test
    fun `automatic lyrics marks lookup completed when result is returned`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val lyricsRepository = DeferredQueueLyricsRepository()
        val store = PlayerStore(playbackRepository, lyricsRepository, scope)

        advanceUntilIdle()
        assertLocalizedEquals(false, store.state.value.hasLyricsLookupCompleted)

        lyricsRepository.complete(
            trackId = "track-1",
            result = resolvedLyricsResult(
                sourceId = "source-track-1",
                line = "lyrics for track-1",
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals(false, store.state.value.isLyricsLoading)
        assertLocalizedEquals(true, store.state.value.hasLyricsLookupCompleted)
        assertLocalizedEquals("lyrics for track-1", store.state.value.lyrics?.rawPayload)
        scope.cancel()
    }

    @Test
    fun `automatic lyrics artwork does not override available playback artwork when album cache exists`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val snapshot = sampleSnapshot()
        val playbackRepository = FakeQueuePlaybackRepository(
            snapshot.copy(
                queue = snapshot.queue.mapIndexed { index, track ->
                    if (index == snapshot.currentIndex) {
                        track.copy(artworkLocator = "/tmp/existing.jpg")
                    } else {
                        track
                    }
                },
            ),
        )
        val lyricsRepository = DeferredQueueLyricsRepository()
        val artworkCacheStore = FakePlayerArtworkCacheStore(
            cachedKeys = setOf("album:local-1:artist a:album a"),
        )
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = lyricsRepository,
            storeScope = scope,
            artworkCacheStore = artworkCacheStore,
        )

        advanceUntilIdle()
        lyricsRepository.complete(
            trackId = "track-1",
            result = resolvedLyricsResult(
                sourceId = "source-track-1",
                line = "lyrics for track-1",
                artworkLocator = "/tmp/track-1-auto.jpg",
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals(null, playbackRepository.lastArtworkOverride)
        assertLocalizedEquals(listOf("album:local-1:artist a:album a"), artworkCacheStore.checkedKeys)
        assertLocalizedEquals("lyrics for track-1", store.state.value.lyrics?.rawPayload)
        scope.cancel()
    }

    @Test
    fun `automatic lyrics artwork updates playback when album cache exists but current artwork is missing`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val lyricsRepository = DeferredQueueLyricsRepository()
        val artworkCacheStore = FakePlayerArtworkCacheStore(
            cachedKeys = setOf("album:local-1:artist a:album a"),
        )
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = lyricsRepository,
            storeScope = scope,
            artworkCacheStore = artworkCacheStore,
        )

        advanceUntilIdle()
        lyricsRepository.complete(
            trackId = "track-1",
            result = resolvedLyricsResult(
                sourceId = "source-track-1",
                line = "lyrics for track-1",
                artworkLocator = "/tmp/track-1-auto.jpg",
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals("/tmp/track-1-auto.jpg", playbackRepository.lastArtworkOverride)
        assertLocalizedEquals("/tmp/track-1-auto.jpg", store.state.value.snapshot.currentDisplayArtworkLocator)
        assertLocalizedEquals("lyrics for track-1", store.state.value.lyrics?.rawPayload)
        scope.cancel()
    }

    @Test
    fun `automatic lyrics artwork overrides playback artwork when navidrome album cache is replaceable placeholder`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleNavidromeSnapshot())
        val lyricsRepository = DeferredQueueLyricsRepository()
        val artworkCacheStore = FakePlayerArtworkCacheStore(
            cachedKeys = setOf("album:nav-source:artist a:album a"),
            replaceablePlaceholderKeys = setOf("album:nav-source:artist a:album a"),
        )
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = lyricsRepository,
            storeScope = scope,
            artworkCacheStore = artworkCacheStore,
        )

        advanceUntilIdle()
        lyricsRepository.complete(
            trackId = "track-1",
            result = resolvedLyricsResult(
                sourceId = "source-track-1",
                line = "lyrics for track-1",
                artworkLocator = "https://cover.example/navidrome.jpg",
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals("https://cover.example/navidrome.jpg", playbackRepository.lastArtworkOverride)
        assertLocalizedEquals(listOf("album:nav-source:artist a:album a"), artworkCacheStore.checkedPlaceholderKeys)
        assertLocalizedEquals("lyrics for track-1", store.state.value.lyrics?.rawPayload)
        scope.cancel()
    }

    @Test
    fun `casting retains lyrics source URL after automatic artwork is cached locally`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val track = sampleSnapshot().currentTrack!!.copy(albumId = null, albumTitle = null, artworkLocator = null)
        val playback = FakeQueuePlaybackRepository(sampleSnapshot().copy(queue = listOf(track), currentIndex = 0))
        val lyrics = DeferredQueueLyricsRepository()
        val castGateway = FakePlayerCastGateway()
        val cache = FakePlayerArtworkCacheStore(emptySet())
        val sourceArtwork = "https://cover.example/lyrics.jpg"
        val store = PlayerStore(
            playbackRepository = playback,
            lyricsRepository = lyrics,
            storeScope = scope,
            artworkCacheStore = cache,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )
        try {
            runCurrent()
            lyrics.complete(track.id, resolvedLyricsResult("source", "line", sourceArtwork))
            advanceUntilIdle()
            assertLocalizedEquals(sourceArtwork, playback.lastArtworkOverride)
            assertLocalizedEquals(sourceArtwork, store.state.value.snapshot.currentDisplayArtworkLocator)
            assertLocalizedEquals(listOf(sourceArtwork), cache.checkedKeys)

            store.dispatch(PlayerIntent.CastToDevice("device-1"))
            advanceUntilIdle()
            assertLocalizedEquals(sourceArtwork, castGateway.lastRequest?.artworkUri)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `direct http cast does not request proxy resolver`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val track = sampleTrack("track-http", "Http Song").copy(
            mediaLocator = "https://example.com/song.mp3",
            relativePath = "song.mp3",
        )
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot().copy(queue = listOf(track)))
        val castGateway = FakePlayerCastGateway()
        val resolver = FakeCastMediaUrlResolver()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = resolver,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()

        assertLocalizedEquals(0, resolver.resolveCallCount)
        assertLocalizedEquals("https://example.com/song.mp3", castGateway.lastRequest?.uri)
        scope.cancel()
    }

    @Test
    fun `non direct cast uses proxy resolver and closes session on stop`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val castGateway = FakePlayerCastGateway()
        val proxySession = FakeCastProxySession()
        val resolver = FakeCastMediaUrlResolver(proxySession)
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = resolver,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        store.dispatch(PlayerIntent.StopCast)
        advanceUntilIdle()

        assertLocalizedEquals(1, resolver.resolveCallCount)
        assertLocalizedEquals(proxySession.uri, castGateway.lastRequest?.uri)
        assertLocalizedEquals(proxySession.mimeType, castGateway.lastRequest?.mimeType)
        assertLocalizedEquals(1, proxySession.closeCallCount)
        scope.cancel()
    }

    @Test
    fun `cast success pauses local playback and effective snapshot mirrors remote playback`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        castGateway.updatePlayback(
            CastPlaybackState(
                positionMs = 12_345L,
                durationMs = 180_000L,
                isPlaying = false,
                canSeek = true,
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals(1, playbackRepository.pauseCallCount)
        assertLocalizedEquals(false, store.state.value.effectiveSnapshot.isPlaying)
        assertLocalizedEquals(12_345L, store.state.value.effectiveSnapshot.positionMs)
        assertLocalizedEquals(emptyList(), playbackRepository.seekCalls)
        scope.cancel()
    }

    @Test
    fun `opening cast sheet while casting keeps remote playback mirrored`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        store.dispatch(PlayerIntent.BeginCastDiscovery)
        advanceUntilIdle()
        castGateway.updatePlayback(
            CastPlaybackState(
                positionMs = 24_000L,
                durationMs = 180_000L,
                isPlaying = true,
                canSeek = true,
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals(1, castGateway.startDiscoveryCallCount)
        assertLocalizedEquals(CastSessionStatus.Casting, store.state.value.castState.status)
        assertLocalizedEquals(true, (store.state.value.castDiscoverySession != null))
        assertLocalizedEquals(24_000L, store.state.value.effectiveSnapshot.positionMs)
        scope.cancel()
    }

    @Test
    fun `recasting queue item keeps effective snapshot on target while connecting`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(
                isPlaying = true,
                canSeek = true,
                positionMs = 73_000L,
            ),
        )
        val castGateway = FakePlayerCastGateway()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        castGateway.completeCastImmediately = false
        store.dispatch(PlayerIntent.SkipNext)
        advanceUntilIdle()

        assertLocalizedEquals(CastSessionStatus.Connecting, store.state.value.castState.status)
        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        assertLocalizedEquals("track-2", store.state.value.effectiveSnapshot.currentTrack?.id)
        assertLocalizedEquals("Second Song", store.state.value.effectiveSnapshot.currentDisplayTitle)
        assertLocalizedEquals(0L, store.state.value.effectiveSnapshot.positionMs)
        assertLocalizedEquals(false, store.state.value.effectiveSnapshot.isPlaying)
        assertLocalizedEquals("Second Song", castGateway.lastRequest?.title)
        scope.cancel()
    }

    @Test
    fun `recasting queue item reloads lyrics for effective track without changing local snapshot`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val lyricsRepository = DeferredQueueLyricsRepository()
        val castGateway = FakePlayerCastGateway()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = lyricsRepository,
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )

        advanceUntilIdle()
        lyricsRepository.complete(
            trackId = "track-1",
            result = resolvedLyricsResult(sourceId = "source-track-1", line = "lyrics for track-1"),
        )
        advanceUntilIdle()
        assertLocalizedEquals("lyrics for track-1", store.state.value.lyrics?.rawPayload)

        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        castGateway.completeCastImmediately = false
        store.dispatch(PlayerIntent.SkipNext)
        advanceUntilIdle()

        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        assertLocalizedEquals("track-2", store.state.value.effectiveSnapshot.currentTrack?.id)
        assertLocalizedEquals(listOf("track-1", "track-2"), lyricsRepository.requestedTrackIds)
        assertLocalizedEquals(null, store.state.value.lyrics)

        lyricsRepository.complete(
            trackId = "track-2",
            result = resolvedLyricsResult(sourceId = "source-track-2", line = "lyrics for track-2"),
        )
        advanceUntilIdle()

        assertLocalizedEquals("track-1", store.state.value.snapshot.currentTrack?.id)
        assertLocalizedEquals("track-2", store.state.value.effectiveSnapshot.currentTrack?.id)
        assertLocalizedEquals("lyrics for track-2", store.state.value.lyrics?.rawPayload)
        assertLocalizedEquals(null, playbackRepository.lastArtworkOverride)
        scope.cancel()
    }

    @Test
    fun `play tracks uses local playback when not casting`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(sampleSnapshot())
        val castGateway = FakePlayerCastGateway()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )
        val tracks = listOf(
            sampleTrack("track-4", "Fourth Song"),
            sampleTrack("track-5", "Fifth Song"),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.PlayTracks(tracks, 1))
        advanceUntilIdle()

        assertLocalizedEquals(tracks, playbackRepository.lastPlayTracks)
        assertLocalizedEquals(1, playbackRepository.lastPlayStartIndex)
        assertLocalizedEquals(0, playbackRepository.prepareExternalPlaybackQueueCallCount)
        assertLocalizedEquals(null, castGateway.lastRequest)
        assertLocalizedEquals("track-5", store.state.value.snapshot.currentTrack?.id)
        scope.cancel()
    }

    @Test
    fun `play tracks while casting prepares external queue and recasts without local playback`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )
        val tracks = listOf(
            sampleTrack("track-4", "Fourth Song"),
            sampleTrack("track-5", "Fifth Song"),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        store.dispatch(PlayerIntent.PlayTracks(tracks, 1))
        advanceUntilIdle()

        assertLocalizedEquals(null, playbackRepository.lastPlayTracks)
        assertLocalizedEquals(1, playbackRepository.prepareExternalPlaybackQueueCallCount)
        assertLocalizedEquals(2, playbackRepository.pauseCallCount)
        assertLocalizedEquals("track-5", playbackRepository.snapshot.value.currentTrack?.id)
        assertLocalizedEquals("track-5", store.state.value.snapshot.currentTrack?.id)
        assertLocalizedEquals("track-5", store.state.value.effectiveSnapshot.currentTrack?.id)
        assertLocalizedEquals("Fifth Song", castGateway.lastRequest?.title)
        assertLocalizedEquals(1, store.state.value.castQueueIndex)
        scope.cancel()
    }

    @Test
    fun `cast controls route play pause and seek to cast gateway`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        store.dispatch(PlayerIntent.TogglePlayPause)
        advanceUntilIdle()
        store.dispatch(PlayerIntent.SeekTo(45_000L))
        advanceUntilIdle()

        assertLocalizedEquals(1, castGateway.pauseCastCallCount)
        assertLocalizedEquals(listOf(45_000L), castGateway.seekCastCalls)
        assertLocalizedEquals(emptyList(), playbackRepository.seekCalls)
        scope.cancel()
    }

    @Test
    fun `cast foreground service starts and updates while casting`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val foregroundService = FakeCastSessionForegroundPlatformService()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
            castSessionForegroundPlatformService = foregroundService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        castGateway.updatePlayback(
            CastPlaybackState(
                positionMs = 32_000L,
                durationMs = 180_000L,
                isPlaying = true,
                canSeek = true,
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals(true, foregroundService.isStarted)
        assertLocalizedEquals("First Song", foregroundService.updateStates.last().snapshot.currentDisplayTitle)
        assertLocalizedEquals(32_000L, foregroundService.updateStates.last().snapshot.positionMs)
        assertLocalizedEquals(CastSessionStatus.Casting, foregroundService.updateStates.last().castState.status)
        scope.cancel()
    }

    @Test
    fun `cast foreground notification callbacks route to cast controls`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val foregroundService = FakeCastSessionForegroundPlatformService()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
            castSessionForegroundPlatformService = foregroundService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        foregroundService.togglePlayPause()
        advanceUntilIdle()
        foregroundService.skipNext()
        advanceUntilIdle()

        assertLocalizedEquals(1, castGateway.pauseCastCallCount)
        assertLocalizedEquals("Second Song", castGateway.lastRequest?.title)
        assertLocalizedEquals(null, playbackRepository.lastPlayQueueIndex)
        scope.cancel()
    }

    @Test
    fun `stop cast stops foreground service`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val foregroundService = FakeCastSessionForegroundPlatformService()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
            castSessionForegroundPlatformService = foregroundService,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        store.dispatch(PlayerIntent.StopCast)
        advanceUntilIdle()

        assertLocalizedEquals(false, foregroundService.isStarted)
        scope.cancel()
    }

    @Test
    fun `remote ended automatically casts next queue item`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val proxySession = FakeCastProxySession()
        val resolver = FakeCastMediaUrlResolver(proxySession)
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = resolver,
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        castGateway.updatePlayback(
            CastPlaybackState(
                positionMs = 180_000L,
                durationMs = 180_000L,
                isPlaying = false,
                canSeek = true,
                isEnded = true,
            ),
        )
        advanceUntilIdle()

        assertLocalizedEquals("Second Song", castGateway.lastRequest?.title)
        assertLocalizedEquals(1, store.state.value.castQueueIndex)
        assertLocalizedEquals(2, resolver.resolveCallCount)
        assertLocalizedEquals(1, proxySession.closeCallCount)
        assertLocalizedEquals(null, playbackRepository.lastPlayQueueIndex)
        scope.cancel()
    }

    @Test
    fun `stop cast resumes local playback from remote position`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val playbackRepository = FakeQueuePlaybackRepository(
            sampleSnapshot().copy(isPlaying = true, canSeek = true),
        )
        val castGateway = FakePlayerCastGateway()
        val store = PlayerStore(
            playbackRepository = playbackRepository,
            lyricsRepository = NoopQueueLyricsRepository(),
            storeScope = scope,
            castGateway = castGateway,
            castMediaUrlResolver = FakeCastMediaUrlResolver(),
        )

        advanceUntilIdle()
        store.dispatch(PlayerIntent.CastToDevice("device-1"))
        advanceUntilIdle()
        castGateway.updatePlayback(
            CastPlaybackState(
                positionMs = 42_000L,
                durationMs = 180_000L,
                isPlaying = true,
                canSeek = true,
            ),
        )
        advanceUntilIdle()
        store.dispatch(PlayerIntent.StopCast)
        advanceUntilIdle()

        assertLocalizedEquals(listOf(42_000L), playbackRepository.seekCalls)
        assertLocalizedEquals(1, playbackRepository.togglePlayPauseCallCount)
        assertLocalizedEquals(1, playbackRepository.pauseCallCount)
        assertLocalizedEquals(null, store.state.value.castQueueIndex)
        scope.cancel()
    }

    private fun sampleSnapshot(): PlaybackSnapshot {
        return PlaybackSnapshot(
            queue = listOf(
                sampleTrack("track-1", "First Song"),
                sampleTrack("track-2", "Second Song"),
                sampleTrack("track-3", "Third Song"),
            ),
            currentIndex = 0,
            mode = PlaybackMode.ORDER,
            durationMs = 180_000L,
        )
    }

    private fun sampleNavidromeSnapshot(): PlaybackSnapshot {
        return sampleSnapshot().copy(
            queue = listOf(
                sampleNavidromeTrack("track-1", "First Song"),
                sampleNavidromeTrack("track-2", "Second Song"),
                sampleNavidromeTrack("track-3", "Third Song"),
            ),
        )
    }

    private fun sampleTrack(id: String, title: String): Track {
        return Track(
            id = id,
            sourceId = "local-1",
            title = title,
            artistName = "Artist A",
            albumTitle = "Album A",
            durationMs = 180_000L,
            mediaLocator = "file:///music/$id.mp3",
            relativePath = "$title.mp3",
        )
    }

    private fun sampleNavidromeTrack(id: String, title: String): Track {
        return Track(
            id = id,
            sourceId = "nav-source",
            title = title,
            artistName = "Artist A",
            albumTitle = "Album A",
            durationMs = 180_000L,
            mediaLocator = buildNavidromeSongLocator("nav-source", id),
            relativePath = "$title.flac",
        )
    }
}

private class FakePlayerArtworkCacheStore(
    private val cachedKeys: Set<String>,
    private val replaceablePlaceholderKeys: Set<String> = emptySet(),
) : ArtworkCacheStore {
    val checkedKeys = mutableListOf<String>()
    val checkedPlaceholderKeys = mutableListOf<String>()

    override suspend fun cache(locator: String, cacheKey: String, policy: ArtworkWritePolicy): ArtworkCacheResult? {
        checkedKeys += cacheKey
        if (policy == ArtworkWritePolicy.MissingOrPlaceholder) checkedPlaceholderKeys += cacheKey
        val changed = cacheKey !in cachedKeys || (policy == ArtworkWritePolicy.MissingOrPlaceholder && cacheKey in replaceablePlaceholderKeys)
        return ArtworkCacheResult("/cache/resolved-cover.jpg", changed)
    }

    override suspend fun hasCached(cacheKey: String): Boolean {
        checkedKeys += cacheKey
        return cacheKey in cachedKeys
    }

    override suspend fun hasReplaceableNavidromePlaceholderCached(cacheKey: String): Boolean {
        checkedPlaceholderKeys += cacheKey
        return cacheKey in replaceablePlaceholderKeys
    }
}

private class FakePlayerCastGateway : CastGateway {
    private val mutableState = MutableStateFlow(
        CastSessionState(
            devices = listOf(CastDevice(id = "device-1", name = "TV")),
        ),
    )

    var lastRequest: CastMediaRequest? = null
        private set
    var playCastCallCount: Int = 0
        private set
    var pauseCastCallCount: Int = 0
        private set
    var startDiscoveryCallCount: Int = 0
        private set
    val seekCastCalls = mutableListOf<Long>()
    var completeCastImmediately: Boolean = true

    override val state: StateFlow<CastSessionState> = mutableState.asStateFlow()
    override val isSupported: Boolean = true

    override suspend fun startDiscovery() {
        startDiscoveryCallCount += 1
    }
    var stopDiscoveryCallCount = 0
    override suspend fun stopDiscovery() { stopDiscoveryCallCount++ }

    override suspend fun cast(deviceId: String, request: CastMediaRequest) {
        lastRequest = request
        mutableState.value = mutableState.value.copy(
            status = CastSessionStatus.Connecting,
            selectedDeviceId = deviceId,
            playback = null,
        )
        if (!completeCastImmediately) return
        mutableState.value = mutableState.value.copy(
            status = CastSessionStatus.Casting,
            selectedDeviceId = deviceId,
            playback = CastPlaybackState(
                durationMs = request.durationMs,
                isPlaying = true,
                canSeek = request.durationMs > 0L,
            ),
        )
    }

    override suspend fun playCast() {
        playCastCallCount += 1
        mutableState.value = mutableState.value.copy(
            playback = mutableState.value.playback?.copy(isPlaying = true)
                ?: CastPlaybackState(isPlaying = true),
        )
    }

    override suspend fun pauseCast() {
        pauseCastCallCount += 1
        mutableState.value = mutableState.value.copy(
            playback = mutableState.value.playback?.copy(isPlaying = false)
                ?: CastPlaybackState(isPlaying = false),
        )
    }

    override suspend fun seekCast(positionMs: Long) {
        seekCastCalls += positionMs
        mutableState.value = mutableState.value.copy(
            playback = mutableState.value.playback?.copy(positionMs = positionMs)
                ?: CastPlaybackState(positionMs = positionMs),
        )
    }

    var stopCastCallCount = 0
    override suspend fun stopCast() {
        stopCastCallCount++
        mutableState.value = mutableState.value.copy(status = CastSessionStatus.Idle, playback = null)
    }

    override suspend fun release() = Unit

    fun updatePlayback(playback: CastPlaybackState) {
        mutableState.value = mutableState.value.copy(playback = playback)
    }

    fun updateStatus(status: CastSessionStatus) {
        mutableState.value = mutableState.value.copy(status = status, selectedDeviceId = "device-1")
    }
}

private class FakeCastMediaUrlResolver(
    private val session: CastProxySession = FakeCastProxySession(),
) : CastMediaUrlResolver {
    var pending: CompletableDeferred<CastProxySession>? = null
    var resolveCallCount: Int = 0
        private set

    override suspend fun resolve(track: Track, snapshot: PlaybackSnapshot): Result<CastProxySession> {
        resolveCallCount += 1
        return Result.success(pending?.await() ?: session)
    }

    override suspend fun release() = Unit
}

private class FakeCastSessionForegroundPlatformService : CastSessionForegroundPlatformService {
    private var callbacks = CastSessionForegroundCallbacks()
    val updateStates = mutableListOf<CastSessionForegroundState>()
    var isStarted: Boolean = false
        private set
    var startCallCount: Int = 0
        private set
    var stopCallCount: Int = 0
        private set

    override fun bind(callbacks: CastSessionForegroundCallbacks) {
        this.callbacks = callbacks
    }

    override suspend fun start() {
        startCallCount += 1
        isStarted = true
    }

    override suspend fun update(state: CastSessionForegroundState) {
        updateStates += state
    }

    override suspend fun stop() {
        stopCallCount += 1
        isStarted = false
    }

    override suspend fun close() = Unit

    suspend fun togglePlayPause() {
        callbacks.togglePlayPause()
    }

    suspend fun skipNext() {
        callbacks.skipNext()
    }

    suspend fun skipPrevious() {
        callbacks.skipPrevious()
    }

    suspend fun stopCast() {
        callbacks.stopCast()
    }
}

private class FakeCastProxySession : CastProxySession {
    override val uri: String = "http://192.168.1.2:3000/cast/stream/token"
    override val mimeType: String = "audio/flac"
    override val durationMs: Long = 180_000L

    var closeCallCount: Int = 0
        private set

    override suspend fun close() {
        closeCallCount += 1
    }
}

private class FakeQueuePlaybackRepository(
    initialSnapshot: PlaybackSnapshot,
    private val hydratedSnapshot: PlaybackSnapshot? = null,
    private val deferHydratedSnapshotPublication: Boolean = false,
    private val hydrationResult: PlaybackHydrationResult =
        if (hydratedSnapshot?.currentTrack != null) {
            PlaybackHydrationResult.Restored(PlaybackLoadToken())
        } else {
            PlaybackHydrationResult.Empty
        },
) : PlaybackRepository {
    private val mutableSnapshot = MutableStateFlow(initialSnapshot)

    var lastPlayTracks: List<Track>? = null
        private set
    val playNextCalls = mutableListOf<Triple<String, Int, String>>()
    var lastPlayStartIndex: Int? = null
        private set
    var lastPlayQueueIndex: Int? = null
        private set
    var prepareExternalPlaybackQueueCallCount: Int = 0
        private set
    var lastArtworkOverride: String? = null
        private set
    var pauseCallCount: Int = 0
        private set
    var togglePlayPauseCallCount: Int = 0
        private set
    val seekCalls = mutableListOf<Long>()

    override val snapshot: StateFlow<PlaybackSnapshot> = mutableSnapshot.asStateFlow()

    fun updateSnapshot(snapshot: PlaybackSnapshot) {
        mutableSnapshot.value = snapshot
    }

    fun publishHydratedSnapshot() {
        hydratedSnapshot?.let { mutableSnapshot.value = it }
    }

    override suspend fun hydratePersistedQueueIfNeeded(): PlaybackHydrationResult {
        if (!deferHydratedSnapshotPublication) {
            publishHydratedSnapshot()
        }
        return hydrationResult
    }

    override suspend fun playTracks(tracks: List<Track>, startIndex: Int) {
        lastPlayTracks = tracks
        lastPlayStartIndex = startIndex
        val targetIndex = startIndex.coerceIn(0, tracks.lastIndex)
        mutableSnapshot.value = mutableSnapshot.value.copy(
            queue = tracks,
            currentIndex = targetIndex,
            durationMs = tracks[targetIndex].durationMs,
            metadataTitle = null,
            metadataArtistName = null,
            metadataAlbumTitle = null,
            metadataArtworkLocator = null,
        )
    }

    override suspend fun playNext(
        track: Track,
        afterIndex: Int,
        afterTrackId: String,
        requireLocalCurrent: Boolean,
    ): Boolean {
        if (requireLocalCurrent && afterIndex != mutableSnapshot.value.currentIndex) return false
        playNextCalls += Triple(track.id, afterIndex, afterTrackId)
        return true
    }

    override suspend fun playTransientTracks(tracks: List<Track>, startIndex: Int) {
        playTracks(tracks, startIndex)
    }

    override suspend fun prepareExternalPlaybackQueue(tracks: List<Track>, startIndex: Int): PlaybackSnapshot? {
        prepareExternalPlaybackQueueCallCount += 1
        if (tracks.isEmpty()) return null
        val targetIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val snapshot = mutableSnapshot.value.copy(
            queue = tracks,
            orderedQueue = tracks,
            currentIndex = targetIndex,
            isPlaying = false,
            positionMs = 0L,
            durationMs = tracks[targetIndex].durationMs,
            canSeek = false,
            metadataTitle = null,
            metadataArtistName = null,
            metadataAlbumTitle = null,
            metadataArtworkLocator = null,
            currentNavidromeAudioQuality = null,
            currentPlaybackAudioFormat = null,
        )
        mutableSnapshot.value = snapshot
        return snapshot
    }

    override suspend fun playQueueIndex(index: Int) {
        lastPlayQueueIndex = index
        val target = mutableSnapshot.value.queue.getOrNull(index) ?: return
        mutableSnapshot.value = mutableSnapshot.value.copy(
            currentIndex = index,
            durationMs = target.durationMs,
            metadataTitle = null,
            metadataArtistName = null,
            metadataAlbumTitle = null,
            metadataArtworkLocator = null,
        )
    }

    override suspend fun togglePlayPause() {
        togglePlayPauseCallCount += 1
        mutableSnapshot.value = mutableSnapshot.value.copy(isPlaying = !mutableSnapshot.value.isPlaying)
    }

    override suspend fun pause() {
        pauseCallCount += 1
        mutableSnapshot.value = mutableSnapshot.value.copy(isPlaying = false)
    }

    override suspend fun skipNext() = Unit

    override suspend fun skipPrevious() = Unit

    override suspend fun seekTo(positionMs: Long) {
        seekCalls += positionMs
        mutableSnapshot.value = mutableSnapshot.value.copy(positionMs = positionMs)
    }

    override suspend fun setVolume(volume: Float) = Unit

    override suspend fun setPlaybackSpeed(speed: Float) {
        mutableSnapshot.value = mutableSnapshot.value.copy(playbackSpeed = speed)
    }

    override suspend fun cycleMode() = Unit

    override suspend fun overrideCurrentTrackArtwork(artworkLocator: String?, expectedTrackId: String?) {
        if (expectedTrackId != null && mutableSnapshot.value.currentTrack?.id != expectedTrackId) return
        lastArtworkOverride = artworkLocator
        val currentIndex = mutableSnapshot.value.currentIndex
        val currentTrack = mutableSnapshot.value.currentTrack ?: return
        val updatedQueue = mutableSnapshot.value.queue.toMutableList()
        updatedQueue[currentIndex] = currentTrack.copy(artworkLocator = artworkLocator ?: currentTrack.artworkLocator)
        mutableSnapshot.value = mutableSnapshot.value.copy(queue = updatedQueue)
    }

    override suspend fun close() = Unit
}

private class NoopQueueLyricsRepository : LyricsRepository {
    override suspend fun getLyrics(track: Track): ResolvedLyricsResult? = null

    override suspend fun searchLyricsCandidates(
        track: Track,
        includeTrackProvidedCandidate: Boolean,
    ): List<LyricsSearchCandidate> = emptyList()

    override suspend fun applyLyricsCandidate(
        trackId: String,
        candidate: LyricsSearchCandidate,
        mode: LyricsSearchApplyMode,
    ): AppliedLyricsResult {
        error("Not used in queue tests")
    }

    override suspend fun searchWorkflowSongCandidates(track: Track): List<WorkflowSongCandidate> = emptyList()

    override suspend fun resolveWorkflowSongCandidate(track: Track, candidate: WorkflowSongCandidate): ResolvedLyricsResult {
        error("Not used in queue tests")
    }

    override suspend fun applyWorkflowSongCandidate(
        trackId: String,
        candidate: WorkflowSongCandidate,
        mode: LyricsSearchApplyMode,
    ): AppliedLyricsResult {
        error("Not used in queue tests")
    }
}

private class RecordingQueueLyricsRepository(
    private val applyResult: AppliedLyricsResult,
) : LyricsRepository {
    override suspend fun getLyrics(track: Track): ResolvedLyricsResult? = null

    override suspend fun searchLyricsCandidates(
        track: Track,
        includeTrackProvidedCandidate: Boolean,
    ): List<LyricsSearchCandidate> = emptyList()

    override suspend fun applyLyricsCandidate(
        trackId: String,
        candidate: LyricsSearchCandidate,
        mode: LyricsSearchApplyMode,
    ): AppliedLyricsResult {
        return applyResult
    }

    override suspend fun searchWorkflowSongCandidates(track: Track): List<WorkflowSongCandidate> = emptyList()

    override suspend fun resolveWorkflowSongCandidate(track: Track, candidate: WorkflowSongCandidate): ResolvedLyricsResult {
        error("Not used in queue tests")
    }

    override suspend fun applyWorkflowSongCandidate(
        trackId: String,
        candidate: WorkflowSongCandidate,
        mode: LyricsSearchApplyMode,
    ): AppliedLyricsResult {
        error("Not used in queue tests")
    }
}

private class DeferredQueueLyricsRepository : LyricsRepository {
    private val pendingResults = mutableMapOf<String, CompletableDeferred<ResolvedLyricsResult?>>()

    val requestedTrackIds = mutableListOf<String>()

    fun complete(trackId: String, result: ResolvedLyricsResult?) {
        pendingResults.getOrPut(trackId) { CompletableDeferred() }.complete(result)
    }

    override suspend fun getLyrics(track: Track): ResolvedLyricsResult? {
        requestedTrackIds += track.id
        return pendingResults.getOrPut(track.id) { CompletableDeferred() }.await()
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
        error("Not used in queue tests")
    }

    override suspend fun searchWorkflowSongCandidates(track: Track): List<WorkflowSongCandidate> = emptyList()

    override suspend fun resolveWorkflowSongCandidate(track: Track, candidate: WorkflowSongCandidate): ResolvedLyricsResult {
        error("Not used in queue tests")
    }

    override suspend fun applyWorkflowSongCandidate(
        trackId: String,
        candidate: WorkflowSongCandidate,
        mode: LyricsSearchApplyMode,
    ): AppliedLyricsResult {
        error("Not used in queue tests")
    }
}

private fun resolvedLyricsResult(
    sourceId: String,
    line: String,
    artworkLocator: String? = null,
): ResolvedLyricsResult {
    return ResolvedLyricsResult(
        document = LyricsDocument(
            lines = listOf(LyricsLine(timestampMs = null, text = line)),
            sourceId = sourceId,
            rawPayload = line,
        ),
        artworkLocator = artworkLocator,
    )
}

package top.iwesley.lyn.music.platform

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import top.iwesley.lyn.music.core.model.LyricsDocument
import top.iwesley.lyn.music.core.model.LyricsLine
import top.iwesley.lyn.music.core.model.LyricsSearchApplyMode
import top.iwesley.lyn.music.core.model.LyricsSearchCandidate
import top.iwesley.lyn.music.core.model.NoopDiagnosticLogger
import top.iwesley.lyn.music.core.model.PlaybackSnapshot
import top.iwesley.lyn.music.core.model.Track
import top.iwesley.lyn.music.core.model.WorkflowSongCandidate
import top.iwesley.lyn.music.data.repository.LyricsChange
import top.iwesley.lyn.music.data.repository.LyricsRepository
import top.iwesley.lyn.music.data.repository.ResolvedLyricsResult
import top.iwesley.lyn.music.domain.parseCachedLyrics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidPlaybackLyricsTest {
    private val track = Track("id", "local", "Song", mediaLocator = "song.mp3", relativePath = "song.mp3")
    private val snapshots = MutableStateFlow(PlaybackSnapshot(queue = listOf(track), currentIndex = 0))
    private val repository = TestLyricsRepository()
    private fun TestScope.share() = sharePlaybackLyrics(
        backgroundScope, snapshots, NoopDiagnosticLogger, StandardTestDispatcher(testScheduler),
    ) { repository }

    @Test fun timedLyricsUseOnlyTheCurrentPrimaryLine() {
        fun line(raw: String, position: Long): String? {
            val snapshot = snapshots.value.copy(positionMs = position)
            return PlaybackLyrics(snapshot.lyricsRequestKey(), parseCachedLyrics("test", raw)).notificationLine(snapshot)
        }
        val bilingual = "[00:01.00]First\n[00:01.00]第二行\n[00:03.00]Next"
        assertNull(line(bilingual, 999))
        assertEquals("First", line(bilingual, 1_000))
        assertEquals("Next", line(bilingual, 3_000))
        val words = "[00:01.00]<00:01.00>你<00:01.30>好"
        assertEquals("你好", line(words, 1_100))
        assertEquals("你好", line(words, 1_500))
        assertNull(line("Plain text", 2_000))
        for (text in listOf("  ", "...", "…", "[Chorus]")) {
            val document = LyricsDocument(listOf(LyricsLine(0, text), LyricsLine(1000, "Next")), sourceId = "test", rawPayload = "")
            assertNull(PlaybackLyrics(snapshots.value.lyricsRequestKey(), document).notificationLine(snapshots.value))
        }
    }

    @Test fun subscribersShareOneRequestAndLastExitClearsSameTrackReplay() = runTest {
        val lyrics = share()
        val enabled = MutableStateFlow(false)
        val notifications = mutableListOf<PlaybackLyrics>()
        lyrics.forNotifications(enabled).onEach { notifications += it }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(0, repository.loads)
        enabled.value = true
        runCurrent()
        assertEquals("Song", notifications.last().notificationLine(snapshots.value))
        val overlay = lyrics.launchIn(backgroundScope)
        snapshots.value = snapshots.value.copy(positionMs = 100, isPlaying = true)
        runCurrent()
        assertEquals(1, repository.loads)
        enabled.value = false
        runCurrent()
        assertEquals(PlaybackLyrics(), notifications.last())
        assertEquals("Song", lyrics.value.notificationLine(snapshots.value))
        overlay.cancel()
        runCurrent()
        assertEquals(0, repository.changes.subscriptionCount.value)
        assertEquals(PlaybackLyrics(), lyrics.value)

        repository.text = "Edited"
        val start = notifications.size
        enabled.value = true
        runCurrent()
        assertEquals(2, repository.loads)
        assertEquals("Edited", notifications.last().notificationLine(snapshots.value))
        assertTrue(notifications.drop(start).none { it.notificationLine(snapshots.value) == "Song" })
    }

    @Test fun offsetChangesReuseOriginalAndContentUpdatesReloadWhilePaused() = runTest {
        val lyrics = share()
        repository.fileOffset = 100
        repository.offset = 200
        lyrics.launchIn(backgroundScope)
        runCurrent()
        assertEquals(300L, lyrics.value.document?.offsetMs)
        repository.offset = -30
        repository.changes.emit(LyricsChange(track.id, contentChanged = false))
        runCurrent()
        assertEquals(70L, lyrics.value.document?.offsetMs)
        assertEquals(1, repository.loads)
        repository.text = "Replaced"
        repository.changes.emit(LyricsChange(track.id, contentChanged = true))
        runCurrent()
        assertEquals("Replaced", lyrics.value.notificationLine(snapshots.value))
        assertEquals(2, repository.loads)
    }

    @Test fun switchingTracksDoesNotWaitForABlockingLookupOrPublishItsLateResult() = runTest {
        val gate = CompletableDeferred<Unit>()
        var firstReturned = false
        repository.beforeLookup = { song ->
            if (song.id == track.id) {
                // Model a synchronous file or network read that cannot stop on cancellation.
                withContext(NonCancellable) { gate.await() }
                firstReturned = true
            }
        }
        val lyrics = share()
        lyrics.launchIn(backgroundScope)
        val next = track.copy(id = "next", title = "Next")
        try {
            runCurrent()
            assertEquals(1, repository.loads)
            snapshots.value = PlaybackSnapshot(queue = listOf(track, next), currentIndex = 1)
            runCurrent()
            assertFalse(firstReturned)
            assertEquals("Next", lyrics.value.notificationLine(snapshots.value))
        } finally {
            gate.complete(Unit)
            runCurrent()
        }
        assertTrue(firstReturned)
        assertEquals("Next", lyrics.value.notificationLine(snapshots.value))
    }

    @Test fun switchCancelsLookupAndFailureDoesNotTerminateObservation() = runTest {
        val gate = CompletableDeferred<Unit>()
        repository.gate = gate
        val lyrics = share()
        lyrics.launchIn(backgroundScope)
        runCurrent()
        assertTrue(lyrics.value.loading)
        repository.gate = null
        repository.fail = true
        snapshots.value = snapshots.value.copy(metadataTitle = "Failed lookup")
        runCurrent()
        assertTrue(repository.firstRequestCancelled)
        assertFalse(lyrics.value.loading)
        assertNull(lyrics.value.document)
        repository.fail = false
        snapshots.value = snapshots.value.copy(metadataTitle = "New song")
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals("New song", lyrics.value.notificationLine(snapshots.value))
    }

    private class TestLyricsRepository : LyricsRepository {
        override val changes = MutableSharedFlow<LyricsChange>()
        var loads = 0
        var beforeLookup: suspend (Track) -> Unit = {}
        var fileOffset = 0L
        var offset = 0L
        var text: String? = null
        var gate: CompletableDeferred<Unit>? = null
        var firstRequestCancelled = false
        var fail = false

        override suspend fun getLyrics(track: Track): ResolvedLyricsResult {
            loads++
            beforeLookup(track)
            gate?.let {
                try {
                    it.await()
                } finally {
                    firstRequestCancelled = !it.isCompleted
                }
            }
            if (fail) error("lookup failed")
            val line = text ?: track.title
            return ResolvedLyricsResult(LyricsDocument(listOf(LyricsLine(0, line)), fileOffset, "test", line))
        }

        override suspend fun readOffset(track: Track, version: String) = offset
        override suspend fun searchLyricsCandidates(track: Track, includeTrackProvidedCandidate: Boolean) = error("unused")
        override suspend fun applyLyricsCandidate(trackId: String, candidate: LyricsSearchCandidate, mode: LyricsSearchApplyMode) = error("unused")
        override suspend fun searchWorkflowSongCandidates(track: Track) = error("unused")
        override suspend fun resolveWorkflowSongCandidate(track: Track, candidate: WorkflowSongCandidate) = error("unused")
        override suspend fun applyWorkflowSongCandidate(trackId: String, candidate: WorkflowSongCandidate, mode: LyricsSearchApplyMode) = error("unused")
    }
}

package top.iwesley.lyn.music.platform

import android.app.Application
import androidx.room.Room
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.iwesley.lyn.music.core.model.PlaybackGateway
import top.iwesley.lyn.music.core.model.PlaybackGatewayState
import top.iwesley.lyn.music.core.model.PlaybackLoadToken
import top.iwesley.lyn.music.core.model.Track
import top.iwesley.lyn.music.data.db.LynMusicDatabase
import top.iwesley.lyn.music.data.db.PlaybackQueueSnapshotEntity
import top.iwesley.lyn.music.data.repository.DefaultPlaybackRepository
import top.iwesley.lyn.music.data.repository.PlaybackHydrationResult

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ServicePlaybackRepositoryTest {
    private val serviceJob = SupervisorJob()
    private val gateway = BlockingGateway()

    @Test
    fun restoredTrackCanPlayAfterHostRecreation() = verifyRestore(autoPlay = false)

    @Test
    fun automaticPlaybackSurvivesHostRecreation() = verifyRestore(autoPlay = true)

    @Test
    fun stoppingServiceCancelsPendingRestore() = withSavedQueue(autoPlay = false) { repository ->
        val restore = async { repository.hydratePersistedQueueIfNeeded() }
        gateway.loading.await()
        serviceJob.cancelAndJoin()
        restore.join()
        assertTrue(restore.isCancelled)
    }

    private fun verifyRestore(autoPlay: Boolean) = withSavedQueue(autoPlay) { repository ->
        val oldHost = Job(coroutineContext.job)
        val first = CoroutineScope(oldHost + Dispatchers.Default).async {
            repository.hydratePersistedQueueIfNeeded()
        }
        gateway.loading.await()
        assertEquals("song", repository.snapshot.value.currentTrack?.id)
        oldHost.cancelAndJoin()
        assertTrue(first.isCancelled)

        val recreated = async(start = CoroutineStart.UNDISPATCHED) {
            repository.hydratePersistedQueueIfNeeded()
        }
        gateway.allowPrepare.complete(Unit)
        assertEquals(PlaybackHydrationResult.ExistingPlayback, recreated.await())
        assertEquals(1, gateway.loadCount)
        assertEquals(30_031L, gateway.state.value.positionMs)
        assertEquals(autoPlay, gateway.state.value.isPlaying)
        if (!autoPlay) repository.togglePlayPause()
        assertTrue(gateway.state.value.isPlaying)
    }

    private fun withSavedQueue(
        autoPlay: Boolean,
        verify: suspend CoroutineScope.(ServicePlaybackRepository) -> Unit,
    ) = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val database = Room.inMemoryDatabaseBuilder<LynMusicDatabase>(context)
            .setQueryCoroutineContext(Dispatchers.Default)
            .build()
        val preferences = AndroidAppPreferencesStore(context)
        preferences.setAutoPlayOnStartup(autoPlay)
        val serviceScope = CoroutineScope(serviceJob + Dispatchers.Default)
        val repository = ServicePlaybackRepository(
            DefaultPlaybackRepository(database, gateway, preferences, serviceScope, hydrateImmediately = false),
            serviceScope,
            MutableStateFlow(PlaybackLyrics()),
        )
        try {
            database.playbackQueueSnapshotDao().upsert(
                PlaybackQueueSnapshotEntity(
                    queueTrackIds = """["song"]""",
                    queueTracksJson = """[{"id":"song","sourceId":"local","title":"Song","mediaLocator":"song.mp3"}]""",
                    currentIndex = 0,
                    positionMs = 30_031L,
                    mode = "ORDER",
                    updatedAt = 1L,
                ),
            )
            withTimeout(10_000) { verify(repository) }
        } finally {
            repository.close()
            serviceJob.cancelAndJoin()
            database.close()
        }
    }

    private class BlockingGateway : PlaybackGateway {
        override val state = MutableStateFlow(PlaybackGatewayState())
        val loading = CompletableDeferred<Unit>()
        val allowPrepare = CompletableDeferred<Unit>()
        var loadCount = 0

        override suspend fun load(track: Track, playWhenReady: Boolean, startPositionMs: Long, loadToken: PlaybackLoadToken) {
            loadCount++
            loading.complete(Unit)
            allowPrepare.await()
            state.value = PlaybackGatewayState(isPlaying = playWhenReady, positionMs = startPositionMs)
        }

        override suspend fun play() {
            state.value = state.value.copy(isPlaying = true)
        }

        override suspend fun pause() = Unit
        override suspend fun seekTo(positionMs: Long) = Unit
        override suspend fun setVolume(volume: Float) = Unit
        override suspend fun release() = Unit
    }
}

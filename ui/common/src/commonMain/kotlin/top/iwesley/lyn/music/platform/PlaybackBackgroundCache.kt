package top.iwesley.lyn.music.platform

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.iwesley.lyn.music.core.model.PlayerArtworkBackgroundSpec

data class PlaybackBackgroundCacheKey(
    val target: String,
    val targetVersion: String?,
    val cacheVersion: Long,
)

data class PreparedPlaybackBackgroundEntry(
    val blurredBitmap: ImageBitmap,
    val spec: PlayerArtworkBackgroundSpec,
    val sizeBytes: Long,
    val nativeHandle: Any? = null,
    val lyricsShareSpec: PlayerArtworkBackgroundSpec = spec,
)

/**
 * Byte-budget LRU cache for prepared offline-blurred player backgrounds.
 * Keeps a lock-free volatile snapshot for instant [peek] during composition
 * while serializing LRU order updates and eviction via [Mutex].
 */
internal class PlaybackBackgroundLruCache<K, V>(
    val maxBytes: Long = DEFAULT_PLAYBACK_BACKGROUND_CACHE_MAX_BYTES,
    private val sizeOf: (V) -> Long,
) {
    private val mutex = Mutex()
    private val entries = LinkedHashMap<K, V>()
    private var currentBytes: Long = 0L

    @Volatile
    private var snapshot: Map<K, V> = emptyMap()

    fun peek(key: K): V? = snapshot[key]

    suspend fun get(key: K): V? = mutex.withLock {
        val existing = entries.remove(key) ?: return@withLock null
        entries[key] = existing
        existing
    }

    suspend fun put(key: K, value: V) = mutex.withLock {
        val itemSize = sizeOf(value).coerceAtLeast(0L)
        entries.remove(key)?.let { previous ->
            currentBytes -= sizeOf(previous).coerceAtLeast(0L)
        }
        if (itemSize <= maxBytes) {
            entries[key] = value
            currentBytes += itemSize
            trimToBudgetLocked()
        }
        snapshot = entries.toMap()
    }

    suspend fun clear() = mutex.withLock {
        entries.clear()
        currentBytes = 0L
        snapshot = emptyMap()
    }

    suspend fun totalBytes(): Long = mutex.withLock { currentBytes }

    suspend fun size(): Int = mutex.withLock { entries.size }

    private fun trimToBudgetLocked() {
        val iterator = entries.entries.iterator()
        while (currentBytes > maxBytes && iterator.hasNext()) {
            val eldest = iterator.next()
            currentBytes -= sizeOf(eldest.value).coerceAtLeast(0L)
            iterator.remove()
        }
    }
}

internal object SharedPlaybackBackgroundCaches {
    val tracks = PlaybackBackgroundLruCache<PlaybackBackgroundCacheKey, PreparedPlaybackBackgroundEntry>(
        maxBytes = platformPlaybackBackgroundCacheMaxBytes,
        sizeOf = PreparedPlaybackBackgroundEntry::sizeBytes,
    )

    private val defaultFallbackMutex = Mutex()

    @Volatile
    private var cachedDefaultFallback: PreparedPlaybackBackgroundState.Fallback? = null

    fun peekDefaultFallback(): PreparedPlaybackBackgroundState.Fallback? = cachedDefaultFallback

    suspend fun getOrPrepareDefaultFallback(
        prepare: suspend () -> PreparedPlaybackBackgroundState.Fallback,
    ): PreparedPlaybackBackgroundState.Fallback {
        cachedDefaultFallback?.let { return it }
        return defaultFallbackMutex.withLock {
            cachedDefaultFallback?.let { return@withLock it }
            val prepared = prepare()
            if (prepared.blurredBitmap != null) {
                cachedDefaultFallback = prepared
            }
            prepared
        }
    }
}

internal expect val platformPlaybackBackgroundCacheMaxBytes: Long

internal const val DEFAULT_PLAYBACK_BACKGROUND_CACHE_MAX_BYTES: Long = 2L * 1024L * 1024L

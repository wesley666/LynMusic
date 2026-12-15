package top.iwesley.lyn.music.core.model

import kotlinx.coroutines.flow.Flow

const val MEDIA_STORE_SOURCE_ID = "mediastore"

val mediaStoreSizeOptionsKb = listOf(0, 500, 1024, 2048, 5120)

data class MediaStoreFilter(
    val minimumKb: Int = 1024,
    val excludedFolders: Set<String> = emptySet(),
) {
    private val excludedKeys = excludedFolders.mapTo(mutableSetOf()) { it.lowercase() }

    fun toggleFolder(path: String): MediaStoreFilter {
        val key = path.lowercase()
        val folders = if (key in excludedKeys) {
            excludedFolders.filterNotTo(mutableSetOf()) { it.lowercase() == key }
        } else excludedFolders + path
        return copy(excludedFolders = folders)
    }

    fun accepts(path: String, size: Long): Boolean {
        if (minimumKb > 0 && size <= minimumKb * 1024L) return false
        if (excludedFolders.isEmpty()) return true
        val key = path.lowercase()
        var slash = key.indexOf('/')
        while (slash >= 0) {
            if (key.substring(0, slash) in excludedKeys) return false
            slash = key.indexOf('/', slash + 1)
        }
        return true
    }
}

data class MediaStoreEditor(val filter: MediaStoreFilter, val folders: List<String>)

data class MediaStoreSong(val mediaId: Long, val candidate: ImportedTrackCandidate)

interface MediaStoreGateway {
    val changes: Flow<Unit>
    fun hasPermission(): Boolean
    fun readFilter(): MediaStoreFilter
    fun saveFilter(filter: MediaStoreFilter?)
    suspend fun query(progress: ImportScanProgressSink): List<MediaStoreSong>
}

fun mediaStoreDisplayPath(path: String, internalStorage: String): String {
    val volume = path.substringBefore('/')
    val label = if (volume == "primary") internalStorage else volume.uppercase()
    return label + path.removePrefix(volume)
}

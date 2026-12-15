package top.iwesley.lyn.music.core.model

import top.iwesley.lyn.music.deriveLibraryFolderTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MediaStoreSourceTest {
    @Test
    fun fallbackUriDoesNotProduceFictitiousFolders() {
        val uri = "content://media/external/audio/media/54"
        val track = Track("track", MEDIA_STORE_SOURCE_ID, "Song", mediaLocator = uri, relativePath = uri)
        val tree = deriveLibraryFolderTree(listOf(track), emptyMap())
        assertEquals(1, tree.folderCount)
        assertEquals(1, tree.rootFolders.single().directTrackCount)
    }

    @Test
    fun minimumIsStrictAndExcludedFoldersMatchWholeSegments() {
        val filter = MediaStoreFilter().toggleFolder("primary/Music")
        assertFalse(filter.accepts("primary/Other/a.mp3", 1_048_576L))
        assertTrue(filter.accepts("primary/Music2/b.mp3", 1_048_577L))
        assertFalse(filter.accepts("primary/Music/Album/b.mp3", 1_048_577L))
        assertTrue(filter.accepts("usb/Music/Album/b.mp3", 1_048_577L))
        assertTrue(filter.copy(minimumKb = 0).accepts("primary/a.mp3", 0))
        assertEquals(MediaStoreFilter(), filter.toggleFolder("primary/Music"))
        assertEquals("Internal/Abc", mediaStoreDisplayPath("primary/Abc", "Internal"))
        assertEquals("AB-CD/Abc", mediaStoreDisplayPath("ab-cd/Abc", "Internal"))
    }

    @Test
    fun exclusionsIgnoreCaseButRespectFolderBoundariesAndVolume() {
        val filter = MediaStoreFilter(minimumKb = 0).toggleFolder("7942-b7df/Music")
        assertFalse(filter.accepts("7942-B7DF/MUSIC/Album/song.mp3", 1))
        assertTrue(filter.accepts("7942-B7DF/Music2/song.mp3", 1))
        assertTrue(filter.accepts("primary/MUSIC/song.mp3", 1))
        assertTrue(filter.toggleFolder("7942-B7DF/music").excludedFolders.isEmpty())
    }

    @Test
    fun mediaStoreArtworkIsPerSongAndVersionWhileOtherSourcesStillShareAlbumArt() {
        val track = Track("a", MEDIA_STORE_SOURCE_ID, "A", mediaLocator = "content://media/1",
            relativePath = "primary/a.mp3", albumId = "same", artworkLocator = "content://media/1")
        val key = trackArtworkCacheKey(track)
        assertNotEquals(key, trackArtworkCacheKey(track.copy(id = "b")))
        assertNotEquals(key, trackArtworkCacheKey(track.copy(modifiedAt = 1)))
        assertNotEquals(key, trackArtworkCacheKey(track.copy(sizeBytes = 2)))
        assertNotEquals(key, trackArtworkCacheKey(track.copy(artworkLocator = "content://media/2")))
        val local = track.copy(sourceId = "local")
        assertEquals(trackArtworkCacheKey(local), trackArtworkCacheKey(local.copy(id = "b", artworkLocator = "other")))
    }
}

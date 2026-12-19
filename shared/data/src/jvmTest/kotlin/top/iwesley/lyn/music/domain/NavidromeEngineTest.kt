package top.iwesley.lyn.music.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFails
import top.iwesley.lyn.music.core.model.NavidromeScanStats
import kotlin.test.assertNull
import kotlin.test.assertTrue
import top.iwesley.lyn.music.core.model.LyricsHttpClient
import top.iwesley.lyn.music.core.model.LyricsHttpResponse
import top.iwesley.lyn.music.core.model.LyricsRequest
import top.iwesley.lyn.music.core.model.NavidromeSourceDraft

class NavidromeEngineTest {
    @Test
    fun replayGainComesFromNativeOrOpenSubsonicFields() = runTest {
        val page = """[{"id":"a","path":"a.flac","rgTrackGain":-4.5,"rgTrackPeak":0.81,"rgAlbumGain":0}]"""
        val http = ProbeNavidromeHttpClient("1", songPages = listOf(page))
        val scan = scanNavidromeLibrary(navidromeDraft(), "source", http, setOf("flac"))
        val gain = scan.tracks.single().replayGain
        assertEquals(-4.5, gain?.trackGain)
        assertEquals(0.81, gain?.trackPeak)
        assertEquals(0.0, gain?.albumGain)
        val song = Json.parseToJsonElement("""{"replayGain":{"trackGain":0,"albumGain":-2,"trackPeak":0}}""")
        val tags = song.jsonObject.subsonicReplayGain()
        assertEquals(0.0, tags?.targetDb())
        assertNull(tags?.trackPeak)
        assertNull(Json.parseToJsonElement("""{"replayGain":{"fallbackGain":-7}}""").jsonObject.subsonicReplayGain())
    }

    private val resolved = NavidromeResolvedSource("https://navidrome.example", username = "user", password = "password")

    @Test
    fun `native stats page by path with a single login and normalize missing and zero values`() = runTest {
        val first = (1..1000).joinToString(",", "[", "]") { """{"id":"$it"}""" }
        val http = ProbeNavidromeHttpClient(
            "1001", songPages = listOf(first, """[{"id":"last","playCount":4,"playDate":"0001-01-01T00:00:00Z"}]"""),
        )
        val songs = fetchNavidromePlaybackStats(http, resolved)
        assertEquals(1001, songs.size)
        assertEquals(0, songs.first().playCount)
        assertEquals(4, songs.last().playCount)
        assertEquals(0L, songs.last().lastPlayedAt)
        assertEquals(1, http.urls.count { it.endsWith("/auth/login") })
        assertTrue(http.urls.last().contains("_start=1000"))
        assertTrue(http.urls.last().contains("_sort=path"))
        val empty = ProbeNavidromeHttpClient("0", songPages = listOf("[]"))
        assertTrue(fetchNavidromePlaybackStats(empty, resolved).isEmpty())
    }

    @Test
    fun `optional song album ids may be missing null or blank without losing playback counts`() = runTest {
        val page = """[
            {"id":"a","playCount":1},
            {"id":"b","albumId":null,"playCount":2},
            {"id":"c","albumId":"","playCount":3},
            {"id":"d","albumId":"  ","playCount":4},
            {"id":"e","albumId":"album","playCount":5}
        ]"""
        val songs = fetchNavidromePlaybackStats(ProbeNavidromeHttpClient(null, songPages = listOf(page)), resolved)
        assertEquals(listOf(null, null, null, null, "album"), songs.map { it.albumId })
        assertEquals(listOf(1, 2, 3, 4, 5), songs.map { it.playCount })
        val invalid = ProbeNavidromeHttpClient("1", songPages = listOf("""[{"id":"a","albumId":123}]"""))
        assertFails { fetchNavidromePlaybackStats(invalid, resolved) }
    }

    @Test
    fun `native scan and stats follow total count across short pages using actual offsets`() = runTest {
        val pages = listOf(
            """[{"id":"a","path":"a.flac","albumId":null},{"id":"b","path":"b.flac","albumId":""}]""",
            """[{"id":"c","path":"c.flac"},{"id":"d","path":"d.flac"}]""",
            """[{"id":"e","path":"e.flac","playCount":7}]""",
        )
        val scanHttp = ProbeNavidromeHttpClient("5", songPages = pages)
        val scan = scanNavidromeLibraryStreaming(navidromeDraft(), "source", scanHttp, setOf("flac"))
        val statsHttp = ProbeNavidromeHttpClient("5", songPages = pages)
        val songs = fetchNavidromePlaybackStats(statsHttp, resolved)
        assertEquals(5, scan.importedTrackCount)
        assertEquals(listOf("a", "b", "c", "d", "e"), songs.map { it.songId })
        assertEquals(7, songs.last().playCount)
        assertEquals(songs, (scan.navidromeStats as NavidromeScanStats.Complete).songs)
        for (http in listOf(scanHttp, statsHttp)) {
            val offsets = http.urls.mapNotNull { io.ktor.http.parseUrl(it)?.parameters?.get("_start") }
            assertEquals(listOf("0", "2", "4"), offsets)
        }
    }

    @Test
    fun `native scan rejects an empty page before the advertised total`() = runTest {
        val http = ProbeNavidromeHttpClient("3")
        assertFails { scanNavidromeLibraryStreaming(navidromeDraft(), "source", http, setOf("flac")) }
        assertTrue(http.urls.last().contains("_start=1"))
    }

    @Test
    fun `invalid stats discard the snapshot without aborting a native music scan`() = runTest {
        for (fields in listOf(""""playDate":"bad"""", """"playCount":-1""", """"playCount":null""")) {
            val http = ProbeNavidromeHttpClient("1", songPages = listOf("""[{"id":"a","path":"a.flac",$fields}]"""))
            val scan = scanNavidromeLibraryStreaming(navidromeDraft(), "source", http, setOf("flac"))
            assertEquals(1, scan.importedTrackCount)
            assertEquals(NavidromeScanStats.Invalid, scan.navidromeStats)
        }
        val scan = scanNavidromeLibraryStreaming(navidromeDraft(), "source", ProbeNavidromeHttpClient("1"), setOf("flac"))
        assertEquals("song-1", (scan.navidromeStats as NavidromeScanStats.Complete).songs.single().songId)
    }

    @Test
    fun `incomplete duplicate or failed native pages cannot overwrite history or switch protocol`() = runTest {
        val page = (1..1000).joinToString(",", "[", "]") { """{"id":"$it"}""" }
        for (http in listOf(
            ProbeNavidromeHttpClient("3"),
            ProbeNavidromeHttpClient("invalid"),
            ProbeNavidromeHttpClient(null, songPages = listOf(page, page)),
            ProbeNavidromeHttpClient(null, songPages = listOf(page), nativeSongStatusCode = 404, failPage = 1),
            ProbeNavidromeHttpClient(null, nativeSongStatusCode = 401),
        )) {
            assertFails { fetchNavidromePlaybackStats(http, resolved) }
            assertFalse(http.urls.any { it.contains("/rest/search3") })
        }
    }

    @Test
    fun `legacy server and unsupported native API use search3 without total header`() = runTest {
        for (http in listOf(
            ProbeNavidromeHttpClient(null, serverVersion = "0.43.0"),
            ProbeNavidromeHttpClient(null, nativeSongStatusCode = 404),
        )) {
            val song = fetchNavidromePlaybackStats(http, resolved).single()
            assertEquals(8, song.playCount)
            assertTrue(song.lastPlayedAt > 0L)
            val parameters = requireNotNull(io.ktor.http.parseUrl(http.urls.last())).parameters
            assertEquals("", parameters["query"])
            assertEquals("1000", parameters["songCount"])
            assertEquals("0", parameters["songOffset"])
        }
    }

    @Test
    fun `probe library supports online paging when native page omits total count`() = runTest {
        val probe = probeNavidromeLibrary(
            draft = navidromeDraft(),
            httpClient = ProbeNavidromeHttpClient(totalTrackCountHeader = null),
        )

        assertNull(probe.totalTrackCount)
        assertTrue(probe.supportsOnlineLibraryPaging)
    }

    @Test
    fun `probe library uses native total count header`() = runTest {
        val probe = probeNavidromeLibrary(
            draft = navidromeDraft(),
            httpClient = ProbeNavidromeHttpClient(totalTrackCountHeader = "50000"),
        )

        assertEquals(50_000, probe.totalTrackCount)
        assertTrue(probe.supportsOnlineLibraryPaging)
    }

    @Test
    fun `probe library rejects legacy navidrome for online paging`() = runTest {
        val probe = probeNavidromeLibrary(
            draft = navidromeDraft(),
            httpClient = ProbeNavidromeHttpClient(
                totalTrackCountHeader = null,
                serverVersion = "0.43.0",
            ),
        )

        assertNull(probe.totalTrackCount)
        assertFalse(probe.supportsOnlineLibraryPaging)
    }

    @Test
    fun `probe library rejects incompatible native song page for online paging`() = runTest {
        val probe = probeNavidromeLibrary(
            draft = navidromeDraft(),
            httpClient = ProbeNavidromeHttpClient(
                totalTrackCountHeader = null,
                nativeSongStatusCode = 404,
            ),
        )

        assertNull(probe.totalTrackCount)
        assertFalse(probe.supportsOnlineLibraryPaging)
    }
}

private class ProbeNavidromeHttpClient(
    private val totalTrackCountHeader: String?,
    private val serverVersion: String = "0.55.0",
    private val nativeSongStatusCode: Int = 200,
    private val songPages: List<String> = listOf("""[{"id":"song-1","title":"Song","path":"Music/Song.flac"}]"""),
    private val failPage: Int = 0,
) : LyricsHttpClient {
    val urls = mutableListOf<String>()
    private var page = 0

    override suspend fun request(request: LyricsRequest): Result<LyricsHttpResponse> {
        urls += request.url
        return Result.success(
            when {
                request.url.contains("/rest/ping") -> LyricsHttpResponse(
                    statusCode = 200,
                    body = """
                        {
	                          "subsonic-response": {
	                            "status": "ok",
	                            "type": "navidrome",
	                            "serverVersion": "$serverVersion"
	                          }
	                        }
                    """.trimIndent(),
                )

                request.url.endsWith("/auth/login") -> LyricsHttpResponse(
                    statusCode = 200,
                    body = """{"token":"native-token"}""",
                )

                request.url.contains("/api/song") -> LyricsHttpResponse(
                    statusCode = if (page == failPage) nativeSongStatusCode else 200,
                    body = songPages.getOrNull(page++) ?: "[]",
                    headers = totalTrackCountHeader?.let { mapOf("X-Total-Count" to it) }.orEmpty(),
                )

                request.url.contains("/rest/search3") -> LyricsHttpResponse(
                    statusCode = 200,
                    body = """{"subsonic-response":{"status":"ok","searchResult3":{"song":[
                        {"id":"song-1","played":"2026-01-01T12:00:00Z","playCount":8}
                    ]}}}""",
                )
                else -> error("Unexpected request")
            },
        )
    }
}

private fun navidromeDraft(): NavidromeSourceDraft {
    return NavidromeSourceDraft(
        label = "Navidrome",
        baseUrl = "https://navidrome.example",
        username = "user",
        password = "password",
    )
}

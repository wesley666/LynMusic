package top.iwesley.lyn.music.data.repository

import androidx.room.Room
import io.ktor.http.parseUrl
import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import top.iwesley.lyn.music.core.model.ImportStreamingScanReport
import top.iwesley.lyn.music.core.model.ImportedTrackCandidate
import top.iwesley.lyn.music.core.model.LyricsHttpClient
import top.iwesley.lyn.music.core.model.LyricsHttpResponse
import top.iwesley.lyn.music.core.model.LyricsRequest
import top.iwesley.lyn.music.core.model.NavidromeScanStats
import top.iwesley.lyn.music.core.model.NavidromeSongStat
import top.iwesley.lyn.music.core.model.NoopDiagnosticLogger
import top.iwesley.lyn.music.domain.RemoteSourceAddressSelector
import top.iwesley.lyn.music.core.model.SecureCredentialStore
import top.iwesley.lyn.music.core.model.EmbyCredential
import top.iwesley.lyn.music.core.model.buildEmbySongLocator
import top.iwesley.lyn.music.core.model.buildNavidromeSongLocator
import top.iwesley.lyn.music.data.db.AlbumEntity
import top.iwesley.lyn.music.data.db.DailyRecommendationEntity
import top.iwesley.lyn.music.data.db.FavoriteTrackEntity
import top.iwesley.lyn.music.data.db.ImportSourceEntity
import top.iwesley.lyn.music.data.db.LynMusicDatabase
import top.iwesley.lyn.music.data.db.TrackEntity
import top.iwesley.lyn.music.data.db.TrackPlaybackStatsEntity
import top.iwesley.lyn.music.data.db.buildLynMusicDatabase
import top.iwesley.lyn.music.domain.serializeEmbyCredential

class MyRepositoryTest {

    @Test
    fun `local recent tracks and albums are sorted by last played and hide disabled sources`() = runTest {
        val database = createMyTestDatabase()
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
        )

        try {
            seedSource(database, sourceId = "local-1", type = "LOCAL_FOLDER", enabled = true)
            seedSource(database, sourceId = "local-disabled", type = "LOCAL_FOLDER", enabled = false)
            seedSource(database, sourceId = "local-2", type = "LOCAL_FOLDER", enabled = true)
            database.albumDao().upsertAll(
                listOf(
                    albumEntity("album-new", "New Album"),
                    albumEntity("album-old", "Old Album"),
                    albumEntity("album-disabled", "Hidden Album"),
                ),
            )
            database.trackDao().upsertAll(
                listOf(
                    trackEntity("track-old", "local-1", "Old Song", "album-old", "Old Album"),
                    trackEntity("other-copy", "local-2", "New Song", "album-new", "New Album"),
                    trackEntity("track-new", "local-1", "New Song", "album-new", "New Album"),
                    trackEntity("track-disabled", "local-disabled", "Hidden Song", "album-disabled", "Hidden Album"),
                ),
            )
            database.trackPlaybackStatsDao().setPlayStats("track-old", "local-1", playCount = 1, lastPlayedAt = 100L)
            database.trackPlaybackStatsDao().setPlayStats("track-new", "local-1", playCount = 2, lastPlayedAt = 300L)
            database.trackPlaybackStatsDao()
                .setPlayStats("track-disabled", "local-disabled", playCount = 3, lastPlayedAt = 500L)
            database.albumPlaybackStatsDao().setPlayStats("local-1", "album-old", playCount = 1, lastPlayedAt = 100L)
            database.albumPlaybackStatsDao().setPlayStats("local-1", "album-new", playCount = 2, lastPlayedAt = 300L)
            database.albumPlaybackStatsDao().setPlayStats("local-disabled", "album-disabled", playCount = 3, lastPlayedAt = 500L)

            database.albumPlaybackStatsDao().setPlayStats("local-disabled", "album-old", playCount = 9, lastPlayedAt = 900L)
            database.albumPlaybackStatsDao().setPlayStats("local-2", "album-new", playCount = 5, lastPlayedAt = 250L)
            val recentTracks = repository.recentTracks.first()
            val recentAlbums = repository.recentAlbums.first()

            assertEquals(listOf("track-new", "track-old"), recentTracks.map { it.track.id })
            assertEquals(listOf("album-new", "album-old"), recentAlbums.map { it.album.id })
            assertEquals(listOf(2, 1), recentAlbums.map { it.playCount })
        } finally {
            database.close()
        }
    }

    @Test
    fun `navidrome refresh requests recent albums and stores server played stats`() = runTest {
        val database = createMyTestDatabase()
        val httpClient = RecordingMyHttpClient(
            albumListBody = navidromeAlbumListBody(),
            albumBody = navidromeAlbumBody(),
        )
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(mutableMapOf("nav-cred" to "secret")),
            httpClient = httpClient,
        )

        try {
            seedSource(database, sourceId = "nav-source", type = "NAVIDROME", enabled = true)
            database.albumDao().upsertAll(listOf(albumEntity("album-nav", "Server Album")))
            database.trackDao().upsertAll(
                listOf(
                    trackEntity(
                        trackId = navidromeTrackIdFor("nav-source", "song-1"),
                        sourceId = "nav-source",
                        title = "Server Song",
                        albumId = "album-nav",
                        albumTitle = "Server Album",
                        mediaLocator = buildNavidromeSongLocator("nav-source", "song-1"),
                    ),
                ),
            )
            database.trackPlaybackStatsDao().setPlayStats(
                trackId = navidromeTrackIdFor("nav-source", "song-1"),
                sourceId = "nav-source",
                playCount = 1,
                lastPlayedAt = 100L,
            )

            val result = repository.refreshNavidromeRecentPlays()

            assertTrue(result.isSuccess)
            assertEquals(listOf("ping", "login", "song", "getAlbumList2"), httpClient.requestedEndpoints)
            assertEquals("recent", httpClient.requests.last().query("type"))
            val trackStats = database.trackPlaybackStatsDao().getByTrackId(
                navidromeTrackIdFor("nav-source", "song-1"),
            )
            val albumStats = database.albumPlaybackStatsDao().getByAlbumId("nav-source", "album-nav")
            assertEquals(7, trackStats?.playCount)
            assertEquals(playedAt("2026-04-30T10:05:00Z"), trackStats?.lastPlayedAt)
            assertEquals(4, albumStats?.playCount)
            assertEquals(playedAt("2026-04-30T10:00:00Z"), albumStats?.lastPlayedAt)
        } finally {
            database.close()
        }
    }

    @Test
    fun `navidrome refresh failure keeps local recent stats available`() = runTest {
        val database = createMyTestDatabase()
        val httpClient = RecordingMyHttpClient(failEndpoint = "song")
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(mutableMapOf("nav-cred" to "secret")),
            httpClient = httpClient,
        )

        try {
            seedSource(database, sourceId = "nav-source", type = "NAVIDROME", enabled = true)
            database.albumDao().upsertAll(listOf(albumEntity("album-nav", "Cached Album")))
            database.trackDao().upsertAll(
                listOf(
                    trackEntity(
                        trackId = navidromeTrackIdFor("nav-source", "song-1"),
                        sourceId = "nav-source",
                        title = "Cached Song",
                        albumId = "album-nav",
                        albumTitle = "Cached Album",
                        mediaLocator = buildNavidromeSongLocator("nav-source", "song-1"),
                    ),
                ),
            )
            database.trackPlaybackStatsDao().setPlayStats(
                trackId = navidromeTrackIdFor("nav-source", "song-1"),
                sourceId = "nav-source",
                playCount = 2,
                lastPlayedAt = 200L,
            )

            val result = repository.refreshNavidromeRecentPlays()
            val recentTracks = repository.recentTracks.first()

            assertTrue(result.isFailure)
            assertEquals(listOf("ping", "login", "song"), httpClient.requestedEndpoints)
            assertEquals(listOf("Cached Song"), recentTracks.map { it.track.title })
        } finally {
            database.close()
        }
    }

    @Test
    fun `navidrome refresh skips online mode sources`() = runTest {
        val database = createMyTestDatabase()
        val httpClient = RecordingMyHttpClient(
            albumListBody = navidromeAlbumListBody(),
            albumBody = navidromeAlbumBody(),
        )
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(mutableMapOf("nav-cred" to "secret")),
            httpClient = httpClient,
        )

        try {
            seedSource(
                database,
                sourceId = "nav-online",
                type = "NAVIDROME",
                enabled = true,
                indexMode = "ONLINE",
            )

            val result = repository.refreshNavidromeRecentPlays()

            assertTrue(result.isSuccess)
            assertEquals(emptyList(), httpClient.requestedEndpoints)
        } finally {
            database.close()
        }
    }

    @Test
    fun `scan reuses song stats and maps one server album to multiple local albums`() = runTest {
        val db = createMyTestDatabase()
        val http = RecordingMyHttpClient(
            albumListBody = """{"subsonic-response":{"status":"ok","albumList2":{"album":[{"id":"remote-album-1","playCount":4}]}}}""",
        )
        val credentials = MyCredentialStore(mutableMapOf("nav-cred" to "secret"))
        val sync = NavidromePlaybackStatsSynchronizer(db, credentials, http, NoopDiagnosticLogger, RemoteSourceAddressSelector(), backgroundScope)
        try {
            seedSource(db, "nav", "NAVIDROME", true)
            val source = checkNotNull(db.importSourceDao().getById("nav"))
            fun id(song: String) = navidromeTrackIdFor("nav", song)
            db.trackDao().upsertAll(listOf("a", "b", "c", "d", "e").map {
                trackEntity(id(it), "nav", it, it, it)
            })
            val tracks = db.trackPlaybackStatsDao()
            val albums = db.albumPlaybackStatsDao()
            for (key in listOf("c", "d", "e")) tracks.setPlayStats(id(key), "nav", 9, if (key == "d") 500 else 50)
            albums.setPlayStats("nav", "c", 9, 50)
            albums.setPlayStats("nav", "d", 9, 500)
            albums.setPlayStats("other", "c", 9, 50)
            val snapshot = NavidromeScanStats.Complete(listOf(
                NavidromeSongStat("a", "remote-album-1", 7, 100),
                NavidromeSongStat("b", "remote-album-1", 5, 0),
                NavidromeSongStat("c", null, 0, 0),
                NavidromeSongStat("d", null, 1, 10),
                NavidromeSongStat("unknown", null, 8, 10),
            ))
            sync.refresh(source, snapshot, scannedAt = 500)
            sync.refresh(source, NavidromeScanStats.Invalid, scannedAt = 500)
            assertEquals(listOf("getAlbumList2"), http.requestedEndpoints)
            assertEquals(4, albums.getByAlbumId("nav", "a")?.playCount)
            assertEquals(100L, albums.getByAlbumId("nav", "b")?.lastPlayedAt)
            assertNull(albums.getByAlbumId("nav", "c"))
            assertEquals(9, albums.getByAlbumId("nav", "d")?.playCount)
            assertEquals(9, albums.getByAlbumId("other", "c")?.playCount)
            assertNull(tracks.getByTrackId(id("c")))
            assertNull(tracks.getByTrackId(id("unknown")))
            assertEquals(9, tracks.getByTrackId(id("d"))?.playCount)
            assertEquals(9, tracks.getByTrackId(id("e"))?.playCount)
            assertEquals(5, tracks.getByTrackId(id("b"))?.playCount)
            val repository = RoomMyRepository(db, credentials, http)
            assertEquals(listOf(id("d"), id("a"), id("e")), repository.recentTracks.first().map { it.track.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun `startup runs once and reenable syncs while a native rescan only requests recent albums`() = runTest {
        val db = createMyTestDatabase()
        val credentials = MyCredentialStore(mutableMapOf("nav-cred" to "secret"))
        val http = RecordingMyHttpClient(albumListBody = """{"subsonic-response":{"status":"ok","albumList2":{}}}""")
        val id = navidromeTrackIdFor("nav", "song-1")
        val gateway = RecordingImportSourceGateway(
            navidromeStreamingHandler = { _, _, _, sink ->
                sink.onBatch(listOf(ImportedTrackCandidate(
                    title = "Song", mediaLocator = buildNavidromeSongLocator("nav", "song-1"), relativePath = "song.flac",
                )))
                ImportStreamingScanReport(
                    discoveredAudioFileCount = 1,
                    importedTrackCount = 1,
                    navidromeStats = NavidromeScanStats.Complete(listOf(NavidromeSongStat("song-1", null, 3, 20))),
                )
            },
        )
        try {
            seedSource(db, "nav", "NAVIDROME", true)
            seedSource(db, "disabled", "NAVIDROME", false)
            db.trackDao().upsertAll(listOf(trackEntity(id, "nav", "Song", "album", "Album")))
            db.albumPlaybackStatsDao().setPlayStats("nav", "album", 3, 30)
            coroutineScope {
                val sync = NavidromePlaybackStatsSynchronizer(db, credentials, http, NoopDiagnosticLogger, RemoteSourceAddressSelector(), this)
                sync.start()
                sync.start()
            }
            val full = listOf("ping", "login", "song", "getAlbumList2")
            assertEquals(full, http.requestedEndpoints)
            assertEquals(7, db.trackPlaybackStatsDao().getByTrackId(id)?.playCount)
            assertNull(db.albumPlaybackStatsDao().getByAlbumId("nav", "album"))

            val sync = NavidromePlaybackStatsSynchronizer(db, credentials, http, NoopDiagnosticLogger, RemoteSourceAddressSelector(), backgroundScope)
            val repo = RoomImportSourceRepository(db, gateway, credentials, navidromeStats = sync)
            assertEquals(1, repo.rescanSource("nav").getOrThrow()?.importedTrackCount)
            val stats = db.trackPlaybackStatsDao().observeAllByRecent()
            stats.first { rows -> rows.any { it.trackId == id && it.playCount == 3 } }
            assertEquals(full + "getAlbumList2", http.requestedEndpoints)
            repo.setSourceEnabled("nav", false).getOrThrow()
            repo.setSourceEnabled("nav", true).getOrThrow()
            stats.first { rows -> rows.any { it.trackId == id && it.playCount == 7 } }
            assertEquals(full + "getAlbumList2" + full, http.requestedEndpoints)
            db.albumPlaybackStatsDao().setPlayStats("nav", "shared", 1, 10)
            db.albumPlaybackStatsDao().setPlayStats("other", "shared", 3, 30)
            repo.deleteSource("nav").getOrThrow()
            assertNull(db.albumPlaybackStatsDao().getByAlbumId("nav", "shared"))
            assertNull(db.trackPlaybackStatsDao().getByTrackId(id))
            assertEquals(3, db.albumPlaybackStatsDao().getByAlbumId("other", "shared")?.playCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun `changed index rejects pending results and malformed recent albums preserve only the previous album stats`() = runTest {
        val db = createMyTestDatabase()
        val id = navidromeTrackIdFor("nav", "song-1")
        val credentials = MyCredentialStore(mutableMapOf("nav-cred" to "secret"))
        try {
            seedSource(db, "nav", "NAVIDROME", true)
            db.trackDao().upsertAll(listOf(trackEntity(id, "nav", "Song", "album", "Album")))
            db.trackPlaybackStatsDao().setPlayStats(id, "nav", 12, 100)
            db.albumPlaybackStatsDao().setPlayStats("nav", "album", 15, 100)
            val changing = RecordingMyHttpClient { endpoint ->
                if (endpoint == "getAlbumList2") {
                    val source = checkNotNull(db.importSourceDao().getById("nav"))
                    db.importSourceDao().upsert(source.copy(lastScannedAt = 200))
                }
            }
            RoomMyRepository(db, credentials, changing).refreshNavidromeRecentPlays().getOrThrow()
            assertEquals(12, db.trackPlaybackStatsDao().getByTrackId(id)?.playCount)
            assertEquals(15, db.albumPlaybackStatsDao().getByAlbumId("nav", "album")?.playCount)
            val malformed = RecordingMyHttpClient(albumListBody = """{"subsonic-response":{"status":"ok","albumList2":{"album":null}}}""")
            assertTrue(RoomMyRepository(db, credentials, malformed).refreshNavidromeRecentPlays().isFailure)
            assertEquals(7, db.trackPlaybackStatsDao().getByTrackId(id)?.playCount)
            assertEquals(15, db.albumPlaybackStatsDao().getByAlbumId("nav", "album")?.playCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun `first visit retries only failed startup sources and recovers their statistics`() = runTest {
        val db = createMyTestDatabase()
        val credentials = MyCredentialStore(mutableMapOf("nav-cred" to "secret"))
        val healthy = RecordingMyHttpClient()
        var offline = true
        val recovering = RecordingMyHttpClient { check(!offline) }
        val http = object : LyricsHttpClient {
            override suspend fun request(request: LyricsRequest): Result<LyricsHttpResponse> {
                val client = if (request.url.startsWith("https://recover.example/")) recovering else healthy
                return client.request(request)
            }
        }
        try {
            seedSource(db, "healthy", "NAVIDROME", true)
            seedSource(db, "recover", "NAVIDROME", true, "https://recover.example")
            val id = navidromeTrackIdFor("recover", "song-1")
            db.trackDao().upsertAll(listOf(trackEntity(id, "recover", "Song", null, null)))
            db.trackPlaybackStatsDao().setPlayStats(id, "recover", 2, 100)
            val sync = coroutineScope {
                NavidromePlaybackStatsSynchronizer(db, credentials, http, NoopDiagnosticLogger, RemoteSourceAddressSelector(), this)
                    .also { it.start() }
            }
            val full = listOf("ping", "login", "song", "getAlbumList2")
            assertEquals(full, healthy.requestedEndpoints)
            assertEquals(listOf("ping"), recovering.requestedEndpoints)
            assertEquals(2, db.trackPlaybackStatsDao().getByTrackId(id)?.playCount)

            offline = false
            val repo = RoomMyRepository(db, credentials, http, navidromeStats = sync)
            repo.refreshNavidromeRecentPlays(includeNavidrome = false).getOrThrow()
            assertEquals(7, db.trackPlaybackStatsDao().getByTrackId(id)?.playCount)
            assertEquals(full, healthy.requestedEndpoints)
            assertEquals(listOf("ping") + full, recovering.requestedEndpoints)
        } finally {
            db.close()
        }
    }

    @Test
    fun `first visit skips in-flight startup and a failed retry is not repeated after recreation`() = runTest {
        val db = createMyTestDatabase()
        val credentials = MyCredentialStore(mutableMapOf("nav-cred" to "secret"))
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val http = RecordingMyHttpClient(failEndpoint = "ping") {
            started.complete(Unit)
            resume.await()
        }
        try {
            seedSource(db, "nav", "NAVIDROME", true)
            val repo = coroutineScope {
                val sync = NavidromePlaybackStatsSynchronizer(db, credentials, http, NoopDiagnosticLogger, RemoteSourceAddressSelector(), this)
                val repo = RoomMyRepository(db, credentials, http, navidromeStats = sync)
                sync.start()
                started.await()
                repo.refreshNavidromeRecentPlays(includeNavidrome = false).getOrThrow()
                assertEquals(listOf("ping"), http.requestedEndpoints)
                resume.complete(Unit)
                repo
            }
            assertTrue(repo.refreshNavidromeRecentPlays(includeNavidrome = false).isFailure)
            repo.refreshNavidromeRecentPlays(includeNavidrome = false).getOrThrow()
            assertEquals(listOf("ping", "ping"), http.requestedEndpoints)
            assertTrue(repo.refreshNavidromeRecentPlays().isFailure)
            assertEquals(3, http.requestedEndpoints.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `first visit still refreshes Subsonic but avoids repeating Navidrome startup sync`() = runTest {
        val db = createMyTestDatabase()
        val http = RecordingMyHttpClient(albumListBody = navidromeAlbumListBody(), albumBody = navidromeAlbumBody())
        try {
            seedSource(db, "nav", "NAVIDROME", true)
            seedSource(db, "sub", "SUBSONIC", true, "https://demo.example.com", "demo", "nav-cred")
            val repository = RoomMyRepository(db, MyCredentialStore(mutableMapOf("nav-cred" to "secret")), http)
            repository.refreshNavidromeRecentPlays(includeNavidrome = false).getOrThrow()
            assertEquals(listOf("getAlbumList2", "getAlbum"), http.requestedEndpoints)
        } finally {
            db.close()
        }
    }

    @Test
    fun `emby refresh stores server recent track stats`() = runTest {
        val database = createMyTestDatabase()
        val httpClient = RecordingMyHttpClient(
            embyRecentBody = """
                {
                  "Items": [
                    {
                      "Id": "song-e1",
                      "AlbumId": "remote-album-e",
                      "UserData": {
                        "LastPlayedDate": "2026-04-30T11:05:00Z",
                        "PlayCount": 5
                      }
                    }
                  ],
                  "TotalRecordCount": 1
                }
            """.trimIndent(),
        )
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(
                mutableMapOf("emby-cred" to serializeEmbyCredential(EmbyCredential("user-1", "token"))),
            ),
            httpClient = httpClient,
        )

        try {
            seedSource(
                database = database,
                sourceId = "emby-source",
                type = "EMBY",
                enabled = true,
                rootReference = "https://emby.example.com/emby",
                username = "demo",
                credentialKey = "emby-cred",
            )
            database.albumDao().upsertAll(listOf(albumEntity("album-emby", "Emby Album")))
            database.trackDao().upsertAll(
                listOf(
                    trackEntity(
                        trackId = embyTrackIdFor("emby-source", "song-e1"),
                        sourceId = "emby-source",
                        title = "Emby Song",
                        albumId = "album-emby",
                        albumTitle = "Emby Album",
                        mediaLocator = buildEmbySongLocator("emby-source", "song-e1"),
                    ),
                ),
            )

            val result = repository.refreshNavidromeRecentPlays()

            assertTrue(result.isSuccess)
            assertEquals(listOf("Items"), httpClient.requestedEndpoints)
            val trackStats = database.trackPlaybackStatsDao().getByTrackId(
                embyTrackIdFor("emby-source", "song-e1"),
            )
            val albumStats = database.albumPlaybackStatsDao().getByAlbumId("emby-source", "album-emby")
            assertEquals(5, trackStats?.playCount)
            assertEquals(playedAt("2026-04-30T11:05:00Z"), trackStats?.lastPlayedAt)
            assertEquals(5, albumStats?.playCount)
            assertEquals(playedAt("2026-04-30T11:05:00Z"), albumStats?.lastPlayedAt)
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation caches current date and creates next date separately`() = runTest {
        val database = createMyTestDatabase()
        val dateProvider = FakeDailyRecommendationDateKeyProvider("2026-05-01")
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
            dailyRecommendationDateKeyProvider = dateProvider,
        )

        try {
            seedSource(database, sourceId = "local-1", type = "LOCAL_FOLDER", enabled = true)
            database.trackDao().upsertAll(
                listOf(
                    trackEntity("track-1", "local-1", "A Song", null, null),
                    trackEntity("track-2", "local-1", "B Song", null, null),
                ),
            )

            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            val first = database.dailyRecommendationDao().getByDateKey("2026-05-01")
            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            val repeated = database.dailyRecommendationDao().getByDateKey("2026-05-01")
            dateProvider.dateKey = "2026-05-02"
            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            val next = database.dailyRecommendationDao().getByDateKey("2026-05-02")

            assertEquals(first?.generatedAt, repeated?.generatedAt)
            assertEquals(first?.trackIds, repeated?.trackIds)
            assertTrue(first?.trackIds.orEmpty().isNotBlank())
            assertTrue(next?.trackIds.orEmpty().isNotBlank())
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation does not cache empty library`() = runTest {
        val database = createMyTestDatabase()
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
            dailyRecommendationDateKeyProvider = FakeDailyRecommendationDateKeyProvider("2026-05-01"),
        )

        try {
            seedSource(database, sourceId = "local-1", type = "LOCAL_FOLDER", enabled = true)

            assertTrue(repository.ensureDailyRecommendation().isSuccess)

            assertNull(database.dailyRecommendationDao().getByDateKey("2026-05-01"))
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation overwrites existing empty cache when songs appear`() = runTest {
        val database = createMyTestDatabase()
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
            dailyRecommendationDateKeyProvider = FakeDailyRecommendationDateKeyProvider("2026-05-01"),
        )

        try {
            database.dailyRecommendationDao().upsert(
                DailyRecommendationEntity(
                    dateKey = "2026-05-01",
                    generatedAt = 1L,
                    trackIds = "[]",
                ),
            )
            seedSource(database, sourceId = "local-1", type = "LOCAL_FOLDER", enabled = true)
            database.trackDao().upsertAll(
                listOf(
                    trackEntity("track-1", "local-1", "A Song", null, null),
                    trackEntity("track-2", "local-1", "B Song", null, null),
                ),
            )

            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            val recommendation = database.dailyRecommendationDao().getByDateKey("2026-05-01")

            assertTrue(recommendation?.trackIds.orEmpty().contains("track-"))
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation overwrites cache when cached tracks are no longer visible`() = runTest {
        val database = createMyTestDatabase()
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
            dailyRecommendationDateKeyProvider = FakeDailyRecommendationDateKeyProvider("2026-05-01"),
        )

        try {
            seedSource(database, sourceId = "navidrome-1", type = "NAVIDROME", enabled = false)
            seedSource(database, sourceId = "samba-1", type = "SAMBA", enabled = true)
            database.trackDao().upsertAll(
                listOf(
                    trackEntity("track-navidrome", "navidrome-1", "Hidden Song", null, null),
                    trackEntity("track-samba", "samba-1", "Visible Song", null, null),
                ),
            )
            database.dailyRecommendationDao().upsert(
                DailyRecommendationEntity(
                    dateKey = "2026-05-01",
                    generatedAt = 1L,
                    trackIds = """["track-navidrome"]""",
                ),
            )

            assertEquals(emptyList(), repository.dailyRecommendation.first().map { it.id })

            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            val recommendation = repository.dailyRecommendation.first()
            val recommendationRow = database.dailyRecommendationDao().getByDateKey("2026-05-01")

            assertEquals(listOf("track-samba"), recommendation.map { it.id })
            assertTrue(recommendationRow?.trackIds.orEmpty().contains("track-samba"))
            assertTrue(!recommendationRow?.trackIds.orEmpty().contains("track-navidrome"))
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation keeps cache when cached tracks are still visible`() = runTest {
        val database = createMyTestDatabase()
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
            dailyRecommendationDateKeyProvider = FakeDailyRecommendationDateKeyProvider("2026-05-01"),
        )

        try {
            seedSource(database, sourceId = "local-1", type = "LOCAL_FOLDER", enabled = true)
            database.trackDao().upsertAll(
                listOf(
                    trackEntity("track-visible", "local-1", "Visible Song", null, null),
                    trackEntity("track-other", "local-1", "Other Song", null, null),
                ),
            )
            database.dailyRecommendationDao().upsert(
                DailyRecommendationEntity(
                    dateKey = "2026-05-01",
                    generatedAt = 1L,
                    trackIds = """["track-visible"]""",
                ),
            )

            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            val recommendationRow = database.dailyRecommendationDao().getByDateKey("2026-05-01")

            assertEquals(1L, recommendationRow?.generatedAt)
            assertEquals("""["track-visible"]""", recommendationRow?.trackIds)
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation flow follows emitted date key changes`() = runTest {
        val database = createMyTestDatabase()
        val dateProvider = FakeDailyRecommendationDateKeyProvider("2026-05-01")
        val dateNotifier = FakeDailyRecommendationDateChangeNotifier("2026-05-01")
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
            dailyRecommendationDateKeyProvider = dateProvider,
            dailyRecommendationDateChangeNotifier = dateNotifier,
        )

        try {
            seedSource(database, sourceId = "local-1", type = "LOCAL_FOLDER", enabled = true)
            database.trackDao().upsertAll(
                listOf(
                    trackEntity("track-1", "local-1", "A Song", null, null),
                    trackEntity("track-2", "local-1", "B Song", null, null),
                ),
            )

            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            assertTrue(repository.dailyRecommendation.first().isNotEmpty())

            dateProvider.dateKey = "2026-05-02"
            dateNotifier.dateKey = "2026-05-02"
            assertEquals(emptyList(), repository.dailyRecommendation.first().map { it.id })

            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            assertTrue(repository.dailyRecommendation.first().isNotEmpty())
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation hides disabled sources from generated and cached rows`() = runTest {
        val database = createMyTestDatabase()
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
            dailyRecommendationDateKeyProvider = FakeDailyRecommendationDateKeyProvider("2026-05-01"),
        )

        try {
            seedSource(database, sourceId = "local-1", type = "LOCAL_FOLDER", enabled = true)
            seedSource(database, sourceId = "local-disabled", type = "LOCAL_FOLDER", enabled = false)
            database.trackDao().upsertAll(
                listOf(
                    trackEntity("track-enabled", "local-1", "Visible Song", null, null),
                    trackEntity("track-disabled", "local-disabled", "Hidden Song", null, null),
                ),
            )

            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            val dailyRecommendation = repository.dailyRecommendation.first()

            assertEquals(listOf("track-enabled"), dailyRecommendation.map { it.id })
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation generation excludes recent logical song across sources`() = runTest {
        val database = createMyTestDatabase()
        val dateProvider = FakeDailyRecommendationDateKeyProvider("2026-05-02")
        val repository = RoomMyRepository(
            database = database,
            secureCredentialStore = MyCredentialStore(),
            httpClient = RecordingMyHttpClient(),
            dailyRecommendationDateKeyProvider = dateProvider,
        )

        try {
            seedSource(database, sourceId = "local-1", type = "LOCAL_FOLDER", enabled = true)
            seedSource(database, sourceId = "remote-1", type = "EMBY", enabled = true)
            val historicalTrack = trackEntity(
                trackId = "historical-copy",
                sourceId = "local-1",
                title = "Shared Song",
                albumId = "album-shared",
                albumTitle = "Shared Album",
                artistName = "Shared Artist",
            )
            val remoteCopy = trackEntity(
                trackId = "remote-copy",
                sourceId = "remote-1",
                title = " shared—song ",
                albumId = "remote-album-shared",
                albumTitle = "Shared Album",
                artistName = "shared artist",
                durationMs = 184_000L,
            )
            val freshTracks = (1..30).map { index ->
                trackEntity(
                    trackId = "fresh-$index",
                    sourceId = "remote-1",
                    title = "Fresh $index",
                    albumId = "album-$index",
                    albumTitle = "Album $index",
                    artistName = "Artist $index",
                )
            }
            database.trackDao().upsertAll(listOf(historicalTrack, remoteCopy) + freshTracks)
            database.dailyRecommendationDao().upsert(
                DailyRecommendationEntity(
                    dateKey = "2026-05-01",
                    generatedAt = Clock.System.now().toEpochMilliseconds() - 1.daysMs(),
                    trackIds = """["historical-copy"]""",
                ),
            )

            assertTrue(repository.ensureDailyRecommendation().isSuccess)
            val recommendation = repository.dailyRecommendation.first()

            assertEquals(30, recommendation.size)
            assertFalse(recommendation.any { it.id == "historical-copy" || it.id == "remote-copy" })
        } finally {
            database.close()
        }
    }

    @Test
    fun `daily recommendation ranking rewards liked and played tracks`() {
        val now = 10_000_000_000L
        val tracks = listOf(
            trackEntity("plain", "local-1", "Plain", null, null, addedAt = now - 90.daysMs()),
            trackEntity("liked", "local-1", "Liked", null, null, addedAt = now - 90.daysMs()),
            trackEntity("played", "local-1", "Played", null, null, addedAt = now - 90.daysMs()),
        )

        val ranked = rankDailyRecommendationTrackIds(
            tracks = tracks,
            favoriteTracks = listOf(favoriteEntity("liked")),
            trackStats = mapOf(
                "played" to TrackPlaybackStatsEntity(
                    trackId = "played",
                    sourceId = "local-1",
                    playCount = 20,
                    lastPlayedAt = now - 40.daysMs(),
                ),
            ),
            recentRecommendationExposures = emptyList(),
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 3,
        )

        assertTrue(ranked.indexOf("liked") < ranked.indexOf("plain"))
        assertTrue(ranked.indexOf("played") < ranked.indexOf("plain"))
    }

    @Test
    fun `daily recommendation ranking penalizes recent recommendations`() {
        val now = 10_000_000_000L
        val tracks = listOf(
            trackEntity("fresh", "local-1", "Fresh", null, null, addedAt = now - 90.daysMs()),
            trackEntity("recently-recommended", "local-1", "Recent", null, null, addedAt = now - 90.daysMs()),
        )

        val ranked = rankDailyRecommendationTrackIds(
            tracks = tracks,
            favoriteTracks = listOf(favoriteEntity("recently-recommended")),
            trackStats = emptyMap(),
            recentRecommendationExposures = listOf(
                DailyRecommendationExposure(
                    trackId = "recently-recommended",
                    track = tracks.first { it.id == "recently-recommended" },
                    recommendedAt = now - 1.daysMs(),
                ),
            ),
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 2,
        )

        assertEquals("fresh", ranked.first())
    }

    @Test
    fun `daily recommendation ranking avoids duplicate logical songs when unique songs are available`() {
        val now = 10_000_000_000L
        val tracks = listOf(
            trackEntity("same-liked", "local-1", "Same Song", null, null, artistName = "Artist A", addedAt = now - 90.daysMs()),
            trackEntity("same-plain", "local-1", " same song ", null, null, artistName = "Artist A", addedAt = now - 90.daysMs()),
            trackEntity("unique-a", "local-1", "Unique A", null, null, artistName = "Artist C", addedAt = now - 90.daysMs()),
            trackEntity("unique-b", "local-1", "Unique B", null, null, artistName = "Artist D", addedAt = now - 90.daysMs()),
        )

        val ranked = rankDailyRecommendationTrackIds(
            tracks = tracks,
            favoriteTracks = listOf(favoriteEntity("same-liked")),
            trackStats = emptyMap(),
            recentRecommendationExposures = emptyList(),
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 3,
        )

        assertEquals(3, ranked.size)
        assertTrue("same-liked" in ranked)
        assertTrue("same-plain" !in ranked)
        assertEquals(
            ranked.size,
            ranked.map { id -> tracks.first { it.id == id }.title.trim().lowercase() }.toSet().size,
        )
    }

    @Test
    fun `daily recommendation ranking does not duplicate logical song to fill limit`() {
        val now = 10_000_000_000L
        val tracks = listOf(
            trackEntity("same-a", "local-1", "Same Song", null, null, addedAt = now - 90.daysMs()),
            trackEntity("same-b", "local-1", "Same Song", null, null, addedAt = now - 90.daysMs()),
            trackEntity("same-c", "local-1", "Same Song", null, null, addedAt = now - 90.daysMs()),
        )

        val ranked = rankDailyRecommendationTrackIds(
            tracks = tracks,
            favoriteTracks = emptyList(),
            trackStats = emptyMap(),
            recentRecommendationExposures = emptyList(),
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 3,
        )

        assertEquals(1, ranked.size)
        assertTrue(ranked.single() in tracks.map { it.id })
    }

    @Test
    fun `daily recommendation hard exclusion avoids seven day repeats when fresh songs can fill limit`() {
        val now = 10_000_000_000L
        val tracks = (1..35).map { index ->
            trackEntity(
                trackId = "track-$index",
                sourceId = "local-1",
                title = "Song $index",
                albumId = "album-$index",
                albumTitle = "Album $index",
                artistName = "Artist $index",
                addedAt = now - 90.daysMs(),
            )
        }
        val exposures = tracks.take(5).map { track ->
            DailyRecommendationExposure(
                trackId = track.id,
                track = track,
                recommendedAt = now - 1.daysMs(),
            )
        }

        val first = rankDailyRecommendationTrackIds(
            tracks = tracks,
            favoriteTracks = emptyList(),
            trackStats = emptyMap(),
            recentRecommendationExposures = exposures,
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 30,
        )
        val repeated = rankDailyRecommendationTrackIds(
            tracks = tracks,
            favoriteTracks = emptyList(),
            trackStats = emptyMap(),
            recentRecommendationExposures = exposures,
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 30,
        )

        assertEquals(30, first.size)
        assertTrue(first.none { id -> id in tracks.take(5).map { it.id } })
        assertEquals(first, repeated)
    }

    @Test
    fun `daily recommendation song identity merges conservative cross source copies`() {
        val base = trackEntity(
            trackId = "local-copy",
            sourceId = "local-1",
            title = "Song (Live)",
            albumId = "album-local",
            albumTitle = "Album",
            artistName = "The Artist",
            durationMs = 180_000L,
        )
        val same = trackEntity(
            trackId = "remote-copy",
            sourceId = "remote-1",
            title = " song live ",
            albumId = "album-remote",
            albumTitle = "Different Album Id",
            artistName = "the—artist",
            durationMs = 185_000L,
        )
        val differentVersion = same.copy(id = "long-version", durationMs = 185_001L)
        val differentArtist = same.copy(id = "other-artist", artistName = "Other Artist")
        val withoutLiveSuffix = same.copy(id = "studio-version", title = "Song")

        assertTrue(
            areSameDailyRecommendationSong(
                dailyRecommendationSongIdentity(base),
                dailyRecommendationSongIdentity(same),
            ),
        )
        assertFalse(
            areSameDailyRecommendationSong(
                dailyRecommendationSongIdentity(base),
                dailyRecommendationSongIdentity(differentVersion),
            ),
        )
        assertFalse(
            areSameDailyRecommendationSong(
                dailyRecommendationSongIdentity(base),
                dailyRecommendationSongIdentity(differentArtist),
            ),
        )
        assertFalse(
            areSameDailyRecommendationSong(
                dailyRecommendationSongIdentity(base),
                dailyRecommendationSongIdentity(withoutLiveSuffix),
            ),
        )
    }

    @Test
    fun `daily recommendation song identity requires album when duration is missing`() {
        val base = trackEntity(
            trackId = "base",
            sourceId = "local-1",
            title = "Song",
            albumId = "album-a",
            albumTitle = "Album A",
            artistName = "Artist",
            durationMs = 0L,
        )
        val sameAlbum = base.copy(id = "same-album", sourceId = "remote-1")
        val differentAlbum = base.copy(id = "different-album", sourceId = "remote-1", albumTitle = "Album B")
        val missingArtist = base.copy(id = "missing-artist", sourceId = "remote-1", artistName = null)

        assertTrue(
            areSameDailyRecommendationSong(
                dailyRecommendationSongIdentity(base),
                dailyRecommendationSongIdentity(sameAlbum),
            ),
        )
        assertFalse(
            areSameDailyRecommendationSong(
                dailyRecommendationSongIdentity(base),
                dailyRecommendationSongIdentity(differentAlbum),
            ),
        )
        assertFalse(
            areSameDailyRecommendationSong(
                dailyRecommendationSongIdentity(base),
                dailyRecommendationSongIdentity(missingArtist),
            ),
        )
    }

    @Test
    fun `daily recommendation history penalty decays with age and grows with frequency`() {
        val now = 10_000_000_000L
        val recentOnce = dailyRecommendationHistoryPenalty(
            DailyRecommendationExposureSummary(1, now - 8.daysMs()),
            now,
        )
        val olderOnce = dailyRecommendationHistoryPenalty(
            DailyRecommendationExposureSummary(1, now - 20.daysMs()),
            now,
        )
        val olderOften = dailyRecommendationHistoryPenalty(
            DailyRecommendationExposureSummary(3, now - 20.daysMs()),
            now,
        )
        val expired = dailyRecommendationHistoryPenalty(
            DailyRecommendationExposureSummary(3, now - 31.daysMs()),
            now,
        )

        assertTrue(recentOnce > olderOnce)
        assertTrue(olderOften > olderOnce)
        assertEquals(0.0, expired)
    }

    @Test
    fun `daily recommendation soft history ranks older exposure before recent exposure`() {
        val now = 10_000_000_000L
        val recent = trackEntity("recent-soft", "local-1", "Recent Soft", null, null, addedAt = now - 90.daysMs())
        val older = trackEntity("older-soft", "local-1", "Older Soft", null, null, addedAt = now - 90.daysMs())
        val exposures = listOf(
            DailyRecommendationExposure(recent.id, recent, now - 8.daysMs()),
            DailyRecommendationExposure(older.id, older, now - 20.daysMs()),
        )

        val ranked = rankDailyRecommendationTrackIds(
            tracks = listOf(recent, older),
            favoriteTracks = emptyList(),
            trackStats = emptyMap(),
            recentRecommendationExposures = exposures,
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 2,
        )
        val withoutExpiredHistory = rankDailyRecommendationTrackIds(
            tracks = listOf(recent, older),
            favoriteTracks = emptyList(),
            trackStats = emptyMap(),
            recentRecommendationExposures = exposures.map { it.copy(recommendedAt = now - 31.daysMs()) },
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 2,
        )
        val withoutHistory = rankDailyRecommendationTrackIds(
            tracks = listOf(recent, older),
            favoriteTracks = emptyList(),
            trackStats = emptyMap(),
            recentRecommendationExposures = emptyList(),
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 2,
        )

        assertEquals("older-soft", ranked.first())
        assertEquals(withoutHistory, withoutExpiredHistory)
    }

    @Test
    fun `daily recommendation backfill prefers least frequent then oldest exposure`() {
        val now = 10_000_000_000L
        val frequent = trackEntity("frequent", "local-1", "Frequent", null, null, addedAt = now - 90.daysMs())
        val recent = trackEntity("recent", "local-1", "Recent", null, null, addedAt = now - 90.daysMs())
        val older = trackEntity("older", "local-1", "Older", null, null, addedAt = now - 90.daysMs())
        val exposures = listOf(
            DailyRecommendationExposure(frequent.id, frequent, now - 6.daysMs()),
            DailyRecommendationExposure(frequent.id, frequent, now - 5.daysMs()),
            DailyRecommendationExposure(recent.id, recent, now - 1.daysMs()),
            DailyRecommendationExposure(older.id, older, now - 6.daysMs()),
        )

        val ranking = rankDailyRecommendationTracks(
            tracks = listOf(frequent, recent, older),
            favoriteTracks = emptyList(),
            trackStats = emptyMap(),
            recentRecommendationExposures = exposures,
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 2,
        )

        assertEquals(listOf("older", "recent"), ranking.trackIds)
        assertEquals(2, ranking.backfilledCount)
        assertEquals(3, ranking.hardExcludedCount)
    }

    @Test
    fun `daily recommendation keeps same title by different artists`() {
        val now = 10_000_000_000L
        val tracks = listOf(
            trackEntity("artist-a", "local-1", "Hello", null, null, artistName = "Artist A"),
            trackEntity("artist-b", "local-1", "Hello", null, null, artistName = "Artist B"),
        )

        val ranked = rankDailyRecommendationTrackIds(
            tracks = tracks,
            favoriteTracks = emptyList(),
            trackStats = emptyMap(),
            recentRecommendationExposures = emptyList(),
            dateKey = "2026-05-01",
            nowMs = now,
            limit = 2,
        )

        assertEquals(setOf("artist-a", "artist-b"), ranked.toSet())
    }
}

private fun createMyTestDatabase(): LynMusicDatabase {
    val path = Files.createTempFile("lynmusic-my", ".db")
    return buildLynMusicDatabase(
        Room.databaseBuilder<LynMusicDatabase>(name = path.absolutePathString()),
    )
}

private suspend fun seedSource(
    database: LynMusicDatabase,
    sourceId: String,
    type: String,
    enabled: Boolean,
    rootReference: String = if (type == "NAVIDROME") "https://demo.example.com/navidrome" else "/music",
    username: String? = if (type == "NAVIDROME") "demo" else null,
    credentialKey: String? = if (type == "NAVIDROME") "nav-cred" else null,
    indexMode: String = "LOCAL_INDEX",
) {
    database.importSourceDao().upsert(
        ImportSourceEntity(
            id = sourceId,
            type = type,
            label = sourceId,
            rootReference = rootReference,
            server = null,
            shareName = null,
            directoryPath = null,
            username = username,
            credentialKey = credentialKey,
            allowInsecureTls = false,
            enabled = enabled,
            lastScannedAt = null,
            createdAt = 1L,
            indexMode = indexMode,
        ),
    )
}

private fun albumEntity(
    albumId: String,
    title: String,
): AlbumEntity {
    return AlbumEntity(
        id = albumId,
        title = title,
        artistName = "Artist A",
        trackCount = 1,
    )
}

private fun trackEntity(
    trackId: String,
    sourceId: String,
    title: String,
    albumId: String?,
    albumTitle: String?,
    mediaLocator: String = "file:///music/$title.flac",
    artistName: String? = "Artist A",
    addedAt: Long = 0L,
    durationMs: Long = 180_000L,
): TrackEntity {
    return TrackEntity(
        id = trackId,
        sourceId = sourceId,
        title = title,
        artistId = null,
        artistName = artistName,
        albumId = albumId,
        albumTitle = albumTitle,
        durationMs = durationMs,
        trackNumber = null,
        discNumber = null,
        mediaLocator = mediaLocator,
        relativePath = "Artist A/${albumTitle.orEmpty()}/$title.flac",
        artworkLocator = null,
        sizeBytes = 0L,
        modifiedAt = 0L,
        addedAt = addedAt,
    )
}

private fun favoriteEntity(trackId: String): FavoriteTrackEntity {
    return FavoriteTrackEntity(
        trackId = trackId,
        sourceId = "local-1",
        remoteSongId = null,
        favoritedAt = 1L,
    )
}

private fun navidromeAlbumListBody(): String {
    return """
        {"subsonic-response":{"status":"ok","version":"1.16.1","albumList2":{"album":[
            {"id":"remote-album-1","played":"2026-04-30T10:00:00Z","playCount":4}
        ]}}}
    """.trimIndent()
}

private fun navidromeAlbumBody(): String {
    return """
        {"subsonic-response":{"status":"ok","version":"1.16.1","album":{
            "id":"remote-album-1",
            "played":"2026-04-30T10:00:00Z",
            "playCount":4,
            "song":[
                {"id":"song-1","title":"Server Song","played":"2026-04-30T10:05:00Z","playCount":7},
                {"id":"missing-song","title":"Missing Song","played":"2026-04-30T10:06:00Z","playCount":8}
            ]
        }}}
    """.trimIndent()
}

private fun playedAt(value: String): Long {
    return Instant.parse(value).toEpochMilliseconds()
}

private class RecordingMyHttpClient(
    private val albumListBody: String = """{"subsonic-response":{"status":"ok","version":"1.16.1","albumList2":{"album":[]}}}""",
    private val albumBody: String = """{"subsonic-response":{"status":"ok","version":"1.16.1","album":{"song":[]}}}""",
    private val embyRecentBody: String = """{"Items":[],"TotalRecordCount":0}""",
    private val failEndpoint: String? = null,
    private val onRequest: suspend (String) -> Unit = {},
) : LyricsHttpClient {
    val requests = mutableListOf<LyricsRequest>()
    val requestedEndpoints = mutableListOf<String>()

    override suspend fun request(request: LyricsRequest): Result<LyricsHttpResponse> {
        requests += request
        val endpoint = requireNotNull(parseUrl(request.url)).encodedPath.substringAfterLast('/')
        requestedEndpoints += endpoint
        onRequest(endpoint)
        if (endpoint == failEndpoint) {
            return Result.success(
                LyricsHttpResponse(
                    statusCode = 500,
                    body = """{"subsonic-response":{"status":"failed","version":"1.16.1"}}""",
                ),
            )
        }
        return Result.success(
            LyricsHttpResponse(
                statusCode = 200,
                body = when (endpoint) {
                    "login" -> """{"token":"token"}"""
                    "song" -> """[{"id":"song-1","albumId":"remote-album-1","playDate":"2026-04-30T10:05:00Z","playCount":7}]"""
                    "getAlbumList2" -> albumListBody
                    "getAlbum" -> albumBody
                    "Items" -> embyRecentBody
                    else -> """{"subsonic-response":{"status":"ok","version":"1.16.1"}}"""
                },
            ),
        )
    }
}

private fun LyricsRequest.query(name: String): String? {
    return requireNotNull(parseUrl(url)).parameters[name]
}

private class MyCredentialStore(
    private val values: MutableMap<String, String> = linkedMapOf(),
) : SecureCredentialStore {
    override suspend fun put(key: String, value: String) {
        values[key] = value
    }

    override suspend fun get(key: String): String? = values[key]

    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private class FakeDailyRecommendationDateKeyProvider(
    var dateKey: String,
) : DailyRecommendationDateKeyProvider {
    override fun currentDateKey(): String = dateKey
}

private class FakeDailyRecommendationDateChangeNotifier(
    dateKey: String,
) : DailyRecommendationDateChangeNotifier {
    private val mutableDateKey = MutableStateFlow(dateKey)
    override val dateKeys = mutableDateKey.asStateFlow()

    var dateKey: String
        get() = mutableDateKey.value
        set(value) {
            mutableDateKey.value = value
        }

    override fun refreshCurrentDateKey() {
        mutableDateKey.value = dateKey
    }
}

private fun Int.daysMs(): Long = this.toLong() * 24L * 60L * 60L * 1_000L

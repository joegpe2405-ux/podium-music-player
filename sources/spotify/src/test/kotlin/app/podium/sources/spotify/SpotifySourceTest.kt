package app.podium.sources.spotify

import app.podium.core.common.Outcome
import app.podium.core.model.Explicitness
import app.podium.core.model.PlaylistId
import app.podium.core.model.TrackId
import app.podium.sources.api.AuthState
import app.podium.sources.api.InMemoryCredentialStore
import app.podium.sources.api.SearchQuery
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpotifySourceTest {

    private class Scripted(val answers: (String, String) -> SpotifyResponse) : SpotifyTransport {
        val calls = mutableListOf<String>()
        override suspend fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): SpotifyResponse {
            calls += "$method $url"
            return answers(method, url)
        }
    }

    private fun ok(json: String) = SpotifyResponse(200, json.toByteArray())

    private val trackJson = """
        {"type":"track","id":"4uLU6hMCjMI75M1A2tKUQC","name":"Never Gonna Give You Up","uri":"spotify:track:4uLU6hMCjMI75M1A2tKUQC",
         "duration_ms":213573,"explicit":false,"is_playable":true,"disc_number":1,"track_number":1,
         "external_ids":{"isrc":"GBARL9300135"},
         "artists":[{"id":"0gxyHStUsqpMadRV0Di1Qt","name":"Rick Astley"}],
         "album":{"id":"6eUW0wxWtzkFdaEFsTJto6","name":"Whenever You Need Somebody","release_date":"1987-11-12",
                  "artists":[{"id":"0gxyHStUsqpMadRV0Di1Qt","name":"Rick Astley"}],
                  "images":[{"url":"https://i.scdn.co/image/big","width":640},{"url":"https://i.scdn.co/image/small","width":64}]}}
    """.trimIndent()

    private fun signedInStore() = InMemoryCredentialStore().apply {
        write(SpotifySource.SOURCE_ID, mapOf("client-id" to "0123456789abcdef0123", "refresh" to "r", "access" to "a", "expires" to Long.MAX_VALUE.toString(), "name" to "José"))
    }

    @Test
    fun `a stored grant signs in at start, and a track keeps its ISRC, album and largest cover`() = runBlocking {
        val transport = Scripted { _, url ->
            if (url.contains("/search")) ok("""{"tracks":{"items":[$trackJson]},"albums":{"items":[]},"artists":{"items":[]},"playlists":{"items":[null]}}""") else SpotifyResponse(404, ByteArray(0))
        }
        val source = SpotifySource(signedInStore(), streams = null, openBrowser = {}, transport = transport)
        assertIs<AuthState.SignedIn>(source.auth.state.value)
        val results = (source.catalog.search(SearchQuery("rick", limit = 25)) as Outcome.Success).value
        val track = results.tracks.single()
        assertEquals(TrackId("spotify|4uLU6hMCjMI75M1A2tKUQC"), track.id)
        assertEquals("GBARL9300135", track.identifiers.normalizedIsrc)
        assertEquals(Explicitness.NOT_EXPLICIT, track.explicitness)
        assertEquals("Whenever You Need Somebody", track.album?.title)
        assertEquals("https://i.scdn.co/image/big", track.artwork?.key)
        assertEquals(1987, track.releaseDate?.year)
        // Personal apps get ten results per kind.
        assertTrue(transport.calls.single().contains("limit=10"))
    }

    @Test
    fun `an expired token is refreshed once and the rotated grant is kept`() = runBlocking {
        val store = signedInStore()
        var apiCalls = 0
        val transport = Scripted { method, url ->
            when {
                url.startsWith(SpotifyAuthorizer.TOKEN_URL) -> ok("""{"access_token":"new","refresh_token":"r2","expires_in":3600}""")
                url.contains("/tracks/") -> if (apiCalls++ == 0) SpotifyResponse(401, ByteArray(0)) else ok(trackJson)
                else -> SpotifyResponse(404, ByteArray(0))
            }
        }
        val source = SpotifySource(store, streams = null, openBrowser = {}, transport = transport)
        val track = source.catalog.track(app.podium.core.model.SourceRef(SpotifySource.SOURCE_ID, "4uLU6hMCjMI75M1A2tKUQC"))
        assertIs<Outcome.Success<*>>(track)
        assertEquals("r2", store.read(SpotifySource.SOURCE_ID)?.get("refresh"))
    }

    @Test
    fun `a playlist reads its songs from items, falling back to tracks`() = runBlocking {
        val transport = Scripted { _, url ->
            when {
                url.contains("/playlists/p1/items") -> SpotifyResponse(404, ByteArray(0))
                url.contains("/playlists/p1/tracks") -> ok("""{"items":[{"track":$trackJson},{"track":null}],"next":null}""")
                url.contains("/playlists/p1") -> ok("""{"id":"p1","name":"Mix","owner":{"display_name":"José"},"images":[],"tracks":{"total":1}}""")
                else -> SpotifyResponse(404, ByteArray(0))
            }
        }
        val source = SpotifySource(signedInStore(), streams = null, openBrowser = {}, transport = transport)
        val detail = (source.catalog.playlist(PlaylistId("spotify|p1")) as Outcome.Success).value
        assertEquals("Mix", detail.summary.title)
        assertEquals(1, detail.tracks.size)
    }

    @Test
    fun `sign-in sends the browser to Spotify with PKCE, takes the code at the local redirect and keeps the grant`() = runBlocking {
        val store = InMemoryCredentialStore()
        var tokenForm = ""
        val transport = Scripted { method, url ->
            when {
                url == SpotifyAuthorizer.TOKEN_URL -> ok("""{"access_token":"at","refresh_token":"rt","expires_in":3600}""")
                url.endsWith("/me") -> ok("""{"id":"jose","display_name":"José"}""")
                else -> SpotifyResponse(404, ByteArray(0))
            }
        }
        val capture = object : SpotifyTransport {
            override suspend fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): SpotifyResponse {
                if (url == SpotifyAuthorizer.TOKEN_URL) tokenForm = body!!.decodeToString()
                return transport.send(method, url, headers, body)
            }
        }
        val browser: (String) -> Unit = { url ->
            assertTrue(url.startsWith(SpotifyAuthorizer.AUTHORIZE_URL))
            val query = SpotifyAuthorizer.parseQuery(url.substringAfter('?'))
            assertEquals("S256", query["code_challenge_method"])
            assertEquals(SpotifyAuthorizer.REDIRECT_URI, query["redirect_uri"])
            // Spotify sends the browser back with a code.
            Thread {
                val back = URI.create(SpotifyAuthorizer.REDIRECT_URI + "?code=abc&state=" + query["state"]).toURL().openConnection() as HttpURLConnection
                back.inputStream.use { it.readBytes() }
            }.start()
        }
        val source = SpotifySource(store, streams = null, openBrowser = browser, transport = capture)
        val result = source.auth.signIn(mapOf("client-id" to "0123456789abcdef0123"))
        assertIs<app.podium.sources.api.SignInResult.SignedIn>(result)
        assertEquals("José", (source.auth.state.value as AuthState.SignedIn).accountName)
        assertTrue("code_verifier=" in tokenForm && "code=abc" in tokenForm)
        assertEquals("rt", store.read(SpotifySource.SOURCE_ID)?.get("refresh"))
    }

    @Test
    fun `signing out forgets the grant`() = runBlocking {
        val store = signedInStore()
        val source = SpotifySource(store, streams = null, openBrowser = {}, transport = Scripted { _, _ -> SpotifyResponse(404, ByteArray(0)) })
        source.auth.signOut()
        assertNull(store.read(SpotifySource.SOURCE_ID))
        assertEquals(AuthState.SignedOut, source.auth.state.value)
    }

    @Test
    fun `the WAV header and ranges`() {
        val h = LibrespotStreams.Wav.header(176_400)
        assertEquals(44, h.size)
        assertContentEquals("RIFF".toByteArray(), h.copyOfRange(0, 4))
        assertContentEquals("data".toByteArray(), h.copyOfRange(36, 40))
        assertEquals(176_400L, LibrespotStreams.Wav.dataLength(1000))
        assertEquals(1000L, LibrespotStreams.Wav.rangeStart("bytes=1000-"))
        assertEquals(5L, LibrespotStreams.Wav.rangeStart("bytes=5-99"))
        assertNull(LibrespotStreams.Wav.rangeStart(null))
    }

    @Test
    fun `librespot's PCM is served as the song's WAV, after Spotify is told to play it on Podium's device`() = runBlocking {
        val dir = Files.createTempDirectory("librespot").toFile()
        val durationMs = 2_000L
        val bytes = LibrespotStreams.Wav.dataLength(durationMs)
        // A stand-in for librespot: signed in already, it writes the song's PCM a moment after starting.
        File(dir, LibrespotStreams.CREDENTIALS_FILE).writeText("{}")
        val fake = File(dir, "librespot.sh").apply {
            writeText("#!/bin/sh\nsleep 1\nhead -c $bytes /dev/zero\nsleep 30\n")
            setExecutable(true)
        }
        val played = mutableListOf<String>()
        val transport = Scripted { method, url ->
            when {
                url.contains("/me/player/devices") -> ok("""{"devices":[{"id":"dev1","name":"Podium"}]}""")
                url.contains("/me/player/play") -> { played += url; SpotifyResponse(204, ByteArray(0)) }
                else -> SpotifyResponse(204, ByteArray(0))
            }
        }
        val api = SpotifyApi(transport, SpotifyAuthorizer(transport, {})).apply {
            use("0123456789abcdef0123", SpotifyTokens("a", "r", Long.MAX_VALUE))
        }
        val streams = LibrespotStreams(fake, dir)
        try {
            val source = SpotifySource(signedInStore(), streams, openBrowser = {}, transport = transport)
            val track = SpotifyMapper(SpotifySource.SOURCE_ID).track(kotlinx.serialization.json.Json.parseToJsonElement(trackJson) as kotlinx.serialization.json.JsonObject)!!
                .copy(durationMs = durationMs)
            val media = assertNotNull(streams.media(track, api, prefetch = false))
            assertEquals("audio/wav", media.mimeType)
            val connection = URI.create(media.uri).toURL().openConnection() as HttpURLConnection
            val body = connection.inputStream.use { it.readBytes() }
            assertEquals(200, connection.responseCode)
            assertEquals(44 + bytes, body.size.toLong())
            assertContentEquals("RIFF".toByteArray(), body.copyOfRange(0, 4))
            assertTrue(played.single().contains("device_id=dev1"))
            assertNotNull(source)
        } finally {
            streams.close()
            dir.deleteRecursively()
        }
        Unit
    }

    @Test
    fun `a free account is told plainly that songs need Premium, and nothing else plays them`() = runBlocking {
        val transport = Scripted { _, url -> if (url.endsWith("/me")) ok("""{"id":"jose","product":"free"}""") else SpotifyResponse(404, ByteArray(0)) }
        val streams = object : SpotifyStreams {
            override val installed = true
            override suspend fun prepare(api: SpotifyApi) {}
            override suspend fun media(track: app.podium.core.model.Track, api: SpotifyApi, prefetch: Boolean) = error("must not start the player")
            override fun signOut() {}
            override fun close() {}
        }
        val source = SpotifySource(signedInStore(), streams = streams, openBrowser = {}, transport = transport)
        assertEquals(false, source.descriptor.exactFallback)
        val track = SpotifyMapper(SpotifySource.SOURCE_ID).track(kotlinx.serialization.json.Json.parseToJsonElement(trackJson) as kotlinx.serialization.json.JsonObject)!!
        val failed = assertIs<app.podium.sources.api.FacetResolution.Failed>(
            source.playback.resolve(track, app.podium.sources.api.QualityRequest.Maximum, app.podium.sources.api.Purpose.PLAYBACK),
        )
        assertEquals(app.podium.sources.api.HealthOutcome.POLICY_DISABLED, failed.outcome)
        assertEquals(SpotifySource.PREMIUM_ONLY, failed.detail)
        Unit
    }

    @Test
    fun `a player still waiting for its approval says what to do, instead of a song that can't play`() = runBlocking {
        val dir = Files.createTempDirectory("librespot").toFile()
        val fake = File(dir, "librespot.sh").apply {
            writeText("#!/bin/sh\nsleep 30\n")
            setExecutable(true)
        }
        val transport = Scripted { _, url -> if (url.contains("/me/player/devices")) ok("""{"devices":[]}""") else SpotifyResponse(204, ByteArray(0)) }
        val api = SpotifyApi(transport, SpotifyAuthorizer(transport, {})).apply {
            use("0123456789abcdef0123", SpotifyTokens("a", "r", Long.MAX_VALUE))
        }
        val lines = mutableListOf<String>()
        val streams = LibrespotStreams(fake, dir, log = { lines += it }, deviceWaitMillis = 1_500)
        try {
            val problem = assertNotNull(streams.problem(api))
            assertTrue(problem.startsWith("Approve Podium's Spotify player"), problem)
            assertTrue(lines.any { "didn't appear" in it })
        } finally {
            streams.close()
        }
        Unit
    }

    @Test
    fun `a song plays inside its album, which librespot can resolve, and alone only without one`() {
        val inAlbum = LibrespotStreams.playBody("t1", "a1", 5000)
        assertEquals("\"spotify:album:a1\"", inAlbum["context_uri"].toString())
        assertEquals("{\"uri\":\"spotify:track:t1\"}", inAlbum["offset"].toString())
        assertEquals("5000", inAlbum["position_ms"].toString())
        val alone = LibrespotStreams.playBody("t1", null, 0)
        assertEquals("[\"spotify:track:t1\"]", alone["uris"].toString())
    }
}

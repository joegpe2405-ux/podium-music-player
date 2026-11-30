package app.podium.sources.soundcloud

import app.podium.core.common.Outcome
import app.podium.core.model.Availability
import app.podium.core.model.Explicitness
import app.podium.core.model.TrackId
import app.podium.sources.api.AuthState
import app.podium.sources.api.FacetResolution
import app.podium.sources.api.InMemoryCredentialStore
import app.podium.sources.api.MissReason
import app.podium.sources.api.PlaybackTarget
import app.podium.sources.api.Purpose
import app.podium.sources.api.QualityRequest
import app.podium.sources.api.SearchQuery
import app.podium.sources.api.SignInResult
import app.podium.sources.api.WebSignIn
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SoundCloudSourceTest {

    private class Scripted(val answers: (String, String, Map<String, String>) -> ScResponse) : ScTransport {
        val calls = mutableListOf<String>()
        override suspend fun send(method: String, url: String, headers: Map<String, String>): ScResponse {
            calls += "$method $url"
            return answers(method, url, headers)
        }
    }

    private fun ok(text: String) = ScResponse(200, text.toByteArray())
    private val missing = ScResponse(404, ByteArray(0))

    private val clientId = "abcdefghijklmnopqrstuvwxyz012345"

    private fun storeWithClientId() = InMemoryCredentialStore().apply {
        write(app.podium.core.model.SourceId("soundcloud-app"), mapOf("client-id" to clientId))
    }

    private fun trackJson(snipped: Boolean = false) = """
        {"kind":"track","id":123,"title":"Ocean","duration":30000,"full_duration":215000,
         "permalink_url":"https://soundcloud.com/someone/ocean","artwork_url":"https://i1.sndcdn.com/artworks-x-large.jpg",
         "policy":"${if (snipped) "SNIP" else "ALLOW"}","streamable":true,"display_date":"2021-04-02T00:00:00Z",
         "track_authorization":"auth-token",
         "user":{"id":77,"username":"someone","avatar_url":"https://i1.sndcdn.com/avatars-y-large.jpg"},
         "publisher_metadata":{"artist":"Some One","isrc":"USRC17607839","explicit":true,"album_title":"Waves"},
         "media":{"transcodings":[
           {"url":"https://api-v2.soundcloud.com/media/123/opus","preset":"opus_0_0","snipped":$snipped,"format":{"protocol":"hls","mime_type":"audio/ogg; codecs=\"opus\""}},
           {"url":"https://api-v2.soundcloud.com/media/123/hls","preset":"mp3_0_0","snipped":$snipped,"format":{"protocol":"hls","mime_type":"audio/mpeg"}},
           {"url":"https://api-v2.soundcloud.com/media/123/progressive","preset":"mp3_1_0","snipped":$snipped,"format":{"protocol":"progressive","mime_type":"audio/mpeg"}}
         ]}}
    """.trimIndent()

    @Test
    fun `the app's client id is read from soundcloud dot com's scripts once, and kept`() = runBlocking {
        val store = InMemoryCredentialStore()
        val transport = Scripted { _, url, _ ->
            when {
                url == "https://soundcloud.com/" -> ok("""<script crossorigin src="https://a-v2.sndcdn.com/assets/0-a.js"></script><script crossorigin src="https://a-v2.sndcdn.com/assets/1-b.js"></script>""")
                url.endsWith("1-b.js") -> ok("""x={client_id:"$clientId",env:"production"}""")
                url.startsWith("https://api-v2.soundcloud.com/search/tracks") -> ok("""{"collection":[${trackJson()}]}""")
                else -> missing
            }
        }
        val source = SoundCloudSource(store, userAgent = { "test" }, transport = transport)
        val results = (source.catalog.search(SearchQuery("ocean", limit = 10)) as Outcome.Success).value
        assertEquals(1, results.tracks.size)
        assertTrue(transport.calls.any { "search/tracks" in it && "client_id=$clientId" in it })
        assertEquals(clientId, store.read(app.podium.core.model.SourceId("soundcloud-app"))?.get("client-id"))
        // The first script (0-a.js) was never needed: the last ones go first.
        assertTrue(transport.calls.none { it.endsWith("0-a.js") })
        Unit
    }

    @Test
    fun `a track keeps its publisher's artist, ISRC, explicitness, album and large cover`() {
        val track = SoundCloudMapper(SoundCloudSource.SOURCE_ID).track(SoundCloudClient.parse(trackJson()) as kotlinx.serialization.json.JsonObject)!!
        assertEquals(TrackId("soundcloud|123"), track.id)
        assertEquals("Some One", track.artists.single().name)
        assertEquals("USRC17607839", track.identifiers.normalizedIsrc)
        assertEquals(Explicitness.EXPLICIT, track.explicitness)
        assertEquals("Waves", track.album?.title)
        assertEquals(215000L, track.durationMs)
        assertEquals("https://i1.sndcdn.com/artworks-x-t500x500.jpg", track.artwork?.key)
        assertEquals(2021, track.releaseDate?.year)
        assertEquals(Availability.Playable, track.availability)
        val go = SoundCloudMapper(SoundCloudSource.SOURCE_ID).track(SoundCloudClient.parse(trackJson(snipped = true)) as kotlinx.serialization.json.JsonObject)!!
        assertEquals(Availability.RequiresSubscription, go.availability)
    }

    @Test
    fun `the session cookie gives the token, and signing in reads the profile`() = runBlocking {
        assertEquals("2-123456-789-abcdefGHIJ", SoundCloudSource.tokenOf("sc_anonymous_id=1; oauth_token=2-123456-789-abcdefGHIJ; other=x"))
        assertEquals("2-123456-789-abcdefGHIJ", SoundCloudSource.tokenOf("2-123456-789-abcdefGHIJ"))
        assertNull(SoundCloudSource.tokenOf("sc_anonymous_id=1"))
        val transport = Scripted { _, url, headers ->
            if ("/me?" in url && headers["Authorization"] == "OAuth 2-123456-789-abcdefGHIJ") ok("""{"id":77,"username":"José"}""") else missing
        }
        val store = storeWithClientId()
        val source = SoundCloudSource(store, userAgent = { "test" }, transport = transport)
        assertEquals(SignInResult.SignedIn, source.auth.signIn(mapOf(WebSignIn.SESSION_KEY to "oauth_token=2-123456-789-abcdefGHIJ")))
        assertEquals("José", (source.auth.state.value as AuthState.SignedIn).accountName)
        // Started again, it is still signed in.
        assertIs<AuthState.SignedIn>(SoundCloudSource(store, userAgent = { "test" }, transport = transport).auth.state.value)
        source.auth.signOut()
        assertIs<AuthState.SignedOut>(source.auth.state.value)
        Unit
    }

    @Test
    fun `a song plays from its progressive MP3, with the track's authorization`() = runBlocking {
        val transport = Scripted { _, url, _ ->
            when {
                url.startsWith("https://api-v2.soundcloud.com/tracks/123?") -> ok(trackJson())
                url.startsWith("https://api-v2.soundcloud.com/media/123/progressive?") && "track_authorization=auth-token" in url ->
                    ok("""{"url":"https://cf-media.sndcdn.com/ocean.mp3?Policy=x"}""")
                else -> missing
            }
        }
        val source = SoundCloudSource(storeWithClientId(), userAgent = { "test" }, transport = transport, now = { 1000L })
        val track = SoundCloudMapper(SoundCloudSource.SOURCE_ID).track(SoundCloudClient.parse(trackJson()) as kotlinx.serialization.json.JsonObject)!!
        val resolved = assertIs<FacetResolution.Resolved>(source.playback.resolve(track, QualityRequest.Maximum, Purpose.PLAYBACK))
        val media = assertIs<PlaybackTarget.DirectStream>(resolved.target).media
        assertEquals("https://cf-media.sndcdn.com/ocean.mp3?Policy=x", media.uri)
        assertEquals("audio/mpeg", media.mimeType)
        assertTrue(media.expiresAtMillis!! > 1000L)
        Unit
    }

    @Test
    fun `a Go+ preview is not played as a snippet`() = runBlocking {
        val transport = Scripted { _, url, _ -> if (url.startsWith("https://api-v2.soundcloud.com/tracks/123?")) ok(trackJson(snipped = true)) else missing }
        val source = SoundCloudSource(storeWithClientId(), userAgent = { "test" }, transport = transport)
        val track = SoundCloudMapper(SoundCloudSource.SOURCE_ID).track(SoundCloudClient.parse(trackJson()) as kotlinx.serialization.json.JsonObject)!!
        val miss = assertIs<FacetResolution.Miss>(source.playback.resolve(track, QualityRequest.Maximum, Purpose.PLAYBACK))
        assertEquals(MissReason.NOT_PERMITTED, miss.reason)
        assertTrue(transport.calls.none { "/media/" in it })
        Unit
    }

    @Test
    fun `a refused client id is found again once`() = runBlocking {
        var served = 0
        val fresh = "ZYXWVUTSRQPONMLKJIHGFEDCBA987654"
        val transport = Scripted { _, url, _ ->
            when {
                url == "https://soundcloud.com/" -> ok("""<script src="https://a-v2.sndcdn.com/assets/9-z.js"></script>""")
                url.endsWith("9-z.js") -> ok("""client_id:"$fresh"""")
                "client_id=$clientId" in url -> ScResponse(401, ByteArray(0))
                "client_id=$fresh" in url -> { served++; ok("""{"collection":[]}""") }
                else -> missing
            }
        }
        val source = SoundCloudSource(storeWithClientId(), userAgent = { "test" }, transport = transport)
        assertIs<Outcome.Success<*>>(source.catalog.search(SearchQuery("x", limit = 5)))
        assertTrue(served > 0)
        Unit
    }

    @Test
    fun `streams go progressive MP3 first, Opus last`() {
        val list = (SoundCloudClient.parse(trackJson()) as kotlinx.serialization.json.JsonObject).obj("media")!!.array("transcodings").map { it as kotlinx.serialization.json.JsonObject }
        assertEquals(listOf("mp3_1_0", "mp3_0_0", "opus_0_0"), StreamChoice.order(list).map { it.str("preset") })
    }
}

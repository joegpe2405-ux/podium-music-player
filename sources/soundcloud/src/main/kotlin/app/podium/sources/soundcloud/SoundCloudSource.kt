package app.podium.sources.soundcloud

import app.podium.core.common.Outcome
import app.podium.core.common.PodiumError
import app.podium.core.common.map
import app.podium.core.model.AlbumId
import app.podium.core.model.ArtistId
import app.podium.core.model.ArtworkRef
import app.podium.core.model.Availability
import app.podium.core.model.PlaybackRoute
import app.podium.core.model.PlaylistId
import app.podium.core.model.SourceId
import app.podium.core.model.SourceRef
import app.podium.core.model.Track
import app.podium.core.model.TrackId
import app.podium.sources.api.AccountLibraryFacet
import app.podium.sources.api.AlbumDetail
import app.podium.sources.api.AlbumSummary
import app.podium.sources.api.ArtistDetail
import app.podium.sources.api.ArtistSummary
import app.podium.sources.api.ArtworkFacet
import app.podium.sources.api.ArtworkPayload
import app.podium.sources.api.Attribution
import app.podium.sources.api.AuthFacet
import app.podium.sources.api.AuthState
import app.podium.sources.api.Basis
import app.podium.sources.api.Capability
import app.podium.sources.api.CapabilityAction
import app.podium.sources.api.CapabilityState
import app.podium.sources.api.CapabilityStatus
import app.podium.sources.api.CatalogFacet
import app.podium.sources.api.CredentialStore
import app.podium.sources.api.DiscoveryFacet
import app.podium.sources.api.FacetResolution
import app.podium.sources.api.HealthOutcome
import app.podium.sources.api.HistoryEntry
import app.podium.sources.api.MissReason
import app.podium.sources.api.MusicEnvironment
import app.podium.sources.api.MusicSource
import app.podium.sources.api.PlayableMedia
import app.podium.sources.api.PlaybackFacet
import app.podium.sources.api.PlaybackTarget
import app.podium.sources.api.PlaylistDetail
import app.podium.sources.api.PlaylistSummary
import app.podium.sources.api.Purpose
import app.podium.sources.api.QualityRequest
import app.podium.sources.api.RecommendationFacet
import app.podium.sources.api.SearchKind
import app.podium.sources.api.SearchQuery
import app.podium.sources.api.SearchResults
import app.podium.sources.api.SetupProblem
import app.podium.sources.api.Shelf
import app.podium.sources.api.ShelfPage
import app.podium.sources.api.SignInResult
import app.podium.sources.api.SourceCapabilities
import app.podium.sources.api.SourceDescriptor
import app.podium.sources.api.WebSignIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * SoundCloud as an ONLINE source (D-114), beside YouTube Music and Spotify on the desk's switcher.
 *
 * - **Catalogue** from the web app's API (api-v2) with its public client id (`Basis.UNOFFICIAL_API`:
 *   SoundCloud's official API needs a paid Artist Pro plan to register an app).
 * - **Account** from the listener's own session, picked up from their browser like YouTube Music's
 *   (the `oauth_token` cookie): likes (read and write), playlists, followed artists, history.
 * - **Playback** is Podium's own: a song resolves to SoundCloud's stream (progressive MP3 when it
 *   has one, HLS otherwise) and plays in libVLC. Go+ songs SoundCloud only previews are said to need
 *   the subscription rather than played as 30-second snippets. Nothing is downloaded.
 */
class SoundCloudSource(
    private val credentials: CredentialStore,
    userAgent: () -> String,
    private val transport: ScTransport = UrlConnectionScTransport(userAgent),
    private val now: () -> Long = System::currentTimeMillis,
) : MusicSource {

    private val id = SOURCE_ID
    private val mapper = SoundCloudMapper(id)

    @Volatile private var token: String? = credentials.read(id)?.get(KEY_TOKEN)
    @Volatile private var me: String? = credentials.read(id)?.get(KEY_ME)

    private val client = SoundCloudClient(
        transport,
        token = { token },
        initialClientId = credentials.read(CLIENT_ID_STORE)?.get(KEY_CLIENT_ID),
        onClientId = { credentials.write(CLIENT_ID_STORE, mapOf(KEY_CLIENT_ID to it)) },
    )

    override val descriptor = SourceDescriptor(
        id = id,
        displayName = "SoundCloud",
        providerName = "SoundCloud",
        basis = Basis.UNOFFICIAL_API,
        attribution = Attribution("Content from SoundCloud", linkUrl = "https://soundcloud.com"),
        termsUrl = "https://soundcloud.com/terms-of-use",
        environment = MusicEnvironment.ONLINE,
    )

    private val _auth = MutableStateFlow<AuthState>(
        credentials.read(id)?.let { stored ->
            if (stored[KEY_TOKEN] == null) AuthState.SignedOut
            else AuthState.SignedIn(stored[KEY_NAME] ?: "SoundCloud", stored[KEY_ACCOUNT] ?: accountKeyOf(stored[KEY_ME].orEmpty()))
        } ?: AuthState.SignedOut,
    )
    private val _capabilities = MutableStateFlow(capabilitiesFor(_auth.value))
    override val capabilities: StateFlow<SourceCapabilities> = _capabilities.asStateFlow()

    private fun setAuth(state: AuthState) {
        if (state != _auth.value) cursors.clear()
        _auth.value = state
        _capabilities.value = capabilitiesFor(state)
    }

    private fun capabilitiesFor(state: AuthState): SourceCapabilities {
        val signedIn = state is AuthState.SignedIn
        val signIn = CapabilityState(
            CapabilityStatus.REQUIRES_SIGN_IN,
            if (state is AuthState.Expired) "Your SoundCloud sign-in expired" else "Sign in to SoundCloud",
            CapabilityAction.SignIn("Sign in"),
        )
        fun account(available: CapabilityState) = if (signedIn) available else signIn
        return SourceCapabilities(
            mapOf(
                Capability.SEARCH to CapabilityState.Available,
                Capability.BROWSE to CapabilityState.Available,
                Capability.RECOMMENDATIONS to CapabilityState.Available,
                Capability.ARTWORK to CapabilityState.Available,
                Capability.AUTHENTICATION to CapabilityState.Available,
                Capability.ACCOUNT_LIBRARY to account(CapabilityState.Available),
                Capability.LIKES to account(CapabilityState.Available),
                Capability.PLAYLISTS to account(CapabilityState(CapabilityStatus.DEGRADED, "Playlists can be played, not edited")),
                Capability.HISTORY to account(CapabilityState.Available),
                Capability.DIRECT_STREAM to CapabilityState(CapabilityStatus.DEGRADED, "Go+ songs need the subscription"),
                Capability.DOWNLOADS to CapabilityState(CapabilityStatus.UNAVAILABLE, "Not permitted"),
            ),
        )
    }

    /** A refused token is an expired sign-in, and says so. */
    private fun <T> Outcome<T>.watch(): Outcome<T> {
        if (this is Outcome.Failure && error is PodiumError.AuthExpired && _auth.value is AuthState.SignedIn) {
            token = null
            me = null
            credentials.delete(id)
            setAuth(AuthState.Expired)
        }
        return this
    }

    // --- Signing in ------------------------------------------------------------------------------------

    override val auth: AuthFacet = object : AuthFacet {
        override val state: StateFlow<AuthState> = _auth.asStateFlow()

        override val webSignIn = WebSignIn(
            title = "Sign in to SoundCloud",
            startUrl = "https://soundcloud.com/signin",
            cookieOrigin = "https://soundcloud.com",
            doneWhenCookies = setOf(TOKEN_COOKIE),
            doneUrlPrefix = "https://soundcloud.com/",
            allowedHostSuffixes = listOf("soundcloud.com", "sndcdn.com", "google.com", "apple.com", "facebook.com"),
        )

        override suspend fun signIn(values: Map<String, String>): SignInResult {
            val session = values[WebSignIn.SESSION_KEY]?.trim().orEmpty()
            val found = tokenOf(session) ?: return SignInResult.Refused(SetupProblem.MISSING_FIELD)
            val before = _auth.value
            val previous = token
            token = found
            setAuth(AuthState.SigningIn)
            val profile = try {
                client.get("/me")
            } catch (e: CancellationException) {
                token = previous
                setAuth(before)
                throw e
            }
            val json = (profile as? Outcome.Success)?.value
            val userId = json?.num("id")?.toString()
            if (json == null || userId == null) {
                token = previous
                setAuth(before)
                return SignInResult.Refused(if ((profile as? Outcome.Failure)?.error is PodiumError.Network) SetupProblem.UNREACHABLE else SetupProblem.WRONG_CREDENTIALS)
            }
            val name = json.str("username") ?: json.str("full_name") ?: "SoundCloud"
            val account = accountKeyOf(userId)
            me = userId
            credentials.write(id, mapOf(KEY_TOKEN to found, KEY_ME to userId, KEY_NAME to name, KEY_ACCOUNT to account))
            setAuth(AuthState.SignedIn(name, account))
            return SignInResult.SignedIn
        }

        override suspend fun signOut() {
            token = null
            me = null
            credentials.delete(id)
            setAuth(AuthState.SignedOut)
        }
    }

    // --- Catalogue -------------------------------------------------------------------------------------

    override val catalog: CatalogFacet = object : CatalogFacet {
        override suspend fun search(query: SearchQuery): Outcome<SearchResults> = coroutineScope {
            if (query.text.isBlank()) return@coroutineScope Outcome.Success(SearchResults.Empty)
            val limit = query.limit.coerceIn(1, 50)
            fun find(kind: SearchKind, path: String) = if (kind in query.kinds) {
                async { client.get(path, "q" to query.text, "limit" to limit, "offset" to query.offset) }
            } else null
            val tracks = find(SearchKind.TRACKS, "/search/tracks")
            val users = find(SearchKind.ARTISTS, "/search/users")
            val albums = find(SearchKind.ALBUMS, "/search/albums")
            val lists = find(SearchKind.PLAYLISTS, "/search/playlists_without_albums")
            val t = tracks?.await()
            if (t is Outcome.Failure) return@coroutineScope t
            Outcome.Success(
                SearchResults(
                    tracks = (t as? Outcome.Success)?.value?.collection().orEmpty().mapNotNull { mapper.track(it) },
                    artists = (users?.await() as? Outcome.Success)?.value?.collection().orEmpty().mapNotNull { mapper.artist(it) },
                    albums = (albums?.await() as? Outcome.Success)?.value?.collection().orEmpty().mapNotNull { mapper.album(it) },
                    playlists = (lists?.await() as? Outcome.Success)?.value?.collection().orEmpty().mapNotNull { mapper.playlist(it) },
                ),
            )
        }

        override suspend fun track(ref: SourceRef): Outcome<Track> =
            client.get("/tracks/${ref.providerKey}").let { r ->
                when (r) {
                    is Outcome.Success -> mapper.track(r.value)?.let { Outcome.Success(it) } ?: Outcome.Failure(PodiumError.NotFound("track"))
                    is Outcome.Failure -> r
                }
            }

        override suspend fun album(id: AlbumId): Outcome<AlbumDetail> =
            playlistDetail(id.value.substringAfter('|')).map { d ->
                AlbumDetail(AlbumSummary(id, d.summary.title, d.summary.ownerName, d.summary.artwork, d.summary.year, d.tracks.size), d.tracks)
            }

        override suspend fun artist(id: ArtistId): Outcome<ArtistDetail> = coroutineScope {
            val key = id.value.substringAfter('|')
            val profile = async { client.get("/users/$key") }
            val tracks = async { client.get("/users/$key/tracks", "limit" to 50) }
            val albums = async { client.get("/users/$key/albums", "limit" to 20) }
            val lists = async { client.get("/users/$key/playlists_without_albums", "limit" to 20) }
            when (val p = profile.await()) {
                is Outcome.Failure -> p
                is Outcome.Success -> {
                    val summary = mapper.artist(p.value) ?: return@coroutineScope Outcome.Failure(PodiumError.NotFound("artist"))
                    Outcome.Success(
                        ArtistDetail(
                            summary = summary,
                            albums = (albums.await() as? Outcome.Success)?.value?.collection().orEmpty().mapNotNull { mapper.album(it) },
                            tracks = (tracks.await() as? Outcome.Success)?.value?.collection().orEmpty().mapNotNull { mapper.track(it) },
                            playlists = (lists.await() as? Outcome.Success)?.value?.collection().orEmpty().mapNotNull { mapper.playlist(it) },
                        ),
                    )
                }
            }
        }

        override suspend fun playlist(id: PlaylistId): Outcome<PlaylistDetail> {
            val key = id.value.substringAfter('|')
            if (key == LIKES) {
                return accountLibrary.likedSongs(0, MAX_LIST).map { tracks ->
                    PlaylistDetail(PlaylistSummary(id, "Liked songs", (_auth.value as? AuthState.SignedIn)?.accountName.orEmpty(), trackCount = tracks.size), tracks)
                }
            }
            return playlistDetail(key)
        }
    }

    /** A playlist or album: SoundCloud sends the first songs whole and the rest as ids only. */
    private suspend fun playlistDetail(key: String): Outcome<PlaylistDetail> {
        val r = client.get("/playlists/$key", "representation" to "full")
        val json = when (r) {
            is Outcome.Success -> r.value
            is Outcome.Failure -> return r
        }
        val summary = mapper.playlist(json) ?: return Outcome.Failure(PodiumError.NotFound("playlist"))
        val items = json.array("tracks").mapNotNull { it as? JsonObject }.take(MAX_LIST)
        val whole = items.associate { (it.num("id") ?: 0L) to mapper.track(it) }
        val missing = items.mapNotNull { it.num("id") }.filter { whole[it] == null }
        val fetched = HashMap<Long, Track>()
        missing.chunked(50).forEach { ids ->
            (client.get("/tracks", "ids" to ids.joinToString(",")) as? Outcome.Success)?.value?.collection()?.forEach { t ->
                val track = mapper.track(t) ?: return@forEach
                fetched[track.source.providerKey.toLong()] = track
            }
        }
        val tracks = items.mapNotNull { item -> item.num("id")?.let { whole[it] ?: fetched[it] } }
        return Outcome.Success(PlaylistDetail(summary.copy(trackCount = summary.trackCount ?: tracks.size), tracks))
    }

    // --- Lists that page by "next_href" ----------------------------------------------------------------

    /** What has been read so far of one list, and where it goes on. */
    private class Cursor(val items: MutableList<JsonObject> = mutableListOf(), var next: String? = null, var started: Boolean = false)

    private val cursors = ConcurrentHashMap<String, Cursor>()

    /** Items [offset] until [offset]+[limit] of a list, read on from where it was left. */
    private suspend fun page(path: String, offset: Int, limit: Int, vararg query: Pair<String, Any?>): Outcome<List<JsonObject>> {
        val cursor = if (offset == 0) Cursor().also { cursors[path] = it } else cursors.getOrPut(path) { Cursor() }
        while (cursor.items.size < offset + limit && (!cursor.started || cursor.next != null)) {
            val r = if (!cursor.started) client.get(path, "limit" to 50, *query) else client.get(cursor.next!!)
            val json = when (r) {
                is Outcome.Success -> r.value
                is Outcome.Failure -> return if (cursor.items.isEmpty()) r.watch() else Outcome.Success(cursor.items.drop(offset).take(limit))
            }
            cursor.started = true
            cursor.items += json.collection()
            cursor.next = json.str("next_href")
            if (json.collection().isEmpty()) break
        }
        return Outcome.Success(cursor.items.drop(offset).take(limit))
    }

    private fun needMe(): PodiumError? = when {
        me != null && token != null -> null
        _auth.value is AuthState.Expired -> PodiumError.AuthExpired()
        else -> PodiumError.AuthRequired()
    }

    // --- The account -----------------------------------------------------------------------------------

    override val accountLibrary: AccountLibraryFacet = object : AccountLibraryFacet {
        override suspend fun likedSongs(offset: Int, limit: Int): Outcome<List<Track>> {
            needMe()?.let { return Outcome.Failure(it) }
            return page("/users/$me/track_likes", offset, limit).map { list -> list.mapNotNull { mapper.track(it.obj("track")) } }
        }

        override suspend fun playlists(offset: Int, limit: Int): Outcome<List<PlaylistSummary>> {
            needMe()?.let { return Outcome.Failure(it) }
            return page("/users/$me/playlists_liked_and_owned", offset, limit).map { list ->
                list.mapNotNull { mapper.playlist(it.obj("playlist") ?: it) }.filter { !it.isAlbum }
            }
        }

        override suspend fun albums(offset: Int, limit: Int): Outcome<List<AlbumSummary>> {
            needMe()?.let { return Outcome.Failure(it) }
            return page("/users/$me/playlists_liked_and_owned", offset, limit).map { list ->
                list.mapNotNull { it.obj("playlist") ?: it }.filter { mapper.playlist(it)?.isAlbum == true }.mapNotNull { mapper.album(it) }
            }
        }

        override suspend fun artists(offset: Int, limit: Int): Outcome<List<ArtistSummary>> {
            needMe()?.let { return Outcome.Failure(it) }
            return page("/users/$me/followings", offset, limit).map { list -> list.mapNotNull { mapper.artist(it) } }
        }

        override suspend fun history(offset: Int, limit: Int): Outcome<List<HistoryEntry>> {
            needMe()?.let { return Outcome.Failure(it) }
            return page("/me/play-history/tracks", offset, limit).map { list ->
                list.mapNotNull { mapper.track(it.obj("track"))?.let { t -> HistoryEntry(t, null) } }
            }
        }

        override val canWriteLikes: Boolean get() = token != null && me != null

        override suspend fun setLiked(track: Track, liked: Boolean): Outcome<Unit> {
            needMe()?.let { return Outcome.Failure(it) }
            val path = "/users/$me/track_likes/${track.source.providerKey}"
            cursors.remove("/users/$me/track_likes")
            return (if (liked) client.put(path) else client.delete(path)).watch().map { }
        }
    }

    // --- Browsing and recommendations ------------------------------------------------------------------

    override val discovery: DiscoveryFacet = object : DiscoveryFacet {
        override suspend fun shelves(): Outcome<List<Shelf>> = coroutineScope {
            val signedIn = needMe() == null
            val likes = if (signedIn) async { accountLibrary.likedSongs(0, 20) } else null
            val history = if (signedIn) async { accountLibrary.history(0, 20) } else null
            val mixed = async { client.get("/mixed-selections", "limit" to 10) }
            val shelves = mutableListOf<Shelf>()
            (history?.await() as? Outcome.Success)?.value?.map { it.track }?.distinctBy { it.id }?.takeIf { it.isNotEmpty() }
                ?.let { shelves += Shelf(SHELF_HISTORY, "Recently played", tracks = it) }
            (likes?.await() as? Outcome.Success)?.value?.takeIf { it.isNotEmpty() }
                ?.let { shelves += Shelf(SHELF_LIKES, "Your likes", tracks = it) }
            (mixed.await() as? Outcome.Success)?.value?.collection().orEmpty().forEach { selection ->
                val title = selection.str("title") ?: return@forEach
                val lists = selection.obj("items")?.collection().orEmpty().filter { it.str("kind") == "playlist" }.mapNotNull { mapper.playlist(it) }
                if (lists.isNotEmpty()) shelves += Shelf("mixed:" + (selection.str("urn") ?: title), title, playlists = lists)
            }
            if (shelves.isEmpty()) {
                (mixed.await() as? Outcome.Failure)?.let { return@coroutineScope it }
            }
            Outcome.Success(shelves)
        }

        override suspend fun shelf(id: String, offset: Int, limit: Int): Outcome<ShelfPage> = when (id) {
            SHELF_LIKES -> accountLibrary.likedSongs(offset, limit).map { ShelfPage(tracks = it) }
            SHELF_HISTORY -> accountLibrary.history(offset, limit).map { list -> ShelfPage(tracks = list.map { it.track }) }
            else -> shelves().map { all -> all.firstOrNull { it.id == id }?.let { ShelfPage(it.tracks.drop(offset).take(limit), it.playlists.drop(offset).take(limit)) } ?: ShelfPage() }
        }

        override suspend fun genres(): Outcome<List<String>> = Outcome.Success(emptyList())

        override suspend fun genre(name: String, offset: Int, limit: Int): Outcome<List<Track>> =
            Outcome.Failure(PodiumError.Unsupported("genres"))
    }

    override val recommendations: RecommendationFacet = object : RecommendationFacet {
        override suspend fun related(seeds: List<Track>, limit: Int, exclude: Set<TrackId>): Outcome<List<Track>> {
            val seed = seeds.firstOrNull { it.source.sourceId == id } ?: return Outcome.Success(emptyList())
            return client.get("/tracks/${seed.source.providerKey}/related", "limit" to (limit + exclude.size).coerceIn(1, 50))
                .map { json -> json.collection().mapNotNull { mapper.track(it) }.filter { it.id !in exclude && it.availability == Availability.Playable }.take(limit) }
        }

        override suspend fun artistRadio(artist: ArtistId, limit: Int, exclude: Set<TrackId>): Outcome<List<Track>> {
            val key = artist.value.substringAfter('|')
            return client.get("/users/$key/toptracks", "limit" to 10).let { top ->
                val seed = (top as? Outcome.Success)?.value?.collection()?.firstNotNullOfOrNull { mapper.track(it) }
                    ?: return client.get("/users/$key/tracks", "limit" to limit).map { j -> j.collection().mapNotNull { mapper.track(it) }.filter { it.id !in exclude } }
                related(listOf(seed), limit, exclude).map { listOf(seed).filter { it.id !in exclude } + it }
            }
        }

        override suspend fun relatedArtists(artist: ArtistId, limit: Int): Outcome<List<ArtistSummary>> =
            client.get("/users/${artist.value.substringAfter('|')}/relatedartists", "limit" to limit.coerceIn(1, 50))
                .map { json -> json.collection().mapNotNull { mapper.artist(it) } }
    }

    // --- Pictures --------------------------------------------------------------------------------------

    override val artwork: ArtworkFacet = object : ArtworkFacet {
        override suspend fun load(ref: ArtworkRef, sizePx: Int): ArtworkPayload? {
            if (ref.sourceId != id || !UrlConnectionScTransport.isSoundCloudHost(ref.key)) return null
            val response = try {
                transport.send("GET", ref.key, emptyMap())
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                return null
            }
            if (response.code !in 200..299 || response.body.isEmpty()) return null
            val mime = if (response.body.size > 3 && response.body[0] == 0x89.toByte()) "image/png" else "image/jpeg"
            return ArtworkPayload.Bytes(response.body, mime)
        }
    }

    // --- Playback --------------------------------------------------------------------------------------

    override val playback: PlaybackFacet = object : PlaybackFacet {
        override val routes = setOf(PlaybackRoute.DIRECT)

        override suspend fun resolve(track: Track, quality: QualityRequest, purpose: Purpose): FacetResolution {
            if (track.source.sourceId != id) return FacetResolution.Miss(MissReason.NOT_FOUND)
            if (purpose == Purpose.DOWNLOAD) return FacetResolution.Miss(MissReason.NOT_PERMITTED)
            // Fresh: the stream list and its authorization expire.
            val json = when (val r = client.get("/tracks/${track.source.providerKey}")) {
                is Outcome.Success -> r.value
                is Outcome.Failure -> return failure(r.error)
            }
            if (json.str("policy") == "BLOCK") return FacetResolution.Miss(MissReason.NOT_PERMITTED)
            val all = json.obj("media")?.array("transcodings").orEmpty().mapNotNull { it as? JsonObject }
            val full = all.filter { it.bool("snipped") != true }
            // Only a preview (Go+ without the subscription): not played as a 30-second snippet.
            if (full.isEmpty()) return FacetResolution.Miss(if (all.isEmpty()) MissReason.NOT_STREAMABLE else MissReason.NOT_PERMITTED)
            val auth = json.str("track_authorization")
            for (transcoding in StreamChoice.order(full)) {
                val url = transcoding.str("url") ?: continue
                val r = client.get(url, "track_authorization" to auth)
                val stream = (r as? Outcome.Success)?.value?.str("url") ?: continue
                val hls = transcoding.obj("format")?.str("protocol")?.startsWith("hls") == true
                return FacetResolution.Resolved(
                    PlaybackTarget.DirectStream(
                        track.id,
                        PlayableMedia(
                            uri = stream,
                            mimeType = if (hls) "application/x-mpegURL" else transcoding.obj("format")?.str("mime_type")?.substringBefore(';'),
                            durationMs = json.num("full_duration") ?: json.num("duration"),
                            // SoundCloud's stream links are short-lived.
                            expiresAtMillis = now() + STREAM_LIFETIME_MS,
                            sourceId = id,
                            cacheKey = "${track.id.value}|${transcoding.str("preset") ?: "sc"}",
                        ),
                    ),
                )
            }
            return FacetResolution.Failed(HealthOutcome.SERVER_ERROR, "SoundCloud gave no stream")
        }
    }

    private fun failure(error: PodiumError): FacetResolution = when (error) {
        is PodiumError.NotFound -> FacetResolution.Miss(MissReason.NOT_FOUND)
        is PodiumError.NotPlayable -> FacetResolution.Miss(MissReason.NOT_PERMITTED)
        is PodiumError.RateLimited -> FacetResolution.Failed(HealthOutcome.RATE_LIMIT, null, error.retryAfterMillis)
        is PodiumError.Network, PodiumError.Offline -> FacetResolution.Failed(HealthOutcome.NETWORK_FAILURE)
        is PodiumError.AuthExpired, is PodiumError.AuthRequired -> FacetResolution.Failed(HealthOutcome.AUTH_FAILURE)
        else -> FacetResolution.Failed(HealthOutcome.SERVER_ERROR)
    }

    companion object {
        val SOURCE_ID = SourceId("soundcloud")

        /** The web app's client id is SoundCloud's, not the listener's: kept apart from the session. */
        private val CLIENT_ID_STORE = SourceId("soundcloud-app")

        private const val TOKEN_COOKIE = "oauth_token"
        private const val KEY_TOKEN = "token"
        private const val KEY_ME = "me"
        private const val KEY_NAME = "name"
        private const val KEY_ACCOUNT = "account"
        private const val KEY_CLIENT_ID = "client-id"
        private const val LIKES = "likes"
        private const val SHELF_LIKES = "likes"
        private const val SHELF_HISTORY = "history"
        private const val MAX_LIST = 500
        private const val STREAM_LIFETIME_MS = 4 * 60_000L

        /** The OAuth token in a Cookie header (or the token itself, pasted alone). */
        fun tokenOf(session: String): String? {
            val fromCookie = session.removePrefix("Cookie:").split(';').map { it.trim() }
                .firstOrNull { it.startsWith("$TOKEN_COOKIE=") }?.substringAfter('=')
            val token = fromCookie ?: session.takeIf { '=' !in it && ' ' !in it }
            return token?.takeIf { it.length >= 16 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' || c == '.' } }
        }

        fun accountKeyOf(user: String): String =
            "soundcloud-" + MessageDigest.getInstance("SHA-256").digest(user.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }
}

/** Which of SoundCloud's encodings to play: progressive MP3, then HLS MP3, AAC, Opus. */
internal object StreamChoice {
    fun order(transcodings: List<JsonObject>): List<JsonObject> = transcodings.sortedBy { t ->
        val format = t.obj("format")
        val protocol = format?.str("protocol").orEmpty()
        val mime = format?.str("mime_type").orEmpty()
        when {
            protocol == "progressive" && "mpeg" in mime -> 0
            protocol == "progressive" -> 1
            protocol == "hls" && "mpeg" in mime -> 2
            "mp4" in mime || "aac" in mime -> 3
            "ogg" in mime || "opus" in mime -> 4
            else -> 5
        }
    }
}

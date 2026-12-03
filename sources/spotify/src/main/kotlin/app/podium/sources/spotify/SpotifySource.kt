package app.podium.sources.spotify

import app.podium.core.common.Outcome
import app.podium.core.common.PodiumError
import app.podium.core.common.map
import app.podium.core.model.AlbumId
import app.podium.core.model.ArtistId
import app.podium.core.model.ArtworkRef
import app.podium.core.model.PlaybackRoute
import app.podium.core.model.PlaylistId
import app.podium.core.model.SourceId
import app.podium.core.model.SourceRef
import app.podium.core.model.Track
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
import app.podium.sources.api.PlaybackFacet
import app.podium.sources.api.PlaybackTarget
import app.podium.sources.api.PlaylistDetail
import app.podium.sources.api.PlaylistSummary
import app.podium.sources.api.Purpose
import app.podium.sources.api.QualityRequest
import app.podium.sources.api.SearchKind
import app.podium.sources.api.SearchQuery
import app.podium.sources.api.SearchResults
import app.podium.sources.api.SetupField
import app.podium.sources.api.SetupProblem
import app.podium.sources.api.Shelf
import app.podium.sources.api.ShelfPage
import app.podium.sources.api.SignInResult
import app.podium.sources.api.SourceCapabilities
import app.podium.sources.api.SourceDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.security.MessageDigest

/**
 * Spotify as an ONLINE source (D-113), the way spotifast does it: the listener's own Spotify app
 * (its Client ID, so no app's five-user cap is shared), the Web API for the catalogue and the
 * account, and playback through [streams] (librespot, a separate program). Spotify only plays for
 * Premium accounts, and making the app needs Premium too; everything here says so plainly.
 *
 * Every provider detail lives in this module; screens see facets and capabilities only.
 */
class SpotifySource(
    private val credentials: CredentialStore,
    private val streams: SpotifyStreams?,
    openBrowser: (String) -> Unit,
    private val transport: SpotifyTransport = UrlConnectionSpotifyTransport(),
    private val now: () -> Long = System::currentTimeMillis,
) : MusicSource {

    private val id = SOURCE_ID
    private val mapper = SpotifyMapper(id)
    private val authorizer = SpotifyAuthorizer(transport, openBrowser, now)

    private val api = SpotifyApi(
        transport, authorizer, now,
        onGrant = { tokens -> keep(tokens) },
        onWithdrawn = { setAuth(AuthState.Expired) },
    )

    override val descriptor = SourceDescriptor(
        id = id,
        displayName = "Spotify",
        providerName = "Spotify",
        // The Web API is official; playing the audio through librespot is not (D-113).
        basis = Basis.UNOFFICIAL_API,
        attribution = Attribution("Content from Spotify", linkUrl = "https://open.spotify.com"),
        termsUrl = "https://www.spotify.com/legal/end-user-agreement/",
        environment = MusicEnvironment.ONLINE,
        // The owner wants Spotify songs heard from Spotify only, never from YouTube Music (D-113).
        exactFallback = false,
    )

    private val _auth = MutableStateFlow<AuthState>(restore())
    private val _capabilities = MutableStateFlow(capabilitiesFor(_auth.value))
    override val capabilities: StateFlow<SourceCapabilities> = _capabilities.asStateFlow()

    private fun restore(): AuthState {
        val stored = credentials.read(id) ?: return AuthState.SignedOut
        val clientId = stored[KEY_CLIENT] ?: return AuthState.SignedOut
        val refresh = stored[KEY_REFRESH] ?: return AuthState.SignedOut
        api.use(clientId, SpotifyTokens(stored[KEY_ACCESS].orEmpty(), refresh, stored[KEY_EXPIRES]?.toLongOrNull() ?: 0L))
        return AuthState.SignedIn(stored[KEY_NAME] ?: "Spotify", stored[KEY_ACCOUNT] ?: accountKeyOf(clientId))
    }

    private fun keep(tokens: SpotifyTokens) {
        val stored = credentials.read(id).orEmpty()
        credentials.write(id, stored + mapOf(KEY_REFRESH to tokens.refreshToken, KEY_ACCESS to tokens.accessToken, KEY_EXPIRES to tokens.expiresAtMillis.toString()))
    }

    private fun setAuth(state: AuthState) {
        _auth.value = state
        _capabilities.value = capabilitiesFor(state)
    }

    private fun capabilitiesFor(state: AuthState): SourceCapabilities {
        val signedIn = state is AuthState.SignedIn
        val signIn = CapabilityState(
            CapabilityStatus.REQUIRES_SIGN_IN,
            if (state is AuthState.Expired) "Your Spotify sign-in expired" else "Sign in to Spotify with your own app's Client ID",
            CapabilityAction.SignIn("Sign in"),
        )
        fun account(available: CapabilityState) = if (signedIn) available else signIn
        val playback = when {
            !signedIn -> signIn
            streams == null || !streams.installed -> CapabilityState(CapabilityStatus.UNAVAILABLE, "Podium's Spotify player isn't installed with this version")
            else -> CapabilityState(CapabilityStatus.DEGRADED, "Plays with Spotify Premium only")
        }
        return SourceCapabilities(
            mapOf(
                Capability.SEARCH to account(CapabilityState(CapabilityStatus.DEGRADED, "Up to 10 results of each kind")),
                Capability.BROWSE to account(CapabilityState.Available),
                Capability.ARTWORK to CapabilityState.Available,
                Capability.AUTHENTICATION to CapabilityState.Available,
                Capability.ACCOUNT_LIBRARY to account(CapabilityState.Available),
                Capability.LIKES to account(CapabilityState.Available),
                Capability.PLAYLISTS to account(CapabilityState(CapabilityStatus.DEGRADED, "Playlists can be played, not edited")),
                Capability.HISTORY to account(CapabilityState(CapabilityStatus.DEGRADED, "Your last 50 songs")),
                Capability.DIRECT_STREAM to playback,
                Capability.RECOMMENDATIONS to CapabilityState(CapabilityStatus.UNAVAILABLE, "Spotify doesn't offer recommendations to apps like Podium"),
                Capability.DOWNLOADS to CapabilityState(CapabilityStatus.UNAVAILABLE, "Not permitted"),
            ),
        )
    }

    // --- Signing in ------------------------------------------------------------------------------------

    override val auth: AuthFacet = object : AuthFacet {
        override val state: StateFlow<AuthState> = _auth.asStateFlow()

        override val signInFields = listOf(
            SetupField(
                KEY_CLIENT,
                "Client ID",
                hint = "Make an app at developer.spotify.com/dashboard with the redirect URI ${SpotifyAuthorizer.REDIRECT_URI} and Web API ticked, then paste its Client ID here. Spotify needs Premium on the account that makes the app.",
            ),
        )

        override suspend fun signIn(values: Map<String, String>): SignInResult {
            val clientId = values[KEY_CLIENT]?.trim().orEmpty()
            if (clientId.isEmpty()) return SignInResult.Refused(SetupProblem.MISSING_FIELD)
            if (!clientId.all { it.isLetterOrDigit() } || clientId.length !in 16..64) return SignInResult.Refused(SetupProblem.WRONG_CREDENTIALS)
            val before = _auth.value
            setAuth(AuthState.SigningIn)
            val result = try {
                authorizer.authorize(clientId)
            } catch (e: CancellationException) {
                setAuth(before)
                throw e
            } catch (e: IOException) {
                setAuth(AuthState.Rejected("Podium couldn't reach Spotify. Check the connection and try again."))
                return SignInResult.Refused(SetupProblem.UNREACHABLE)
            }
            when (result) {
                is SpotifyAuthorizer.Result.Refused -> {
                    setAuth(AuthState.Rejected(result.reason))
                    return SignInResult.Refused(SetupProblem.WRONG_CREDENTIALS)
                }
                is SpotifyAuthorizer.Result.Granted -> {
                    api.use(clientId, result.tokens)
                    val me = api.get("/me")
                    val profile = (me as? Outcome.Success)?.value
                    if (profile == null) {
                        api.forget()
                        setAuth(AuthState.Rejected(meProblem(me)))
                        return SignInResult.Refused(SetupProblem.WRONG_CREDENTIALS)
                    }
                    val name = profile.str("display_name") ?: profile.str("id") ?: "Spotify"
                    val account = accountKeyOf(profile.str("id") ?: clientId)
                    credentials.write(
                        id,
                        mapOf(
                            KEY_CLIENT to clientId,
                            KEY_REFRESH to result.tokens.refreshToken,
                            KEY_ACCESS to result.tokens.accessToken,
                            KEY_EXPIRES to result.tokens.expiresAtMillis.toString(),
                            KEY_NAME to name,
                            KEY_ACCOUNT to account,
                        ) + listOfNotNull(profile.str("product")?.let { KEY_PRODUCT to it }),
                    )
                    product = profile.str("product")
                    setAuth(AuthState.SignedIn(name, account))
                    // The player asks for its own approval (playback only), like spotifast's second step.
                    streams?.prepare(api)
                    return SignInResult.SignedIn
                }
            }
        }

        override suspend fun signOut() {
            product = null
            api.forget()
            credentials.delete(id)
            streams?.signOut()
            setAuth(AuthState.SignedOut)
        }
    }

    private fun meProblem(outcome: Outcome<JsonObject>): String {
        val error = (outcome as? Outcome.Failure)?.error
        return when (error) {
            is PodiumError.NotPlayable, is PodiumError.UserActionRequired ->
                "Spotify didn't let this account use your app. In the app's settings on developer.spotify.com, add your account under User Management."
            is PodiumError.Network -> "Podium couldn't reach Spotify. Check the connection and try again."
            else -> "Spotify refused the sign-in. Check the Client ID and try again."
        }
    }

    // --- Catalogue -------------------------------------------------------------------------------------

    override val catalog: CatalogFacet = object : CatalogFacet {
        override suspend fun search(query: SearchQuery): Outcome<SearchResults> {
            val types = buildList {
                if (SearchKind.TRACKS in query.kinds) add("track")
                if (SearchKind.ALBUMS in query.kinds) add("album")
                if (SearchKind.ARTISTS in query.kinds) add("artist")
                if (SearchKind.PLAYLISTS in query.kinds) add("playlist")
            }
            if (types.isEmpty() || query.text.isBlank()) return Outcome.Success(SearchResults.Empty)
            val limit = query.limit.coerceIn(1, SEARCH_LIMIT)
            return api.get("/search", "q" to query.text, "type" to types.joinToString(","), "limit" to limit, "offset" to query.offset, "market" to "from_token")
                .map { json ->
                    SearchResults(
                        tracks = json.obj("tracks").items().mapNotNull { mapper.track(it) },
                        albums = json.obj("albums").items().mapNotNull { mapper.album(it) },
                        artists = json.obj("artists").items().mapNotNull { mapper.artist(it) },
                        playlists = json.obj("playlists").items().mapNotNull { mapper.playlist(it) },
                    )
                }
        }

        override suspend fun track(ref: SourceRef): Outcome<Track> =
            api.get("/tracks/${ref.providerKey}", "market" to "from_token").flatMap { json ->
                mapper.track(json)?.let { Outcome.Success(it) } ?: Outcome.Failure(PodiumError.NotFound("track"))
            }

        override suspend fun album(id: AlbumId): Outcome<AlbumDetail> = albumOf(id.value.substringAfter('|'))

        override suspend fun artist(id: ArtistId): Outcome<ArtistDetail> = coroutineScope {
            val key = id.value.substringAfter('|')
            val profile = async { api.get("/artists/$key") }
            val albums = async { api.get("/artists/$key/albums", "include_groups" to "album,single", "limit" to 20, "market" to "from_token") }
            val top = async { api.get("/artists/$key/top-tracks", "market" to "from_token") }
            profile.await().flatMap { json ->
                val summary = mapper.artist(json) ?: return@flatMap Outcome.Failure(PodiumError.NotFound("artist"))
                var tracks = (top.await() as? Outcome.Success)?.value?.array("tracks")?.mapNotNull { mapper.track(it as? JsonObject) }.orEmpty()
                if (tracks.isEmpty()) {
                    // Top tracks were withdrawn from apps like Podium in 2026: the artist's songs by search.
                    tracks = (api.get("/search", "q" to "artist:\"${summary.name}\"", "type" to "track", "limit" to SEARCH_LIMIT, "market" to "from_token") as? Outcome.Success)
                        ?.value?.obj("tracks").items().mapNotNull { mapper.track(it) }
                        .filter { t -> t.artists.any { it.id == summary.id } }
                }
                Outcome.Success(
                    ArtistDetail(
                        summary = summary,
                        albums = (albums.await() as? Outcome.Success)?.value.items().mapNotNull { mapper.album(it) },
                        tracks = tracks,
                    ),
                )
            }
        }

        override suspend fun playlist(id: PlaylistId): Outcome<PlaylistDetail> {
            val key = id.value.substringAfter('|')
            if (key.startsWith(SpotifyMapper.ALBUM_PREFIX)) {
                return albumOf(key.removePrefix(SpotifyMapper.ALBUM_PREFIX)).map { a ->
                    PlaylistDetail(PlaylistSummary(id, a.summary.title, a.summary.artistDisplay, a.summary.artwork, a.tracks.size, isAlbum = true, year = a.summary.year), a.tracks)
                }
            }
            if (key == LIKED_SONGS) {
                return likedPage(0, MAX_PLAYLIST_TRACKS).map { tracks ->
                    PlaylistDetail(PlaylistSummary(id, "Liked songs", (auth.state.value as? AuthState.SignedIn)?.accountName.orEmpty(), trackCount = tracks.size), tracks)
                }
            }
            return api.get("/playlists/$key", "market" to "from_token").flatMap { json ->
                val summary = mapper.playlist(json) ?: return@flatMap Outcome.Failure(PodiumError.NotFound("playlist"))
                playlistTracks(key).map { tracks -> PlaylistDetail(summary.copy(trackCount = summary.trackCount ?: tracks.size), tracks) }
            }
        }
    }

    private suspend fun albumOf(key: String): Outcome<AlbumDetail> =
        api.get("/albums/$key", "market" to "from_token").flatMap { json ->
            val summary = mapper.album(json) ?: return@flatMap Outcome.Failure(PodiumError.NotFound("album"))
            val context = mapper.albumContext(json)
            val tracks = json.obj("tracks").items().mapNotNull { mapper.track(it, context) }.toMutableList()
            var next = json.obj("tracks")?.str("next")
            while (next != null && tracks.size < MAX_PLAYLIST_TRACKS) {
                val page = (api.call("GET", next, emptyList(), null) as? Outcome.Success)?.value ?: break
                tracks += page.items().mapNotNull { mapper.track(it, context) }
                next = page.str("next")
            }
            Outcome.Success(AlbumDetail(summary, tracks))
        }

    /** A playlist's songs. Spotify renamed `/tracks` to `/items` in 2026; either answers. */
    private suspend fun playlistTracks(key: String): Outcome<List<Track>> {
        val tracks = mutableListOf<Track>()
        var path = "/playlists/$key/items"
        var offset = 0
        while (tracks.size < MAX_PLAYLIST_TRACKS) {
            var page = api.get(path, "limit" to 50, "offset" to offset, "market" to "from_token")
            if (page is Outcome.Failure && page.error is PodiumError.NotFound && path.endsWith("/items")) {
                path = "/playlists/$key/tracks"
                page = api.get(path, "limit" to 50, "offset" to offset, "market" to "from_token")
            }
            val json = when (page) {
                is Outcome.Success -> page.value
                is Outcome.Failure -> return if (tracks.isEmpty()) page else Outcome.Success(tracks)
            }
            val items = json.array("items")
            tracks += items.mapNotNull { item -> (item as? JsonObject)?.let { mapper.track(it.obj("item") ?: it.obj("track")) } }
            if (json.str("next") == null || items.isEmpty()) break
            offset += items.size
        }
        return Outcome.Success(tracks)
    }

    private suspend fun likedPage(offset: Int, limit: Int): Outcome<List<Track>> {
        val tracks = mutableListOf<Track>()
        var at = offset
        while (tracks.size < limit) {
            val page = api.get("/me/tracks", "limit" to minOf(50, limit - tracks.size), "offset" to at, "market" to "from_token")
            val json = when (page) {
                is Outcome.Success -> page.value
                is Outcome.Failure -> return if (tracks.isEmpty()) page else Outcome.Success(tracks)
            }
            val items = json.array("items")
            tracks += items.mapNotNull { (it as? JsonObject)?.let { o -> mapper.track(o.obj("track") ?: o.obj("item")) } }
            if (json.str("next") == null || items.isEmpty()) break
            at += items.size
        }
        return Outcome.Success(tracks)
    }

    // --- Browsing --------------------------------------------------------------------------------------

    override val discovery: DiscoveryFacet = object : DiscoveryFacet {
        override suspend fun shelves(): Outcome<List<Shelf>> = coroutineScope {
            if (!api.signedIn) return@coroutineScope Outcome.Failure(PodiumError.AuthRequired())
            val recent = async { shelf(SHELF_RECENT, 0, 20) }
            val top = async { shelf(SHELF_TOP, 0, 20) }
            val lists = async { shelf(SHELF_PLAYLISTS, 0, 20) }
            val albums = async { shelf(SHELF_ALBUMS, 0, 20) }
            val shelves = listOfNotNull(
                (recent.await() as? Outcome.Success)?.value?.let { Shelf(SHELF_RECENT, "Recently played", tracks = it.tracks) },
                (top.await() as? Outcome.Success)?.value?.let { Shelf(SHELF_TOP, "Your top songs", tracks = it.tracks) },
                (lists.await() as? Outcome.Success)?.value?.let { Shelf(SHELF_PLAYLISTS, "Your playlists", playlists = it.playlists) },
                (albums.await() as? Outcome.Success)?.value?.let { Shelf(SHELF_ALBUMS, "Your albums", playlists = it.playlists) },
            ).filter { it.tracks.isNotEmpty() || it.playlists.isNotEmpty() }
            if (shelves.isEmpty()) {
                (recent.await() as? Outcome.Failure)?.let { return@coroutineScope it }
            }
            Outcome.Success(shelves)
        }

        override suspend fun shelf(id: String, offset: Int, limit: Int): Outcome<ShelfPage> = when (id) {
            SHELF_RECENT -> accountLibrary.history(offset, limit).map { list -> ShelfPage(tracks = list.map { it.track }.distinctBy { it.id }) }
            SHELF_TOP -> api.get("/me/top/tracks", "limit" to limit.coerceIn(1, 50), "offset" to offset, "time_range" to "short_term")
                .map { json -> ShelfPage(tracks = json.items().mapNotNull { mapper.track(it) }) }
            SHELF_PLAYLISTS -> accountLibrary.playlists(offset, limit).map { ShelfPage(playlists = it) }
            SHELF_ALBUMS -> api.get("/me/albums", "limit" to limit.coerceIn(1, 50), "offset" to offset, "market" to "from_token")
                .map { json -> ShelfPage(playlists = json.items().mapNotNull { mapper.albumAsPlaylist(it.obj("album")) }) }
            else -> Outcome.Failure(PodiumError.NotFound("shelf"))
        }

        override suspend fun genres(): Outcome<List<String>> = Outcome.Success(emptyList())

        override suspend fun genre(name: String, offset: Int, limit: Int): Outcome<List<Track>> =
            Outcome.Failure(PodiumError.Unsupported("genres"))
    }

    // --- The account -----------------------------------------------------------------------------------

    override val accountLibrary: AccountLibraryFacet = object : AccountLibraryFacet {
        override suspend fun likedSongs(offset: Int, limit: Int): Outcome<List<Track>> = likedPage(offset, limit)

        override suspend fun playlists(offset: Int, limit: Int): Outcome<List<PlaylistSummary>> =
            api.get("/me/playlists", "limit" to limit.coerceIn(1, 50), "offset" to offset).map { json -> json.items().mapNotNull { mapper.playlist(it) } }

        override suspend fun albums(offset: Int, limit: Int): Outcome<List<AlbumSummary>> =
            api.get("/me/albums", "limit" to limit.coerceIn(1, 50), "offset" to offset, "market" to "from_token")
                .map { json -> json.items().mapNotNull { mapper.album(it.obj("album")) } }

        override suspend fun artists(offset: Int, limit: Int): Outcome<List<ArtistSummary>> {
            // Followed artists page by cursor: walk from the start to [offset].
            val all = mutableListOf<ArtistSummary>()
            var after: String? = null
            while (all.size < offset + limit) {
                val page = api.get("/me/following", "type" to "artist", "limit" to 50, "after" to after)
                val json = when (page) {
                    is Outcome.Success -> page.value.obj("artists") ?: break
                    is Outcome.Failure -> return if (all.isEmpty()) page else Outcome.Success(all.drop(offset).take(limit))
                }
                val items = json.array("items")
                all += items.mapNotNull { mapper.artist(it as? JsonObject) }
                after = json.obj("cursors")?.str("after")
                if (after == null || items.isEmpty()) break
            }
            return Outcome.Success(all.drop(offset).take(limit))
        }

        override suspend fun history(offset: Int, limit: Int): Outcome<List<HistoryEntry>> {
            if (offset >= 50) return Outcome.Success(emptyList())
            return api.get("/me/player/recently-played", "limit" to 50).map { json ->
                json.array("items").mapNotNull { item ->
                    val o = item as? JsonObject ?: return@mapNotNull null
                    mapper.track(o.obj("track"))?.let { HistoryEntry(it, null) }
                }.drop(offset).take(limit)
            }
        }

        override val canWriteLikes: Boolean get() = api.signedIn

        override suspend fun setLiked(track: Track, liked: Boolean): Outcome<Unit> {
            val key = track.source.providerKey
            val query = listOf("ids" to key)
            val first = if (liked) api.put("/me/tracks", query) else api.delete("/me/tracks", query)
            if (first is Outcome.Failure && first.error is PodiumError.NotFound) {
                // The 2026 library endpoint takes URIs.
                val uris = listOf("uris" to "spotify:track:$key")
                val second = if (liked) api.put("/me/library", uris) else api.delete("/me/library", uris)
                return second.map { }
            }
            return first.map { }
        }
    }

    // --- Pictures --------------------------------------------------------------------------------------

    override val artwork: ArtworkFacet = object : ArtworkFacet {
        override suspend fun load(ref: ArtworkRef, sizePx: Int): ArtworkPayload? {
            if (ref.sourceId != id || !UrlConnectionSpotifyTransport.isSpotifyHost(ref.key)) return null
            val response = try {
                transport.send("GET", ref.key, emptyMap(), null)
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

        // Starting the player (and Spotify's playback approval, the first time) takes a while.
        override val resolveTimeoutMillis: Long = 45_000L

        override suspend fun resolve(track: Track, quality: QualityRequest, purpose: Purpose): FacetResolution {
            if (track.source.sourceId != id) return FacetResolution.Miss(MissReason.NOT_FOUND)
            if (purpose == Purpose.DOWNLOAD) return FacetResolution.Miss(MissReason.NOT_PERMITTED)
            if (!api.signedIn) return FacetResolution.Failed(HealthOutcome.AUTH_FAILURE, "Sign in to Spotify")
            // Spotify lets only Premium accounts play outside its own app: say so once, plainly,
            // instead of trying (and skipping) every song.
            if (purpose != Purpose.PREFETCH && premium() == false) return FacetResolution.Failed(HealthOutcome.POLICY_DISABLED, PREMIUM_ONLY)
            val player = streams?.takeIf { it.installed } ?: return FacetResolution.Miss(MissReason.SOURCE_UNAVAILABLE)
            if (track.availability is app.podium.core.model.Availability.Unavailable) return FacetResolution.Miss(MissReason.NOT_STREAMABLE)
            // The player must be connected first; if not, say why and what to do, once.
            if (purpose != Purpose.PREFETCH) player.problem(api)?.let { return FacetResolution.Failed(HealthOutcome.POLICY_DISABLED, it) }
            val media = player.media(track, api, prefetch = purpose == Purpose.PREFETCH)
                ?: return FacetResolution.Failed(HealthOutcome.SERVER_ERROR, "Spotify's player didn't start")
            return FacetResolution.Resolved(PlaybackTarget.DirectStream(track.id, media))
        }
    }

    /** Whether the signed-in account has Premium (Spotify's `product`); null while unknown. Asked once. */
    @Volatile private var product: String? = credentials.read(id)?.get(KEY_PRODUCT)

    private suspend fun premium(): Boolean? {
        val known = product ?: (api.get("/me") as? Outcome.Success)?.value?.str("product")?.also { found ->
            product = found
            credentials.read(id)?.let { credentials.write(id, it + (KEY_PRODUCT to found)) }
        }
        return known?.let { it == "premium" }
    }

    companion object {
        val SOURCE_ID = SourceId("spotify")

        /** What the listener sees when a song can't play because the account isn't Premium. */
        const val PREMIUM_ONLY = "Spotify only lets Premium accounts play songs outside its own app. You can still browse your Spotify music here."
        private const val KEY_PRODUCT = "product"

        const val KEY_CLIENT = "client-id"
        private const val KEY_REFRESH = "refresh"
        private const val KEY_ACCESS = "access"
        private const val KEY_EXPIRES = "expires"
        private const val KEY_NAME = "name"
        private const val KEY_ACCOUNT = "account"

        /** Personal (Development Mode) apps get ten results per kind (2026). */
        const val SEARCH_LIMIT = 10
        const val MAX_PLAYLIST_TRACKS = 1000

        const val LIKED_SONGS = "liked"
        private const val SHELF_RECENT = "recent"
        private const val SHELF_TOP = "top"
        private const val SHELF_PLAYLISTS = "playlists"
        private const val SHELF_ALBUMS = "albums"

        fun accountKeyOf(user: String): String =
            "spotify-" + MessageDigest.getInstance("SHA-256").digest(user.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }
}

private fun JsonObject?.items(): List<JsonObject> =
    (this?.get("items") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

internal inline fun <T, R> Outcome<T>.flatMap(transform: (T) -> Outcome<R>): Outcome<R> = when (this) {
    is Outcome.Success -> transform(value)
    is Outcome.Failure -> this
}

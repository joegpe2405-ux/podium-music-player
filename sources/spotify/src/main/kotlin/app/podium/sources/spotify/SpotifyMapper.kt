package app.podium.sources.spotify

import app.podium.core.model.AlbumId
import app.podium.core.model.AlbumRef
import app.podium.core.model.ArtistCredit
import app.podium.core.model.ArtistId
import app.podium.core.model.ArtistRole
import app.podium.core.model.ArtworkRef
import app.podium.core.model.Availability
import app.podium.core.model.Explicitness
import app.podium.core.model.PartialDate
import app.podium.core.model.PlaylistId
import app.podium.core.model.RecordingIdentifiers
import app.podium.core.model.SourceId
import app.podium.core.model.SourceRef
import app.podium.core.model.Track
import app.podium.core.model.TrackId
import app.podium.sources.api.AlbumSummary
import app.podium.sources.api.ArtistSummary
import app.podium.sources.api.PlaylistSummary
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Web API objects to Podium's model. Every id is source-qualified; nothing here leaves the module. */
internal class SpotifyMapper(private val id: SourceId) {

    fun track(json: JsonObject?, album: AlbumSummaryContext? = null): Track? {
        json ?: return null
        if (json.str("type").let { it != null && it != "track" }) return null
        if (json.bool("is_local") == true) return null
        val key = json.str("id") ?: return null
        val title = json.str("name") ?: return null
        val artists = json.array("artists").mapNotNull { a ->
            val o = a as? JsonObject ?: return@mapNotNull null
            val name = o.str("name") ?: return@mapNotNull null
            ArtistCredit(name, ArtistRole.PRIMARY, o.str("id")?.let { ArtistId.of(id, it) })
        }
        val albumJson = json.obj("album")
        val albumRef = albumJson?.let { a ->
            val name = a.str("name") ?: return@let null
            AlbumRef(name, a.str("id")?.let { AlbumId.of(id, it) }, a.array("artists").firstName())
        } ?: album?.let { AlbumRef(it.title, it.id, it.artist) }
        val artwork = albumJson?.let { image(it) } ?: album?.artwork
        val playable = json.bool("is_playable")
        return Track(
            id = TrackId.of(id, key),
            source = SourceRef(id, key, providerUri = json.str("uri") ?: "spotify:track:$key"),
            title = title,
            artists = artists,
            album = albumRef,
            durationMs = json.long("duration_ms"),
            artwork = artwork,
            identifiers = RecordingIdentifiers(isrc = json.obj("external_ids")?.str("isrc")),
            explicitness = when (json.bool("explicit")) {
                true -> Explicitness.EXPLICIT
                false -> Explicitness.NOT_EXPLICIT
                null -> Explicitness.UNKNOWN
            },
            releaseDate = (albumJson?.str("release_date"))?.let(::date) ?: album?.releaseDate,
            discNumber = json.int("disc_number"),
            trackNumber = json.int("track_number"),
            availability = when (playable) {
                false -> Availability.Unavailable("Not available on Spotify in your country")
                true -> Availability.Playable
                null -> Availability.Unknown
            },
        )
    }

    /** What an album's own track list doesn't repeat on every track. */
    data class AlbumSummaryContext(val id: AlbumId?, val title: String, val artist: String?, val artwork: ArtworkRef?, val releaseDate: PartialDate?)

    fun albumContext(json: JsonObject): AlbumSummaryContext = AlbumSummaryContext(
        id = json.str("id")?.let { AlbumId.of(id, it) },
        title = json.str("name").orEmpty(),
        artist = json.array("artists").firstName(),
        artwork = image(json),
        releaseDate = json.str("release_date")?.let(::date),
    )

    fun album(json: JsonObject?): AlbumSummary? {
        json ?: return null
        val key = json.str("id") ?: return null
        return AlbumSummary(
            id = AlbumId.of(id, key),
            title = json.str("name") ?: return null,
            artistDisplay = json.array("artists").mapNotNull { (it as? JsonObject)?.str("name") }.joinToString(", "),
            artwork = image(json),
            year = json.str("release_date")?.take(4)?.toIntOrNull(),
            trackCount = json.int("total_tracks"),
        )
    }

    fun artist(json: JsonObject?): ArtistSummary? {
        json ?: return null
        val key = json.str("id") ?: return null
        return ArtistSummary(ArtistId.of(id, key), json.str("name") ?: return null, artwork = image(json))
    }

    fun playlist(json: JsonObject?): PlaylistSummary? {
        json ?: return null
        val key = json.str("id") ?: return null
        val total = (json.obj("tracks") ?: json.obj("items"))?.int("total")
        return PlaylistSummary(
            id = PlaylistId.of(id, key),
            title = json.str("name") ?: return null,
            ownerName = json.obj("owner")?.let { it.str("display_name") ?: it.str("id") }.orEmpty(),
            artwork = image(json),
            trackCount = total,
        )
    }

    /** An album presented as a playlist (shelves): plays as the album. */
    fun albumAsPlaylist(json: JsonObject?): PlaylistSummary? {
        val a = album(json) ?: return null
        return PlaylistSummary(PlaylistId.of(id, ALBUM_PREFIX + a.id.value.substringAfter('|')), a.title, a.artistDisplay, a.artwork, a.trackCount, isAlbum = true, year = a.year)
    }

    /** The largest picture (Spotify lists them largest first). */
    fun image(json: JsonObject): ArtworkRef? {
        val url = json.array("images").mapNotNull { it as? JsonObject }
            .maxByOrNull { (it.int("width") ?: 0) }?.str("url")
            ?: json.array("images").firstOrNull()?.let { (it as? JsonObject)?.str("url") }
            ?: return null
        return ArtworkRef(id, url)
    }

    private fun JsonArray.firstName(): String? = firstOrNull()?.let { (it as? JsonObject)?.str("name") }

    companion object {
        const val ALBUM_PREFIX = "album:"

        fun date(s: String): PartialDate? {
            val parts = s.split('-').mapNotNull { it.toIntOrNull() }
            val year = parts.getOrNull(0) ?: return null
            return PartialDate(year, parts.getOrNull(1), parts.getOrNull(2))
        }
    }
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.array(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

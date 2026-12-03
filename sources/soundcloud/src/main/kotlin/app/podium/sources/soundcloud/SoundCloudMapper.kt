package app.podium.sources.soundcloud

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
import kotlinx.serialization.json.longOrNull

/** api-v2 objects to Podium's model. Every id is source-qualified; nothing here leaves the module. */
internal class SoundCloudMapper(private val id: SourceId) {

    /** A track; null for a stub (only an id) or something that isn't a track. */
    fun track(json: JsonObject?): Track? {
        json ?: return null
        if (json.str("kind").let { it != null && it != "track" }) return null
        val key = json.num("id")?.toString() ?: return null
        val title = json.str("title") ?: return null
        val user = json.obj("user")
        val meta = json.obj("publisher_metadata")
        val artistName = meta?.str("artist")?.takeIf { it.isNotBlank() } ?: user?.str("username") ?: return null
        val userId = user?.num("id")?.toString()
        val policy = json.str("policy")
        val snipped = json.obj("media")?.array("transcodings")
            ?.mapNotNull { it as? JsonObject }?.let { list -> list.isNotEmpty() && list.all { it.bool("snipped") == true } }
        return Track(
            id = TrackId.of(id, key),
            source = SourceRef(id, key, providerUri = json.str("permalink_url")),
            title = title,
            artists = listOf(ArtistCredit(artistName, ArtistRole.PRIMARY, userId?.let { ArtistId.of(id, it) })),
            album = meta?.str("album_title")?.takeIf { it.isNotBlank() }?.let { AlbumRef(it) },
            durationMs = json.num("full_duration") ?: json.num("duration"),
            artwork = artwork(json.str("artwork_url") ?: user?.str("avatar_url")),
            identifiers = RecordingIdentifiers(isrc = meta?.str("isrc")),
            explicitness = when (meta?.bool("explicit")) {
                true -> Explicitness.EXPLICIT
                false -> Explicitness.NOT_EXPLICIT
                null -> Explicitness.UNKNOWN
            },
            releaseDate = (json.str("release_date") ?: json.str("display_date") ?: json.str("created_at"))?.let(::date),
            availability = when {
                policy == "BLOCK" -> Availability.RegionBlocked
                policy == "SNIP" || snipped == true -> Availability.RequiresSubscription
                json.bool("streamable") == false -> Availability.Unavailable("SoundCloud doesn't stream this one")
                else -> Availability.Playable
            },
        )
    }

    fun artist(json: JsonObject?): ArtistSummary? {
        json ?: return null
        val key = json.num("id")?.toString() ?: return null
        return ArtistSummary(ArtistId.of(id, key), json.str("username") ?: return null, artwork(json.str("avatar_url")), json.num("track_count")?.toInt())
    }

    fun playlist(json: JsonObject?): PlaylistSummary? {
        json ?: return null
        val key = json.num("id")?.toString() ?: return null
        val album = json.bool("is_album") == true || json.str("set_type").let { it == "album" || it == "ep" || it == "single" }
        return PlaylistSummary(
            id = PlaylistId.of(id, key),
            title = json.str("title") ?: return null,
            ownerName = json.obj("user")?.str("username").orEmpty(),
            artwork = artwork(json.str("artwork_url") ?: json.obj("user")?.str("avatar_url")),
            trackCount = json.num("track_count")?.toInt(),
            isAlbum = album,
            year = (json.str("release_date") ?: json.str("display_date"))?.take(4)?.toIntOrNull(),
        )
    }

    fun album(json: JsonObject?): AlbumSummary? {
        val p = playlist(json) ?: return null
        return AlbumSummary(AlbumId.of(id, p.id.value.substringAfter('|')), p.title, p.ownerName, p.artwork, p.year, p.trackCount)
    }

    /** The 500 px picture instead of SoundCloud's 100 px default. */
    fun artwork(url: String?): ArtworkRef? {
        val u = url?.takeIf { it.startsWith("https://") } ?: return null
        return ArtworkRef(id, u.replace("-large.", "-t500x500."))
    }

    companion object {
        fun date(s: String): PartialDate? {
            val parts = s.take(10).split('-').mapNotNull { it.toIntOrNull() }
            val year = parts.getOrNull(0) ?: return null
            return PartialDate(year, parts.getOrNull(1), parts.getOrNull(2))
        }
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.num(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.array(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
internal fun JsonObject.collection(): List<JsonObject> = array("collection").mapNotNull { it as? JsonObject }

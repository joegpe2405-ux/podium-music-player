package app.podium.sources.local

import android.content.Context
import app.podium.core.common.Outcome
import app.podium.core.common.PodiumError
import app.podium.core.model.AlbumId
import app.podium.core.model.ArtistId
import app.podium.core.model.ArtworkRef
import app.podium.core.model.PlaybackRoute
import app.podium.core.model.SourceRef
import app.podium.core.model.Track
import app.podium.sources.api.AlbumDetail
import app.podium.sources.api.AlbumSummary
import app.podium.sources.api.ArtistDetail
import app.podium.sources.api.ArtistSummary
import app.podium.sources.api.ArtworkFacet
import app.podium.sources.api.ArtworkPayload
import app.podium.sources.api.Basis
import app.podium.sources.api.Capability
import app.podium.sources.api.CatalogFacet
import app.podium.sources.api.FacetResolution
import app.podium.sources.api.FolderFacet
import app.podium.sources.api.FolderSelection
import app.podium.sources.api.LibraryFacet
import app.podium.sources.api.MissReason
import app.podium.sources.api.MusicFolder
import app.podium.sources.api.MusicSource
import app.podium.sources.api.PlayableMedia
import app.podium.sources.api.PlaybackFacet
import app.podium.sources.api.PlaybackTarget
import app.podium.sources.api.Purpose
import app.podium.sources.api.QualityRequest
import app.podium.sources.api.SearchQuery
import app.podium.sources.api.SearchResults
import app.podium.sources.api.SourceCapabilities
import app.podium.sources.api.SourceDescriptor
import app.podium.sources.api.matching.TrackNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Music files on this PC (desktop version of the Android source of the same name): every audio
 * file under the listener's music roots — their Music folder, and any folder they add — read with
 * jaudiotagger and mapped by the same [LocalTrackMapper] as Android's media library rows.
 *
 * Folders are named relative to the folder above each root ("Music/Albums/"), so the same
 * [FolderSelection] chooses which of them reach the library (D-32).
 */
class LocalMusicSource(context: Context, private val scope: CoroutineScope) : MusicSource {

    private val artDir = File(context.cacheDir, "local-artwork")
    private val prefs = context.getSharedPreferences("local_source", Context.MODE_PRIVATE)

    override val descriptor = SourceDescriptor(
        id = LocalTrackMapper.SOURCE_ID,
        displayName = "On this computer",
        providerName = "Music folders",
        basis = Basis.LOCAL_DEVICE,
        cheapResolve = true,
    )

    /** No permission to ask for on a PC. */
    val permission: String = ""

    override val capabilities: StateFlow<SourceCapabilities> = MutableStateFlow(
        SourceCapabilities.available(Capability.SEARCH, Capability.BROWSE, Capability.LIBRARY, Capability.DIRECT_STREAM, Capability.ARTWORK),
    ).asStateFlow()

    private val _selection = MutableStateFlow(loadSelection())
    private val _folders = MutableStateFlow<List<MusicFolder>?>(null)
    private val _tracks = MutableStateFlow<List<Track>?>(null)
    val tracksState: StateFlow<List<Track>?> = _tracks.asStateFlow()
    private var scanJob: Job? = null

    /** Audio file by its key (the track's provider key), from the last scan. */
    @Volatile
    private var files: Map<String, File> = emptyMap()

    private val _roots = MutableStateFlow(loadRoots())

    /** The folders Podium reads music from. */
    val roots: StateFlow<List<File>> = _roots.asStateFlow()

    init {
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
    }

    fun hasPermission(): Boolean = true

    fun onPermissionChanged() = refresh()

    /** Adds a folder to read music from, and rescans. */
    fun addRoot(folder: File) {
        if (!folder.isDirectory || _roots.value.any { it.absoluteFile == folder.absoluteFile }) return
        _roots.value = _roots.value + folder.absoluteFile
        prefs.edit().putStringSet(KEY_ROOTS, _roots.value.map { it.path }.toSet()).apply()
        refresh()
    }

    fun refresh(debounceMs: Long = 0) {
        scanJob?.cancel()
        scanJob = scope.launch(Dispatchers.IO) {
            if (debounceMs > 0) delay(debounceMs)
            _tracks.value = scan()
        }
    }

    private fun loadRoots(): List<File> {
        val saved = prefs.getStringSet(KEY_ROOTS, null)?.map(::File)?.filter { it.isDirectory }
        if (!saved.isNullOrEmpty()) return saved
        val home = File(System.getProperty("user.home"))
        return listOf(File(home, "Music"), File(home, "Música")).filter { it.isDirectory }.distinctBy { it.canonicalPath }
    }

    private fun scan(): List<Track> {
        val found = HashMap<String, File>()
        val rows = ArrayList<MediaStoreRow>()
        for (root in _roots.value) {
            val base = root.parentFile ?: root
            root.walkTopDown().onEnter { !it.isHidden }.filter { it.isFile && it.extension.lowercase() in AUDIO }.forEach { file ->
                val key = keyOf(file)
                found[key] = file
                rows += rowOf(file, key, relativePath(base, file))
            }
        }
        files = found
        _folders.value = rows.groupingBy { FolderSelection.normalize(it.relativePath.orEmpty()) }.eachCount()
            .map { (path, count) -> MusicFolder(path, count) }
            .sortedBy { it.path.lowercase() }
        val selection = _selection.value
        return rows.filter { selection.includes(it.relativePath.orEmpty()) }
            .map(LocalTrackMapper::toTrack)
            .sortedBy { it.title.lowercase() }
    }

    private fun relativePath(base: File, file: File): String =
        file.parentFile.relativeTo(base).invariantSeparatorsPath.trimEnd('/') + "/"

    /** A stable, positive id per file path (MediaStore's ids are longs too). */
    private fun keyOf(file: File): String = idOf(file.absolutePath.lowercase()).toString()

    private fun idOf(text: String): Long {
        var h = 1125899906842597L
        for (c in text) h = 31 * h + c.code
        return h and Long.MAX_VALUE
    }

    private fun rowOf(file: File, key: String, relativePath: String): MediaStoreRow {
        val audio = runCatching { AudioFileIO.read(file) }.getOrNull()
        val tag = audio?.tag
        val header = audio?.audioHeader
        fun field(k: FieldKey) = runCatching { tag?.getFirst(k) }.getOrNull()?.takeIf { it.isNotBlank() }
        val artist = field(FieldKey.ARTIST)
        val album = field(FieldKey.ALBUM)
        val albumArtist = field(FieldKey.ALBUM_ARTIST)
        return MediaStoreRow(
            id = key.toLong(),
            title = field(FieldKey.TITLE) ?: file.nameWithoutExtension,
            artist = artist,
            album = album ?: file.parentFile?.name,
            albumId = idOf("${(album ?: file.parentFile?.path).orEmpty().lowercase()}|${(albumArtist ?: artist).orEmpty().lowercase()}"),
            artistId = idOf(artist.orEmpty().lowercase()),
            albumArtist = albumArtist,
            durationMs = header?.preciseTrackLength?.let { (it * 1000).toLong() },
            trackColumn = null,
            cdTrackNumber = field(FieldKey.TRACK),
            discNumber = field(FieldKey.DISC_NO),
            year = field(FieldKey.YEAR)?.take(4)?.toIntOrNull(),
            mimeType = MIME[file.extension.lowercase()],
            bitrate = header?.bitRateAsNumber?.toInt()?.times(1000),
            sizeBytes = file.length(),
            relativePath = relativePath,
        )
    }

    private fun loadSelection(): FolderSelection {
        if (!prefs.contains(KEY_INCLUDED) && !prefs.contains(KEY_EXCLUDED)) return FolderSelection.Default
        return FolderSelection(
            included = prefs.getStringSet(KEY_INCLUDED, emptySet()).orEmpty().toSet(),
            excluded = prefs.getStringSet(KEY_EXCLUDED, emptySet()).orEmpty().toSet(),
        )
    }

    override val folders: FolderFacet = object : FolderFacet {
        override fun folders(): Flow<List<MusicFolder>> = _folders.onStart { if (_folders.value == null) refresh() }.filterNotNull()

        override val selection: StateFlow<FolderSelection> = _selection.asStateFlow()

        override fun select(selection: FolderSelection) {
            if (selection == _selection.value) return
            _selection.value = selection
            prefs.edit()
                .putStringSet(KEY_INCLUDED, selection.included)
                .putStringSet(KEY_EXCLUDED, selection.excluded)
                .apply()
            refresh()
        }
    }

    private fun currentTracks(): List<Track> = _tracks.value.orEmpty()

    private fun albumsOf(tracks: List<Track>): List<AlbumSummary> = tracks
        .filter { it.album?.id != null }
        .groupBy { it.album!!.id!! }
        .map { (id, ts) ->
            val first = ts.first()
            AlbumSummary(
                id = id,
                title = first.album!!.title,
                artistDisplay = first.album?.albumArtist ?: first.artistDisplay,
                artwork = first.artwork,
                year = first.releaseDate?.year,
                trackCount = ts.size,
            )
        }
        .sortedBy { it.title.lowercase() }

    private fun artistsOf(tracks: List<Track>): List<ArtistSummary> = tracks
        .groupBy { it.artists.first().id ?: ArtistId.of(descriptor.id, it.artistDisplay) }
        .map { (id, ts) -> ArtistSummary(id, ts.first().artistDisplay, artwork = null, trackCount = ts.size) }
        .sortedBy { it.name.lowercase() }

    override val library: LibraryFacet = object : LibraryFacet {
        private fun loaded() = _tracks.onStart { if (_tracks.value == null) refresh() }.filterNotNull()
        override fun tracks(): Flow<List<Track>> = loaded()
        override fun albums(): Flow<List<AlbumSummary>> = loaded().map { albumsOf(it) }
        override fun artists(): Flow<List<ArtistSummary>> = loaded().map { artistsOf(it) }
    }

    override val catalog: CatalogFacet = object : CatalogFacet {
        override suspend fun search(query: SearchQuery): Outcome<SearchResults> {
            val words = TrackNormalizer.identityKey(query.text).split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty()) return Outcome.Success(SearchResults.Empty)
            val hits = currentTracks().filter { t ->
                val hay = TrackNormalizer.identityKey("${t.title} ${t.artistDisplay} ${t.album?.title.orEmpty()}").split(' ')
                words.all { w -> hay.any { it.startsWith(w) } }
            }
            return Outcome.Success(SearchResults(tracks = hits.take(query.limit)))
        }

        override suspend fun track(ref: SourceRef): Outcome<Track> =
            currentTracks().firstOrNull { it.source.providerKey == ref.providerKey }?.let { Outcome.Success(it) }
                ?: Outcome.Failure(PodiumError.NotFound(ref.providerKey))

        override suspend fun album(id: AlbumId): Outcome<AlbumDetail> {
            val tracks = currentTracks().filter { it.album?.id == id }
            val summary = albumsOf(tracks).firstOrNull() ?: return Outcome.Failure(PodiumError.NotFound("album"))
            return Outcome.Success(AlbumDetail(summary, tracks.sortedWith(compareBy({ it.discNumber ?: 1 }, { it.trackNumber ?: 0 }))))
        }

        override suspend fun artist(id: ArtistId): Outcome<ArtistDetail> {
            val tracks = currentTracks().filter { it.artists.first().id == id }
            val summary = artistsOf(tracks).firstOrNull() ?: return Outcome.Failure(PodiumError.NotFound("artist"))
            return Outcome.Success(ArtistDetail(summary, albumsOf(tracks), tracks))
        }
    }

    override val playback: PlaybackFacet = object : PlaybackFacet {
        override val routes = setOf(PlaybackRoute.DIRECT)

        override suspend fun resolve(track: Track, quality: QualityRequest, purpose: Purpose): FacetResolution {
            val file = files[track.source.providerKey]?.takeIf { it.isFile } ?: return FacetResolution.Miss(MissReason.NOT_FOUND)
            return FacetResolution.Resolved(
                PlaybackTarget.DirectStream(
                    track.id,
                    PlayableMedia(
                        uri = file.toURI().toASCIIString(),
                        mimeType = track.advertisedQualities.firstOrNull()?.container,
                        claimedQuality = track.advertisedQualities.firstOrNull(),
                        durationMs = track.durationMs,
                        sourceId = descriptor.id,
                        cacheKey = "${track.id.value}|original",
                    ),
                ),
            )
        }
    }

    override val artwork: ArtworkFacet = object : ArtworkFacet {
        override suspend fun load(ref: ArtworkRef, sizePx: Int): ArtworkPayload? = withContext(Dispatchers.IO) {
            val (albumId, audioId) = LocalTrackMapper.parseArtworkKey(ref.key) ?: return@withContext null
            val cached = File(artDir, "album-$albumId")
            if (cached.exists()) return@withContext ArtworkPayload.LocalFile(cached.absolutePath).takeIf { cached.length() > 0 }
            val audio = files[audioId.toString()] ?: return@withContext null
            val bytes = runCatching { AudioFileIO.read(audio).tag?.firstArtwork?.binaryData }.getOrNull()
                ?: folderPicture(audio.parentFile)?.readBytes()
            artDir.mkdirs()
            cached.writeBytes(bytes ?: ByteArray(0))
            if (bytes == null) null else ArtworkPayload.LocalFile(cached.absolutePath)
        }
    }

    /** cover.jpg / folder.jpg beside the files, as many rips have. */
    private fun folderPicture(dir: File?): File? = dir?.listFiles()?.firstOrNull {
        it.isFile && it.nameWithoutExtension.lowercase() in setOf("cover", "folder", "front", "album") &&
            it.extension.lowercase() in setOf("jpg", "jpeg", "png")
    }

    private companion object {
        const val KEY_INCLUDED = "folders_included"
        const val KEY_EXCLUDED = "folders_excluded"
        const val KEY_ROOTS = "roots"
        val AUDIO = setOf("mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "wma", "aif", "aiff", "alac", "ape", "wv")
        val MIME = mapOf(
            "mp3" to "audio/mpeg", "flac" to "audio/flac", "m4a" to "audio/mp4", "aac" to "audio/aac",
            "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/opus", "wav" to "audio/wav",
            "wma" to "audio/x-ms-wma", "aif" to "audio/aiff", "aiff" to "audio/aiff",
        )
    }
}

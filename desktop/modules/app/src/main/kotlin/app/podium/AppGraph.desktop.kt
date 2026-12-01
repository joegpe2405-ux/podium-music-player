package app.podium

import android.content.Context
import app.podium.core.common.Clock
import app.podium.core.database.DatabaseEquivalenceStore
import app.podium.core.database.DatabaseFavorites
import app.podium.core.database.DatabaseQueueStore
import app.podium.core.database.LibraryStore
import app.podium.core.database.LocalPlaylistStore
import app.podium.core.database.OnlineLibraryStore
import app.podium.core.database.PodiumDatabase
import app.podium.core.designsystem.shell.BatteryLevel
import app.podium.core.model.SourceId
import app.podium.player.api.PlayIntent
import app.podium.player.api.SleepTimer
import app.podium.player.api.SourceRecommendationEngine
import app.podium.player.api.TrackCatalog
import app.podium.player.service.AudioMeter
import app.podium.player.service.AudioOutputMonitor
import app.podium.player.service.DesktopPlaybackDependencies
import app.podium.player.service.VlcPlaybackController
import app.podium.sources.api.ArtworkResolver
import app.podium.sources.api.SourceHealthMonitor
import app.podium.sources.api.SourceRegistry
import app.podium.sources.api.SourceSettings
import app.podium.sources.api.matching.TrackMatcher
import app.podium.sources.api.resolve.StreamResolver
import app.podium.sources.local.LocalMusicSource
import app.podium.sources.youtubemusic.YouTubeMusicSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The composition root on Windows (ADR-009): the Android AppGraph's objects, with the computer's
 * own pieces where the phone's don't exist — libVLC for the player, folders for the library, a
 * file-sealed credential store, the browser for sign-in. Members keep their Android names, so
 * PodiumApp is shared unchanged.
 */
class AppGraph(val context: Context = Context.Desktop) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val clock: Clock = Clock.System

    val health = SourceHealthMonitor(clock)
    val registry = SourceRegistry(health)
    val matcher = TrackMatcher()
    val database = PodiumDatabase.create(context)
    val equivalence = DatabaseEquivalenceStore(database, appScope).also { store -> appScope.launch { store.load() } }

    /** Sources' secrets (D-37), sealed in Podium's own folder. */
    val credentials = DesktopCredentialStore(context)

    val customSources = CustomSources(credentials, health, appScope, clock::nowMillis)
    val resolver = StreamResolver(registry, health, matcher, clock, equivalence = equivalence, preferred = customSources)

    val libraryStore = LibraryStore(database)
    val catalog = TrackCatalog(registry) { id -> libraryStore.track(id) }
    val songPages = SongPages(catalog, registry, appScope)
    val queueStore = DatabaseQueueStore(database)
    val artwork = ArtworkResolver(registry)

    /** The music on this computer: the folders the listener chose (Music, to begin with). */
    val localSource = LocalMusicSource(context, appScope)

    val sourceSettings = SourceSettings(registry, SharedPrefsSourcePreferences(context))

    /** YouTube Music plays in Podium itself here: no other app to hand songs to. */
    val remotePlayback = NoRemotePlayback()

    /** Podium's updates (D-99): only the release page, since releases are Android apps. */
    internal val updates = app.podium.update.UpdateCenter(
        net = app.podium.update.HttpsUpdateNet("Podium/${BuildConfig.VERSION_NAME} (update check)"),
        store = app.podium.update.PrefsUpdateStore(context),
        installer = app.podium.update.DesktopUpdateInstaller(),
        current = app.podium.update.Version.of(BuildConfig.VERSION_NAME) ?: app.podium.update.Version(listOf(0), "0"),
        downloads = java.io.File(context.cacheDir, "updates"),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        checksByItself = false,
        canInstallReleases = false,
    )

    val youtubeMusic = YouTubeMusicSource(
        credentials,
        userAgent = { WEB_USER_AGENT },
        region = { java.util.Locale.getDefault().country.takeIf { it.length == 2 } ?: "US" },
        streamMemory = PrefsStreamWalkMemory(context),
        scriptEngine = DesktopScriptEngine(),
        scriptCache = app.podium.sources.youtubemusic.DirectoryPlayerScriptCache(java.io.File(context.cacheDir, "player-scripts")),
    )

    /**
     * Spotify (D-113), the way spotifast does it: the listener's own Spotify app for the Web API, and
     * librespot (bundled by the installer) as the player. Plays with Spotify Premium only.
     */
    val spotify = app.podium.sources.spotify.SpotifySource(
        credentials,
        streams = app.podium.sources.spotify.LibrespotStreams(
            executable = bundledLibrespot(),
            home = java.io.File(context.filesDir, "librespot"),
            deviceName = "Podium",
            log = spotifyLog(java.io.File(context.filesDir, "librespot/podium-spotify.log")),
        ),
        openBrowser = ::openInBrowser,
    )

    /**
     * SoundCloud (D-114): the web app's own API, signed in from the listener's Firefox or Zen session
     * like YouTube Music.
     */
    val soundCloud = app.podium.sources.soundcloud.SoundCloudSource(credentials, userAgent = { WEB_USER_AGENT })

    init {
        registry.register(localSource)
        registry.register(youtubeMusic)
        registry.register(spotify)
        registry.register(soundCloud)
        sourceSettings.apply()
    }

    /** Asks the top bar's account panel to open (a source that signs in with its own form, D-113). */
    val openAccount = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The online services, in the order the top bar's switcher shows them (registration order). */
    val onlineServices: List<app.podium.sources.api.MusicSource> get() = listOf(youtubeMusic, spotify, soundCloud)

    /**
     * Make [id] the online service everything shows (D-113): the top bar's switcher. It goes first
     * among the online services; local music keeps its place.
     */
    fun switchOnlineService(id: SourceId) {
        val peers = onlineServices.map { it.descriptor.id }
        if (id !in peers) return
        sourceSettings.setEnabled(id, true)
        sourceSettings.move(id, 0, peers)
    }

    val environments = Environments(registry)

    fun playsRemotely(track: app.podium.core.model.Track): Boolean {
        val routes = registry.get(track.source.sourceId)?.playback?.routes ?: return false
        return app.podium.core.model.PlaybackRoute.REMOTE in routes && app.podium.core.model.PlaybackRoute.DIRECT !in routes
    }

    val libraryScope = MutableStateFlow<SourceId?>(null)
    val library = DatabaseLibraryRepository(registry, libraryStore, catalog, appScope, libraryScope)
    val artworkLoader = ResolvingArtworkLoader(artwork)
    val deviceSettings = SharedPrefsDeviceSettings(context)
    val localFavorites = DatabaseFavorites(database, appScope)
    val playlists = DatabasePlaylists(LocalPlaylistStore(database), appScope)
    val onlineStore = OnlineLibraryStore(database)
    val online = OnlineMusicRepository(registry, health, onlineStore, catalog, appScope)
    val onlineService = AppOnlineServiceSettings(this)
    val favorites = EnvironmentFavorites(localFavorites, online, environments, { catalog.cached(it) ?: libraryStore.track(it) }, appScope)
    val recommendations = SourceRecommendationEngine(registry, equivalence::exactEquivalents)

    val sleepTimer = SleepTimer(appScope, android.os.SystemClock::elapsedRealtime)

    private var listening = false

    fun startListening() {
        if (listening) return
        listening = true
        OnlineHistoryRecorder(playbackController, onlineStore, environments, catalog, libraryStore, appScope, accountKey = { online.accountKey.value }).start()
    }

    /** A desktop has no battery LED to light (laptops: Windows shows it already). */
    val battery: StateFlow<BatteryLevel?> = MutableStateFlow(null)

    val sounds = DeviceSounds(context)
    val musicFolders = RegistryMusicFolders(registry, appScope)

    val power = MutableStateFlow(Power.BOOTING)

    fun togglePower() {
        when (power.value) {
            Power.OFF -> power.value = Power.BOOTING
            Power.BOOTING, Power.ON -> {
                playbackController.pause()
                power.value = Power.OFF
            }
        }
    }

    fun wake() {
        if (power.value == Power.OFF) power.value = Power.BOOTING
    }

    fun onBootChime() {
        val playing = playbackController.snapshot.value.intent == PlayIntent.PLAY
        if (deviceSettings.startupSound.value && !playing) sounds.playChord()
    }

    fun onBootFinished() {
        if (power.value == Power.BOOTING) power.value = Power.ON
    }

    val lyrics = app.podium.core.lyrics.LyricsRepository(
        provider = app.podium.core.lyrics.LrclibProvider(app.podium.core.lyrics.UrlConnectionLyricsHttp(LYRICS_USER_AGENT)),
        cache = app.podium.core.lyrics.FileLyricsCache(java.io.File(context.cacheDir, "lyrics")),
        consent = { deviceSettings.onlineLyrics.value },
    )

    val debugLyrics = MutableStateFlow<((app.podium.core.lyrics.LyricsRequest) -> app.podium.core.lyrics.LyricsResult?)?>(null)

    val lyricsGateway = object : app.podium.feature.nowplaying.LyricsGateway {
        override val attribution get() = lyrics.attribution
        override suspend fun lyrics(request: app.podium.core.lyrics.LyricsRequest) =
            debugLyrics.value?.invoke(request) ?: this@AppGraph.lyrics.lyrics(request)
        override fun allow() = deviceSettings.setOnlineLyrics(true)
    }

    val displayImages = DisplayImages(context, appScope)

    /** Podium's own player: libVLC (Windows' VLC install, or the one bundled with Podium). */
    val localPlayback by lazy {
        VlcPlaybackController(DesktopPlaybackDependencies(resolver, catalog, clock, queueStore, sleepTimer))
    }

    /** Only Podium plays here, so the UI talks to its own player directly. */
    val playbackController: VlcPlaybackController get() = localPlayback
    val volume get() = localPlayback.volume

    /** The lyrics' and orb's pulse: VLC doesn't hand Podium its audio, so the meter rests. */
    val audioPulse: app.podium.player.api.AudioPulse = AudioMeter()

    val debugSpace = MutableStateFlow<Boolean?>(null)
    val stickers by lazy { app.podium.stickers.StickerStore(java.io.File(context.filesDir, "stickers")) }
    val cutter by lazy { app.podium.stickers.SubjectCutter(context) }
    val guide by lazy { app.podium.guide.GuideStore(context) }
    val debugStickerSource = MutableStateFlow<android.net.Uri?>(null)
    val debugGuide = MutableStateFlow(false)
    val debugOpen = MutableStateFlow<String?>(null)
    val debugArrange = MutableStateFlow(false)

    /** Turn off Podium (D-56): the music stops, everything is kept; the caller closes the window. */
    fun prepareToTurnOff() {
        playbackController.pause()
        stickers.flush()
        localPlayback.release()
    }

    val audioOutput by lazy { AudioOutputMonitor() }

    fun onPermissionsChanged() = localSource.onPermissionChanged()

    /** Folders need no permission on Windows; nothing to check again. */
    fun recheckPermissions() = Unit

    init {
        appScope.launch {
            sleepTimer.expired.collect { /* VlcPlaybackController fades and pauses on its own */ }
        }
    }
}

enum class Power { OFF, BOOTING, ON }

/** librespot as the installer brings it (`resources/librespot/librespot.exe`), or one on the PATH. */
private fun bundledLibrespot(): java.io.File? {
    val name = if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "librespot.exe" else "librespot"
    System.getProperty("compose.application.resources.dir")?.let { dir ->
        java.io.File(dir, "librespot/$name").takeIf { it.isFile }?.let { return it }
    }
    return System.getenv("PATH").orEmpty().split(java.io.File.pathSeparator)
        .map { java.io.File(it, name) }.firstOrNull { it.isFile }
}

private fun openInBrowser(url: String) {
    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI.create(url)) }
}

private val LYRICS_USER_AGENT = "Podium/${BuildConfig.VERSION_NAME} (Windows music player)"

/** A current desktop browser's user agent, which the online service's web clients expect. */
private const val WEB_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/**
 * What Spotify's player did, in a small file beside it (no songs, no tokens: librespot's own lines and
 * Podium's steps), so a song that won't play can be explained. Kept under 512 KB.
 */
private fun spotifyLog(file: java.io.File): (String) -> Unit = { line ->
    runCatching {
        synchronized(file) {
            file.parentFile?.mkdirs()
            if (file.length() > 512 * 1024) file.writeText("")
            file.appendText("${java.time.LocalDateTime.now().withNano(0)} $line\n")
        }
    }
}

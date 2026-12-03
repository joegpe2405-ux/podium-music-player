package app.podium.player.service

import app.podium.core.common.Clock
import app.podium.core.common.Outcome
import app.podium.core.common.PodiumError
import app.podium.core.model.QueueUid
import app.podium.core.model.TrackId
import app.podium.player.api.ControlSet
import app.podium.player.api.EnginePhase
import app.podium.player.api.NowPlayingItem
import app.podium.player.api.PlayContext
import app.podium.player.api.PlayIntent
import app.podium.player.api.PlaybackController
import app.podium.player.api.PlaybackSnapshot
import app.podium.player.api.PlaybackStatusMapper
import app.podium.player.api.PlayerFacts
import app.podium.player.api.QueueEntry
import app.podium.player.api.QueueItem
import app.podium.player.api.QueueItemResolver
import app.podium.player.api.QueueManager
import app.podium.player.api.QueueOrigin
import app.podium.player.api.QueueState
import app.podium.player.api.QueueStore
import app.podium.player.api.QueueView
import app.podium.player.api.Recovery
import app.podium.sources.api.HealthOutcome
import app.podium.player.api.RepeatMode
import app.podium.player.api.SleepTimer
import app.podium.player.api.TrackCatalog
import app.podium.player.api.VolumeController
import app.podium.player.api.VolumeState
import app.podium.player.api.persistedShape
import app.podium.sources.api.PlaybackTarget
import app.podium.sources.api.resolve.ResolveOutcome
import app.podium.sources.api.resolve.StreamResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter

/** What the desktop player needs from the app (the desktop counterpart of PlaybackDependencies). */
class DesktopPlaybackDependencies(
    val resolver: StreamResolver,
    val catalog: TrackCatalog,
    val clock: Clock,
    val queueStore: QueueStore? = null,
    val sleepTimer: SleepTimer? = null,
)

/**
 * Podium's own player on a PC (ADR-003's PlaybackController): the same [QueueManager] and
 * [QueueItemResolver] as the Android service, with libVLC as the engine instead of ExoPlayer. The
 * queue lives on the UI thread (Swing's event thread) as it lives on Android's main thread; VLC's
 * events are brought there before they touch it.
 *
 * Not here yet: crossfade, the equaliser and sound effects, autoplay, and upgrading to a custom
 * source's copy mid-queue (D-92). Songs play one after another, gaplessly enough for most music.
 */
class VlcPlaybackController(private val deps: DesktopPlaybackDependencies) : PlaybackController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private val queueManager = QueueManager()
    private val itemResolver = QueueItemResolver(queueManager, deps.resolver)
    private val proxy = StreamProxy()

    private val factory: MediaPlayerFactory? = runCatching {
        useBundledVlc()
        MediaPlayerFactory("--no-video", "--quiet", "--no-metadata-network-access")
    }
        .onFailure { System.err.println("Podium: libVLC not found (${it.message}); install VLC 3 (64-bit) to play music.") }
        .getOrNull()
    private val player: MediaPlayer? = factory?.mediaPlayers()?.newMediaPlayer()

    /** Measures the bass of what plays, with a silent second player, while a screen listens. */
    val meter = AudioMeter(factory).also { m ->
        m.position = { player?.status()?.time()?.coerceAtLeast(0L) ?: 0L }
        m.playing = { player?.status()?.isPlaying == true }
    }

    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    override val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()
    private val _queue = MutableStateFlow(QueueView())
    override val queue: StateFlow<QueueView> = _queue.asStateFlow()

    private var intent = PlayIntent.PAUSE
    private var phase = EnginePhase.IDLE
    private var everReady = false
    private var error: PodiumError? = null
    private var recovery: Recovery? = null
    private var loadedUid: QueueUid? = null
    private var loadedUrl: String? = null
    private var loadJob: Job? = null
    private var consecutiveErrors = 0

    /** Kept while paused or stopped so the position never jumps back to zero on screen. */
    private var lastPositionMs = 0L

    /** The player's volume (0–100), which the Wheel steps on Now Playing (D-16). */
    val volume: VolumeController = object : VolumeController {
        private val _state = MutableStateFlow(VolumeState(level = 80, max = 100, isFixed = player == null))
        override val state: StateFlow<VolumeState> = _state.asStateFlow()

        init {
            player?.audio()?.setVolume(80)
        }

        override fun step(delta: Int) {
            val next = (_state.value.level + delta * 5).coerceIn(0, 100)
            player?.audio()?.setVolume(next)
            _state.value = _state.value.copy(level = next)
        }
    }

    init {
        player?.events()?.addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) = onUi {
                if (newCache < 100f && phase != EnginePhase.READY) phase = EnginePhase.BUFFERING
                publish()
            }

            override fun playing(mediaPlayer: MediaPlayer) = onUi {
                phase = EnginePhase.READY
                everReady = true
                consecutiveErrors = 0
                recovery = null
                publish()
            }

            override fun paused(mediaPlayer: MediaPlayer) = onUi { publish() }

            override fun finished(mediaPlayer: MediaPlayer) = onUi { onEnded() }

            override fun error(mediaPlayer: MediaPlayer) = onUi { onError(PodiumError.InvalidMedia("libVLC could not open the stream")) }

            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) = onUi { publish() }
        })
        scope.launch { queueManager.state.collect { publish() } }
        restoreSavedQueue()
        saveQueueChanges()
        deps.sleepTimer?.let { timer -> scope.launch { timer.expired.collect { pause() } } }
        scope.launch {
            // Keeps the shown position fresh for the saved queue and for the moment playback stops.
            while (isActive) {
                delay(1_000)
                player?.takeIf { it.status().isPlaying }?.let { lastPositionMs = it.status().time() }
            }
        }
    }

    private fun onUi(block: () -> Unit) {
        scope.launch { block() }
    }

    // --- PlaybackController ------------------------------------------------------------------------

    override fun positionMs(): Long {
        val p = player ?: return 0L
        if (loadedUid == null) return lastPositionMs
        val t = p.status().time()
        return if (t >= 0) t.also { lastPositionMs = it } else lastPositionMs
    }

    override fun play() {
        intent = PlayIntent.PLAY
        val p = player ?: return publish()
        val current = queueManager.state.value.current ?: return publish()
        when {
            loadedUid != current.uid || phase == EnginePhase.ENDED || error != null -> load(current, lastPositionMs.takeIf { loadedUid == current.uid } ?: 0L)
            else -> p.controls().play()
        }
        publish()
    }

    override fun pause() {
        intent = PlayIntent.PAUSE
        player?.let {
            lastPositionMs = it.status().time().coerceAtLeast(0)
            it.controls().setPause(true)
        }
        savePosition()
        publish()
    }

    override fun togglePlayPause() = if (intent == PlayIntent.PLAY) pause() else play()

    override fun next() {
        val s = queueManager.state.value
        val next = s.items.getOrNull(s.currentIndex + 1) ?: if (s.repeatMode == RepeatMode.ALL) s.items.firstOrNull() else null
        if (next == null) return
        queueManager.skipTo(next.uid)
        startCurrent()
    }

    override fun previous() {
        val s = queueManager.state.value
        if (positionMs() > 3_000 || s.currentIndex <= 0) {
            seekTo(0)
            return
        }
        queueManager.skipTo(s.items[s.currentIndex - 1].uid)
        startCurrent()
    }

    override fun seekTo(positionMs: Long) {
        lastPositionMs = positionMs.coerceAtLeast(0)
        val p = player ?: return
        if (loadedUid != null && phase != EnginePhase.ENDED) p.controls().setTime(lastPositionMs) else play()
        publish()
    }

    override fun setRepeat(mode: RepeatMode) {
        queueManager.setRepeat(mode)
        publish()
    }

    override fun setShuffle(enabled: Boolean) {
        queueManager.setShuffle(enabled)
        publish()
    }

    override fun playContext(tracks: List<TrackId>, startIndex: Int, contextLabel: String?, shuffle: Boolean, radio: Boolean) {
        scope.launch {
            val known = tracks.mapNotNull { (deps.catalog.get(it) as? Outcome.Success)?.value }
            if (known.isEmpty()) return@launch
            val start = startIndex.coerceIn(0, known.lastIndex)
            queueManager.setContext(known, start, contextLabel?.let(::PlayContext), shuffle, origin = if (radio) QueueOrigin.RADIO else QueueOrigin.CONTEXT)
            startCurrent()
        }
    }

    override fun playNext(tracks: List<TrackId>) = mutate(tracks) { queueManager.playNext(it) }

    override fun addToQueue(tracks: List<TrackId>) = mutate(tracks) { queueManager.addToQueue(it) }

    private fun mutate(tracks: List<TrackId>, block: (List<app.podium.core.model.Track>) -> Unit) {
        scope.launch {
            val known = tracks.mapNotNull { (deps.catalog.get(it) as? Outcome.Success)?.value }
            if (known.isEmpty()) return@launch
            val wasEmpty = queueManager.state.value.isEmpty
            block(known)
            if (wasEmpty) startCurrent()
        }
    }

    override fun move(uid: QueueUid, toIndex: Int) {
        queueManager.move(uid, toIndex)
    }

    override fun remove(uids: Set<QueueUid>) {
        val wasCurrent = queueManager.state.value.current?.uid
        queueManager.remove(uids)
        if (wasCurrent != null && wasCurrent in uids) {
            if (queueManager.state.value.current != null) startCurrent() else stopPlayer()
        }
    }

    override fun skipTo(uid: QueueUid) {
        queueManager.skipTo(uid)
        startCurrent()
    }

    override fun clearUpcoming() {
        queueManager.clearUpcoming()
    }

    // --- Engine ------------------------------------------------------------------------------------

    private fun startCurrent() {
        val current = queueManager.state.value.current ?: return stopPlayer()
        intent = PlayIntent.PLAY
        load(current, 0L)
    }

    private fun load(item: QueueItem, startMs: Long) {
        val p = player ?: run {
            error = PodiumError.UserActionRequired("Install VLC 3 (64-bit) so Podium can play music.")
            return publish()
        }
        loadJob?.cancel()
        error = null
        phase = EnginePhase.BUFFERING
        everReady = false
        loadedUid = item.uid
        lastPositionMs = startMs
        publish()
        loadJob = scope.launch {
            val outcome = runCatching { itemResolver.resolve(item.uid) }.getOrNull()
            val target = (outcome as? ResolveOutcome.Resolved)?.selection?.target as? PlaybackTarget.DirectStream
            if (target == null) {
                // A source that refuses for a reason the listener must act on (Spotify without
                // Premium) says so, in its own words; anything else is a song that can't play.
                val refused = outcome as? ResolveOutcome.Failed
                onError(
                    if (refused?.outcome == HealthOutcome.POLICY_DISABLED && refused.detail != null) PodiumError.UserActionRequired(refused.detail!!)
                    else PodiumError.NotPlayable("No playable copy"),
                )
                return@launch
            }
            loadedUrl?.let(proxy::release)
            val media = target.media
            val url = mrlOf(media.uri, media.headers)
            loadedUrl = url
            val options = buildList {
                if (startMs > 0) add(":start-time=${startMs / 1000.0}")
                media.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { add(":http-user-agent=${it.value}") }
            }.toTypedArray()
            meter.follow(url, options)
            if (intent == PlayIntent.PLAY) p.media().play(url, *options) else p.media().prepare(url, *options)
        }
    }

    /** A local file as a file URL; a stream with headers through the loopback relay; else as it is. */
    private fun mrlOf(uri: String, headers: Map<String, String>): String = when {
        uri.startsWith("file:") || uri.matches(Regex("^[A-Za-z]:\\\\.*")) || uri.startsWith("/") ->
            if (uri.startsWith("file:")) uri else java.io.File(uri).toURI().toASCIIString()
        headers.keys.any { !it.equals("User-Agent", true) } -> proxy.register(uri, headers)
        else -> uri
    }

    private fun stopPlayer() {
        loadJob?.cancel()
        player?.controls()?.stop()
        meter.follow(null)
        loadedUid = null
        phase = EnginePhase.IDLE
        intent = PlayIntent.PAUSE
        publish()
    }

    private fun onEnded() {
        val s = queueManager.state.value
        when {
            s.repeatMode == RepeatMode.ONE -> s.current?.let { load(it, 0L) }
            s.currentIndex + 1 < s.items.size -> {
                queueManager.skipTo(s.items[s.currentIndex + 1].uid)
                load(queueManager.state.value.current!!, 0L)
            }
            s.repeatMode == RepeatMode.ALL && s.items.isNotEmpty() -> {
                queueManager.skipTo(s.items.first().uid)
                load(queueManager.state.value.current!!, 0L)
            }
            else -> {
                phase = EnginePhase.ENDED
                intent = PlayIntent.PAUSE
                lastPositionMs = 0
                publish()
            }
        }
    }

    /** As on Android: a song that can't play is skipped after a moment; three in a row stop. */
    private fun onError(problem: PodiumError) {
        consecutiveErrors++
        // Something only the listener can fix stops here: every next song would fail the same way.
        if (problem is PodiumError.UserActionRequired || consecutiveErrors >= 3 || queueManager.state.value.upNext.isEmpty()) {
            error = problem
            recovery = null
            intent = PlayIntent.PAUSE
            phase = EnginePhase.IDLE
            publish()
            return
        }
        recovery = Recovery.SKIPPING
        publish()
        scope.launch {
            delay(1_500)
            recovery = null
            next()
        }
    }

    private fun publish() {
        val s = queueManager.state.value
        val p = player
        val facts = PlayerFacts(
            phase = if (loadedUid == null) EnginePhase.IDLE else phase,
            playWhenReady = intent == PlayIntent.PLAY,
            isPlaying = p?.status()?.isPlaying == true,
            hasItems = !s.isEmpty,
            currentItemWasReady = everReady,
            error = error,
        )
        val current = s.current
        _snapshot.value = PlaybackSnapshot(
            status = PlaybackStatusMapper.map(facts),
            intent = intent,
            item = current?.let { nowPlaying(it, s) },
            repeatMode = s.repeatMode,
            shuffleEnabled = s.shuffleEnabled,
            controls = if (p == null) ControlSet.None else ControlSet(),
            recovery = recovery,
        )
        _queue.value = QueueView(
            entries = s.items.mapIndexed { i, item ->
                QueueEntry(
                    uid = item.uid,
                    trackId = item.track.id,
                    title = item.track.title,
                    artistDisplay = item.track.artistDisplay,
                    artworkUri = item.track.artwork?.uri,
                    durationMs = item.track.durationMs,
                    origin = item.origin,
                    isCurrent = i == s.currentIndex,
                )
            },
            currentIndex = s.currentIndex,
            contextLabel = s.context?.label,
        )
    }

    private fun nowPlaying(item: QueueItem, s: QueueState): NowPlayingItem {
        val track = item.track
        val length = player?.status()?.length()?.takeIf { it > 0 && loadedUid == item.uid }
        return NowPlayingItem(
            uid = item.uid,
            trackId = track.id,
            title = track.title,
            artistDisplay = track.artistDisplay,
            albumTitle = track.album?.title,
            artworkUri = track.artwork?.uri,
            durationMs = track.durationMs ?: length,
            indexInQueue = s.currentIndex,
            queueSize = s.items.size,
            servedByDisplayName = null,
            resolutionPath = item.selection?.path,
            servedBy = item.selection?.servedBy,
            kind = track.kind,
        )
    }

    // --- The saved queue (D-31) ---------------------------------------------------------------------

    private fun restoreSavedQueue() {
        val store = deps.queueStore ?: return
        scope.launch {
            val saved = runCatching { store.load() }.getOrNull() ?: return@launch
            if (queueManager.restore(saved).isEmpty()) return@launch
            deps.catalog.remember(saved.items.map { it.track })
            queueManager.state.value.items.getOrNull(saved.currentIndex)?.let { queueManager.skipTo(it.uid) }
            queueManager.setRepeat(saved.repeatMode)
            lastPositionMs = saved.positionMs
            publish()
        }
    }

    @OptIn(FlowPreview::class)
    private fun saveQueueChanges() {
        val store = deps.queueStore ?: return
        scope.launch {
            queueManager.state
                .distinctUntilChangedBy { it.persistedShape }
                .drop(1)
                .debounce(1_000)
                .collect { state -> runCatching { store.save(state, positionMs()) } }
        }
    }

    private fun savePosition() {
        val store = deps.queueStore ?: return
        val index = queueManager.state.value.currentIndex.takeIf { it >= 0 } ?: return
        val position = lastPositionMs
        scope.launch { runCatching { store.savePosition(index, position) } }
    }

    /** Stops the music and lets go of libVLC (the app is closing). */
    fun release() {
        pause()
        player?.release()
        factory?.release()
        proxy.close()
    }
}

/**
 * The installer brings its own libVLC (in the app's resources folder, `vlc/`): point vlcj's discovery
 * at it before it looks for an installed VLC. A build run from Gradle has none and uses the
 * computer's VLC.
 */
private fun useBundledVlc() {
    val resources = System.getProperty("compose.application.resources.dir") ?: return
    val vlc = java.io.File(resources, "vlc")
    if (!java.io.File(vlc, "libvlc.dll").isFile) return
    val current = System.getProperty("jna.library.path")
    System.setProperty("jna.library.path", if (current.isNullOrBlank()) vlc.path else vlc.path + java.io.File.pathSeparator + current)
}

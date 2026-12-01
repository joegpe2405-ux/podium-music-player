package app.podium.sources.spotify

import app.podium.core.common.Outcome
import app.podium.core.common.PodiumError
import app.podium.core.model.Track
import app.podium.sources.api.PlayableMedia
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** How the Spotify source gets audio (D-113). The desktop gives it [LibrespotStreams]. */
interface SpotifyStreams {
    /** The player program is there to run. */
    val installed: Boolean

    /** Start the player now (and its one-time playback approval in the browser). */
    suspend fun prepare(api: SpotifyApi)

    /**
     * Why songs can't play right now, in words for the listener (what to do next); null when the
     * player is connected to Spotify and ready.
     */
    suspend fun problem(api: SpotifyApi): String? = null

    /** Something Podium's own player can open for [track]; null when the player can't start. */
    suspend fun media(track: Track, api: SpotifyApi, prefetch: Boolean): PlayableMedia?

    /** Forget the player's own credential (the listener signed out). */
    fun signOut()

    fun close()
}

/**
 * Spotify audio through librespot (MIT, github.com/librespot-org/librespot), the way spotifast plays
 * it (D-113). librespot runs as a separate program: a Spotify Connect device named [deviceName]
 * whose audio goes to its standard output as raw PCM (16-bit, 44.1 kHz, stereo) instead of a sound
 * card. Podium serves that PCM as a WAV file on 127.0.0.1, so its own player (libVLC) plays Spotify
 * songs like any other stream: the queue, volume, likes and Now Playing stay Podium's.
 *
 * Opening the WAV (or seeking in it, an HTTP range) asks the Web API to play that song on Podium's
 * device from that position; the PCM that follows is the song. The bytes are paced to about real
 * time after a short head start, so librespot is never asked to decode faster than a listener hears.
 *
 * librespot signs in by itself: the first time, it opens the browser for Spotify's playback
 * approval and keeps a reusable credential in [home] (never the password). Spotify only lets
 * Premium accounts play.
 */
class LibrespotStreams(
    private val executable: File?,
    private val home: File,
    private val deviceName: String = "Podium",
    private val log: (String) -> Unit = {},
    /** Within the source's own resolve time (45 s): how long a song waits for the device. */
    private val deviceWaitMillis: Long = 30_000L,
) : SpotifyStreams {

    override val installed: Boolean get() = executable?.canExecute() == true || executable?.isFile == true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    @Volatile private var process: Process? = null
    @Volatile private var server: HttpServer? = null
    @Volatile private var api: SpotifyApi? = null
    @Volatile private var deviceId: String? = null
    @Volatile private var generation = 0L
    @Volatile private var startedAt = 0L

    /** Where the PCM from librespot goes right now; null = it is thrown away (nothing is listening). */
    @Volatile private var sink: ArrayBlockingQueue<ByteArray>? = null

    override suspend fun prepare(api: SpotifyApi) {
        this.api = api
        ensureRunning()
    }

    override suspend fun problem(api: SpotifyApi): String? {
        this.api = api
        if (!ensureRunning()) {
            log("librespot isn't running")
            return "Podium's Spotify player didn't start. Install Podium again, then play the song again."
        }
        val approved = File(home, CREDENTIALS_FILE).isFile
        if (device(api, deviceWaitMillis) != null) return null
        log("the Podium device didn't appear in Spotify (approved: $approved)")
        if (approved) {
            // Connected before, not now: start it afresh for the next try.
            stopProcess()
            return "Podium's Spotify player didn't connect. Play the song again; if it still doesn't play, sign out of Spotify in Podium and sign in again."
        }
        // Still waiting for the one-time approval. A page left unanswered for long is opened again.
        if (System.currentTimeMillis() - startedAt > APPROVAL_PATIENCE_MS) stopProcess()
        return "Approve Podium's Spotify player in the Spotify page that opened in your browser, then play the song again."
    }

    override suspend fun media(track: Track, api: SpotifyApi, prefetch: Boolean): PlayableMedia? {
        this.api = api
        if (!ensureRunning()) return null
        val port = ensureServer() ?: return null
        val duration = track.durationMs ?: return null
        val key = track.source.providerKey
        if (!key.all { it.isLetterOrDigit() }) return null
        return PlayableMedia(
            // The album goes along: librespot plays a song from its album's context (see play()).
            uri = "http://127.0.0.1:$port/spotify/$key.wav?d=$duration" +
                (track.album?.id?.value?.substringAfter('|')?.takeIf { a -> a.all { it.isLetterOrDigit() } }?.let { "&a=$it" } ?: ""),
            mimeType = "audio/wav",
            durationMs = duration,
            sourceId = track.source.sourceId,
            cacheKey = "${track.id.value}|librespot",
        )
    }

    override fun signOut() {
        stopProcess()
        File(home, CREDENTIALS_FILE).delete()
        deviceId = null
    }

    override fun close() {
        stopProcess()
        server?.stop(0)
        server = null
    }

    // --- The librespot program ---------------------------------------------------------------------------

    private fun ensureRunning(): Boolean = synchronized(lock) {
        process?.takeIf { it.isAlive }?.let { return true }
        val exe = executable?.takeIf { it.isFile } ?: return false
        home.mkdirs()
        val command = mutableListOf(
            exe.absolutePath,
            "--name", deviceName,
            "--backend", "pipe",
            "--format", "S16",
            "--dither", "none",
            "--bitrate", "320",
            "--system-cache", home.absolutePath,
            "--disable-audio-cache",
            "--disable-discovery",
            "--autoplay", "off",
            "--volume-ctrl", "fixed",
            "--initial-volume", "100",
            "--device-type", "computer",
        )
        // The first time (or after signing out) librespot asks Spotify for playback approval in the
        // browser and keeps the credential it gets; later starts use that credential.
        if (!File(home, CREDENTIALS_FILE).isFile) command += "--enable-oauth"
        val started = try {
            ProcessBuilder(command).directory(home).start()
        } catch (e: IOException) {
            log("librespot didn't start")
            return false
        }
        process = started
        startedAt = System.currentTimeMillis()
        log("librespot started" + if ("--enable-oauth" in command) ", waiting for the playback approval in the browser" else "")
        deviceId = null
        thread("librespot-pcm") { pump(started.inputStream) }
        thread("librespot-log") {
            started.errorStream.bufferedReader().useLines { lines ->
                lines.forEach { line -> log(line.take(300)) }
            }
        }
        true
    }

    private fun stopProcess() = synchronized(lock) {
        process?.let { p ->
            p.destroy()
            if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly()
        }
        process = null
        sink = null
    }

    /** librespot's standard output, forever: into the current sink, or away. */
    private fun pump(input: InputStream) {
        val buffer = ByteArray(CHUNK)
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                val target = sink ?: continue
                val chunk = buffer.copyOf(n)
                // Full = the listener paused: wait (librespot waits with us), unless the sink changed.
                while (!target.offer(chunk, 100, TimeUnit.MILLISECONDS)) {
                    if (sink !== target) break
                }
            }
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
        }
    }

    // --- Telling Spotify what to play -------------------------------------------------------------------

    private suspend fun device(api: SpotifyApi, waitMillis: Long): String? {
        deviceId?.let { return it }
        val deadline = System.currentTimeMillis() + waitMillis
        while (true) {
            val list = (api.get("/me/player/devices") as? Outcome.Success)?.value?.get("devices") as? JsonArray
            val found = list?.mapNotNull { it as? JsonObject }?.firstOrNull { it.str("name") == deviceName }?.str("id")
            if (found != null) {
                deviceId = found
                return found
            }
            if (System.currentTimeMillis() > deadline || process?.isAlive != true) return null
            delay(1_000)
        }
    }

    /**
     * Tell Spotify to play [key] on Podium's device from [positionMs]. librespot 0.8 can't resolve the
     * context Spotify makes for a bare list of songs ("context is not available", 400), so a song is
     * played inside its album ([albumKey]) from its own place there; a song without one is sent bare.
     */
    private suspend fun play(api: SpotifyApi, key: String, albumKey: String?, positionMs: Long): PodiumError? {
        repeat(2) {
            // The first start waits for the listener's playback approval in the browser.
            val wait = if (File(home, CREDENTIALS_FILE).isFile) 20_000L else 120_000L
            val device = device(api, wait) ?: return PodiumError.NotPlayable("Spotify's player isn't connected")
            val body = playBody(key, albumKey, positionMs)
            when (val result = api.put("/me/player/play", listOf("device_id" to device), body)) {
                is Outcome.Success -> return null
                is Outcome.Failure -> {
                    log("Spotify refused to play $key: ${result.error}")
                    if (result.error is PodiumError.NotFound) deviceId = null else return result.error
                }
            }
        }
        return PodiumError.NotPlayable("Spotify's player isn't connected")
    }

    private fun pause(api: SpotifyApi) {
        val device = deviceId ?: return
        scope.launch { api.put("/me/player/pause", listOf("device_id" to device)) }
    }

    // --- The WAV on 127.0.0.1 ---------------------------------------------------------------------------

    private fun ensureServer(): Int? = synchronized(lock) {
        server?.let { return it.address.port }
        val s = try {
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        } catch (e: IOException) {
            return null
        }
        s.executor = Executors.newCachedThreadPool { r -> Thread(r, "spotify-wav").apply { isDaemon = true } }
        s.createContext("/spotify/") { exchange ->
            try {
                serve(exchange)
            } catch (_: IOException) {
            } finally {
                exchange.close()
            }
        }
        s.start()
        server = s
        s.address.port
    }

    private fun serve(exchange: HttpExchange) {
        val key = exchange.requestURI.path.substringAfterLast('/').removeSuffix(".wav")
        val durationMs = SpotifyAuthorizer.parseQuery(exchange.requestURI.rawQuery.orEmpty())["d"]?.toLongOrNull()
        val api = api
        if (key.isEmpty() || !key.all { it.isLetterOrDigit() } || durationMs == null || durationMs <= 0 || api == null) {
            exchange.sendResponseHeaders(404, -1)
            return
        }
        val dataLength = Wav.dataLength(durationMs)
        val total = Wav.HEADER + dataLength
        val range = exchange.requestHeaders.getFirst("Range")
        val start = Wav.rangeStart(range)?.coerceAtLeast(0) ?: 0L
        exchange.responseHeaders.add("Content-Type", "audio/wav")
        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        if (exchange.requestMethod == "HEAD") {
            exchange.responseHeaders.add("Content-Length", total.toString())
            exchange.sendResponseHeaders(200, -1)
            return
        }
        if (start >= total) {
            exchange.responseHeaders.add("Content-Range", "bytes */$total")
            exchange.sendResponseHeaders(416, -1)
            return
        }
        val dataStart = (start - Wav.HEADER).coerceAtLeast(0)
        val frame = dataStart / Wav.FRAME
        val positionMs = frame * 1000 / Wav.RATE

        // This request owns the PCM from now on; whatever librespot still had is thrown away.
        val mine = synchronized(lock) { ++generation }
        sink = null
        Thread.sleep(DRAIN_MS)
        val album = SpotifyAuthorizer.parseQuery(exchange.requestURI.rawQuery.orEmpty())["a"]?.takeIf { a -> a.isNotEmpty() && a.all { it.isLetterOrDigit() } }
        val problem = runBlocking { play(api, key, album, positionMs) }
        if (problem != null || generation != mine) {
            exchange.sendResponseHeaders(503, -1)
            return
        }
        val queue = ArrayBlockingQueue<ByteArray>(QUEUE_CHUNKS)
        sink = queue

        if (range != null) {
            exchange.responseHeaders.add("Content-Range", "bytes $start-${total - 1}/$total")
            exchange.sendResponseHeaders(206, total - start)
        } else {
            exchange.sendResponseHeaders(200, total)
        }
        val out = exchange.responseBody
        try {
            if (start < Wav.HEADER) out.write(Wav.header(dataLength), start.toInt(), (Wav.HEADER - start).toInt())
            stream(queue, out, toSend = dataLength - dataStart, skip = (dataStart % Wav.FRAME).toInt(), mine = mine)
            out.flush()
        } catch (e: IOException) {
            // The player let go (paused for long, skipped, closed): Spotify stops too.
            if (generation == mine) {
                sink = null
                pause(api)
            }
            throw e
        }
        if (generation == mine) {
            sink = null
            // The album would go on to its next song, unheard: stop it there, unless the next
            // song has asked for the player meanwhile.
            val device = deviceId
            if (device != null) scope.launch {
                kotlinx.coroutines.delay(2_000)
                if (generation == mine) api.put("/me/player/pause", listOf("device_id" to device))
            }
        }
    }

    /**
     * Copy the song's PCM to the player: a head start of [HEAD_START_BYTES], then no faster than
     * [PACE] × real time. Silence fills the end if the song finishes a little early; a player that
     * stops sending for long ends the song where it is.
     */
    private fun stream(queue: ArrayBlockingQueue<ByteArray>, out: OutputStream, toSend: Long, skip: Int, mine: Long) {
        var sent = 0L
        var toSkip = skip
        val began = System.nanoTime()
        var lastData = System.currentTimeMillis()
        while (sent < toSend && generation == mine) {
            val chunk = queue.poll(250, TimeUnit.MILLISECONDS)
            if (chunk == null) {
                val quiet = System.currentTimeMillis() - lastData
                val left = toSend - sent
                when {
                    left <= Wav.bytesFor(END_SLACK_MS) && quiet > 1_500 -> {
                        writeSilence(out, left)
                        return
                    }
                    sent > 0 && quiet > STALL_MS -> return
                    sent == 0L && quiet > FIRST_BYTES_MS -> return
                }
                continue
            }
            lastData = System.currentTimeMillis()
            var offset = 0
            if (toSkip > 0) {
                offset = minOf(toSkip, chunk.size)
                toSkip -= offset
            }
            val n = minOf((chunk.size - offset).toLong(), toSend - sent).toInt()
            if (n <= 0) continue
            out.write(chunk, offset, n)
            sent += n
            // Pacing: past the head start, keep within PACE × real time.
            if (sent > HEAD_START_BYTES) {
                val allowedMs = ((sent - HEAD_START_BYTES) * 1000.0 / (Wav.BYTES_PER_SECOND * PACE)).toLong()
                val elapsedMs = (System.nanoTime() - began) / 1_000_000
                if (allowedMs > elapsedMs) Thread.sleep(allowedMs - elapsedMs)
            }
        }
    }

    private fun writeSilence(out: OutputStream, bytes: Long) {
        val zeros = ByteArray(CHUNK)
        var left = bytes
        while (left > 0) {
            val n = minOf(left, zeros.size.toLong()).toInt()
            out.write(zeros, 0, n)
            left -= n
        }
    }

    private fun thread(name: String, body: () -> Unit) = Thread(body, name).apply { isDaemon = true }.start()

    /** The RIFF/WAVE wrapper for librespot's PCM. */
    internal object Wav {
        const val HEADER = 44L
        const val RATE = 44_100L
        const val FRAME = 4L
        const val BYTES_PER_SECOND = RATE * FRAME

        fun bytesFor(ms: Long): Long = ms * RATE / 1000 * FRAME

        fun dataLength(durationMs: Long): Long = bytesFor(durationMs)

        fun header(dataLength: Long): ByteArray {
            val b = java.nio.ByteBuffer.allocate(HEADER.toInt()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt((36 + dataLength).toInt()).put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(RATE.toInt())
                .putInt(BYTES_PER_SECOND.toInt()).putShort(FRAME.toInt().toShort()).putShort(16)
            b.put("data".toByteArray()).putInt(dataLength.toInt())
            return b.array()
        }

        /** The first byte of `Range: bytes=N-` (or `N-M`); null without a usable range. */
        fun rangeStart(header: String?): Long? {
            val spec = header?.trim()?.takeIf { it.startsWith("bytes=") }?.removePrefix("bytes=") ?: return null
            return spec.substringBefore(',').substringBefore('-').trim().toLongOrNull()
        }
    }

    companion object {
        const val CREDENTIALS_FILE = "credentials.json"

        /** The Web API's play request: the song inside its album when there is one, else on its own. */
        internal fun playBody(key: String, albumKey: String?, positionMs: Long) = buildJsonObject {
            if (albumKey != null) {
                put("context_uri", JsonPrimitive("spotify:album:$albumKey"))
                put("offset", buildJsonObject { put("uri", JsonPrimitive("spotify:track:$key")) })
            } else {
                put("uris", JsonArray(listOf(JsonPrimitive("spotify:track:$key"))))
            }
            put("position_ms", positionMs)
        }
        private const val CHUNK = 64 * 1024
        private const val QUEUE_CHUNKS = 32
        private const val DRAIN_MS = 200L
        private val HEAD_START_BYTES = Wav.bytesFor(10_000)
        private const val PACE = 1.5
        private const val END_SLACK_MS = 6_000L
        private const val STALL_MS = 20_000L
        private const val FIRST_BYTES_MS = 30_000L
        private const val APPROVAL_PATIENCE_MS = 3 * 60_000L
    }
}

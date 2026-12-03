package app.podium.player.service

import app.podium.player.api.AudioPulse
import com.sun.jna.Pointer
import java.util.concurrent.atomic.AtomicInteger
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.callback.AudioCallbackAdapter
import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Desktop: the bass of the song playing, measured by a second, silent libVLC player. libVLC plays to
 * the sound card and won't hand over its audio, so while something [listen]s this player opens the
 * same stream with its audio sent to a callback (never to a speaker), keeps up with the position
 * the real player is at, and notes the bass level of every 20 ms. The sound you hear is never
 * touched; with nothing listening, or no stream yet, nothing is measured ([bassAt] is negative).
 */
class AudioMeter(private val factory: MediaPlayerFactory?) : AudioPulse {
    private val listeners = AtomicInteger(0)

    @Volatile private var levels = FloatArray(CELLS) { -1f }
    @Volatile private var meterPlayer: MediaPlayer? = null
    @Volatile private var url: String? = null
    @Volatile private var options: Array<String> = emptyArray()
    @Volatile private var loadedUrl: String? = null
    @Volatile private var generation = 0

    /** Where the real player is (ms) and whether it is playing; set by the controller. */
    @Volatile var position: () -> Long = { 0L }
    @Volatile var playing: () -> Boolean = { false }

    private var worker: Thread? = null

    /** The stream the real player has loaded now (null: none). */
    fun follow(streamUrl: String?, streamOptions: Array<String> = emptyArray()) {
        url = streamUrl
        options = streamOptions.filterNot { it.startsWith(":start-time") }.toTypedArray()
    }

    override fun bassAt(positionMs: Long): Float {
        if (listeners.get() == 0 || factory == null) return -1f
        val i = (positionMs / CELL_MS).toInt()
        val a = levels
        return if (i in a.indices) a[i] else -1f
    }

    override fun listen(): AutoCloseable {
        if (factory == null) return AutoCloseable { }
        if (listeners.getAndIncrement() == 0) startWorker()
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        return AutoCloseable { if (closed.compareAndSet(false, true) && listeners.decrementAndGet() == 0) stopWorker() }
    }

    @Synchronized private fun startWorker() {
        if (worker != null) return
        val g = ++generation
        worker = Thread({ run(g) }, "podium-audio-meter").apply { isDaemon = true; start() }
    }

    @Synchronized private fun stopWorker() {
        generation++
        worker = null
        releasePlayer()
    }

    private fun releasePlayer() {
        val p = meterPlayer ?: return
        meterPlayer = null
        loadedUrl = null
        runCatching { p.controls().stop() }
        Thread { runCatching { p.release() } }.start()
    }

    private fun run(g: Int) {
        runCatching {
            while (g == generation) {
                val wanted = url
                val shouldRun = wanted != null && playing()
                if (!shouldRun) {
                    meterPlayer?.takeIf { it.status().isPlaying }?.controls()?.setPause(true)
                } else {
                    val p = meterPlayer ?: createPlayer().also { meterPlayer = it }
                    val now = position()
                    if (loadedUrl != wanted) {
                        levels = FloatArray(CELLS) { -1f }
                        loadedUrl = wanted
                        p.media().play(wanted!!, *options, ":start-time=${now / 1000.0}")
                    } else {
                        val t = p.status().time()
                        if (!p.status().isPlaying) p.controls().setPause(false)
                        // Behind the song, or far ahead of it: come back to where it is.
                        if (t < now - 400 || t > now + 6_000) p.controls().setTime(now)
                    }
                }
                Thread.sleep(250)
            }
        }
        if (g == generation) releasePlayer()
    }

    private fun createPlayer(): MediaPlayer {
        val p = factory!!.mediaPlayers().newMediaPlayer()
        val lowpass = Lowpass()
        var next = -1.0
        p.audio().callback("S16N", RATE, 1, object : AudioCallbackAdapter() {
            override fun play(mediaPlayer: MediaPlayer, samples: Pointer, sampleCount: Int, pts: Long) {
                val t = mediaPlayer.status().time()
                if (t < 0 || sampleCount <= 0) return
                // libVLC's clock moves in steps: keep our own running position and re-anchor it to
                // the player's only when they drift apart (a seek, a new song).
                if (next < 0 || kotlin.math.abs(t - next) > 600) next = t.toDouble()
                val chunk = RATE * CELL_MS / 1000
                var offset = 0
                var cell = (next / CELL_MS).toInt()
                next += sampleCount * 1000.0 / RATE
                val shorts = samples.getShortArray(0, sampleCount)
                val a = levels
                while (offset < sampleCount) {
                    val n = minOf(chunk, sampleCount - offset)
                    var sum = 0.0
                    for (k in 0 until n) {
                        val y = lowpass.next(shorts[offset + k] / 32768.0)
                        sum += y * y
                    }
                    // The bass is rare in loudness: scale so a strong kick reaches about 1.
                    val rms = (sqrt(sum / n) * GAIN).toFloat().coerceIn(0f, 1f)
                    if (cell in a.indices) a[cell] = rms
                    cell++
                    offset += n
                }
            }
        })
        return p
    }

    /** One-pole low-pass at about 120 Hz, twice, for a steeper edge. */
    private class Lowpass {
        private val alpha = (2 * PI * 120 / RATE) / (2 * PI * 120 / RATE + 1)
        private var a = 0.0
        private var b = 0.0

        fun next(x: Double): Double {
            a += alpha * (x - a)
            b += alpha * (a - b)
            return b
        }
    }

    private companion object {
        const val RATE = 11_025
        const val CELL_MS = 20
        const val CELLS = 3 * 60 * 60 * 1000 / CELL_MS // three hours
        const val GAIN = 2.0
    }
}

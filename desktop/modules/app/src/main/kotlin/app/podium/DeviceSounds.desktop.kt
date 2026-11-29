package app.podium

import android.content.Context
import app.podium.core.interaction.Clicker
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.FloatControl
import kotlin.math.log10

/**
 * The device's own sounds (D-26, D-32) on Windows: the startup chord and the Wheel's clicks, the
 * same originals as on the phone (converted to WAV, which Java plays without codecs). Each sound has
 * a few clips so quick clicks overlap instead of cutting each other off.
 */
class DeviceSounds(@Suppress("UNUSED_PARAMETER") context: Context) : Clicker {

    private class Sound(name: String, voices: Int, volume: Float) {
        private val clips: List<Clip> = runCatching {
            val bytes = DeviceSounds::class.java.getResourceAsStream("/sounds/$name.wav")!!.use { it.readBytes() }
            List(voices) {
                AudioSystem.getClip().apply {
                    open(AudioSystem.getAudioInputStream(bytes.inputStream()))
                    (getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl)?.let { gain ->
                        gain.value = (20f * log10(volume.coerceIn(0.01f, 1f))).coerceIn(gain.minimum, gain.maximum)
                    }
                }
            }
        }.getOrElse { emptyList() } // no audio device: Podium is simply quiet
        private var next = 0

        fun play() {
            if (clips.isEmpty()) return
            val clip = synchronized(this) { clips[next].also { next = (next + 1) % clips.size } }
            clip.stop()
            clip.framePosition = 0
            clip.start()
        }
    }

    private val chord by lazy { Sound("podium_boot", 1, CHORD_VOLUME) }
    private val click by lazy { Sound("podium_click", 4, CLICK_VOLUME) }
    private val press by lazy { Sound("podium_press", 2, PRESS_VOLUME) }
    private var lastTickAt = 0L

    init {
        // Loaded off the main thread so they're ready by the first boot.
        Thread({ chord; click; press }, "podium-sounds").apply { isDaemon = true }.start()
    }

    fun playChord() = chord.play()

    /** A detent. Rate-limited: a fast spin is a purr, not a pile-up. */
    override fun tick() {
        val now = System.nanoTime() / 1_000_000
        if (now - lastTickAt < MIN_TICK_INTERVAL_MS) return
        lastTickAt = now
        click.play()
    }

    override fun press() = press.play()

    private companion object {
        const val CHORD_VOLUME = 1f
        const val CLICK_VOLUME = 0.45f
        const val PRESS_VOLUME = 0.55f
        const val MIN_TICK_INTERVAL_MS = 24L
    }
}

package app.podium.player.service

import app.podium.player.api.AudioPulse

/**
 * Desktop: libVLC plays straight to the sound card, so there is no audio path to measure yet; the
 * orb and the lyrics move with the clock alone (as they do while another app plays on Android).
 */
class AudioMeter : AudioPulse {
    override fun bassAt(positionMs: Long): Float = -1f
    override fun levelsAt(positionMs: Long, out: FloatArray): Boolean = false
    override fun listen(): AutoCloseable = AutoCloseable { }
}

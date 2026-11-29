package app.podium.core.interaction

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

// Versión de escritorio de core/interaction/.../Haptics.kt: misma API pública.
// Un PC no tiene motor de vibración, así que el motor solo decide y reproduce el clic
// audible de la rueda (D-32), con el mismo limitador de ritmo que en Android.

/** The Wheel's audible click (D-32): a tick per detent, a firmer click per press. */
interface Clicker {
    fun tick()
    fun press()

    companion object {
        val Silent = object : Clicker {
            override fun tick() = Unit
            override fun press() = Unit
        }
    }
}

/** How the device answers touch, from Settings: the haptic profile (D-105), and the click sound. */
@Immutable
data class Feedback(val profile: HapticProfile = HapticProfile.BALANCED, val clicker: Clicker = Clicker.Silent)

val LocalFeedback = compositionLocalOf { Feedback() }

/** The app's one haptic engine (provided by the app; screens without one make their own). */
val LocalHapticEngine = staticCompositionLocalOf<HapticEngine?> { null }

class HapticEngine {
    val capabilities: HapticCapabilities = HapticCapabilities(
        sdk = 0,
        hasVibrator = false,
        hasAmplitudeControl = false,
        primitives = emptySet(),
    )
    private val limiter = HapticRateLimiter()
    private var asked = 0L

    fun mark(): Long = asked

    fun askedSince(mark: Long): Boolean = asked != mark

    fun perform(event: HapticEvent, profile: HapticProfile, clicker: Clicker) {
        asked++
        val now = System.nanoTime() / 1_000_000
        val plan = HapticDesign.plan(event, capabilities, profile)
        if (!limiter.admit(event, HapticDesign.durationMs(plan, capabilities), now)) return
        when (HapticDesign.sound(event)) {
            ClickSound.TICK -> clicker.tick()
            ClickSound.PRESS -> clicker.press()
            null -> Unit
        }
    }

    fun cancelHold() = Unit

    fun endGesture() {
        limiter.reset()
    }
}

class PodiumHaptics(private val engine: HapticEngine, private val feedback: Feedback = Feedback()) {
    val fullControl: Boolean get() = engine.capabilities.fullControl
    fun detent(velocity: Float = 0f) = perform(HapticEvent.WheelDetent(velocity))
    fun step(level: Float? = null) = perform(HapticEvent.Step(level))
    fun boundary() = perform(HapticEvent.WheelBoundary)
    fun press() = perform(HapticEvent.ButtonPress)
    fun centerPress() = perform(HapticEvent.CenterPress)
    fun keyPress() = perform(HapticEvent.KeyPress)
    fun holdBuild() = perform(HapticEvent.HoldBuild)
    fun releaseHold() = engine.cancelHold()
    fun endGesture() = engine.endGesture()
    fun longPress() = perform(HapticEvent.HoldLock)
    fun confirm() = perform(HapticEvent.Confirm)
    fun reject() = perform(HapticEvent.Reject)
    fun tick() = perform(HapticEvent.Tick)
    fun menuOpen() = perform(HapticEvent.MenuOpen)
    fun navigate(forward: Boolean) = perform(HapticEvent.Navigate(forward))
    fun toggle(on: Boolean) = perform(HapticEvent.Toggle(on))
    fun skip(forward: Boolean) = perform(HapticEvent.Skip(forward))
    fun playPause(playing: Boolean) = perform(HapticEvent.PlayPause(playing))
    fun favorite(on: Boolean) = perform(HapticEvent.Favorite(on))
    fun dragStart() = perform(HapticEvent.DragStart)
    fun dragStep() = perform(HapticEvent.DragStep)
    fun drop() = perform(HapticEvent.Drop)
    fun collision(impact: Float) = perform(HapticEvent.Collision(impact))
    fun snap() = perform(HapticEvent.Snap)
    fun perform(event: HapticEvent) = engine.perform(event, feedback.profile, feedback.clicker)
    fun mark(): Long = engine.mark()
    fun askedSince(mark: Long): Boolean = engine.askedSince(mark)
}

@Composable
fun rememberPodiumHaptics(): PodiumHaptics {
    val feedback = LocalFeedback.current
    val engine = LocalHapticEngine.current ?: remember { HapticEngine() }
    return remember(engine, feedback) { PodiumHaptics(engine, feedback) }
}

package app.podium.core.designsystem.shell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ComposeShader
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.roundToInt

// Android-only parts of the glitter: the tilt sensor and the flake tiles' drawing
// (the desktop build has its own Glitter.desktop.kt).

/**
 * The phone's tilt while [enabled] and Podium is in the foreground (null when not listening). The
 * gravity sensor (or the accelerometer) runs at game rate only between resume and pause, and the
 * state changes only when the tilt moves noticeably — a phone lying still redraws nothing.
 */
@Composable
fun rememberDeviceTilt(enabled: Boolean): State<Offset?> {
    val state = remember { mutableStateOf<Offset?>(null) }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val orientation = LocalConfiguration.current.orientation
    DisposableEffect(enabled, lifecycle, orientation) {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (!enabled || manager == null || sensor == null) {
            state.value = null
            return@DisposableEffect onDispose { }
        }
        val filter = TiltFilter(raw = sensor.type == Sensor.TYPE_ACCELEROMETER)
        val rotation = displayRotation(context)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val (sx, sy) = TiltFilter.toScreen(event.values[0], event.values[1], rotation)
                val next = filter.update(sx, sy, event.values[2], event.timestamp)
                val current = state.value
                if (current == null || (next - current).getDistance() > TILT_EPSILON) state.value = next
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        var listening = false
        fun start() {
            if (!listening) listening = manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
        fun stop() {
            if (listening) manager.unregisterListener(listener)
            listening = false
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> start()
                Lifecycle.Event.ON_PAUSE -> stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stop()
        }
    }
    return state
}

@Suppress("DEPRECATION")
private fun displayRotation(context: Context): Int =
    runCatching { context.display?.rotation }.getOrNull()
        ?: context.getSystemService(WindowManager::class.java)?.defaultDisplay?.rotation
        ?: Surface.ROTATION_0

/** Below this change in tilt the glitter isn't redrawn. */
private const val TILT_EPSILON = 0.006f

/** A white alpha tile of [flakes], [tilePx] px square. */
internal fun renderFlakeTile(flakes: List<GlitterField.Flake>, tilePx: Int): ImageBitmap {
    val bitmap = Bitmap.createBitmap(tilePx, tilePx, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (f in flakes) {
        paint.color = android.graphics.Color.argb((f.brightness * 255).roundToInt(), 255, 255, 255)
        // Draw each flake at its place and wrapped across the tile's edges, so tiles join seamlessly.
        for (dx in intArrayOf(0, -tilePx, tilePx)) for (dy in intArrayOf(0, -tilePx, tilePx)) {
            val x = f.x + dx
            val y = f.y + dy
            if (x < -f.size || y < -f.size || x > tilePx + f.size || y > tilePx + f.size) continue
            canvas.save()
            canvas.rotate(f.angle, x, y)
            canvas.drawRect(x - f.size / 2, y - f.size / 2, x + f.size / 2, y + f.size / 2, paint)
            canvas.restore()
        }
    }
    return bitmap.asImageBitmap()
}

/** A group's flakes seen through the light: full at [centre], down to [edge] at [radius]. */
internal fun litFlakes(tile: ImageBitmap, centre: Offset, radius: Float, edge: Float): ShaderBrush = object : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val mask = RadialGradient(
            centre.x, centre.y, radius.coerceAtLeast(1f),
            intArrayOf(Color.White.toArgb(), Color.White.copy(alpha = edge.coerceIn(0f, 1f)).toArgb()),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        return ComposeShader(BitmapShader(tile.asAndroidBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT), mask, PorterDuff.Mode.DST_IN)
    }
}

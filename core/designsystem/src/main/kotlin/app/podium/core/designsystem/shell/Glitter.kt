package app.podium.core.designsystem.shell

import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import app.podium.core.designsystem.theme.PodiumTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Glitter in the body's material (D-41, D-44, PODIUM_CUSTOMIZATION.md §6): fine reflective flakes
 * embedded in the plastic or metal, the way metal-flake paint looks up close. Held still, the
 * flakes glow softly where the light falls; tilting the phone moves that light the other way (tilt
 * right, the glow slides left) and turns different flakes towards it, so they catch the light and
 * let it go as they would in your hand. Never stars, never sparkles on top.
 *
 * Off by default; off draws nothing at all, so the body is exactly as before.
 */
@Immutable
data class Glitter(
    val enabled: Boolean = false,
    /** 0–1: how many of the flakes catch the light (the rest read as darker specks). */
    val amount: Float = DEFAULT_AMOUNT,
    /** 0–1: how many flakes per area. */
    val density: Float = DEFAULT_DENSITY,
    /** 0–1: flake size, about 0.4 dp to 1.4 dp. */
    val size: Float = DEFAULT_SIZE,
    /** 0–1: how strongly the flakes show. */
    val opacity: Float = DEFAULT_OPACITY,
    /** 0–1: how strongly the flakes glow where the light falls (0: evenly, as if under flat light). */
    val glow: Float = DEFAULT_GLOW,
    /** The light follows the phone's tilt (motion sensors); off, it stays where it is. */
    val tilt: Boolean = true,
) {
    companion object {
        const val DEFAULT_AMOUNT = 0.4f
        const val DEFAULT_DENSITY = 0.35f
        const val DEFAULT_SIZE = 0.3f
        const val DEFAULT_OPACITY = 0.5f
        const val DEFAULT_GLOW = 0.6f
    }
}

/**
 * Where the flakes sit in one square tile — pure and seeded, so the body's pattern never changes
 * between launches or devices of the same density.
 */
internal object GlitterField {

    data class Flake(val x: Float, val y: Float, val size: Float, val angle: Float, val brightness: Float, val lit: Boolean)

    /** Pixels of tile per flake at full density (fewer flakes at lower density). */
    private const val AREA_PER_FLAKE_AT_FULL = 36f

    /** Lit flakes face one of this many ways; each group catches the light at its own tilt. */
    const val FACINGS = 3

    fun flakes(tilePx: Int, density: Float, amount: Float, flakePx: Float, seed: Int = 41): List<Flake> {
        val random = Random(seed)
        val d = density.coerceIn(0f, 1f)
        // Even the lowest setting keeps a few flakes; the curve keeps low settings gentle.
        val count = (tilePx * tilePx / AREA_PER_FLAKE_AT_FULL * (0.04f + 0.96f * d * d)).roundToInt()
        val litShare = amount.coerceIn(0f, 1f)
        return List(count) {
            val r = random.nextFloat()
            Flake(
                x = random.nextFloat() * tilePx,
                y = random.nextFloat() * tilePx,
                size = flakePx * (0.7f + 0.6f * random.nextFloat()),
                angle = random.nextFloat() * 90f,
                // Most flakes face away from the light; a few face it fully.
                brightness = 0.35f + 0.65f * r * r,
                lit = random.nextFloat() < litShare,
            )
        }
    }

    /** Which way a flake faces, from its angle: one of [FACINGS] groups. */
    fun facing(flake: Flake): Int = (flake.angle / 90f * FACINGS).toInt().coerceIn(0, FACINGS - 1)

    fun flakePx(size: Float, pxPerDp: Float): Float = (0.4f + 1.0f * size.coerceIn(0f, 1f)) * pxPerDp

    /**
     * How brightly the flakes facing [group] catch the light at [tilt] (0–1). The groups face a third
     * of a turn apart, so as the phone tilts one brightens while another fades — never all at once.
     */
    fun catch(group: Int, tilt: Offset): Float {
        val phase = 2 * PI * group / FACINGS
        val angle = 3.2 * tilt.x + 2.4 * tilt.y
        return (0.5 + 0.5 * cos(angle - phase)).toFloat()
    }
}

/**
 * The phone's tilt from the gravity sensor, as the glitter needs it (pure, so it is tested without a
 * phone). [offset] is −1…1 each way, in screen directions:
 *
 * - **x** from the roll, absolute: level is 0; tilting the right edge down gives a negative x, so the
 *   light moves left — away from the lowered side, as a reflection does.
 * - **y** from the pitch, against the angle the phone is usually held at (it adapts over a few
 *   seconds, so however you hold it, holding it there is "straight"): tilting the top away moves
 *   the light down.
 *
 * Gravity readings are smoothed lightly (accelerometer readings, which include hand shake, more).
 */
class TiltFilter(private val raw: Boolean = false) {
    private var sx = 0f
    private var sy = 0f
    private var baseline = Float.NaN
    private var lastNs = 0L

    var offset: Offset = Offset.Zero
        private set

    /** One reading in screen axes (x right, y up), any units; [timestampNs] as the sensor gives it. */
    fun update(x: Float, y: Float, z: Float, timestampNs: Long): Offset {
        val norm = sqrt(x * x + y * y + z * z)
        if (norm < 1e-3f) return offset
        val nx = x / norm
        val ny = y / norm
        val dt = if (lastNs == 0L) 0.0 else ((timestampNs - lastNs) / 1e9).coerceIn(0.0, 0.2)
        lastNs = timestampNs
        if (baseline.isNaN()) {
            sx = nx
            sy = ny
            baseline = ny
        } else {
            val smooth = (1 - exp(-dt / if (raw) RAW_SMOOTH_S else GRAVITY_SMOOTH_S)).toFloat()
            sx += (nx - sx) * smooth
            sy += (ny - sy) * smooth
            baseline += (sy - baseline) * (1 - exp(-dt / BASELINE_S)).toFloat()
        }
        offset = Offset((sx * ROLL_GAIN).coerceIn(-1f, 1f), (-(sy - baseline) * PITCH_GAIN).coerceIn(-1f, 1f))
        return offset
    }

    companion object {
        private const val GRAVITY_SMOOTH_S = 0.06
        private const val RAW_SMOOTH_S = 0.15
        private const val BASELINE_S = 4.0
        /** About 27° of roll reaches the edge. */
        private const val ROLL_GAIN = 2.2f
        private const val PITCH_GAIN = 2.5f

        /** Device-axis readings (x, y) into screen axes for a display [rotation] (Surface.ROTATION_*). */
        fun toScreen(x: Float, y: Float, rotation: Int): Pair<Float, Float> = when (rotation) {
            Surface.ROTATION_90 -> -y to x
            Surface.ROTATION_180 -> -x to -y
            Surface.ROTATION_270 -> y to -x
            else -> x to y
        }
    }
}

/** White alpha tiles: one per facing group of lit flakes, and the dull flakes. */
private class GlitterTiles(val lit: List<ImageBitmap>, val dull: ImageBitmap)

private object GlitterTileCache {
    private const val TILE = 512
    private val cache = object : LinkedHashMap<String, GlitterTiles>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GlitterTiles>?) = size > 2
    }

    @Synchronized
    fun tiles(glitter: Glitter, pxPerDp: Float): GlitterTiles {
        // Quantised, so dragging a level re-renders only when the result would differ.
        fun q(v: Float) = (v.coerceIn(0f, 1f) * 20).roundToInt()
        val key = "${q(glitter.density)}-${q(glitter.amount)}-${q(glitter.size)}-${(pxPerDp * 4).roundToInt()}"
        return cache.getOrPut(key) {
            val flakes = GlitterField.flakes(TILE, q(glitter.density) / 20f, q(glitter.amount) / 20f, GlitterField.flakePx(q(glitter.size) / 20f, pxPerDp))
            val lit = flakes.filter { it.lit }
            GlitterTiles(
                lit = List(GlitterField.FACINGS) { g -> renderFlakeTile(lit.filter { GlitterField.facing(it) == g }, TILE) },
                dull = renderFlakeTile(flakes.filter { !it.lit }, TILE),
            )
        }
    }
}

/**
 * Overlays the body's glitter: the dull specks, then each facing group of lit flakes seen through a
 * soft light centred where the tilt puts it, each group as bright as it catches the light, the
 * best-facing flakes flaring under the light, and a faint glaze there. Tiles are rendered once per setting and repeated, so a frame is five
 * tiled draws plus one flare, and frames happen only when the tilt moves. Clip before this modifier to keep it
 * inside a shape. [tiltOverride] fixes the tilt (previews and tests, which have no motion sensors).
 */
@Composable
fun Modifier.glitter(glitter: Glitter, light: Color, dark: Color, tiltOverride: Offset? = null): Modifier {
    if (!glitter.enabled || glitter.opacity <= 0f) return this
    val pxPerDp = LocalDensity.current.density
    val tiles = remember(glitter.density, glitter.amount, glitter.size, pxPerDp) { GlitterTileCache.tiles(glitter, pxPerDp) }
    val reduced = PodiumTheme.motion.reduced
    // Read only while drawing: a new tilt redraws the glitter, it never recomposes the body.
    val sensed = rememberDeviceTilt(enabled = tiltOverride == null && glitter.tilt && !reduced && glitter.glow > 0f)
    val opacity = glitter.opacity.coerceIn(0f, 1f)
    val glow = glitter.glow.coerceIn(0f, 1f)
    return drawWithCache {
        val dull = ShaderBrush(ImageShader(tiles.dull, TileMode.Repeated, TileMode.Repeated))
        val litFilter = ColorFilter.tint(light, BlendMode.SrcIn)
        val dullFilter = ColorFilter.tint(dark, BlendMode.SrcIn)
        onDrawWithContent {
            drawContent()
            drawRect(dull, alpha = opacity * 0.55f, colorFilter = dullFilter)
            val t = tiltOverride ?: sensed.value ?: Offset.Zero
            val centre = Offset(size.width * (0.5f + 0.45f * t.x), size.height * (0.42f + 0.35f * t.y))
            val radius = maxOf(size.width, size.height) * 0.7f
            var best = 0
            var bestCatch = -1f
            for (g in tiles.lit.indices) {
                val catch = GlitterField.catch(g, t)
                if (catch > bestCatch) {
                    bestCatch = catch
                    best = g
                }
                // No glow: every flake evenly, as under flat light. Full glow: bright under the light,
                // faint away from it, each group as bright as it faces the light.
                val alpha = opacity * (1f - glow + glow * (0.15f + 1.1f * catch))
                drawRect(litFlakes(tiles.lit[g], centre, radius, edge = 1f - 0.8f * glow), alpha = alpha.coerceIn(0f, 1f), colorFilter = litFilter)
            }
            if (glow > 0f) {
                // The flakes facing the light flare where it falls: added light, not paint.
                drawRect(
                    litFlakes(tiles.lit[best], centre, radius * 0.55f, edge = 0f),
                    alpha = (glow * 0.75f * bestCatch * bestCatch * (0.5f + opacity)).coerceIn(0f, 1f),
                    colorFilter = ColorFilter.tint(sparkOf(light), BlendMode.SrcIn),
                    blendMode = BlendMode.Plus,
                )
                // The glaze: a breath of light on the material itself where the light falls.
                drawRect(
                    Brush.radialGradient(listOf(light.copy(alpha = 0.1f * glow), Color.Transparent), center = centre, radius = radius * 0.6f),
                )
            }
        }
    }
}

/** A flake's flare: its own colour, most of the way to white. */
private fun sparkOf(light: Color): Color = Color(
    red = light.red + (1f - light.red) * 0.6f,
    green = light.green + (1f - light.green) * 0.6f,
    blue = light.blue + (1f - light.blue) * 0.6f,
)

package app.podium.core.designsystem.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositeShader
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import kotlin.math.roundToInt

// Desktop version of core/designsystem/.../shell/Glitter.android.kt.

/**
 * A PC has no tilt sensor: the light stays where a level phone would have it (null), as
 * Android does on a phone without sensors.
 */
@Composable
fun rememberDeviceTilt(enabled: Boolean): State<Offset?> = remember { mutableStateOf<Offset?>(null) }

/** A white alpha tile of [flakes], [tilePx] px square. */
internal fun renderFlakeTile(flakes: List<GlitterField.Flake>, tilePx: Int): ImageBitmap =
    skiaPicture(tilePx, tilePx) { canvas ->
        drawFlakes(canvas, flakes, tilePx) { f -> argb((f.brightness * 255).roundToInt(), 255, 255, 255) }
    }

/** A group's flakes seen through the light: full at [centre], down to [edge] at [radius]. */
internal fun litFlakes(tile: ImageBitmap, centre: Offset, radius: Float, edge: Float): ShaderBrush = object : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val mask = RadialGradientShader(
            centre, radius.coerceAtLeast(1f),
            listOf(Color.White, Color.White.copy(alpha = edge.coerceIn(0f, 1f))),
            listOf(0f, 1f),
        )
        return CompositeShader(repeatedShader(tile, Offset.Zero), mask, BlendMode.DstIn)
    }
}

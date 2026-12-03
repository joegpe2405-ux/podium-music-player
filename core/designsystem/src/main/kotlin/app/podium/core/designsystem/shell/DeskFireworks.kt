package app.podium.core.designsystem.shell

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Soft, out-of-focus fireworks behind the desk (owner, 2026-12-03): each beat of the music, read
 * from [level] (the bass, 0 to 1, or negative when nothing is measured), opens a burst of glowing
 * dots in the album's colours that spreads, sinks a little and fades. Every dot is a radial gradient,
 * so they are blurred by construction (no blur layer to pay for), and nothing is drawn while the
 * music is quiet or unmeasured. The loudness decides how large a burst is.
 */
@Composable
fun DeskFireworks(level: () -> Float, palette: List<Color>, modifier: Modifier = Modifier) {
    val bursts = remember { ArrayList<Burst>() }
    var frame by remember { mutableLongStateOf(0L) }
    val colours by androidx.compose.runtime.rememberUpdatedState(palette)
    val reading by androidx.compose.runtime.rememberUpdatedState(level)
    LaunchedEffect(Unit) {
        val random = Random(7)
        var average = 0f
        var lastBeat = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { now ->
                val l = reading()
                if (l >= 0f) {
                    // A beat: the bass jumps above what it has been, and not twice in one breath.
                    if (l > BeatFloor && l > average * BeatRise + 0.015f && now - lastBeat > BeatGapNanos) {
                        lastBeat = now
                        val power = (l * 2.2f).coerceIn(0.35f, 1f)
                        val tints = colours.ifEmpty { listOf(Color.White) }
                        bursts += Burst(
                            born = now,
                            x = 0.12f + 0.76f * random.nextFloat(),
                            y = 0.10f + 0.58f * random.nextFloat(),
                            colour = tints[random.nextInt(tints.size)],
                            power = power,
                            dots = 20 + random.nextInt(12),
                            spin = random.nextFloat() * (2f * PI.toFloat()),
                        )
                        while (bursts.size > MaxBursts) bursts.removeAt(0)
                    }
                    average += (l - average) * 0.05f
                } else {
                    average *= 0.9f
                }
                bursts.removeAll { now - it.born > LifeNanos }
                frame = now
            }
        }
    }
    Canvas(modifier) {
        val now = frame
        val reach = min(size.width, size.height)
        for (burst in bursts) {
            val t = ((now - burst.born).toFloat() / LifeNanos).coerceIn(0f, 1f)
            val spread = 1f - (1f - t).pow(3)
            val fade = (1f - t).pow(1.5f) * (0.62f + 0.38f * burst.power)
            val radius = reach * (0.13f + 0.15f * burst.power) * spread
            val dot = reach * (0.055f + 0.035f * burst.power) * (1f - 0.5f * t)
            val centre = Offset(size.width * burst.x, size.height * burst.y)
            // The flash where it opens.
            if (t < 0.35f) {
                val flash = (1f - t / 0.35f) * 0.45f
                val glow = reach * (0.10f + 0.08f * burst.power)
                drawCircle(
                    Brush.radialGradient(listOf(burst.colour.copy(alpha = flash), Color.Transparent), centre, glow),
                    glow, centre, blendMode = BlendMode.Plus,
                )
            }
            for (i in 0 until burst.dots) {
                val angle = burst.spin + 2f * PI.toFloat() * i / burst.dots
                val tint = lerp(burst.colour, Color.White, if (i % 3 == 0) 0.5f else 0.2f)
                // The dot and the soft tail it leaves toward where it opened: a spark, not a bead.
                for (k in 0 until Tail) {
                    val back = 1f - 0.13f * k
                    val sink = reach * 0.07f * t * t * back
                    val at = Offset(centre.x + cos(angle) * radius * back, centre.y + sin(angle) * radius * back + sink)
                    val a = (fade * (1f - 0.28f * k)).coerceIn(0f, 1f)
                    val size = dot * (1f - 0.12f * k)
                    drawCircle(
                        Brush.radialGradient(listOf(tint.copy(alpha = a), tint.copy(alpha = a * 0.35f), Color.Transparent), at, size),
                        size, at, blendMode = BlendMode.Plus,
                    )
                }
            }
        }
    }
}

private class Burst(
    val born: Long,
    val x: Float,
    val y: Float,
    val colour: Color,
    val power: Float,
    val dots: Int,
    val spin: Float,
)

private const val LifeNanos = 2_300_000_000L
private const val BeatGapNanos = 260_000_000L
private const val BeatFloor = 0.06f
private const val BeatRise = 1.35f
private const val MaxBursts = 6
private const val Tail = 4

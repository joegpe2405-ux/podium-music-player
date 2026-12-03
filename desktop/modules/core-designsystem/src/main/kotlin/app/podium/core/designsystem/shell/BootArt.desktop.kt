package app.podium.core.designsystem.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.skiaShader
import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PathMeasure
import org.jetbrains.skia.Typeface
import kotlin.math.roundToInt

// Desktop version of core/designsystem/.../shell/BootArt.android.kt, drawn with Skia.

private fun wordmarkTypeface(): Typeface? = runCatching {
    val bytes = Thread.currentThread().contextClassLoader.getResourceAsStream("font/archivo_wordmark.ttf")!!.use { it.readBytes() }
    FontMgr.default.makeFromData(Data.makeFromBytes(bytes))
}.getOrNull()

/**
 * What the boot spells on Windows: the build's own name (D-117), set from the app before the
 * window opens. Its first letter is the one in the lens, and its first "o" is the one the camera
 * dives through; a name without an "o" dives through its first letter's counter.
 */
@Volatile
var DesktopWordmark: String = "PODIUM"

/** The wordmark's typeface (Archivo Black), outlined glyph by glyph as Android's text paths are. */
@Composable
internal fun rememberWordmarkOutliner(): WordmarkOutliner = remember {
    val typeface = wordmarkTypeface() ?: FontMgr.default.matchFamilyStyle(null, org.jetbrains.skia.FontStyle.BOLD)
    val text = DesktopWordmark.ifBlank { "PODIUM" }
    object : WordmarkOutliner {
        // Measured, not fixed: the name is as wide as its letters make it.
        override val ems: Float = Font(typeface, 100f).let { measure(it, text) / 100f }

        override fun outline(textSize: Float): WordmarkGlyphs {
            val font = Font(typeface, textSize)
            val word = outline(font, text, 0f)
            val first = text.substring(0, 1)
            val p = outline(font, first, 0f)
            val at = text.indexOfFirst { it == 'o' || it == 'O' }.takeIf { it >= 0 } ?: 0
            val letter = text.substring(at, at + 1)
            val o = outline(font, letter, measure(font, text.substring(0, at + 1)) - measure(font, letter))
            return WordmarkGlyphs(word.asComposePath(), p.asComposePath(), innermost(o).asComposePath())
        }
    }
}

private fun spacing(font: Font) = -0.01f * font.size

private fun outline(font: Font, text: String, startX: Float): org.jetbrains.skia.Path {
    val glyphs = font.getStringGlyphs(text)
    val widths = font.getWidths(glyphs)
    val out = PathBuilder()
    var x = startX
    glyphs.forEachIndexed { i, g ->
        font.getPath(g)?.let { out.addPath(it, x, 0f) }
        x += widths[i] + spacing(font)
    }
    return out.detach()
}

private fun measure(font: Font, text: String): Float {
    val widths = font.getWidths(font.getStringGlyphs(text))
    return widths.sum() + spacing(font) * widths.size
}

/** The smallest closed contour of a glyph: its counter. */
private fun innermost(glyph: org.jetbrains.skia.Path): org.jetbrains.skia.Path {
    val measure = PathMeasure(glyph, false)
    var best: org.jetbrains.skia.Path? = null
    var bestArea = Float.MAX_VALUE
    do {
        val builder = PathBuilder()
        if (!measure.getSegment(0f, measure.length, builder, true)) continue
        builder.closePath()
        val contour = builder.detach()
        val r = contour.computeTightBounds()
        val area = r.width * r.height
        if (area > 1f && area < bestArea) {
            bestArea = area
            best = contour
        }
    } while (measure.nextContour())
    return best ?: glyph
}

/** The wordmark drawn into a bitmap of its own size: silver, white where the light falls, with its flakes. */
internal fun wordmarkPicture(word: Path, wb: Rect, flakes: ImageBitmap, silverStops: Array<Pair<Float, Color>>): ImageBitmap {
    val pad = 2
    val w = (wb.width + pad * 2).roundToInt().coerceAtLeast(1)
    val h = (wb.height + pad * 2).roundToInt().coerceAtLeast(1)
    val path = word.asSkiaPath()
    return skiaPicture(w, h) { canvas ->
        canvas.translate(pad - wb.left, pad - wb.top)
        val silver = Paint().apply {
            isAntiAlias = true
            shader = LinearGradientShader(
                Offset(0f, wb.top), Offset(0f, wb.bottom),
                silverStops.map { it.second },
                silverStops.map { it.first },
            ).skiaShader
        }
        canvas.drawPath(path, silver)
        canvas.save()
        canvas.clipPath(path, true)
        val sparkle = Paint().apply { shader = repeatedSkiaShader(flakes, Offset(wb.left, wb.top)) }
        canvas.drawRect(org.jetbrains.skia.Rect.makeLTRB(wb.left, wb.top, wb.right, wb.bottom), sparkle)
        canvas.restore()
    }
}

/** The wordmark's flakes as a brush, laid from [origin] so they sit where the picture has them. */
internal fun flakeBrush(tile: ImageBitmap, origin: Offset): Brush = object : ShaderBrush() {
    override fun createShader(size: Size): androidx.compose.ui.graphics.Shader = repeatedShader(tile, origin)
}

/**
 * One tile of the wordmark's flakes, from the body's seeded field (so it is the same every launch):
 * bright flakes and darker specks on transparent, each about a dp across.
 */
internal fun wordmarkFlakes(pxPerDp: Float): ImageBitmap {
    val tile = (96 * pxPerDp).roundToInt().coerceIn(128, 512)
    val flakes = GlitterField.flakes(tile, density = 0.85f, amount = 0.55f, flakePx = GlitterField.flakePx(0.4f, pxPerDp), seed = 71)
    return skiaPicture(tile, tile) { canvas ->
        drawFlakes(canvas, flakes, tile) { f ->
            if (f.lit) argb((140 + 115 * f.brightness).roundToInt(), 255, 255, 255) else argb((30 + 70 * f.brightness).roundToInt(), 24, 24, 30)
        }
    }
}


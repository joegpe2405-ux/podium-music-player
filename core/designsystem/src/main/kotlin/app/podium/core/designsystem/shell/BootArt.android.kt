package app.podium.core.designsystem.shell

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.podium.core.designsystem.R
import kotlin.math.roundToInt

// Android-only drawing for the boot's wordmark (the desktop build has its own BootArt.desktop.kt).

/** The wordmark's typeface (Archivo Black), outlined with Android's text paths. */
@Composable
internal fun rememberWordmarkOutliner(): WordmarkOutliner {
    val context = LocalContext.current
    val typeface = remember(context) { runCatching { context.resources.getFont(R.font.archivo_wordmark) }.getOrNull() ?: Typeface.DEFAULT_BOLD }
    return remember(typeface) {
        WordmarkOutliner { textSize ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                this.textSize = textSize
                letterSpacing = -0.01f
            }
            val word = android.graphics.Path().also { paint.getTextPath("PODIUM", 0, 6, 0f, 0f, it) }
            val p = android.graphics.Path().also { paint.getTextPath("P", 0, 1, 0f, 0f, it) }
            val oAt = paint.measureText("PO") - paint.measureText("O")
            val o = android.graphics.Path().also { paint.getTextPath("O", 0, 1, oAt, 0f, it) }
            WordmarkGlyphs(word.asComposePath(), p.asComposePath(), innermost(o).asComposePath())
        }
    }
}

/** The smallest closed contour of a glyph: its counter. */
private fun innermost(glyph: android.graphics.Path): android.graphics.Path {
    val measure = PathMeasure(glyph, false)
    var best: android.graphics.Path? = null
    var bestArea = Float.MAX_VALUE
    do {
        val contour = android.graphics.Path()
        if (!measure.getSegment(0f, measure.length, contour, true)) continue
        contour.close()
        val r = RectF()
        contour.computeBounds(r, true)
        val area = r.width() * r.height()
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
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.translate(pad - wb.left, pad - wb.top)
    val path = word.asAndroidPath()
    val silver = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, wb.top, 0f, wb.bottom,
            silverStops.map { it.second.toArgbInt() }.toIntArray(),
            silverStops.map { it.first }.toFloatArray(),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawPath(path, silver)
    canvas.save()
    canvas.clipPath(path)
    val sparkle = Paint().apply {
        shader = BitmapShader(flakes.asAndroidBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also { s ->
            s.setLocalMatrix(Matrix().apply { setTranslate(wb.left, wb.top) })
        }
    }
    canvas.drawRect(wb.left, wb.top, wb.right, wb.bottom, sparkle)
    canvas.restore()
    return bitmap.asImageBitmap()
}

private fun Color.toArgbInt(): Int =
    android.graphics.Color.argb((alpha * 255).roundToInt(), (red * 255).roundToInt(), (green * 255).roundToInt(), (blue * 255).roundToInt())

/** The wordmark's flakes as a brush, laid from [origin] so they sit where the picture has them. */
internal fun flakeBrush(tile: ImageBitmap, origin: Offset): Brush = FlakeBrush(tile, origin)

private class FlakeBrush(private val tile: ImageBitmap, private val origin: Offset) : ShaderBrush() {
    override fun createShader(size: Size): android.graphics.Shader =
        BitmapShader(tile.asAndroidBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply { setTranslate(origin.x, origin.y) })
        }
}

/**
 * One tile of the wordmark's flakes, from the body's seeded field (so it is the same every launch):
 * bright flakes and darker specks on transparent, each about a dp across.
 */
internal fun wordmarkFlakes(pxPerDp: Float): ImageBitmap {
    val tile = (96 * pxPerDp).roundToInt().coerceIn(128, 512)
    val flakes = GlitterField.flakes(tile, density = 0.85f, amount = 0.55f, flakePx = GlitterField.flakePx(0.4f, pxPerDp), seed = 71)
    val bitmap = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    for (f in flakes) {
        paint.color = if (f.lit) {
            android.graphics.Color.argb((140 + 115 * f.brightness).roundToInt(), 255, 255, 255)
        } else {
            android.graphics.Color.argb((30 + 70 * f.brightness).roundToInt(), 24, 24, 30)
        }
        // Each flake at its place and wrapped across the edges, so the tiles join seamlessly.
        for (dx in intArrayOf(0, -tile, tile)) for (dy in intArrayOf(0, -tile, tile)) {
            val x = f.x + dx
            val y = f.y + dy
            if (x < -f.size || y < -f.size || x > tile + f.size || y > tile + f.size) continue
            canvas.save()
            canvas.rotate(f.angle, x, y)
            canvas.drawRect(x - f.size / 2, y - f.size / 2, x + f.size / 2, y + f.size / 2, paint)
            canvas.restore()
        }
    }
    return bitmap.asImageBitmap()
}

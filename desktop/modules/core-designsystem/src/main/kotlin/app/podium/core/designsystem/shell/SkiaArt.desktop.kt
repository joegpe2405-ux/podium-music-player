package app.podium.core.designsystem.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface

// Desktop drawing helpers over Skia, standing in for android.graphics in the shell's art.

/** Draws into a new [width]×[height] raster and returns it as a Compose image. */
internal inline fun skiaPicture(width: Int, height: Int, draw: (Canvas) -> Unit): ImageBitmap {
    val surface = Surface.makeRasterN32Premul(width.coerceAtLeast(1), height.coerceAtLeast(1))
    draw(surface.canvas)
    return surface.makeImageSnapshot().toComposeImageBitmap()
}

/** [tile] repeated in both directions, its origin at [origin]. */
internal fun repeatedSkiaShader(tile: ImageBitmap, origin: Offset): Shader =
    Image.makeFromBitmap(tile.asSkiaBitmap()).makeShader(
        FilterTileMode.REPEAT,
        FilterTileMode.REPEAT,
        SamplingMode.DEFAULT,
        Matrix33.makeTranslate(origin.x, origin.y),
    )

/**
 * Flakes drawn as small turned squares at their places, each also wrapped across the tile's edges
 * so tiles join seamlessly; [color] gives each flake's ARGB colour.
 */
internal fun drawFlakes(canvas: Canvas, flakes: List<GlitterField.Flake>, tile: Int, color: (GlitterField.Flake) -> Int) {
    val paint = Paint().apply { isAntiAlias = true }
    for (f in flakes) {
        paint.color = color(f)
        for (dx in intArrayOf(0, -tile, tile)) for (dy in intArrayOf(0, -tile, tile)) {
            val x = f.x + dx
            val y = f.y + dy
            if (x < -f.size || y < -f.size || x > tile + f.size || y > tile + f.size) continue
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(f.angle)
            canvas.drawRect(Rect.makeLTRB(-f.size / 2, -f.size / 2, f.size / 2, f.size / 2), paint)
            canvas.restore()
        }
    }
}

internal fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a.coerceIn(0, 255) shl 24) or (r shl 16) or (g shl 8) or b

/** [repeatedSkiaShader] as a Compose shader. */
internal fun repeatedShader(tile: ImageBitmap, origin: Offset): androidx.compose.ui.graphics.Shader =
    repeatedSkiaShader(tile, origin).asComposeShader()

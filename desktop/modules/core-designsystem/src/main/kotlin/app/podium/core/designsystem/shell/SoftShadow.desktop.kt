package app.podium.core.designsystem.shell

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint

/** A soft shadow under [path], [offsetY] down, blurred by [radius] (Skia's blur mask, as on Android). */
internal fun DrawScope.softShadow(path: Path, color: Color, radius: Float, offsetY: Float) {
    drawIntoCanvas { canvas ->
        val paint = Paint().apply {
            isAntiAlias = true
            this.color = color.toArgb()
            // Android's BlurMaskFilter radius is ~2 sigma.
            maskFilter = MaskFilter.makeBlur(FilterBlurMode.NORMAL, radius / 2f)
        }
        val native = canvas.nativeCanvas
        native.save()
        native.translate(0f, offsetY)
        native.drawPath(path.asSkiaPath(), paint)
        native.restore()
    }
}

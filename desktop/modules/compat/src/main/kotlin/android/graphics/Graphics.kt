package android.graphics

import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathMeasure
import org.jetbrains.skia.Rect
import kotlin.math.ceil
import kotlin.math.max
import androidx.compose.ui.graphics.skiaShader

// Desktop stand-ins for the subset of android.graphics that Podium draws with directly
// (the Now Playing line): Canvas, Paint, Path, Shader, RadialGradient and Typeface, over Skia.

/** Wraps a Skia canvas (Compose desktop's `nativeCanvas`) with Android's drawing calls. */
class Canvas private constructor(
    val skia: org.jetbrains.skia.Canvas,
    private val target: Bitmap?,
    private val backing: org.jetbrains.skia.Bitmap?,
) {
    constructor(skia: org.jetbrains.skia.Canvas) : this(skia, null, null)

    private constructor(target: Bitmap, backing: org.jetbrains.skia.Bitmap) : this(org.jetbrains.skia.Canvas(backing), target, backing)

    /** Draws into [bitmap]: every draw call writes its pixels back. */
    constructor(bitmap: Bitmap) : this(bitmap, bitmap.toSkiaPremul())

    private fun sync() {
        if (target != null && backing != null) target.loadFromSkiaPremul(backing)
    }

    fun drawColor(color: Int) {
        skia.clear(color)
        sync()
    }

    fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
        val image = org.jetbrains.skia.Image.makeFromBitmap(bitmap.toSkiaPremul().apply { setImmutable() })
        val p = paint?.skia ?: org.jetbrains.skia.Paint()
        if (bitmap.alphaOnly) {
            // An alpha mask takes the paint's colour, as Android's ALPHA_8 bitmaps do.
            val tinted = org.jetbrains.skia.Paint().apply {
                isAntiAlias = p.isAntiAlias
                maskFilter = p.maskFilter
                colorFilter = org.jetbrains.skia.ColorFilter.makeBlend(p.color, org.jetbrains.skia.BlendMode.SRC_IN)
            }
            skia.drawImage(image, left, top, tinted)
        } else {
            skia.drawImage(image, left, top, p)
        }
        sync()
    }

    fun concat(matrix: Matrix) {
        skia.concat(matrix.skia())
    }

    fun save(): Int = skia.save()
    fun restore() {
        skia.restore()
    }
    fun translate(dx: Float, dy: Float) {
        skia.translate(dx, dy)
    }
    fun scale(sx: Float, sy: Float) {
        skia.scale(sx, sy)
    }
    fun scale(sx: Float, sy: Float, px: Float, py: Float) {
        skia.translate(px, py)
        skia.scale(sx, sy)
        skia.translate(-px, -py)
    }
    fun rotate(degrees: Float) {
        skia.rotate(degrees)
    }
    fun clipRect(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        skia.clipRect(Rect.makeLTRB(left, top, right, bottom))
        return true
    }
    fun drawPath(path: Path, paint: Paint) {
        skia.drawPath(path.snapshot(), paint.skia)
        sync()
    }
    fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float, paint: Paint) {
        skia.drawLine(startX, startY, stopX, stopY, paint.skia)
    }
    /** [count] floats from [offset]: each four a line (x0, y0, x1, y1), as Android's. */
    fun drawLines(pts: FloatArray, offset: Int, count: Int, paint: Paint) {
        var i = offset
        val end = offset + count - 3
        while (i < end) {
            skia.drawLine(pts[i], pts[i + 1], pts[i + 2], pts[i + 3], paint.skia)
            i += 4
        }
    }
    fun drawLines(pts: FloatArray, paint: Paint) = drawLines(pts, 0, pts.size, paint)
    fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) {
        skia.drawCircle(cx, cy, radius, paint.skia)
        sync()
    }
    fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        skia.drawRect(Rect.makeLTRB(left, top, right, bottom), paint.skia)
        sync()
    }
}

open class Shader internal constructor(internal val skia: org.jetbrains.skia.Shader) {
    enum class TileMode { CLAMP, REPEAT, MIRROR, DECAL }
}

class RadialGradient : Shader {
    constructor(centerX: Float, centerY: Float, radius: Float, colors: IntArray, stops: FloatArray?, tileMode: TileMode) :
        super(radial(centerX, centerY, radius, colors, stops))

    constructor(centerX: Float, centerY: Float, radius: Float, centerColor: Int, edgeColor: Int, tileMode: TileMode) :
        super(radial(centerX, centerY, radius, intArrayOf(centerColor, edgeColor), null))

    private companion object {
        fun radial(x: Float, y: Float, r: Float, colors: IntArray, stops: FloatArray?): org.jetbrains.skia.Shader {
            val composeColors = colors.map { androidx.compose.ui.graphics.Color(it) }
            val shader = androidx.compose.ui.graphics.RadialGradientShader(
                androidx.compose.ui.geometry.Offset(x, y),
                r,
                composeColors,
                stops?.toList(),
            )
            return shader.skiaShader
        }
    }
}

class Typeface private constructor(internal val skia: org.jetbrains.skia.Typeface?) {
    companion object {
        @JvmField val DEFAULT = Typeface(FontMgr.default.matchFamilyStyle(null, FontStyle.NORMAL))
        @JvmField val DEFAULT_BOLD = Typeface(FontMgr.default.matchFamilyStyle(null, FontStyle.BOLD))
    }
}

class Paint() {
    val skia = org.jetbrains.skia.Paint()

    constructor(flags: Int) : this() {
        skia.isAntiAlias = flags and ANTI_ALIAS_FLAG != 0
    }

    var maskFilter: MaskFilter? = null
        set(value) {
            field = value
            skia.maskFilter = value?.skia
        }

    enum class Style { FILL, STROKE, FILL_AND_STROKE }
    enum class Cap { BUTT, ROUND, SQUARE }
    enum class Join { MITER, ROUND, BEVEL }

    var style: Style = Style.FILL
        set(value) {
            field = value
            skia.mode = when (value) {
                Style.FILL -> PaintMode.FILL
                Style.STROKE -> PaintMode.STROKE
                Style.FILL_AND_STROKE -> PaintMode.STROKE_AND_FILL
            }
        }
    var strokeCap: Cap = Cap.BUTT
        set(value) {
            field = value
            skia.strokeCap = when (value) {
                Cap.BUTT -> PaintStrokeCap.BUTT
                Cap.ROUND -> PaintStrokeCap.ROUND
                Cap.SQUARE -> PaintStrokeCap.SQUARE
            }
        }
    var strokeJoin: Join = Join.MITER
        set(value) {
            field = value
            skia.strokeJoin = when (value) {
                Join.MITER -> PaintStrokeJoin.MITER
                Join.ROUND -> PaintStrokeJoin.ROUND
                Join.BEVEL -> PaintStrokeJoin.BEVEL
            }
        }
    var strokeWidth: Float
        get() = skia.strokeWidth
        set(value) {
            skia.strokeWidth = value
        }
    var color: Int
        get() = skia.color
        set(value) {
            skia.color = value
        }
    var alpha: Int
        get() = skia.alpha
        set(value) {
            skia.alpha = value
        }
    var isAntiAlias: Boolean
        get() = skia.isAntiAlias
        set(value) {
            skia.isAntiAlias = value
        }
    var shader: Shader? = null
        set(value) {
            field = value
            skia.shader = value?.skia
        }
    var typeface: Typeface? = null
    var textSize: Float = 12f
    var letterSpacing: Float = 0f

    private fun font() = org.jetbrains.skia.Font(typeface?.skia ?: Typeface.DEFAULT.skia, textSize)

    fun measureText(text: String): Float {
        val font = font()
        val widths = font.getWidths(font.getStringGlyphs(text))
        return widths.sum() + letterSpacing * textSize * widths.size
    }

    /** Outlines of [text]'s characters [start] until [end], from ([x], [y]) on the baseline, into [path]. */
    fun getTextPath(text: String, start: Int, end: Int, x: Float, y: Float, path: Path) {
        val font = font()
        val glyphs = font.getStringGlyphs(text.substring(start, end))
        val widths = font.getWidths(glyphs)
        var pen = x
        glyphs.forEachIndexed { i, g ->
            font.getPath(g)?.let { path.addSkiaPath(it, pen, y) }
            pen += widths[i] + letterSpacing * textSize
        }
    }

    companion object {
        const val ANTI_ALIAS_FLAG = 1
        const val FILTER_BITMAP_FLAG = 2
    }
}

/** A mutable path, as Android's: built with a Skia path builder, snapshotted to draw. */
class Path {
    private var builder = PathBuilder()
    private var cached: org.jetbrains.skia.Path? = null

    val isEmpty: Boolean get() = snapshot().isEmpty

    internal fun snapshot(): org.jetbrains.skia.Path = cached ?: builder.snapshot().also { cached = it }

    private inline fun edit(block: PathBuilder.() -> Unit) {
        builder.block()
        cached = null
    }

    fun moveTo(x: Float, y: Float) = edit { moveTo(x, y) }
    fun lineTo(x: Float, y: Float) = edit { lineTo(x, y) }
    fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) = edit { quadTo(x1, y1, x2, y2) }
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = edit { cubicTo(x1, y1, x2, y2, x3, y3) }
    fun close() = edit { closePath() }
    fun addPath(src: Path) = edit { addPath(src.snapshot()) }
    internal fun addSkiaPath(src: org.jetbrains.skia.Path, dx: Float, dy: Float) = edit { addPath(src, dx, dy) }

    fun reset() {
        builder = PathBuilder()
        cached = null
    }

    fun rewind() = reset()

    /**
     * The path as points, Android's way: (fraction of the whole length, x, y) triples, each contour
     * starting at the fraction where the last ended, and no point further than about
     * [acceptableError] from the curve.
     */
    fun approximate(acceptableError: Float): FloatArray {
        val path = snapshot()
        val lengths = ArrayList<Float>()
        PathMeasure(path, false).let { m ->
            do {
                if (m.length > 0f) lengths += m.length
            } while (m.nextContour())
        }
        val total = lengths.sum().takeIf { it > 0f } ?: return floatArrayOf()
        val step = max(acceptableError * 2f, 0.5f)
        val out = ArrayList<Float>()
        var walked = 0f
        val measure = PathMeasure(path, false)
        var index = 0
        do {
            val length = measure.length
            if (length <= 0f) continue
            val n = max(1, ceil(length / step).toInt())
            for (k in 0..n) {
                val d = length * k / n
                val p = measure.getPosition(d) ?: continue
                out += (walked + d) / total
                out += p.x
                out += p.y
            }
            walked += length
            index++
        } while (measure.nextContour())
        return out.toFloatArray()
    }
}

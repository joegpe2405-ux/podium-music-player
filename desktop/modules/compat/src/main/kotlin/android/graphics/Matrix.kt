package android.graphics

import kotlin.math.cos
import kotlin.math.sin

/** Desktop stand-in for Android's 3×3 affine Matrix (the calls Podium makes: scale, rotate, translate). */
class Matrix {
    // Row-major: [a b c; d e f; 0 0 1].
    private val m = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    val isIdentity: Boolean get() = m.contentEquals(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))

    fun reset() = set(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))

    private fun set(v: FloatArray) {
        v.copyInto(m)
    }

    private fun mul(a: FloatArray, b: FloatArray): FloatArray = FloatArray(9) { i ->
        val r = i / 3
        val c = i % 3
        a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
    }

    private fun scaleOf(sx: Float, sy: Float) = floatArrayOf(sx, 0f, 0f, 0f, sy, 0f, 0f, 0f, 1f)
    private fun rotateOf(degrees: Float): FloatArray {
        val r = Math.toRadians(degrees.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        return floatArrayOf(c, -s, 0f, s, c, 0f, 0f, 0f, 1f)
    }
    private fun translateOf(dx: Float, dy: Float) = floatArrayOf(1f, 0f, dx, 0f, 1f, dy, 0f, 0f, 1f)

    fun setScale(sx: Float, sy: Float) = set(scaleOf(sx, sy))
    fun setRotate(degrees: Float) = set(rotateOf(degrees))
    fun setTranslate(dx: Float, dy: Float) = set(translateOf(dx, dy))
    fun postScale(sx: Float, sy: Float): Boolean { set(mul(scaleOf(sx, sy), m)); return true }
    fun postRotate(degrees: Float): Boolean { set(mul(rotateOf(degrees), m)); return true }
    fun postTranslate(dx: Float, dy: Float): Boolean { set(mul(translateOf(dx, dy), m)); return true }
    fun preScale(sx: Float, sy: Float): Boolean { set(mul(m, scaleOf(sx, sy))); return true }
    fun preRotate(degrees: Float): Boolean { set(mul(m, rotateOf(degrees))); return true }
    fun preTranslate(dx: Float, dy: Float): Boolean { set(mul(m, translateOf(dx, dy))); return true }

    /** The bounds of the rectangle once mapped: [left, top, right, bottom]. */
    internal fun mapRect(l: Float, t: Float, r: Float, b: Float): FloatArray {
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        listOf(l to t, r to t, l to b, r to b).forEachIndexed { i, (x, y) ->
            xs[i] = m[0] * x + m[1] * y + m[2]
            ys[i] = m[3] * x + m[4] * y + m[5]
        }
        return floatArrayOf(xs.min(), ys.min(), xs.max(), ys.max())
    }

    internal fun skia(): org.jetbrains.skia.Matrix33 = org.jetbrains.skia.Matrix33(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8])
}

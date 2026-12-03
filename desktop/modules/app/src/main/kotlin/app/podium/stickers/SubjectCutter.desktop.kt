package app.podium.stickers

import android.content.Context
import android.graphics.Bitmap
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Finds a picture's subject from the point the listener marked (D-55). The phone runs a small
 * on-device model; Windows has no LiteRT runtime for it, so here the subject is the region that
 * grows from the mark across similar colours (a "magic wand"), softened at its edge. The listener
 * then refines it with the same add and erase brushes.
 */
class SubjectCutter(@Suppress("UNUSED_PARAMETER") context: Context) : AutoCloseable {

    /** A [SIZE]×[SIZE] grid of 0–1 for [image], grown from ([x], [y]) (fractions of the picture). */
    @Synchronized
    fun mask(image: Bitmap, x: Float, y: Float): FloatArray {
        val scaled = Bitmap.createScaledBitmap(image, SIZE, SIZE, true)
        val px = IntArray(SIZE * SIZE)
        scaled.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
        val lab = Array(px.size) { toLab(px[it]) }
        val sx = (x * SIZE).toInt().coerceIn(0, SIZE - 1)
        val sy = (y * SIZE).toInt().coerceIn(0, SIZE - 1)
        // The seed's colour: the mean over a small disc around the mark.
        var l = 0f; var a = 0f; var b = 0f; var n = 0
        for (dy in -6..6) for (dx in -6..6) {
            val xx = sx + dx; val yy = sy + dy
            if (xx !in 0 until SIZE || yy !in 0 until SIZE || dx * dx + dy * dy > 36) continue
            val c = lab[yy * SIZE + xx]; l += c[0]; a += c[1]; b += c[2]; n++
        }
        val seed = floatArrayOf(l / n, a / n, b / n)
        val inside = BooleanArray(px.size)
        val queue = IntArray(px.size)
        var head = 0; var tail = 0
        val start = sy * SIZE + sx
        inside[start] = true
        queue[tail++] = start
        while (head < tail) {
            val i = queue[head++]
            val cx = i % SIZE; val cy = i / SIZE
            for ((nx, ny) in arrayOf(cx - 1 to cy, cx + 1 to cy, cx to cy - 1, cx to cy + 1)) {
                if (nx !in 0 until SIZE || ny !in 0 until SIZE) continue
                val j = ny * SIZE + nx
                if (inside[j]) continue
                // Close to the seed, and no sharp edge between neighbours.
                if (distance(lab[j], seed) < SEED_TOLERANCE && distance(lab[j], lab[i]) < EDGE_TOLERANCE) {
                    inside[j] = true
                    queue[tail++] = j
                }
            }
        }
        // A soft edge: a small blur of the hard region.
        val out = FloatArray(px.size)
        val r = 2
        for (yy in 0 until SIZE) for (xx in 0 until SIZE) {
            var sum = 0f; var count = 0
            for (dy in -r..r) for (dx in -r..r) {
                val ax = xx + dx; val ay = yy + dy
                if (ax !in 0 until SIZE || ay !in 0 until SIZE) continue
                if (inside[ay * SIZE + ax]) sum += 1f
                count++
            }
            out[yy * SIZE + xx] = 1f / (1f + exp(-12f * (sum / count - 0.5f)))
        }
        return out
    }

    private fun distance(p: FloatArray, q: FloatArray): Float {
        val dl = p[0] - q[0]; val da = p[1] - q[1]; val db = p[2] - q[2]
        return sqrt(dl * dl + da * da + db * db)
    }

    private fun toLab(c: Int): FloatArray {
        fun lin(v: Int): Float { val s = v / 255f; return if (s <= 0.04045f) s / 12.92f else Math.pow(((s + 0.055f) / 1.055f).toDouble(), 2.4).toFloat() }
        val r = lin((c shr 16) and 0xFF); val g = lin((c shr 8) and 0xFF); val b = lin(c and 0xFF)
        val x = (0.4124f * r + 0.3576f * g + 0.1805f * b) / 0.9505f
        val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val z = (0.0193f * r + 0.1192f * g + 0.9505f * b) / 1.089f
        fun f(t: Float) = if (t > 0.008856f) Math.cbrt(t.toDouble()).toFloat() else 7.787f * t + 16f / 116f
        return floatArrayOf(116f * f(y) - 16f, 500f * (f(x) - f(y)), 200f * (f(y) - f(z)))
    }

    override fun close() {}

    companion object {
        const val SIZE = 512
        private const val SEED_TOLERANCE = 28f
        private const val EDGE_TOLERANCE = 9f
    }
}

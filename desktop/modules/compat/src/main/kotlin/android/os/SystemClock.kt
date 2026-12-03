package android.os

/** Desktop stand-in for Android's monotonic clocks. */
object SystemClock {
    private val origin = System.nanoTime()

    @JvmStatic fun uptimeMillis(): Long = (System.nanoTime() - origin) / 1_000_000

    @JvmStatic fun elapsedRealtime(): Long = uptimeMillis()

    @JvmStatic fun elapsedRealtimeNanos(): Long = System.nanoTime() - origin
}

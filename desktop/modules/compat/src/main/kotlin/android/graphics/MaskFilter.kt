package android.graphics

/** Desktop stand-in for Android's mask filters, over Skia's. */
open class MaskFilter internal constructor(internal val skia: org.jetbrains.skia.MaskFilter)

/** A Gaussian blur of a shape's edge; Android's radius maps to Skia's sigma as Android's own Skia does. */
class BlurMaskFilter(radius: Float, style: Blur) : MaskFilter(
    org.jetbrains.skia.MaskFilter.makeBlur(
        when (style) {
            Blur.NORMAL -> org.jetbrains.skia.FilterBlurMode.NORMAL
            Blur.SOLID -> org.jetbrains.skia.FilterBlurMode.SOLID
            Blur.OUTER -> org.jetbrains.skia.FilterBlurMode.OUTER
            Blur.INNER -> org.jetbrains.skia.FilterBlurMode.INNER
        },
        if (radius > 0f) radius * 0.57735f + 0.5f else 0f,
    ),
) {
    enum class Blur { NORMAL, SOLID, OUTER, INNER }
}

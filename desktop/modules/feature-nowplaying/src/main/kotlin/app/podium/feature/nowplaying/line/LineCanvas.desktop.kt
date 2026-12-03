package app.podium.feature.nowplaying.line

import androidx.compose.ui.graphics.nativeCanvas

/** The Skia canvas, wrapped with the Android drawing calls [LinePainter] uses (see compat). */
internal fun androidx.compose.ui.graphics.Canvas.lineCanvas(): android.graphics.Canvas = android.graphics.Canvas(nativeCanvas)

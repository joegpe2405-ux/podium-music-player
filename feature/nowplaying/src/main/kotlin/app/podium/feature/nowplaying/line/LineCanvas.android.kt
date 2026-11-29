package app.podium.feature.nowplaying.line

import androidx.compose.ui.graphics.nativeCanvas

// Android-only (the desktop build has its own LineCanvas.desktop.kt).

/** The platform canvas [LinePainter] draws on. */
internal fun androidx.compose.ui.graphics.Canvas.lineCanvas(): android.graphics.Canvas = nativeCanvas

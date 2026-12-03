package androidx.compose.ui.platform

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf

/** Desktop stand-in for Compose's Android-only `LocalContext` (see [Context]). */
val LocalContext = staticCompositionLocalOf { Context.Desktop }

package app.podium

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.podium.core.interaction.HapticEngine

// PodiumApp's Android-only pieces; the desktop build has its own (PodiumApp.desktop.kt).

/** The app's one haptic engine, on the activity's view. */
@Composable
internal fun rememberAppHapticEngine(): HapticEngine {
    val view = LocalView.current
    return remember(view) { HapticEngine(view.context, view) }
}

/** Status- and navigation-bar icons follow the body: dark icons on Silver and Glacier blue. */
@Composable
internal fun SystemBarIcons(darkIcons: Boolean) {
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = darkIcons
            isAppearanceLightNavigationBars = darkIcons
        }
    }
}

/** Android's share sheet with [text]. */
internal fun shareText(context: Context, text: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

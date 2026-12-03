package app.podium.core.designsystem.theme

import androidx.compose.runtime.Composable

/**
 * Desktop: Windows' "Show animations in Windows" switch isn't readable from the JVM without
 * native calls, so motion stays full; the listener can still reduce it in Podium's own settings.
 */
@Composable
internal fun rememberReducedMotion(): Boolean = false

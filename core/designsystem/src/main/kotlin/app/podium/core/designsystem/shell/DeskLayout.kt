package app.podium.core.designsystem.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import app.podium.core.designsystem.theme.Atmosphere
import app.podium.core.designsystem.theme.AtmosphereBackground
import app.podium.core.designsystem.theme.PodiumTheme
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.podium.core.designsystem.theme.Spacing

/**
 * How the device is built (D-112). [HANDHELD] is the phone-shaped Podium (D-26): one screen above
 * the Wheel. [DESK] is the wide, 16:9 Podium on a computer: a side display with the places, the
 * main display, and a deck along the bottom with the playing song, the Wheel and the power button.
 */
enum class DeviceForm { HANDHELD, DESK }

/** The form the device is built in; screens that care (the mini player) read it. */
val LocalDeviceForm = staticCompositionLocalOf { DeviceForm.HANDHELD }

/**
 * The desk arrangement (D-112). Two displays set side by side in the body: a narrow one for the
 * places ([sidebar]) and the main one ([screen]), which holds the same paper as the handheld. Below
 * them the deck: [nowPlaying] on its own strip at the left and the Wheel in the middle. Each display
 * is a [VirtualScreen] in the chosen theme; the body and the Wheel keep the chosen finish.
 */
@Composable
fun DeskLayout(
    modifier: Modifier = Modifier,
    sidebar: @Composable BoxScope.() -> Unit,
    screen: @Composable BoxScope.() -> Unit,
    nowPlaying: @Composable BoxScope.() -> Unit,
    wheel: @Composable (diameter: Dp) -> Unit,
    /** Along the top, where the window's title bar was: the search, the window's own keys. */
    topBar: @Composable () -> Unit = {},
    /** The deck's right side, across from [nowPlaying]: the volume and the song's own keys. */
    controls: @Composable BoxScope.() -> Unit = {},
) {
    BoxWithConstraints(modifier.padding(start = Spacing.l, end = Spacing.l, bottom = Spacing.l)) {
        // A low deck, so the displays get the height (owner, 2026-11-30); the Wheel still reads as one.
        val diameter = (maxHeight * 0.17f).coerceIn(124.dp, 168.dp)
        val sidebarWidth = (maxWidth * 0.2f).coerceIn(200.dp, 280.dp)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Box(Modifier.fillMaxWidth().height(DeskTopBarHeight), contentAlignment = Alignment.Center) { topBar() }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                VirtualScreen(Modifier.width(sidebarWidth).fillMaxHeight(), content = sidebar)
                VirtualScreen(Modifier.weight(1f).fillMaxHeight(), content = screen)
            }
            Row(Modifier.fillMaxWidth().height(diameter), verticalAlignment = Alignment.CenterVertically) {
                // The two sides share what the Wheel leaves, so it stays in the middle of the deck.
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                    VirtualScreen(
                        Modifier.fillMaxWidth(0.92f).height(Spacing.miniPlayer + Spacing.edge * 2 + BezelWidth * 2),
                        content = nowPlaying,
                    )
                }
                Box(Modifier.padding(horizontal = Spacing.xl)) { wheel(diameter) }
                // No lights or power button on the desk (owner, 2026-11-30): a window is closed, not
                // switched off, and a computer has no battery LED to mirror. The volume and the song's
                // keys instead, as wide as the other side, so the Wheel stays centred.
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd, content = controls)
            }
        }
    }
}

/**
 * The desk's body in the Glass finish (D-112): the playing cover, spread across the whole window and
 * blurred until only its light is left, the way a phone's lock screen wears the album. Over the
 * album's atmosphere, so with no cover (or between covers) it is still the album's colour, never flat.
 * A light veil keeps the displays and the Wheel the brightest things on it.
 */
@Composable
fun DeskBackdrop(art: ImageBitmap?, atmosphere: Atmosphere, modifier: Modifier = Modifier) {
    val colors = PodiumTheme.colors
    Box(modifier) {
        AtmosphereBackground(atmosphere, Modifier.matchParentSize())
        Crossfade(art, Modifier.matchParentSize(), animationSpec = tween(900), label = "deskBackdrop") { cover ->
            if (cover != null) {
                Image(
                    bitmap = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        // A little larger than the window, so the blur's soft edge falls outside it.
                        .graphicsLayer {
                            scaleX = 1.25f
                            scaleY = 1.25f
                        }
                        .blur(DeskBlur, BlurredEdgeTreatment.Rectangle),
                )
            }
        }
        Box(Modifier.matchParentSize().background(colors.canvas.copy(alpha = if (colors.isDark) 0.55f else 0.30f)))
    }
}

private val DeskBlur = 90.dp

/** The desk's top bar, from the window's top edge. */
val DeskTopBarHeight = 48.dp

/**
 * A pane on the desk's top bar (D-112): frosted like the displays in Glass, a solid raised surface
 * on the matte themes.
 */
@Composable
fun Modifier.deskPane(shape: androidx.compose.ui.graphics.Shape): Modifier {
    val colors = PodiumTheme.colors
    return if (colors.style == app.podium.core.designsystem.theme.DisplayStyle.GLASS) {
        this
            .background(colors.canvas.copy(alpha = if (colors.isDark) 0.5f else 0.56f), shape)
            .border(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = if (colors.isDark) 0.18f else 0.6f), shape)
    } else {
        this.background(colors.canvasRaised, shape)
    }
}

/** A round key on the desk's top bar (D-112). Never takes the keyboard's focus: keys belong to the Wheel. */
@Composable
fun DeskIconButton(
    symbol: app.podium.core.designsystem.symbol.PodiumSymbol,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Lit, for a key that is on (a song in favorites). */
    filled: Boolean = false,
) {
    val colors = PodiumTheme.colors
    Box(
        modifier
            .size(36.dp)
            .deskPane(androidx.compose.foundation.shape.CircleShape)
            .focusProperties { canFocus = false }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        app.podium.core.designsystem.symbol.Symbol(symbol, colors.labelPrimary, size = 20.dp, weight = 500, filled = filled)
    }
}

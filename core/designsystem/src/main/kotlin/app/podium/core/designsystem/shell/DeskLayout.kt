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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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
 * The desk arrangement (D-112), laid out like a desktop music app (owner, 2026-12-02): the search
 * along the top ([topBar]), a side display for the places and the listener's library ([sidebar], its
 * edge draggable), the main display ([screen]) with the same paper as the handheld, and the player's
 * bar across the foot ([nowPlaying]). No Wheel on the desk (owner, 2026-11-30): the mouse and the
 * keyboard do what it did. Each display is a [VirtualScreen] in the chosen theme.
 */
@Composable
fun DeskLayout(
    modifier: Modifier = Modifier,
    sidebar: @Composable BoxScope.() -> Unit,
    screen: @Composable BoxScope.() -> Unit,
    nowPlaying: @Composable BoxScope.() -> Unit,
    topBar: @Composable () -> Unit = {},
    controls: @Composable () -> Unit = {},
    /** The side display's width the listener last dragged it to; unspecified for the default. */
    sidebarWidth: Dp = Dp.Unspecified,
    /** Called when the listener lets go of the side display's edge, with its new width. */
    onSidebarWidth: (Dp) -> Unit = {},
) {
    BoxWithConstraints(modifier.padding(start = Spacing.l, end = Spacing.l, bottom = Spacing.l)) {
        // Wider by default, and the listener can drag its edge, as a desktop music app's library
        // (owner, 2026-12-02). Never so wide the main display loses its room.
        val widest = (maxWidth * 0.42f).coerceAtLeast(SidebarNarrowest)
        val fallback = (maxWidth * 0.24f).coerceIn(280.dp, 380.dp)
        var dragged by remember(sidebarWidth) { mutableStateOf(if (sidebarWidth == Dp.Unspecified) fallback else sidebarWidth) }
        val sidebarWidth = dragged.coerceIn(SidebarNarrowest, widest)
        val density = LocalDensity.current
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Box(Modifier.fillMaxWidth().height(DeskTopBarHeight), contentAlignment = Alignment.Center) { topBar() }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                VirtualScreen(Modifier.width(sidebarWidth).fillMaxHeight(), content = sidebar)
                // The edge between the displays: drag it to resize the side display.
                Box(
                    Modifier
                        .width(Spacing.m)
                        .fillMaxHeight()
                        .resizeCursor()
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = { onSidebarWidth(dragged) },
                                onDragCancel = { onSidebarWidth(dragged) },
                            ) { change, amount ->
                                change.consume()
                                dragged = (dragged.coerceIn(SidebarNarrowest, widest) + with(density) { amount.toDp() }).coerceIn(SidebarNarrowest, widest)
                            }
                        },
                )
                VirtualScreen(Modifier.weight(1f).fillMaxHeight()) {
                    screen()
                    Box(Modifier.align(Alignment.BottomEnd).padding(Spacing.edge)) { controls() }
                }
            }
            // The player's bar across the foot, as a desktop music app has it (owner, 2026-12-02): the
            // song at the left, the transport and seek bar in the middle, volume and the rest at the right.
            VirtualScreen(Modifier.fillMaxWidth().height(DeskBarHeight), content = nowPlaying)
        }
    }
}

/** The side display is never narrower than this: its places and playlists need the room. */
private val SidebarNarrowest = 220.dp

/** The player's bar under the displays. */
val DeskBarHeight = 104.dp

/** What the desk's [DeskLayout] controls take at the main display's foot; the paper keeps clear of it. */
val DeskControlsHeight = 52.dp

/**
 * The desk's body in the Glass finish (D-112): the playing cover, spread across the whole window and
 * blurred until only its light is left, the way a phone's lock screen wears the album. Over the
 * album's atmosphere, so with no cover (or between covers) it is still the album's colour, never flat.
 * A light veil keeps the displays and the Wheel the brightest things on it.
 */
@Composable
fun DeskBackdrop(
    art: ImageBitmap?,
    atmosphere: Atmosphere,
    modifier: Modifier = Modifier,
    /** The music's bass level, 0 to 1 (negative when unmeasured), for the soft fireworks; null for none. */
    beat: (() -> Float)? = null,
) {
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
        if (beat != null && !PodiumTheme.motion.reduced) {
            // The album's own light, brightened: the fireworks are made of it.
            val lights = remember(atmosphere) {
                listOf(
                    androidx.compose.ui.graphics.lerp(atmosphere.top, androidx.compose.ui.graphics.Color.White, 0.55f),
                    androidx.compose.ui.graphics.lerp(atmosphere.bottom, androidx.compose.ui.graphics.Color.White, 0.5f),
                    androidx.compose.ui.graphics.lerp(atmosphere.top, atmosphere.bottom, 0.5f).let { androidx.compose.ui.graphics.lerp(it, androidx.compose.ui.graphics.Color.White, 0.7f) },
                )
            }
            DeskFireworks(beat, lights, Modifier.matchParentSize())
        }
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
    /** The key's diameter; its symbol keeps the same proportion to it. */
    size: Dp = 36.dp,
) {
    val colors = PodiumTheme.colors
    Box(
        modifier
            .size(size)
            .deskPane(androidx.compose.foundation.shape.CircleShape)
            .focusProperties { canFocus = false }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        app.podium.core.designsystem.symbol.Symbol(symbol, colors.labelPrimary, size = size * (20f / 36f), weight = 500, filled = filled)
    }
}

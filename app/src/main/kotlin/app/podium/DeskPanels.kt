package app.podium

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import app.podium.core.designsystem.shell.DeskIconButton
import app.podium.core.designsystem.shell.deskPane
import app.podium.core.designsystem.symbol.PodiumSymbol
import app.podium.core.designsystem.symbol.Symbol
import app.podium.feature.online.SearchRequests
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.podium.core.designsystem.component.illuminated
import app.podium.core.designsystem.component.MiniPlayer
import app.podium.core.designsystem.component.SectionHeader
import app.podium.core.designsystem.glass.GlassHost
import app.podium.core.designsystem.theme.Atmosphere
import app.podium.core.designsystem.theme.AtmosphereBackground
import app.podium.core.designsystem.theme.DisplayStyle
import app.podium.core.designsystem.theme.LocalDisplaySurface
import app.podium.core.designsystem.theme.PodiumTheme
import app.podium.core.designsystem.theme.Spacing
import app.podium.core.designsystem.tonal.ContinuousShape
import app.podium.core.designsystem.type.PodiumText
import app.podium.core.interaction.rememberPodiumHaptics
import app.podium.feature.online.OnlinePlace
import app.podium.player.api.PlayIntent
import app.podium.player.api.PlaybackSnapshot

/** One of the desk's side displays (D-112): lit while Podium is on, black while it's off or booting. */
@Composable
internal fun BoxScope.DeskDisplay(on: Boolean, content: @Composable BoxScope.() -> Unit) {
    Crossfade(on, Modifier.matchParentSize(), animationSpec = tween(320), label = "deskDisplay") { lit ->
        Box(Modifier.fillMaxSize().then(if (lit) Modifier else Modifier.background(Color.Black))) {
            if (lit) content()
        }
    }
}

/** One of the top bar's places (D-115): where it leads, and the pages that count as being there. */
private data class DeskTab(val label: String, val path: List<Dest>, val holds: (Dest) -> Boolean)

private fun onlinePath(place: OnlinePlace) = listOf(Dest.Home, Dest.Online(OnlinePlace.Menu), Dest.Online(place))

private val OnlineHomePath = onlinePath(OnlinePlace.Home)

private val HomeTab = DeskTab("Home", OnlineHomePath) { it == Dest.Online(OnlinePlace.Home) || it is Dest.Online && it.place is OnlinePlace.Shelf }
private val ExploreTab = DeskTab("Explore", onlinePath(OnlinePlace.Explore)) {
    it is Dest.Online && (it.place == OnlinePlace.Explore || it.place is OnlinePlace.Genre || it.place == OnlinePlace.Radio || it.place == OnlinePlace.LiveRadio || it.place is OnlinePlace.LiveGenre)
}
private val LibraryTab = DeskTab("Library", onlinePath(OnlinePlace.Library)) {
    it is Dest.Online && it.place in setOf(
        OnlinePlace.Library, OnlinePlace.Liked, OnlinePlace.Playlists, OnlinePlace.History, OnlinePlace.Recent,
        OnlinePlace.LibraryPlaylists, OnlinePlace.LibraryAlbums, OnlinePlace.LibraryArtists,
    )
}
private val MusicTab = DeskTab("Computer", listOf(Dest.Home, Dest.Music)) { it == Dest.Music }

/**
 * The top bar's places (D-115), the way a computer's music service keeps them: Home, Explore and
 * Library, and the computer's own music when Settings shows it. The place the paper is in is lit
 * with a line beneath it; the deepest page that belongs to a place decides which.
 */
@Composable
private fun DeskTabs(graph: AppGraph, backStack: SnapshotStateList<Dest>, navigator: Navigator) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val haptics = rememberPodiumHaptics()
    val status by graph.online.status.collectAsStateWithLifecycle()
    val showLocal = app.podium.feature.settings.LocalDeskSettings.current?.localMusic ?: true
    val tabs = buildList {
        if (status != null) {
            add(HomeTab)
            if (status?.canExplore == true && status?.canBrowse == true) add(ExploreTab)
            add(LibraryTab)
        }
        if (showLocal || status == null) add(MusicTab)
    }
    val lit = backStack.reversed().firstNotNullOfOrNull { dest -> tabs.firstOrNull { it.holds(dest) } }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        tabs.forEach { tab ->
            val on = tab == lit
            Column(
                Modifier
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        haptics.navigate(forward = true)
                        navigator.jumpTo(tab.path)
                    }
                    .padding(horizontal = Spacing.m),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PodiumText(tab.label, illuminated(if (on) type.rowFocused else type.row, on), if (on) colors.labelPrimary else colors.labelSecondary)
                androidx.compose.foundation.layout.Spacer(Modifier.height(Spacing.xs))
                Box(Modifier.width(28.dp).height(2.dp).background(if (on) colors.labelPrimary else Color.Transparent, ContinuousShape.Capsule))
            }
        }
    }
}

/** The deck's strip (D-112): the playing song, as the mini player; it opens Now Playing. */
@Composable
internal fun BoxScope.DeskNowPlaying(graph: AppGraph, snapshot: PlaybackSnapshot, navigator: Navigator, atmosphere: Atmosphere) {
    val colors = PodiumTheme.colors
    val controller = graph.playbackController
    val glass = colors.style == DisplayStyle.GLASS
    val surface = LocalDisplaySurface.current
    GlassHost(
        modifier = Modifier.matchParentSize(),
        // The strip is frosted over the blurred cover (D-112); nothing more to lay under the mini player.
        content = {},
        functional = {
            val item = snapshot.item
            if (item != null && snapshot.isActive) {
                MiniPlayer(
                    title = item.title,
                    subtitle = item.artistDisplay,
                    artworkUri = item.artworkUri,
                    isPlaying = snapshot.intent == PlayIntent.PLAY,
                    progress = {
                        val duration = item.durationMs ?: 0L
                        if (duration <= 0) 0f else (controller.positionMs().toFloat() / duration).coerceIn(0f, 1f)
                    },
                    onOpen = navigator::showNowPlaying,
                    onPlayPause = controller::togglePlayPause,
                    onNext = controller::next,
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.edge).fillMaxWidth(),
                )
            } else {
                PodiumText("Nothing playing", PodiumTheme.type.footnote, colors.labelTertiary, Modifier.align(Alignment.Center))
            }
        },
    )
}

/**
 * The desk's top bar (D-112), where the window's title bar was: back, the search, and the window's
 * own keys ([actions]). Typing searches online as you type, on the main display's Search.
 */
@Composable
internal fun DeskTopBar(
    graph: AppGraph,
    backStack: SnapshotStateList<Dest>,
    navigator: Navigator,
    requests: SearchRequests,
    actions: (@Composable RowScope.() -> Unit)?,
    /** At the top left, before back: the account (the window brings it). */
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val onlineStatus by graph.online.status.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf("") }
    // Another online service chosen on the top bar (D-113): show its place, not the last one's pages.
    val activeOnline by remember(graph) {
        graph.registry.connectedSources.map { all ->
            all.firstOrNull { it.enabled && it.descriptor.environment == app.podium.sources.api.MusicEnvironment.ONLINE }?.sourceId
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(null)
    var shownOnline by remember { mutableStateOf<app.podium.core.model.SourceId?>(null) }
    LaunchedEffect(activeOnline) {
        val was = shownOnline
        shownOnline = activeOnline
        if (was != null && activeOnline != null && was != activeOnline) {
            text = ""
            navigator.jumpTo(OnlineHomePath)
        }
    }
    // The desk opens on the online service's Home (D-115), not on Podium's menu.
    LaunchedEffect(onlineStatus != null) {
        if (onlineStatus != null && backStack.size == 1 && backStack.first() == Dest.Home) navigator.jumpTo(OnlineHomePath)
    }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.CenterStart),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke(this)
            DeskIconButton(PodiumSymbol.ChevronLeft, "Back", onClick = { navigator.pop() })
            androidx.compose.foundation.layout.Spacer(Modifier.width(Spacing.s))
            DeskTabs(graph, backStack, navigator)
        }
        if (onlineStatus != null) {
            val shape = ContinuousShape.Capsule
            BasicTextField(
                value = text,
                onValueChange = { value ->
                    text = value
                    if (value.isNotBlank()) {
                        requests.request(value)
                        navigator.jumpTo(OnlineSearchPath)
                    }
                },
                singleLine = true,
                textStyle = type.body.copy(color = colors.labelPrimary),
                cursorBrush = SolidColor(colors.labelPrimary),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 56.dp)
                    .width(380.dp)
                    .height(38.dp)
                    // Esc leaves the field (the Wheel's MENU is the next Esc).
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                            focus.clearFocus()
                            true
                        } else false
                    },
                decorationBox = { field ->
                    Row(
                        Modifier.fillMaxSize().deskPane(shape).padding(horizontal = Spacing.l),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Symbol(PodiumSymbol.Search, colors.labelSecondary, size = 20.dp)
                        Box(Modifier.weight(1f).padding(start = Spacing.s), contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) PodiumText("Search songs, artists, albums", type.body, colors.labelTertiary)
                            field()
                        }
                        if (text.isNotEmpty()) {
                            Box(
                                Modifier
                                    .focusProperties { canFocus = false }
                                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { text = "" },
                            ) { Symbol(PodiumSymbol.Close, colors.labelSecondary, size = 18.dp) }
                        }
                    }
                },
            )
        }
        Row(
            Modifier.align(Alignment.CenterEnd),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions?.invoke(this)
            DeskIconButton(PodiumSymbol.Settings, "Settings", onClick = { navigator.jumpTo(listOf(Dest.Home, Dest.Settings)) })
        }
    }
}

private val OnlineSearchPath = listOf(Dest.Home, Dest.Online(OnlinePlace.Menu), Dest.Online(OnlinePlace.Search))

/**
 * The deck's right side (D-112): the volume, the heart and the song's album, the keys a computer's
 * player keeps beside the transport. The Wheel still does all of it; these are for the mouse.
 */
@Composable
internal fun DeskControls(graph: AppGraph, snapshot: PlaybackSnapshot, navigator: Navigator) {
    val colors = PodiumTheme.colors
    val item = snapshot.item
    val haptics = rememberPodiumHaptics()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val volume by graph.volume.state.collectAsStateWithLifecycle()
    val favorites by graph.favorites.favorites.collectAsStateWithLifecycle()
    val liked = item != null && item.trackId in favorites
    Row(
        Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Row(
            Modifier.height(36.dp).deskPane(ContinuousShape.Capsule).padding(horizontal = Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(if (volume.fraction <= 0f) PodiumSymbol.VolumeDown else PodiumSymbol.VolumeUp, colors.labelPrimary, size = 18.dp)
            androidx.compose.foundation.layout.Spacer(Modifier.width(Spacing.s))
            VolumeSlider(volume.fraction, enabled = !volume.isFixed) { fraction ->
                // One step at a time, as the Wheel turns it: a step's size is the player's to decide.
                val target = (fraction * volume.max).roundToInt().coerceIn(0, volume.max)
                val controller = graph.volume
                val up = target > controller.state.value.level
                repeat(volume.max.coerceAtMost(200)) {
                    val level = controller.state.value.level
                    if (if (up) level >= target else level <= target) return@VolumeSlider
                    controller.step(if (up) 1 else -1)
                    if (controller.state.value.level == level) return@VolumeSlider
                }
            }
        }
        if (item != null) {
            DeskIconButton(
                PodiumSymbol.Favorite,
                if (liked) "Remove from favorites" else "Add to favorites",
                onClick = {
                    haptics.favorite(on = !liked)
                    graph.favorites.toggle(item.trackId)
                },
                filled = liked,
            )
            DeskIconButton(PodiumSymbol.Album, "Go to album", onClick = {
                scope.launch {
                    val track = graph.songPages.of(item.trackId) ?: return@launch
                    val album = track.album
                    val id = album?.id ?: return@launch
                    // The album in the song's own environment (D-34).
                    when (graph.registry.get(id.sourceId)?.descriptor?.environment) {
                        app.podium.sources.api.MusicEnvironment.LOCAL -> navigator.push(Dest.Album(id))
                        app.podium.sources.api.MusicEnvironment.ONLINE -> navigator.push(
                            Dest.Online(OnlinePlace.Collection(app.podium.core.model.PlaylistId(id.value), album.title, isAlbum = true)),
                        )
                        null -> Unit
                    }
                }
            })
        }
    }
}

/** A short volume bar: click or drag anywhere on it. */
@Composable
private fun VolumeSlider(fraction: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    val colors = PodiumTheme.colors
    var width by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(1) }
    val set = androidx.compose.runtime.rememberUpdatedState(onChange)
    Box(
        Modifier
            .width(110.dp)
            .height(24.dp)
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .then(
                if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                    detectTapGestures { set.value((it.x / width).coerceIn(0f, 1f)) }
                }.pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ -> set.value((change.position.x / width).coerceIn(0f, 1f)) }
                },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(4.dp).background(colors.labelPrimary.copy(alpha = 0.18f), ContinuousShape.Capsule))
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(colors.labelPrimary, ContinuousShape.Capsule))
    }
}

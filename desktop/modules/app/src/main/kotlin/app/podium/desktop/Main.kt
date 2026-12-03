package app.podium.desktop

import androidx.activity.compose.BackDispatcher
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.podium.core.designsystem.shell.DeviceForm
import app.podium.core.designsystem.shell.DeskIconButton
import app.podium.core.designsystem.symbol.PodiumSymbol
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import app.podium.AppGraph
import app.podium.PodiumApp
import app.podium.core.interaction.InputRouter
import app.podium.core.interaction.PodiumInput
import app.podium.core.interaction.WheelButton
import app.podium.sources.api.CapabilityAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.system.exitProcess

/**
 * Podium on Windows: the same device (D-26) in a window. The mouse works the Wheel as a finger
 * does; the mouse wheel turns it; the keyboard has its buttons (see [KeyWheel]).
 */
fun main() {
    // Before any connection opens: the JDK otherwise drops the "Origin" header, and YouTube Music
    // refuses every signed-in request without it (the build's jvmArgs say the same).
    System.setProperty("sun.net.http.allowRestrictedHeaders", "true")
    // The boot spells this build's own name (D-117).
    app.podium.core.designsystem.shell.DesktopWordmark = APP_NAME
    runPodium()
}

@OptIn(ExperimentalComposeUiApi::class)
private fun runPodium() = application {
    val graph = remember { AppGraph() }
    val router = remember { InputRouter() }
    val keys = remember { KeyWheel(router) }
    val turnOff = {
        graph.prepareToTurnOff()
        exitApplication()
        // libVLC's threads shouldn't keep the process alive once the window is gone.
        Thread({ Thread.sleep(1_500); exitProcess(0) }, "podium-exit").apply { isDaemon = true }.start()
    }
    LaunchedEffect(Unit) { graph.startListening() }
    // Light or dark (D-112): dark to begin with, like the Podium on the phone; kept between runs.
    val prefs = remember { java.util.prefs.Preferences.userRoot().node("app/podium/desktop") }
    var dark by remember { mutableStateOf(prefs.getBoolean("dark", true)) }
    // The computer's own music in the side display (D-112): hidden until Settings shows it.
    var localMusic by remember { mutableStateOf(prefs.getBoolean("localMusic", false)) }
    var sidebarWidth by remember { mutableStateOf(prefs.getFloat("sidebarWidth", 0f)) }
    val state = rememberWindowState(size = DpSize(1280.dp, 720.dp), position = WindowPosition.PlatformDefault)
    Window(
        onCloseRequest = turnOff,
        // The owner's name for this build (D-117); it is still Podium underneath, and says so.
        title = APP_NAME,
        icon = painterResource("podium-icon.png"),
        state = state,
        onKeyEvent = keys::onKey,
    ) {
        window.minimumSize = java.awt.Dimension(960, 540)
        // The title bar takes the app's colour, so there's no white strip above it (D-112).
        LaunchedEffect(dark) { TitleBar.tint(window, dark) }
        Box(
            Modifier.fillMaxSize().onPointerEvent(PointerEventType.Scroll) { event ->
                // Something that scrolls by itself (the side display's places) keeps its scroll.
                if (event.changes.any { it.isConsumed }) return@onPointerEvent
                keys.scroll(event.changes.sumOf { it.scrollDelta.y.toDouble() }.toFloat())
            },
        ) {
            val deskSettings = app.podium.feature.settings.DeskSettings(
                dark = dark,
                toggleDark = {
                    dark = !dark
                    prefs.putBoolean("dark", dark)
                },
                addFolder = { chooseFolder { graph.localSource.addRoot(it) } },
                localMusic = localMusic,
                toggleLocalMusic = {
                    localMusic = !localMusic
                    prefs.putBoolean("localMusic", localMusic)
                },
                sidebarWidth = sidebarWidth,
                setSidebarWidth = {
                    sidebarWidth = it
                    prefs.putFloat("sidebarWidth", it)
                },
            )
            androidx.compose.runtime.CompositionLocalProvider(app.podium.feature.settings.LocalDeskSettings provides deskSettings) {
            PodiumApp(
                graph,
                onSourceAction = { action ->
                    when (action) {
                        is CapabilityAction.SignIn -> graph.onlineService.signIn()
                        // Windows needs no permission for music folders, and no app to install.
                        is CapabilityAction.RequestPermission -> graph.onPermissionsChanged()
                        is CapabilityAction.InstallApp -> Unit
                    }
                },
                onTurnOff = turnOff,
                inputRouter = router,
                // The wide, 16:9 Podium (D-112).
                form = DeviceForm.DESK,
                darkTheme = dark,
                // The account on the top bar (D-112); light/dark and adding a folder live in Settings.
                // …and beside it the online services, one click apart (D-113).
                deskAccount = {
                    app.podium.DeskAccount(app.podium.rememberActiveOnline(graph), graph)
                    app.podium.DeskServices(graph)
                },
            )
            }
        }
    }
}

/** The system's folder chooser, then [then] with the folder picked (if any). */
private fun chooseFolder(then: (File) -> Unit) {
    SwingUtilities.invokeLater {
        val chooser = JFileChooser(File(System.getProperty("user.home"), "Music")).apply {
            dialogTitle = "Add a music folder"
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) then(chooser.selectedFile)
    }
}

/**
 * The Wheel on a keyboard and mouse (interaction-model.md §2: every input device produces the same
 * semantic input). ↑/↓ and the mouse wheel turn it; Enter is the centre (held: the long press);
 * Space plays or pauses; ←/→ are previous and next (held: scan); Esc and Backspace are MENU (held:
 * Home); the keyboard's media keys work too.
 */
private class KeyWheel(private val router: InputRouter) {
    private val scope = CoroutineScope(Dispatchers.Main)
    private val held = HashMap<WheelButton, Job>()
    private val longPressed = HashSet<WheelButton>()
    private var scrolled = 0f

    fun press(button: WheelButton) {
        router.dispatch(PodiumInput.Press(button))
    }

    fun scroll(delta: Float) {
        scrolled += delta
        val detents = scrolled.roundToInt()
        if (detents != 0) {
            scrolled -= detents
            router.dispatch(PodiumInput.Rotate(detents, velocity = abs(detents) * 8f))
        }
    }

    fun onKey(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        val up = event.type == KeyEventType.KeyUp
        when (event.key) {
            Key.DirectionDown -> if (down) router.dispatch(PodiumInput.Rotate(1, velocity = 6f))
            Key.DirectionUp -> if (down) router.dispatch(PodiumInput.Rotate(-1, velocity = 6f))
            Key.MediaPlayPause -> if (down) press(WheelButton.PLAY_PAUSE)
            Key.MediaNext -> if (down) press(WheelButton.NEXT)
            Key.MediaPrevious -> if (down) press(WheelButton.PREVIOUS)
            Key.Escape -> if (down && !BackDispatcher.dispatch()) hold(WheelButton.MENU, true) else if (up) hold(WheelButton.MENU, false)
            else -> {
                val button = when (event.key) {
                    Key.Enter, Key.NumPadEnter -> WheelButton.CENTER
                    Key.Spacebar -> WheelButton.PLAY_PAUSE
                    Key.DirectionLeft -> WheelButton.PREVIOUS
                    Key.DirectionRight -> WheelButton.NEXT
                    Key.Backspace -> WheelButton.MENU
                    else -> return false
                }
                if (down) hold(button, true) else if (up) hold(button, false)
            }
        }
        return true
    }

    /** A press on release, or a long press once held (then a release), as the Wheel's own tracker. */
    private fun hold(button: WheelButton, isDown: Boolean) {
        if (isDown) {
            if (held.containsKey(button)) return // the key's auto-repeat
            held[button] = scope.launch {
                delay(LONG_PRESS_MS)
                longPressed += button
                router.dispatch(PodiumInput.LongPress(button))
            }
        } else {
            val job = held.remove(button) ?: return
            job.cancel()
            if (longPressed.remove(button)) router.dispatch(PodiumInput.Release(button)) else press(button)
        }
    }

    private companion object {
        const val LONG_PRESS_MS = 500L
    }
}

/** What this build is called on Windows (D-117): the window, the installer, the Start menu. */
const val APP_NAME = "pluggereproducer.yy"

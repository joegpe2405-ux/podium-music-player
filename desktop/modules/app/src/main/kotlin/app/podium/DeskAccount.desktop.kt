package app.podium

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podium.core.designsystem.artwork.ArtworkImage
import app.podium.core.designsystem.shell.deskPane
import app.podium.core.designsystem.symbol.PodiumSymbol
import app.podium.core.designsystem.symbol.Symbol
import app.podium.core.designsystem.theme.PodiumTheme
import app.podium.core.designsystem.theme.Spacing
import app.podium.core.designsystem.tonal.ContinuousShape
import app.podium.core.designsystem.type.PodiumText
import app.podium.sources.api.AuthState
import app.podium.sources.api.MusicSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The account, at the top left of the desk (D-112): the signed-in account's picture and name, or
 * an empty portrait while signed out. Pointing at it (or clicking) opens a small panel to sign in
 * through the browser, or to sign out.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DeskAccount(source: MusicSource, graph: AppGraph) {
    val auth = source.auth ?: return
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val state by auth.state.collectAsStateWithLifecycle()
    val identities by auth.identities.collectAsStateWithLifecycle()
    val browser = remember(source) { BrowserSignIn(source, graph.appScope) }
    val signing by browser.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val signedIn = state as? AuthState.SignedIn
    LaunchedEffect(signedIn?.accountKey) { if (signedIn != null && identities.isEmpty()) auth.refreshIdentities() }
    val me = identities.firstOrNull { it.selected } ?: identities.firstOrNull()
    val name = me?.name ?: signedIn?.accountName
    val picture = me?.artworkUrl

    var open by remember { mutableStateOf(false) }
    var pointed by remember { mutableStateOf(false) }
    // A source that signs in with a form of its own (D-113: Spotify's Client ID) instead of a web page.
    val fields = if (auth.webSignIn == null) auth.signInFields else emptyList()
    val typing = fields.isNotEmpty() && signedIn == null
    LaunchedEffect(graph) { graph.openAccount.collect { open = true } }
    // The panel stays while the pointer is on the key or on the panel, and a moment after it leaves.
    LaunchedEffect(pointed) {
        if (pointed) open = true else if (signing !is BrowserSignIn.State.Waiting && !typing) {
            delay(450)
            open = false
        }
    }
    val hover = Modifier
        .onPointerEvent(PointerEventType.Enter) { pointed = true }
        .onPointerEvent(PointerEventType.Exit) { pointed = false }

    Box {
        Row(
            Modifier
                .height(36.dp)
                .deskPane(ContinuousShape.Capsule)
                .then(hover)
                .focusProperties { canFocus = false }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { open = true }
                .padding(start = 3.dp, end = Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Portrait(picture, name, 30)
            Spacer(Modifier.width(Spacing.s))
            PodiumText(name ?: "Sign in", type.footnote, colors.labelPrimary, Modifier.widthIn(max = 160.dp))
        }
        if (open) {
            Popup(
                offset = IntOffset(0, 44),
                onDismissRequest = { if (!pointed) open = false },
                // A form needs the keyboard.
                properties = PopupProperties(focusable = typing),
            ) {
                Column(
                    Modifier
                        .then(hover)
                        .width(300.dp)
                        // Over the busy displays the panel is nearly solid, so its text always reads.
                        .background(colors.canvas.copy(alpha = 0.96f), ContinuousShape(18.dp))
                        .deskPane(ContinuousShape(18.dp))
                        .padding(Spacing.l),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Portrait(picture, name, 44)
                        Spacer(Modifier.width(Spacing.m))
                        Column {
                            PodiumText(name ?: "Not signed in", type.rowFocused, colors.labelPrimary)
                            PodiumText(source.descriptor.displayName, type.footnote, colors.labelSecondary)
                        }
                    }
                    when {
                        signedIn != null -> {
                            if (me?.detail != null) PodiumText(me.detail!!, type.footnote, colors.labelSecondary)
                            PanelButton("Sign out", primary = false) {
                                scope.launch { auth.signOut() }
                                open = false
                            }
                        }
                        typing -> FieldSignIn(source, fields, state)
                        signing is BrowserSignIn.State.Waiting -> {
                            val firefox = (signing as BrowserSignIn.State.Waiting).firefox
                            PodiumText(
                                if (firefox) "Sign in in the browser window that opened (if you already are, just wait a moment). Podium notices by itself and comes back signed in."
                                else "Podium can only pick up a sign-in from Firefox or a browser built on it (Zen, Floorp, LibreWolf). With Chrome, Edge, Opera or Brave, paste the session instead.",
                                type.footnote, colors.labelSecondary, maxLines = 4,
                            )
                            PanelButton("Cancel", primary = false) { browser.cancel() }
                        }
                        else -> {
                            PodiumText(
                                (signing as? BrowserSignIn.State.Failed)?.message
                                    ?: "Sign in to see your library, liked songs, playlists and history.",
                                type.footnote, colors.labelSecondary, maxLines = 4,
                            )
                            PanelButton("Sign in with your browser", primary = true) { browser.start() }
                            PanelButton("Paste a session instead", primary = false) {
                                open = false
                                DesktopSignIn.show(source, graph.appScope)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Signing in with the fields the source asks for (D-113), then its own approval in the browser.
 * Provider-neutral: the labels and hints are the source's.
 */
@Composable
private fun FieldSignIn(source: MusicSource, fields: List<app.podium.sources.api.SetupField>, state: AuthState) {
    val auth = source.auth ?: return
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val scope = rememberCoroutineScope()
    val values = remember(source) { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    var problem by remember(source) { mutableStateOf<String?>(null) }
    fields.forEach { field ->
        PodiumText(field.label, type.footnote, colors.labelPrimary)
        if (field.hint.isNotEmpty()) PodiumText(field.hint, type.footnote, colors.labelSecondary, maxLines = 6)
        androidx.compose.foundation.text.BasicTextField(
            value = values[field.key].orEmpty(),
            onValueChange = { values[field.key] = it.trim() },
            singleLine = true,
            textStyle = type.body.copy(color = colors.labelPrimary),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.labelPrimary),
            modifier = Modifier.fillMaxWidth().height(36.dp),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().height(36.dp)
                        .background(colors.canvas, ContinuousShape(10.dp))
                        .background(colors.labelPrimary.copy(alpha = 0.08f), ContinuousShape(10.dp))
                        .padding(horizontal = Spacing.m),
                    contentAlignment = Alignment.CenterStart,
                ) { inner() }
            },
        )
    }
    val message = when (state) {
        AuthState.SigningIn -> "Approve Podium in the browser window that opened, then come back here."
        is AuthState.Rejected -> state.reason
        AuthState.Expired -> "Your sign-in expired. Sign in again."
        else -> problem
    }
    if (message != null) PodiumText(message, type.footnote, colors.labelSecondary, maxLines = 5)
    if (state == AuthState.SigningIn) return
    PanelButton("Sign in with your browser", primary = true) {
        problem = null
        scope.launch {
            val result = auth.signIn(values.toMap())
            if (result is app.podium.sources.api.SignInResult.Refused && result.problem == app.podium.sources.api.SetupProblem.MISSING_FIELD) {
                problem = "Fill in ${fields.first().label} first."
            } else if (result is app.podium.sources.api.SignInResult.Refused && auth.state.value !is AuthState.Rejected) {
                problem = "That ${fields.first().label} doesn't look right. Copy it again from the app's page."
            }
        }
    }
}

/** The account's picture, or an empty portrait while there's none. */
@Composable
private fun Portrait(picture: String?, name: String?, size: Int) {
    val colors = PodiumTheme.colors
    if (picture != null) {
        ArtworkImage(picture, size.dp, fallbackText = name ?: "", round = true)
    } else {
        Box(
            Modifier.size(size.dp).clip(CircleShape).background(colors.labelPrimary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) { Symbol(PodiumSymbol.Person, colors.labelSecondary, size = (size * 0.6f).dp) }
    }
}

@Composable
private fun PanelButton(label: String, primary: Boolean, onClick: () -> Unit) {
    val colors = PodiumTheme.colors
    Box(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .then(
                if (primary) Modifier.background(colors.labelPrimary, ContinuousShape.Capsule)
                else Modifier.background(colors.labelPrimary.copy(alpha = 0.08f), ContinuousShape.Capsule),
            )
            .focusProperties { canFocus = false }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        PodiumText(label, PodiumTheme.type.footnote, if (primary) colors.canvas else colors.labelPrimary)
    }
}

package app.podium

import app.podium.sources.api.MusicSource
import app.podium.sources.api.SetupProblem
import app.podium.sources.api.SignInResult
import app.podium.sources.api.WebSignIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.io.File
import java.net.URI

/**
 * Signing in from the account key on the top bar (D-112): Podium opens the provider's page in the
 * listener's browser, they sign in there as they always do (or already are), and Podium notices the
 * session in the cookie store of a Firefox-family browser (Firefox, Zen, Floorp, LibreWolf...;
 * [FirefoxSession]) and signs in with it by itself. Nothing to copy. Chrome, Edge and the browsers
 * built on them seal their cookies to themselves, so with those the paste ([DesktopSignIn]) is the way.
 */
internal class BrowserSignIn(private val source: MusicSource, private val scope: CoroutineScope) {

    sealed interface State {
        data object Idle : State
        /** The page is open; Podium is watching for the session. [firefox] false: no Firefox-family browser to read. */
        data class Waiting(val firefox: Boolean) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> get() = _state
    private var watching: Job? = null

    fun start() {
        val flow = source.auth?.webSignIn ?: return
        watching?.cancel()
        // The listener's own browser, whichever it is: a Firefox-family one (Firefox, Zen, Floorp...)
        // can be read; with only Chrome or Edge, the paste is the way.
        val readable = FirefoxSession.available()
        runCatching {
            val exe = if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) null else firefox()
            if (exe != null) ProcessBuilder(exe.absolutePath, flow.startUrl).start()
            else Desktop.getDesktop().browse(URI(flow.startUrl))
        }.onFailure {
            // Already signed in there, or they'll open it themselves: the session is still picked up.
            if (readable) return@onFailure
            _state.value = State.Failed("Couldn't open the browser. Open ${host(flow.cookieOrigin)} yourself, sign in, then try again.")
            return
        }
        _state.value = State.Waiting(firefox = readable)
        watching = scope.launch(Dispatchers.IO) { watch(flow) }
    }

    fun cancel() {
        watching?.cancel()
        _state.value = State.Idle
    }

    private suspend fun watch(flow: WebSignIn) {
        val domain = host(flow.cookieOrigin).split('.').takeLast(2).joinToString(".")
        // A session Firefox already had may be an old one the service no longer takes; only a
        // session that changes after that is tried again.
        var tried: String? = null
        var refused: SetupProblem? = null
        val until = System.currentTimeMillis() + WATCH_MS
        while (System.currentTimeMillis() < until) {
            val found = FirefoxSession.read(domain, flow.doneWhenCookies)
            if (found is FirefoxSession.Result.Found && found.cookieHeader != tried) {
                tried = found.cookieHeader
                when (val result = runCatching { source.auth?.signIn(mapOf(WebSignIn.SESSION_KEY to found.cookieHeader)) }.getOrNull()) {
                    SignInResult.SignedIn -> {
                        _state.value = State.Idle
                        return
                    }
                    // Keep watching: the sign-in may still be finishing, or this was an old session.
                    is SignInResult.Refused -> refused = result.problem
                    else -> Unit
                }
            }
            delay(POLL_MS)
        }
        val site = host(flow.cookieOrigin)
        _state.value = State.Failed(
            when (refused) {
                null -> "Podium didn't see a sign-in in your browser. Sign in at $site in Firefox (or Zen, Floorp, LibreWolf) and try again, or paste the session from another browser."
                SetupProblem.UNREACHABLE -> "Podium found your browser's sign-in but couldn't reach $site. Check the internet connection and try again."
                else -> "Podium found a sign-in in your browser, but $site didn't take it. Open $site there, check that your account shows at the top right, then try again."
            },
        )
    }

    /** Firefox itself, if it's installed in one of its usual places. */
    private fun firefox(): File? {
        val roots = listOfNotNull(System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)"), System.getenv("LOCALAPPDATA"))
        return roots.map { File(it, "Mozilla Firefox/firefox.exe") }.firstOrNull { it.isFile }
            ?: listOf("/usr/bin/firefox", "/Applications/Firefox.app/Contents/MacOS/firefox").map(::File).firstOrNull { it.isFile }
    }

    private fun host(origin: String) = runCatching { URI(origin).host }.getOrNull() ?: origin

    private companion object {
        const val POLL_MS = 2_500L
        const val WATCH_MS = 5 * 60_000L
    }
}

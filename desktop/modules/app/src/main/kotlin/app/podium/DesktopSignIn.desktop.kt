package app.podium

import app.podium.sources.api.MusicSource
import app.podium.sources.api.SignInResult
import app.podium.sources.api.WebSignIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.awt.BorderLayout
import java.awt.Desktop
import java.awt.Dimension
import java.awt.FlowLayout
import java.net.URI
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.SwingUtilities

/**
 * Signing in to the online service on Windows (D-37). The phone shows the provider's page in a
 * locked-down web view and keeps the session it leaves; a desktop JVM has no web view, so the
 * listener signs in in their own browser. With Firefox that's one click: Podium reads Firefox's
 * session for the site (D-112, [FirefoxSession]). Any other browser: paste the request's Cookie
 * header. Podium never sees the password; the session is sealed like any other secret.
 */
internal object DesktopSignIn {
    private var open: JDialog? = null

    fun show(source: MusicSource, scope: CoroutineScope) {
        val flow = source.auth?.webSignIn ?: return
        SwingUtilities.invokeLater {
            open?.let { it.toFront(); return@invokeLater }
            open = dialog(source, flow, scope).also { it.isVisible = true }
        }
    }

    private fun dialog(source: MusicSource, flow: WebSignIn, scope: CoroutineScope): JDialog {
        val d = JDialog()
        d.title = flow.title
        d.defaultCloseOperation = JDialog.DISPOSE_ON_CLOSE
        d.addWindowListener(object : java.awt.event.WindowAdapter() {
            override fun windowClosed(e: java.awt.event.WindowEvent) {
                open = null
            }
        })
        val site = host(flow.cookieOrigin)
        val body = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createEmptyBorder(16, 16, 8, 16)
        }
        fun row(vararg parts: java.awt.Component) = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            alignmentX = 0f
            parts.forEachIndexed { i, part ->
                if (i > 0) add(javax.swing.Box.createHorizontalStrut(8))
                add(part)
            }
        }
        fun text(html: String) = JLabel("<html><body style='width: 440px'>$html</body></html>").apply { alignmentX = 0f }

        val status = text(" ")
        // A longer message grows the dialog rather than pushing the rest out of sight.
        status.addPropertyChangeListener("text") { SwingUtilities.invokeLater { d.pack() } }
        val busy = mutableListOf<JButton>()
        // Every way in ends here: the source checks the session and seals it.
        fun submit(session: String) {
            busy.forEach { it.isEnabled = false }
            status.text = "<html>Checking…</html>"
            scope.launch {
                val result = runCatching { source.auth?.signIn(mapOf(WebSignIn.SESSION_KEY to session)) }.getOrNull()
                SwingUtilities.invokeLater {
                    when (result) {
                        SignInResult.SignedIn -> d.dispose()
                        is SignInResult.Refused -> status.text = "<html><body style='width: 440px'>${WebSignInChecks.failureText(result.problem)}</body></html>"
                        null -> status.text = "<html><body style='width: 440px'>Couldn't check the session just now. Check the connection, then try again.</body></html>"
                    }
                    busy.forEach { it.isEnabled = true }
                }
            }
        }

        // The easy way (D-112): sign in in Firefox, then one click.
        body.add(text("<b>Sign in with Firefox</b>"))
        body.add(javax.swing.Box.createVerticalStrut(6))
        body.add(text("1. Open <b>$site</b> in Firefox and sign in with your Google account, as you normally would.<br>2. Come back here and choose <b>Use my Firefox sign-in</b>."))
        body.add(javax.swing.Box.createVerticalStrut(10))
        val openPage = JButton("Open $site").apply {
            addActionListener { runCatching { Desktop.getDesktop().browse(URI(flow.startUrl)) } }
        }
        val useFirefox = JButton("Use my Firefox sign-in").also { busy += it }
        useFirefox.addActionListener {
            useFirefox.isEnabled = false
            status.text = "<html>Looking for Firefox's sign-in…</html>"
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val found = FirefoxSession.read(registrable(site), flow.doneWhenCookies)
                SwingUtilities.invokeLater {
                    useFirefox.isEnabled = true
                    when (found) {
                        is FirefoxSession.Result.Found -> submit(found.cookieHeader)
                        is FirefoxSession.Result.Missing -> status.text = "<html><body style='width: 440px'>" + when (found.why) {
                            FirefoxSession.Miss.NO_FIREFOX -> "Firefox isn't set up for this Windows user. Sign in to $site in Firefox, or use another browser below."
                            FirefoxSession.Miss.NOT_SIGNED_IN -> "Firefox isn't signed in to $site yet. Sign in there, wait until you see your music, then try again."
                            FirefoxSession.Miss.UNREADABLE -> "Couldn't read Firefox's sign-in. Close Firefox, then try again."
                        } + "</body></html>"
                    }
                }
            }
        }
        body.add(row(openPage, useFirefox))
        body.add(javax.swing.Box.createVerticalStrut(8))
        body.add(status)
        body.add(javax.swing.Box.createVerticalStrut(8))

        // Any other browser: the Cookie header, pasted (folded away until asked for).
        val field = JPasswordField().apply { maximumSize = Dimension(Int.MAX_VALUE, 28); preferredSize = Dimension(440, 28); alignmentX = 0f }
        val signIn = JButton("Sign in").also { busy += it }
        val manual = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            alignmentX = 0f
            isVisible = false
            add(text(
                "<ol style='margin-left: 16px'>" +
                    "<li>Sign in at <b>$site</b> in your browser.</li>" +
                    "<li>Press F12, open the Network tab and reload the page.</li>" +
                    "<li>In the list, click a request whose domain is <b>$site</b> (not an image or font).</li>" +
                    "<li>Under Request Headers, right-click <b>Cookie</b>, copy its value, and paste it here.</li>" +
                    "</ol>",
            ))
            add(field)
            add(javax.swing.Box.createVerticalStrut(6))
            add(row(signIn))
        }
        val other = JButton("Use another browser instead").apply {
            isBorderPainted = false
            isContentAreaFilled = false
            foreground = java.awt.Color(0x2F5FD0)
            alignmentX = 0f
            addActionListener {
                manual.isVisible = !manual.isVisible
                d.pack()
            }
        }
        body.add(other)
        body.add(manual)
        body.add(javax.swing.Box.createVerticalStrut(8))
        body.add(text("<small>Podium never sees your password. The session is kept sealed on this computer; signing out removes it.</small>"))

        signIn.addActionListener {
            val session = cookieHeader(String(field.password))
            if (session == null || !hasSessionCookie(session, flow.doneWhenCookies)) {
                status.text = "<html><body style='width: 440px'>That isn't a signed-in session. Copy the Cookie value of a request to $site after signing in, then try again.</body></html>"
                return@addActionListener
            }
            submit(session)
        }
        val buttons = JPanel(FlowLayout(FlowLayout.RIGHT)).apply {
            add(JButton("Cancel").apply { addActionListener { d.dispose() } })
        }
        d.contentPane.add(body, BorderLayout.CENTER)
        d.contentPane.add(buttons, BorderLayout.SOUTH)
        d.rootPane.defaultButton = useFirefox
        d.pack()
        d.setLocationRelativeTo(null)
        return d
    }

    /** "music.youtube.com" → "youtube.com": the cookies the site's requests carry. */
    private fun registrable(host: String) = host.split('.').takeLast(2).joinToString(".")

    /**
     * The Cookie header out of whatever was copied: the bare value, "Cookie: …", a header block,
     * or the JSON a browser's "Copy all" gives. Null if there's no cookie in it.
     */
    internal fun cookieHeader(pasted: String): String? {
        val text = pasted.trim()
        Regex("\"[Cc]ookie\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text)?.let { return it.groupValues[1].trim() }
        Regex("\"name\"\\s*:\\s*\"[Cc]ookie\"\\s*,\\s*\"value\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text)?.let { return it.groupValues[1].trim() }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        lines.firstOrNull { it.startsWith("cookie:", ignoreCase = true) }?.let { return it.substringAfter(':').trim() }
        return lines.joinToString("").takeIf { '=' in it }
    }

    private fun host(origin: String) = runCatching { URI(origin).host }.getOrNull() ?: origin

    private fun hasSessionCookie(header: String, names: Set<String>): Boolean =
        header.split(';').any { it.substringBefore('=').trim() in names }
}

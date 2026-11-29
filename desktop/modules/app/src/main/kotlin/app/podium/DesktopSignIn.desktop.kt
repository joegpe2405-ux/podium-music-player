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
 * listener signs in in their own browser and pastes the session (the request's Cookie header)
 * here. Podium never sees the password; the session is sealed like any other secret.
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
        val body = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createEmptyBorder(16, 16, 8, 16)
        }
        val steps = """
            <html><body style='width: 420px'>
            <p>Sign in in your browser, then bring the session back to Podium.</p>
            <ol>
            <li>Open the sign-in page and sign in to your account.</li>
            <li>Once you see your music, open the browser's developer tools (F12), then the Network tab, and reload the page.</li>
            <li>Choose any request to <b>${host(flow.cookieOrigin)}</b> and copy its <b>Cookie</b> request header.</li>
            <li>Paste it below and choose Sign in.</li>
            </ol>
            <p>Podium never sees your password. The session is kept sealed on this computer; signing out removes it.</p>
            </body></html>
        """.trimIndent()
        body.add(JLabel(steps))
        val field = JPasswordField().apply { maximumSize = Dimension(Int.MAX_VALUE, 28); preferredSize = Dimension(440, 28) }
        body.add(field)
        val status = JLabel(" ")
        body.add(status)

        val openPage = JButton("Open sign-in page").apply {
            addActionListener { runCatching { Desktop.getDesktop().browse(URI(flow.startUrl)) } }
        }
        val signIn = JButton("Sign in")
        signIn.addActionListener {
            val session = String(field.password).trim().removePrefix("cookie:").removePrefix("Cookie:").trim()
            if (!hasSessionCookie(session, flow.doneWhenCookies)) {
                status.text = "That isn't a signed-in session. Copy the whole Cookie header after signing in, then try again."
                return@addActionListener
            }
            signIn.isEnabled = false
            status.text = "Checking…"
            scope.launch {
                val result = runCatching { source.auth?.signIn(mapOf(WebSignIn.SESSION_KEY to session)) }.getOrNull()
                SwingUtilities.invokeLater {
                    when (result) {
                        SignInResult.SignedIn -> d.dispose()
                        is SignInResult.Refused -> {
                            status.text = "<html>${WebSignInChecks.failureText(result.problem)}</html>"
                            signIn.isEnabled = true
                        }
                        null -> {
                            status.text = "Couldn't check the session just now. Check the connection, then try again."
                            signIn.isEnabled = true
                        }
                    }
                }
            }
        }
        val buttons = JPanel(FlowLayout(FlowLayout.RIGHT)).apply {
            add(openPage)
            add(JButton("Cancel").apply { addActionListener { d.dispose() } })
            add(signIn)
        }
        d.contentPane.add(body, BorderLayout.CENTER)
        d.contentPane.add(buttons, BorderLayout.SOUTH)
        d.rootPane.defaultButton = signIn
        d.pack()
        d.setLocationRelativeTo(null)
        return d
    }

    private fun host(origin: String) = runCatching { URI(origin).host }.getOrNull() ?: origin

    private fun hasSessionCookie(header: String, names: Set<String>): Boolean =
        header.split(';').any { it.substringBefore('=').trim() in names }
}

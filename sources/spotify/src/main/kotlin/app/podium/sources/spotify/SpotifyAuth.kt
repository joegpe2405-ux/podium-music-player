package app.podium.sources.spotify

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The Web API grant for the listener's own app: short-lived [accessToken], long-lived [refreshToken]. */
data class SpotifyTokens(val accessToken: String, val refreshToken: String, val expiresAtMillis: Long)

/**
 * Authorization Code with PKCE (D-113), for the listener's own Spotify app (its Client ID): no
 * secret is involved, so nothing secret ships with Podium. The listener approves in their browser;
 * Spotify sends the browser back to [REDIRECT_URI], where a one-shot local server picks up the code.
 */
class SpotifyAuthorizer(
    private val transport: SpotifyTransport,
    private val openBrowser: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    sealed interface Result {
        data class Granted(val tokens: SpotifyTokens) : Result
        data class Refused(val reason: String) : Result
    }

    /** Ask the listener to approve [clientId]; waits up to [timeoutMillis] for them. */
    suspend fun authorize(clientId: String, timeoutMillis: Long = 5 * 60_000L): Result {
        val verifier = randomUrlSafe(64)
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val state = randomUrlSafe(16)
        val answer = CompletableDeferred<Map<String, String>>()
        val server = try {
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), REDIRECT_PORT), 0)
        } catch (e: java.io.IOException) {
            return Result.Refused("Port $REDIRECT_PORT on this computer is busy. Close the app using it and try again.")
        }
        server.createContext("/login") { exchange ->
            val query = parseQuery(exchange.requestURI.rawQuery.orEmpty())
            val ok = query["state"] == state && query["code"] != null
            val page = if (ok) DONE_PAGE else FAILED_PAGE
            val bytes = page.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            if (query["state"] == state) answer.complete(query)
        }
        server.start()
        try {
            val url = AUTHORIZE_URL + "?" + form(
                "client_id" to clientId,
                "response_type" to "code",
                "redirect_uri" to REDIRECT_URI,
                "code_challenge_method" to "S256",
                "code_challenge" to challenge,
                "state" to state,
                "scope" to SCOPES.joinToString(" "),
            )
            openBrowser(url)
            val query = withTimeoutOrNull(timeoutMillis) { answer.await() }
                ?: return Result.Refused("Spotify didn't answer in time. Try signing in again.")
            query["error"]?.let { error ->
                return Result.Refused(
                    if (error == "access_denied") "You didn't approve Podium in Spotify." else "Spotify refused the sign-in ($error). Check the Client ID and the redirect URI.",
                )
            }
            val code = query["code"] ?: return Result.Refused("Spotify didn't send a sign-in code. Try again.")
            val response = transport.send(
                "POST", TOKEN_URL, mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                form(
                    "grant_type" to "authorization_code",
                    "code" to code,
                    "redirect_uri" to REDIRECT_URI,
                    "client_id" to clientId,
                    "code_verifier" to verifier,
                ).toByteArray(),
            )
            return tokensOf(response, previousRefresh = null)?.let { Result.Granted(it) }
                ?: Result.Refused("Spotify refused the sign-in (${response.code}). Check that the app's redirect URI is $REDIRECT_URI.")
        } finally {
            server.stop(0)
        }
    }

    /** A fresh access token, or null when the grant was withdrawn (sign in again). */
    suspend fun refresh(clientId: String, refreshToken: String): SpotifyTokens? {
        val response = transport.send(
            "POST", TOKEN_URL, mapOf("Content-Type" to "application/x-www-form-urlencoded"),
            form("grant_type" to "refresh_token", "refresh_token" to refreshToken, "client_id" to clientId).toByteArray(),
        )
        return tokensOf(response, previousRefresh = refreshToken)
    }

    private fun tokensOf(response: SpotifyResponse, previousRefresh: String?): SpotifyTokens? {
        if (response.code !in 200..299) return null
        val json = runCatching { Json.parseToJsonElement(response.text).jsonObject }.getOrNull() ?: return null
        val access = json.str("access_token") ?: return null
        // PKCE refresh tokens rotate: keep the new one when Spotify sends one.
        val refresh = json.str("refresh_token") ?: previousRefresh ?: return null
        val expiresIn = json.str("expires_in")?.toLongOrNull() ?: 3600L
        return SpotifyTokens(access, refresh, now() + expiresIn * 1000L)
    }

    companion object {
        const val REDIRECT_PORT = 8989
        const val REDIRECT_URI = "http://127.0.0.1:$REDIRECT_PORT/login"
        const val AUTHORIZE_URL = "https://accounts.spotify.com/authorize"
        const val TOKEN_URL = "https://accounts.spotify.com/api/token"

        val SCOPES = listOf(
            "user-read-private",
            "user-read-email",
            "user-library-read",
            "user-library-modify",
            "playlist-read-private",
            "playlist-read-collaborative",
            "user-follow-read",
            "user-top-read",
            "user-read-recently-played",
            "user-read-playback-state",
            "user-modify-playback-state",
        )

        private fun randomUrlSafe(bytes: Int): String {
            val b = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        }

        fun form(vararg pairs: Pair<String, String>): String =
            pairs.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }

        fun parseQuery(raw: String): Map<String, String> = raw.split('&').filter { it.isNotEmpty() }.associate { part ->
            val k = part.substringBefore('=')
            val v = part.substringAfter('=', "")
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }

        private const val DONE_PAGE =
            "<!doctype html><meta charset=utf-8><title>Podium</title><body style=\"font-family:sans-serif;padding:40px\">" +
                "<h2>Signed in to Spotify</h2><p>You can close this tab and go back to Podium.</p>"
        private const val FAILED_PAGE =
            "<!doctype html><meta charset=utf-8><title>Podium</title><body style=\"font-family:sans-serif;padding:40px\">" +
                "<h2>Spotify didn't sign you in</h2><p>Go back to Podium and try again.</p>"
    }
}

internal fun JsonObject.str(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString || it.toString() != "null" }?.content

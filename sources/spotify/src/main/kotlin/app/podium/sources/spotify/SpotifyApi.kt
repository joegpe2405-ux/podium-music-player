package app.podium.sources.spotify

import app.podium.core.common.Outcome
import app.podium.core.common.PodiumError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.net.URLEncoder

/**
 * The Web API, signed in as the listener (D-113). Holds the current grant, refreshes it before it
 * lapses (and once more if Spotify says it did), and turns Spotify's answers into [Outcome]s.
 * [onGrant] keeps a rotated grant; [onWithdrawn] is told when the grant can't be renewed.
 */
class SpotifyApi(
    private val transport: SpotifyTransport,
    private val authorizer: SpotifyAuthorizer,
    private val now: () -> Long = System::currentTimeMillis,
    private val onGrant: (SpotifyTokens) -> Unit = {},
    private val onWithdrawn: () -> Unit = {},
) {
    @Volatile var clientId: String? = null
        private set

    @Volatile private var tokens: SpotifyTokens? = null
    private val refreshing = Mutex()

    val signedIn: Boolean get() = tokens != null && clientId != null

    fun use(clientId: String, tokens: SpotifyTokens) {
        this.clientId = clientId
        this.tokens = tokens
    }

    fun forget() {
        tokens = null
    }

    /** A valid access token, refreshed when it's about to lapse; null when signed out. */
    suspend fun accessToken(): String? {
        val current = tokens ?: return null
        if (current.expiresAtMillis - EXPIRY_MARGIN_MS > now()) return current.accessToken
        return renew(current.accessToken)?.accessToken
    }

    /** Renew the grant whose access token [stale] lapsed (or was refused), unless that already happened. */
    private suspend fun renew(stale: String): SpotifyTokens? = refreshing.withLock {
        val current = tokens ?: return null
        if (current.accessToken != stale && current.expiresAtMillis - EXPIRY_MARGIN_MS > now()) return current
        val id = clientId ?: return null
        val fresh = try {
            authorizer.refresh(id, current.refreshToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return null // offline: the caller reports a network problem, the grant stays
        }
        if (fresh == null) {
            tokens = null
            onWithdrawn()
            return null
        }
        tokens = fresh
        onGrant(fresh)
        fresh
    }

    suspend fun get(path: String, vararg query: Pair<String, Any?>): Outcome<JsonObject> = call("GET", path, query.toList(), null)

    suspend fun put(path: String, query: List<Pair<String, Any?>> = emptyList(), body: JsonElement? = null): Outcome<JsonObject> =
        call("PUT", path, query, body)

    suspend fun delete(path: String, query: List<Pair<String, Any?>> = emptyList(), body: JsonElement? = null): Outcome<JsonObject> =
        call("DELETE", path, query, body)

    suspend fun call(method: String, path: String, query: List<Pair<String, Any?>>, body: JsonElement?): Outcome<JsonObject> {
        val url = buildString {
            append(if (path.startsWith("https://")) path else BASE + path)
            val q = query.filter { it.second != null }
            if (q.isNotEmpty()) {
                append(if ('?' in this) '&' else '?')
                append(q.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v.toString(), "UTF-8") })
            }
        }
        var token = accessToken() ?: return Outcome.Failure(if (tokens == null && clientId != null) PodiumError.AuthExpired() else PodiumError.AuthRequired())
        repeat(2) { attempt ->
            val headers = buildMap {
                put("Authorization", "Bearer $token")
                put("Accept", "application/json")
                if (body != null) put("Content-Type", "application/json")
            }
            val response = try {
                transport.send(method, url, headers, body?.toString()?.toByteArray())
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                return Outcome.Failure(PodiumError.Network())
            }
            when {
                response.code in 200..299 -> {
                    if (response.body.isEmpty()) return Outcome.Success(EMPTY)
                    val json = runCatching { Json.parseToJsonElement(response.text) }.getOrNull()
                    return Outcome.Success(json as? JsonObject ?: JsonObject(mapOf("value" to (json ?: JsonNull))))
                }
                response.code == 401 && attempt == 0 -> {
                    token = renew(token)?.accessToken ?: return Outcome.Failure(PodiumError.AuthExpired())
                }
                else -> return Outcome.Failure(errorOf(response))
            }
        }
        return Outcome.Failure(PodiumError.AuthExpired())
    }

    private fun errorOf(response: SpotifyResponse): PodiumError {
        val message = runCatching {
            Json.parseToJsonElement(response.text).jsonObject["error"]?.let { e ->
                (e as? JsonObject)?.str("message") ?: e.toString()
            }
        }.getOrNull()
        return when (response.code) {
            401 -> PodiumError.AuthExpired()
            403 -> if (message?.contains("premium", ignoreCase = true) == true) {
                PodiumError.UserActionRequired("Spotify Premium")
            } else {
                PodiumError.NotPlayable(message ?: "Spotify refused this for your account")
            }
            404 -> PodiumError.NotFound(message ?: "Spotify")
            429 -> PodiumError.RateLimited(response.retryAfterSeconds?.times(1000))
            in 500..599 -> PodiumError.Server(response.code)
            else -> PodiumError.Server(response.code)
        }
    }

    companion object {
        const val BASE = "https://api.spotify.com/v1"
        private const val EXPIRY_MARGIN_MS = 60_000L
        private val EMPTY = JsonObject(emptyMap())
    }
}

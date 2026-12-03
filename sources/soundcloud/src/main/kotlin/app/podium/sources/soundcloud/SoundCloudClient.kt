package app.podium.sources.soundcloud

import app.podium.core.common.Outcome
import app.podium.core.common.PodiumError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.URLEncoder

/**
 * SoundCloud's web API (api-v2), as soundcloud.com itself calls it (D-114). It needs the web app's
 * public client id, which Podium reads from soundcloud.com's own scripts the way yt-dlp does, and
 * reads again when SoundCloud rotates it. Signed in, requests also carry the listener's OAuth token.
 */
class SoundCloudClient(
    private val transport: ScTransport,
    private val token: () -> String?,
    initialClientId: String? = null,
    private val onClientId: (String) -> Unit = {},
) {
    @Volatile private var clientId: String? = initialClientId
    private val finding = Mutex()

    /** The web app's client id, found once and kept until SoundCloud refuses it. */
    suspend fun clientId(): String? {
        clientId?.let { return it }
        return finding.withLock {
            clientId ?: discover()?.also {
                clientId = it
                onClientId(it)
            }
        }
    }

    private suspend fun discover(): String? {
        val home = try {
            transport.send("GET", "https://soundcloud.com/", emptyMap())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return null
        }
        if (home.code !in 200..299) return null
        // The id lives in one of the app's scripts; the last ones are the likeliest.
        val scripts = SCRIPT.findAll(home.text).map { it.groupValues[1] }.toList().reversed()
        for (src in scripts) {
            val script = try {
                transport.send("GET", src, emptyMap())
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                continue
            }
            CLIENT_ID.find(script.text)?.let { return it.groupValues[1] }
        }
        return null
    }

    /** GET [path] (or a full api-v2 URL, such as a `next_href`). */
    suspend fun get(path: String, vararg query: Pair<String, Any?>): Outcome<JsonObject> = call("GET", path, query.toList())

    suspend fun put(path: String): Outcome<JsonObject> = call("PUT", path, emptyList())

    suspend fun delete(path: String): Outcome<JsonObject> = call("DELETE", path, emptyList())

    suspend fun call(method: String, path: String, query: List<Pair<String, Any?>>): Outcome<JsonObject> {
        repeat(2) { attempt ->
            val id = clientId() ?: return Outcome.Failure(PodiumError.Network("SoundCloud's app id"))
            val url = buildString {
                append(if (path.startsWith("https://")) path else API + path)
                val q = (query + ("client_id" to id)).filter { it.second != null }
                    .filter { (k, _) -> !(k == "client_id" && "client_id=" in this) }
                append(if ('?' in this) '&' else '?')
                append(q.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v.toString(), "UTF-8") })
            }
            val headers = buildMap {
                put("Accept", "application/json")
                token()?.let { put("Authorization", "OAuth $it") }
            }
            val response = try {
                transport.send(method, url, headers)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                return Outcome.Failure(PodiumError.Network())
            }
            when {
                response.code in 200..299 -> {
                    if (response.body.isEmpty()) return Outcome.Success(JsonObject(emptyMap()))
                    val json = runCatching { Json.parseToJsonElement(response.text) }.getOrNull()
                    return Outcome.Success(json as? JsonObject ?: JsonObject(mapOf("collection" to (json ?: JsonObject(emptyMap())))))
                }
                // A rotated client id: find the new one once, then ask again.
                (response.code == 401 || response.code == 403) && attempt == 0 && token() == null -> {
                    clientId = null
                }
                else -> return Outcome.Failure(errorOf(response))
            }
        }
        return Outcome.Failure(PodiumError.AuthExpired())
    }

    private fun errorOf(response: ScResponse): PodiumError = when (response.code) {
        401 -> if (token() != null) PodiumError.AuthExpired() else PodiumError.AuthRequired()
        403 -> PodiumError.NotPlayable("SoundCloud refused this")
        404 -> PodiumError.NotFound("SoundCloud")
        429 -> PodiumError.RateLimited(response.retryAfterSeconds?.times(1000))
        else -> PodiumError.Server(response.code)
    }

    companion object {
        const val API = "https://api-v2.soundcloud.com"
        private val SCRIPT = Regex("""<script[^>]+src="(https://a-v2\.sndcdn\.com/assets/[^"]+\.js)"""")
        private val CLIENT_ID = Regex("""client_id\s*[:=]\s*"([0-9a-zA-Z]{32})"""")

        internal fun parse(text: String): JsonElement? = runCatching { Json.parseToJsonElement(text) }.getOrNull()
    }
}

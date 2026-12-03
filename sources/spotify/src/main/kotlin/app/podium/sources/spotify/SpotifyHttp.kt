package app.podium.sources.spotify

import app.podium.sources.api.NetworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** One HTTP answer. [retryAfterSeconds] comes from `Retry-After`, when the server sends it. */
class SpotifyResponse(val code: Int, val body: ByteArray, val retryAfterSeconds: Long? = null) {
    val text: String get() = body.decodeToString()
}

/** The network, as the Spotify source needs it. Tests replace it with scripted answers. */
fun interface SpotifyTransport {
    suspend fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): SpotifyResponse
}

/**
 * HttpURLConnection to Spotify's own hosts only (the Web API, its accounts page, its image CDN).
 * Redirects aren't followed and answers are capped. URLs and headers (which carry the token) are
 * never logged.
 */
class UrlConnectionSpotifyTransport : SpotifyTransport {
    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): SpotifyResponse =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://") || !NetworkPolicy.permits(url) || !isSpotifyHost(url)) throw IOException("refused")
            val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.requestMethod = method
                headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
                if (body != null) {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.outputStream.use { it.write(body) }
                } else if (method == "PUT" || method == "POST" || method == "DELETE") {
                    // Spotify wants a length on bodiless writes.
                    if (method != "DELETE") {
                        connection.doOutput = true
                        connection.setFixedLengthStreamingMode(0)
                        connection.outputStream.close()
                    }
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val bytes = stream?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        if (out.size() > MAX_BODY_BYTES) throw IOException("answer too large")
                    }
                    out.toByteArray()
                } ?: ByteArray(0)
                SpotifyResponse(code, bytes, connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
            } finally {
                connection.disconnect()
            }
        }

    companion object {
        private const val MAX_BODY_BYTES = 12 * 1024 * 1024

        private val HOSTS = listOf("api.spotify.com", "accounts.spotify.com", "i.scdn.co", "mosaic.scdn.co", "image-cdn-ak.spotifycdn.com", "image-cdn-fa.spotifycdn.com")

        fun isSpotifyHost(url: String): Boolean {
            val host = runCatching { URI.create(url).host }.getOrNull()?.lowercase() ?: return false
            return host in HOSTS || host.endsWith(".scdn.co") || host.endsWith(".spotifycdn.com")
        }
    }
}

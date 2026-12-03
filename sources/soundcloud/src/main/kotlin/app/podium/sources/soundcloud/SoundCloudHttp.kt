package app.podium.sources.soundcloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** One HTTP answer. */
class ScResponse(val code: Int, val body: ByteArray, val retryAfterSeconds: Long? = null) {
    val text: String get() = body.decodeToString()
}

/** The network, as the SoundCloud source needs it. Tests replace it with scripted answers. */
fun interface ScTransport {
    suspend fun send(method: String, url: String, headers: Map<String, String>): ScResponse
}

/** HttpURLConnection to SoundCloud's own hosts only; answers are capped; tokens are never logged. */
class UrlConnectionScTransport(private val userAgent: () -> String) : ScTransport {
    override suspend fun send(method: String, url: String, headers: Map<String, String>): ScResponse = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://") || !isSoundCloudHost(url)) throw IOException("refused")
        val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.requestMethod = method
            connection.setRequestProperty("User-Agent", userAgent())
            connection.setRequestProperty("Origin", "https://soundcloud.com")
            connection.setRequestProperty("Referer", "https://soundcloud.com/")
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (method == "PUT" || method == "POST") {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(0)
                connection.outputStream.close()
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
            ScResponse(code, bytes, connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val MAX_BODY_BYTES = 12 * 1024 * 1024

        fun isSoundCloudHost(url: String): Boolean {
            val host = runCatching { URI.create(url).host }.getOrNull()?.lowercase() ?: return false
            return host == "soundcloud.com" || host.endsWith(".soundcloud.com") || host.endsWith(".sndcdn.com")
        }
    }
}

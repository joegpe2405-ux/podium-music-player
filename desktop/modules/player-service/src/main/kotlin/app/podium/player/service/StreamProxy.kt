package app.podium.player.service

import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * A loopback HTTP relay for streams that need request headers libVLC can't send (a source binds
 * headers to its URLs, D-09): VLC opens `http://127.0.0.1:<port>/<token>`, the relay fetches the real
 * URL with its headers and passes the bytes and range answers through. Only loopback can reach it,
 * and only registered tokens are served; headers are never logged.
 */
class StreamProxy {
    private data class Entry(val url: String, val headers: Map<String, String>)

    private val entries = ConcurrentHashMap<String, Entry>()
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16).apply {
        executor = Executors.newCachedThreadPool { r -> Thread(r, "podium-stream-proxy").apply { isDaemon = true } }
        createContext("/") { exchange ->
            val token = exchange.requestURI.path.trim('/')
            val entry = entries[token]
            if (entry == null) {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
                return@createContext
            }
            try {
                val connection = URI(entry.url).toURL().openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                entry.headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
                exchange.requestHeaders.getFirst("Range")?.let { connection.setRequestProperty("Range", it) }
                val status = connection.responseCode
                for (name in listOf("Content-Type", "Content-Range", "Accept-Ranges")) {
                    connection.getHeaderField(name)?.let { exchange.responseHeaders.set(name, it) }
                }
                val length = connection.contentLengthLong
                exchange.sendResponseHeaders(status, if (length >= 0) length else 0)
                val body = if (status >= 400) connection.errorStream else connection.inputStream
                body?.use { input -> exchange.responseBody.use { input.copyTo(it, 64 * 1024) } }
            } catch (e: Exception) {
                runCatching { exchange.sendResponseHeaders(502, -1) }
            } finally {
                exchange.close()
            }
        }
        start()
    }

    /** A loopback URL that serves [url] with [headers]; forget it with [release]. */
    fun register(url: String, headers: Map<String, String>): String {
        val token = UUID.randomUUID().toString()
        entries[token] = Entry(url, headers)
        return "http://127.0.0.1:${server.address.port}/$token"
    }

    fun release(proxied: String) {
        entries.remove(proxied.substringAfterLast('/'))
    }

    fun close() {
        server.stop(0)
    }
}

package app.podium

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File

/**
 * The listener's own Firefox session for a site (D-112), read from Firefox's cookie store on this
 * computer (or a browser built on Firefox: Zen, Floorp, LibreWolf, Waterfox, which keep the same store), so signing in on Windows is "sign in in Firefox, then one click" (as `--cookies-from-
 * browser` does for yt-dlp). Firefox keeps its cookies unencrypted in each profile's
 * `cookies.sqlite`; the file is copied (with its write-ahead log) before reading, because Firefox
 * holds it open. Chrome and Edge seal theirs to the browser itself, so they can't be read this way.
 *
 * Nothing leaves the computer here: the cookies go only to the source's own sign-in, which seals them.
 */
internal object FirefoxSession {

    /** Why no session came back. */
    enum class Miss { NO_FIREFOX, NOT_SIGNED_IN, UNREADABLE }

    sealed interface Result {
        data class Found(val cookieHeader: String) : Result
        data class Missing(val why: Miss) : Result
    }

    /**
     * The Cookie header Firefox would send to [domain] (e.g. "youtube.com"), from the most recently
     * used profile that holds one of [required]; [Result.Missing] says why there is none.
     */
    fun read(domain: String, required: Set<String>): Result {
        val profiles = profiles()
        if (profiles.isEmpty()) return Result.Missing(Miss.NO_FIREFOX)
        var readAny = false
        for (profile in profiles) {
            val cookies = runCatching { cookies(profile, domain) }.getOrNull() ?: continue
            readAny = true
            if (cookies.keys.any { it in required }) {
                return Result.Found(cookies.entries.joinToString("; ") { (name, value) -> "$name=$value" })
            }
        }
        return Result.Missing(if (readAny) Miss.NOT_SIGNED_IN else Miss.UNREADABLE)
    }

    /** Whether this computer has a Firefox-family browser profile Podium can read. */
    fun available(): Boolean = profiles().isNotEmpty()

    /** Every profile folder with a cookie store, the most recently used first. */
    private fun profiles(): List<File> {
        val home = File(System.getProperty("user.home"))
        val roots = buildList {
            System.getenv("APPDATA")?.let { appData ->
                add(File(appData, "Mozilla/Firefox/Profiles"))
                // Browsers built on Firefox keep the same cookie store under their own folder: Zen
                // ("zen/Profiles"), Floorp, LibreWolf, Waterfox, Mullvad Browser... Any "Profiles"
                // one or two levels into AppData is looked at.
                File(appData).listFiles()?.filter { it.isDirectory }?.forEach { app ->
                    add(File(app, "Profiles"))
                    app.listFiles()?.filter { it.isDirectory }?.forEach { add(File(it, "Profiles")) }
                }
            }
            // Firefox from the Microsoft Store keeps its profiles inside its package.
            System.getenv("LOCALAPPDATA")?.let { local ->
                File(local, "Packages").listFiles { f -> f.name.startsWith("Mozilla.Firefox") }
                    ?.forEach { add(File(it, "LocalCache/Roaming/Mozilla/Firefox/Profiles")) }
            }
            add(File(home, "Library/Application Support/Firefox/Profiles"))
            add(File(home, ".mozilla/firefox"))
            add(File(home, "snap/firefox/common/.mozilla/firefox"))
        }
        return roots.distinctBy { it.absolutePath.lowercase() }.flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { File(it, "cookies.sqlite").isFile }
            .sortedByDescending { File(it, "cookies.sqlite").lastModified() }
    }

    private fun cookies(profile: File, domain: String): Map<String, String> {
        val dir = kotlin.io.path.createTempDirectory("podium-firefox").toFile()
        try {
            val db = File(dir, "cookies.sqlite")
            File(profile, "cookies.sqlite").copyTo(db)
            // The newest cookies may still be in the write-ahead log.
            File(profile, "cookies.sqlite-wal").takeIf { it.isFile }?.copyTo(File(dir, "cookies.sqlite-wal"))
            val connection = BundledSQLiteDriver().open(db.absolutePath)
            try {
                val now = System.currentTimeMillis()
                val found = LinkedHashMap<String, String>()
                // The site itself and its subdomains, never a third-party partition or a private window.
                // The default container first; a container's (Zen's spaces can have one) only for a
                // cookie the default one lacks.
                val sql = "SELECT name, value, expiry, host FROM moz_cookies " +
                    "WHERE (host = ? OR host = ? OR host LIKE ?) " +
                    "AND originAttributes NOT LIKE '%partitionKey%' AND originAttributes NOT LIKE '%privateBrowsingId=1%' " +
                    "ORDER BY (originAttributes = '') DESC, length(host) DESC"
                connection.prepare(sql).use { st ->
                    st.bindText(1, domain)
                    st.bindText(2, ".$domain")
                    st.bindText(3, "%.$domain")
                    while (st.step()) {
                        val expiry = st.getLong(2)
                        // Firefox stored seconds, and stores milliseconds since version 135.
                        val expiresAt = if (expiry > 100_000_000_000L) expiry else expiry * 1000
                        if (expiry != 0L && expiresAt < now) continue
                        val name = st.getText(0)
                        // The most specific host wins (music.youtube.com over .youtube.com).
                        if (name !in found) found[name] = st.getText(1)
                    }
                }
                return found
            } finally {
                connection.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}

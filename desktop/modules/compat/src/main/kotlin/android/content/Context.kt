package android.content

import java.io.File

/**
 * Desktop stand-in for an Android context: Podium's own folders under the user's application
 * data (`%APPDATA%\Podium` on Windows, `~/.podium` elsewhere), laid out as Android lays out an
 * app's private storage, so shared code that keeps files there runs unchanged.
 */
open class Context {
    open val applicationContext: Context get() = this

    /** `files/`: settings, stickers, caches the app keeps. */
    open val filesDir: File get() = dir("files")

    /** `cache/`: what can be thrown away. */
    open val cacheDir: File get() = dir("cache")

    fun getDatabasePath(name: String): File = dir("databases").resolve(name)

    fun getDir(name: String, @Suppress("UNUSED_PARAMETER") mode: Int): File = dir("app_$name")

    /** Preferences kept in `shared_prefs/<name>.properties` (see FileSharedPreferences). */
    fun getSharedPreferences(name: String, @Suppress("UNUSED_PARAMETER") mode: Int): SharedPreferences =
        FileSharedPreferences.named(dataRoot, name)

    companion object {
        const val MODE_PRIVATE = 0

        /** The one desktop context. */
        val Desktop = Context()

        /** Podium's data root on this computer. */
        val dataRoot: File by lazy {
            val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
            (if (appData != null) File(appData, "Podium") else File(System.getProperty("user.home"), ".podium")).also { it.mkdirs() }
        }

        private fun dir(name: String): File = dataRoot.resolve(name).also { it.mkdirs() }
    }
}

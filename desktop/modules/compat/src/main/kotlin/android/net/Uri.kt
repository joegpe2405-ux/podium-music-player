package android.net

import java.io.File

/** Desktop stand-in for Android's Uri, over java.net.URI (file:, http(s): and the like). */
class Uri private constructor(private val text: String) {
    private val uri: java.net.URI? = runCatching { java.net.URI(text) }.getOrNull()

    val scheme: String? get() = uri?.scheme
    val host: String? get() = uri?.host
    val path: String? get() = uri?.path
    val lastPathSegment: String? get() = path?.trimEnd('/')?.substringAfterLast('/')
    fun getQueryParameter(key: String): String? = uri?.rawQuery?.split('&')
        ?.map { it.split('=', limit = 2) }
        ?.firstOrNull { it[0] == key }
        ?.let { java.net.URLDecoder.decode(it.getOrElse(1) { "" }, Charsets.UTF_8) }

    /** The file this URI names, when it's a file: URI. */
    fun toFile(): File? = if (scheme == "file") uri?.let(::File) else null

    override fun toString(): String = text
    override fun equals(other: Any?): Boolean = other is Uri && other.text == text
    override fun hashCode(): Int = text.hashCode()

    companion object {
        @JvmField val EMPTY = Uri("")

        @JvmStatic fun parse(text: String): Uri = Uri(text)

        @JvmStatic fun fromFile(file: File): Uri = Uri(file.toURI().toString())
    }
}

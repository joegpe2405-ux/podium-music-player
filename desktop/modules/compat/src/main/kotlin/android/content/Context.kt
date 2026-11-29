package android.content

/**
 * Desktop stand-in for an Android context. It carries nothing: shared code that only passes a
 * context through (to [android.text.format.DateFormat], say) compiles and runs unchanged.
 */
open class Context {
    open val applicationContext: Context get() = this

    companion object {
        /** The one desktop context. */
        val Desktop = Context()
    }
}

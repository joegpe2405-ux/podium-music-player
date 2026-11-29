package android.util

/** Desktop stand-in for Android's LruCache: least recently used entries go once [maxSize] is passed. */
open class LruCache<K : Any, V : Any>(private var maxSize: Int) {
    private val map = LinkedHashMap<K, V>(0, 0.75f, true)
    private var size = 0

    protected open fun sizeOf(key: K, value: V): Int = 1

    @Synchronized
    fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V): V? {
        val previous = map.put(key, value)
        size += sizeOf(key, value)
        if (previous != null) size -= sizeOf(key, previous)
        trimToSize(maxSize)
        return previous
    }

    @Synchronized
    fun remove(key: K): V? = map.remove(key)?.also { size -= sizeOf(key, it) }

    @Synchronized
    fun evictAll() {
        map.clear()
        size = 0
    }

    @Synchronized
    fun size(): Int = size

    @Synchronized
    fun maxSize(): Int = maxSize

    @Synchronized
    fun snapshot(): Map<K, V> = LinkedHashMap(map)

    @Synchronized
    fun trimToSize(max: Int) {
        val it = map.entries.iterator()
        while (size > max && it.hasNext()) {
            val e = it.next()
            size -= sizeOf(e.key, e.value)
            it.remove()
        }
    }
}

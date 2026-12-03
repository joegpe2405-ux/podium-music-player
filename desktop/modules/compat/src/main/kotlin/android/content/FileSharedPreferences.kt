package android.content

import java.io.File
import java.util.Base64
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Desktop preferences: one properties file per name under `shared_prefs/`, typed by a one-letter
 * prefix on each value, written atomically (temp file, then rename) on [Editor.apply].
 */
internal class FileSharedPreferences(private val file: File) : SharedPreferences {
    private val values = ConcurrentHashMap<String, Any>()
    private val listeners = CopyOnWriteArrayList<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val lock = Any()

    init {
        if (file.exists()) {
            val props = Properties()
            runCatching { file.inputStream().use { props.load(it) } }
            for (name in props.stringPropertyNames()) decode(props.getProperty(name))?.let { values[name] = it }
        }
    }

    override fun getAll(): Map<String, *> = HashMap(values)
    override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = (values[key] as? Set<String>) ?: defValues
    override fun getInt(key: String, defValue: Int): Int = (values[key] as? Int) ?: defValue
    override fun getLong(key: String, defValue: Long): Long = (values[key] as? Long) ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = (values[key] as? Float) ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = (values[key] as? Boolean) ?: defValue
    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners += listener
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners -= listener
    }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val puts = HashMap<String, Any?>()
        private var clearing = false

        override fun putString(key: String, value: String?) = apply { puts[key] = value }
        override fun putStringSet(key: String, values: Set<String>?) = apply { puts[key] = values?.toSet() }
        override fun putInt(key: String, value: Int) = apply { puts[key] = value }
        override fun putLong(key: String, value: Long) = apply { puts[key] = value }
        override fun putFloat(key: String, value: Float) = apply { puts[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { puts[key] = value }
        override fun remove(key: String) = apply { puts[key] = null }
        override fun clear() = apply { clearing = true }

        override fun commit(): Boolean {
            val changed = ArrayList<String>()
            synchronized(lock) {
                if (clearing) {
                    changed += values.keys
                    values.clear()
                }
                for ((k, v) in puts) {
                    if (v == null) values.remove(k) else values[k] = v
                    changed += k
                }
                write()
            }
            for (k in changed.distinct()) listeners.forEach { it.onSharedPreferenceChanged(this@FileSharedPreferences, k) }
            return true
        }

        override fun apply() {
            commit()
        }
    }

    private fun write() {
        val props = Properties()
        for ((k, v) in values) encode(v)?.let { props.setProperty(k, it) }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { props.store(it, null) }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private fun encode(v: Any): String? = when (v) {
        is String -> "s:$v"
        is Int -> "i:$v"
        is Long -> "l:$v"
        is Float -> "f:$v"
        is Boolean -> "b:$v"
        is Set<*> -> "S:" + v.joinToString(",") { Base64.getEncoder().encodeToString(it.toString().toByteArray()) }
        else -> null
    }

    private fun decode(s: String): Any? {
        if (s.length < 2 || s[1] != ':') return null
        val body = s.substring(2)
        return when (s[0]) {
            's' -> body
            'i' -> body.toIntOrNull()
            'l' -> body.toLongOrNull()
            'f' -> body.toFloatOrNull()
            'b' -> body.toBooleanStrictOrNull()
            'S' -> if (body.isEmpty()) emptySet<String>() else body.split(',').map { String(Base64.getDecoder().decode(it)) }.toSet()
            else -> null
        }
    }

    companion object {
        private val open = ConcurrentHashMap<String, FileSharedPreferences>()

        fun named(root: File, name: String): SharedPreferences =
            open.getOrPut(name) { FileSharedPreferences(root.resolve("shared_prefs").resolve("$name.properties")) }

        fun delete(root: File, name: String): Boolean {
            open.remove(name)
            return root.resolve("shared_prefs").resolve("$name.properties").delete()
        }
    }
}

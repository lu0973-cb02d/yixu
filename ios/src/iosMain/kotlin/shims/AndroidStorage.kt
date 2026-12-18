@file:Suppress("PackageDirectoryMismatch")
package android.content

import platform.Foundation.NSUserDefaults

/** Stand-in for Android's Context: the screens only use it to reach the saved settings. */
open class Context {
    val applicationContext: Context get() = this
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        files.getOrPut(name) { SharedPreferences(NSUserDefaults(suiteName = "yixu.$name")) }
    companion object {
        const val MODE_PRIVATE = 0
        private val files = mutableMapOf<String, SharedPreferences>()
    }
}

/** Android's settings file on top of NSUserDefaults. Main thread only for writes and listeners, as the screens use it. */
class SharedPreferences internal constructor(private val store: NSUserDefaults) {
    fun interface OnSharedPreferenceChangeListener { fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) }
    private val listeners = mutableSetOf<OnSharedPreferenceChangeListener>()

    fun contains(key: String): Boolean = store.objectForKey(key) != null
    fun getString(key: String, fallback: String?): String? = store.stringForKey(key) ?: fallback
    fun getBoolean(key: String, fallback: Boolean): Boolean = if (contains(key)) store.boolForKey(key) else fallback
    fun getInt(key: String, fallback: Int): Int = if (contains(key)) store.integerForKey(key).toInt() else fallback
    fun getLong(key: String, fallback: Long): Long = if (contains(key)) store.integerForKey(key) else fallback
    fun getFloat(key: String, fallback: Float): Float = if (contains(key)) store.floatForKey(key) else fallback
    fun registerOnSharedPreferenceChangeListener(l: OnSharedPreferenceChangeListener) { listeners += l }
    fun unregisterOnSharedPreferenceChangeListener(l: OnSharedPreferenceChangeListener) { listeners -= l }
    fun edit() = Editor()

    inner class Editor {
        private val changes = LinkedHashMap<String, Any?>()
        fun putString(key: String, value: String?) = apply { changes[key] = value }
        fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
        fun putInt(key: String, value: Int) = apply { changes[key] = value }
        fun putLong(key: String, value: Long) = apply { changes[key] = value }
        fun putFloat(key: String, value: Float) = apply { changes[key] = value }
        fun remove(key: String) = apply { changes[key] = null }
        fun apply() {
            for ((key, value) in changes) when (value) {
                null -> store.removeObjectForKey(key)
                is String -> store.setObject(value, key)
                is Boolean -> store.setBool(value, key)
                is Int -> store.setInteger(value.toLong(), key)
                is Long -> store.setInteger(value, key)
                is Float -> store.setFloat(value, key)
            }
            for (key in changes.keys) listeners.toList().forEach { it.onSharedPreferenceChanged(this@SharedPreferences, key) }
        }
        fun commit(): Boolean { apply(); return true }
    }
}

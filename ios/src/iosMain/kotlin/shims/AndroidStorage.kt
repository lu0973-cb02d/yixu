@file:Suppress("PackageDirectoryMismatch")
package android.content

import java.io.File
import java.io.data
import org.json.JSONObject
import platform.Foundation.*

/** Stand-in for Android's Context: the screens only use it to reach the saved settings. */
open class Context {
    val applicationContext: Context get() = this
    val filesDir: File get() = File(folder(NSApplicationSupportDirectory))
    val cacheDir: File get() = File(folder(NSCachesDirectory))
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = lock.withLock {
        files.getOrPut(name) {
            SharedPreferences(if (name in SECRET) SecretFile(File(filesDir, "private/$name.json")) else Defaults(NSUserDefaults(suiteName = "yixu.$name")))
        }
    }
    companion object {
        const val MODE_PRIVATE = 0
        /** Identity, room tickets and AI keys: kept out of backups and locked with the phone, as Android keeps them. */
        private val SECRET = setOf("kboard-account", "kboard-room-resume", "kboard-room-keys", "kboard.ai")
        private val files = mutableMapOf<String, SharedPreferences>()
        private val lock = NSRecursiveLock()
        private fun folder(kind: NSSearchPathDirectory) =
            (NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, true).first() as String)
    }
}

private inline fun <T> NSRecursiveLock.withLock(block: () -> T): T { lock(); try { return block() } finally { unlock() } }

/** Where one settings file keeps its values: text, yes/no, whole numbers and decimals. */
internal interface SettingsStore {
    fun get(key: String): Any?
    fun all(): Map<String, Any>
    /** Null removes. */
    fun write(changes: Map<String, Any?>): Boolean
}

private class Defaults(private val store: NSUserDefaults) : SettingsStore {
    override fun get(key: String): Any? = store.objectForKey(key)
    override fun all() = store.dictionaryRepresentation().entries.mapNotNull { (k, v) -> (k as? String)?.let { name -> v?.let { name to it } } }.toMap()
    override fun write(changes: Map<String, Any?>): Boolean {
        for ((key, value) in changes) when (value) {
            null -> store.removeObjectForKey(key)
            is String -> store.setObject(value, key)
            is Boolean -> store.setBool(value, key)
            is Int -> store.setInteger(value.toLong(), key)
            is Long -> store.setInteger(value, key)
            is Float -> store.setFloat(value, key)
        }
        return true
    }
}

/** A small JSON file the phone encrypts until it is first unlocked, and leaves out of backups. */
private class SecretFile(private val file: File) : SettingsStore {
    private val lock = NSRecursiveLock()
    private val values: JSONObject by lazy {
        runCatching { if (file.exists()) JSONObject(file.readBytes().decodeToString()) else JSONObject() }.getOrElse { JSONObject() }
    }
    override fun get(key: String): Any? = lock.withLock { values.opt(key) }
    override fun all(): Map<String, Any> = lock.withLock { values.keys().asSequence().toList().associateWith { values.get(it) } }
    override fun write(changes: Map<String, Any?>): Boolean = lock.withLock {
        changes.forEach { (key, value) -> values.put(key, value) }
        file.parentFile?.let { folder ->
            folder.mkdirs()
            NSURL.fileURLWithPath(folder.path).setResourceValue(true, NSURLIsExcludedFromBackupKey, null)
        }
        values.toString().encodeToByteArray().data().writeToFile(file.path, NSDataWritingAtomic or NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication, null)
    }
}

/** Android's settings file. Listeners are told on the thread that wrote, as Android does for the main thread. */
class SharedPreferences internal constructor(private val store: SettingsStore) {
    fun interface OnSharedPreferenceChangeListener { fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) }
    private val listeners = mutableSetOf<OnSharedPreferenceChangeListener>()

    val all: Map<String, Any> get() = store.all()
    fun contains(key: String): Boolean = store.get(key) != null
    fun getString(key: String, fallback: String?): String? = store.get(key) as? String ?: fallback
    fun getBoolean(key: String, fallback: Boolean): Boolean = when (val v = store.get(key)) { is Boolean -> v; is Number -> v.toInt() != 0; else -> fallback }
    fun getInt(key: String, fallback: Int): Int = (store.get(key) as? Number)?.toInt() ?: fallback
    fun getLong(key: String, fallback: Long): Long = (store.get(key) as? Number)?.toLong() ?: fallback
    fun getFloat(key: String, fallback: Float): Float = (store.get(key) as? Number)?.toFloat() ?: fallback
    fun registerOnSharedPreferenceChangeListener(l: OnSharedPreferenceChangeListener) { listeners += l }
    fun unregisterOnSharedPreferenceChangeListener(l: OnSharedPreferenceChangeListener) { listeners -= l }
    fun edit() = Editor()

    inner class Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private var cleared = false
        fun putString(key: String, value: String?) = apply { changes[key] = value }
        fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
        fun putInt(key: String, value: Int) = apply { changes[key] = value }
        fun putLong(key: String, value: Long) = apply { changes[key] = value }
        fun putFloat(key: String, value: Float) = apply { changes[key] = value }
        fun remove(key: String) = apply { changes[key] = null }
        fun clear() = apply { cleared = true; changes.clear() }
        fun apply() { commit() }
        fun commit(): Boolean {
            val all = if (cleared) store.all().keys.associateWith { null as Any? } + changes else changes
            val written = store.write(all)
            for (key in all.keys) listeners.toList().forEach { it.onSharedPreferenceChanged(this@SharedPreferences, key) }
            return written
        }
    }
}

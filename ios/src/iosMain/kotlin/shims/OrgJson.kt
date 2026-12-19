@file:Suppress("PackageDirectoryMismatch")
package org.json

class JSONException(message: String) : Exception(message)

/** The part of Android's org.json the app uses, with the same leniency: `opt…` never throws and converts between text and numbers. */
class JSONObject() {
    private val values = LinkedHashMap<String, Any?>()

    constructor(text: String) : this() {
        val parsed = Parser(text).document() as? JSONObject ?: throw JSONException("not an object")
        values.putAll(parsed.values)
    }

    /** A Kotlin null removes the name, as on Android; [NULL] stores a JSON null. */
    fun put(name: String, value: Any?): JSONObject { if (value == null) values.remove(name) else values[name] = value; return this }
    fun has(name: String) = name in values
    fun isNull(name: String) = values[name].let { it == null || it === NULL }
    fun keys(): Iterator<String> = values.keys.iterator()
    fun opt(name: String): Any? = values[name]
    fun get(name: String): Any = values[name] ?: throw JSONException("no value for $name")

    fun optString(name: String, fallback: String = ""): String = values[name]?.toString() ?: fallback
    fun optInt(name: String, fallback: Int = 0): Int = number(values[name])?.toInt() ?: fallback
    fun optLong(name: String, fallback: Long = 0): Long = number(values[name])?.toLong() ?: fallback
    fun optBoolean(name: String, fallback: Boolean = false): Boolean = flag(values[name]) ?: fallback
    fun optJSONObject(name: String): JSONObject? = values[name] as? JSONObject
    fun optJSONArray(name: String): JSONArray? = values[name] as? JSONArray

    fun getString(name: String): String = get(name).toString()
    fun getInt(name: String): Int = number(get(name))?.toInt() ?: throw JSONException("$name is not a number")
    fun getLong(name: String): Long = number(get(name))?.toLong() ?: throw JSONException("$name is not a number")
    fun getBoolean(name: String): Boolean = flag(get(name)) ?: throw JSONException("$name is not a boolean")
    fun getJSONObject(name: String): JSONObject = optJSONObject(name) ?: throw JSONException("$name is not an object")
    fun getJSONArray(name: String): JSONArray = optJSONArray(name) ?: throw JSONException("$name is not an array")

    override fun toString(): String = values.entries.joinToString(",", "{", "}") { quote(it.key) + ":" + write(it.value) }

    companion object { val NULL = object : Any() { override fun toString() = "null" } }
}

class JSONArray() {
    private val values = ArrayList<Any?>()

    constructor(text: String?) : this() {
        val parsed = Parser(text ?: throw JSONException("no text")).document() as? JSONArray ?: throw JSONException("not an array")
        values.addAll(parsed.values)
    }

    fun length() = values.size
    fun put(value: Any?): JSONArray { values.add(value); return this }
    fun opt(index: Int): Any? = values.getOrNull(index)
    fun optString(index: Int, fallback: String = ""): String = opt(index)?.toString() ?: fallback
    fun optInt(index: Int, fallback: Int = 0): Int = number(opt(index))?.toInt() ?: fallback
    fun optJSONObject(index: Int): JSONObject? = opt(index) as? JSONObject
    fun getJSONObject(index: Int): JSONObject = optJSONObject(index) ?: throw JSONException("no object at $index")
    fun getString(index: Int): String = opt(index)?.toString() ?: throw JSONException("no value at $index")

    override fun toString(): String = values.joinToString(",", "[", "]") { write(it) }
}

private fun number(value: Any?): Number? = when (value) {
    is Number -> value
    is String -> value.toLongOrNull() ?: value.toDoubleOrNull()
    else -> null
}

private fun flag(value: Any?): Boolean? = when {
    value is Boolean -> value
    value is String && value.equals("true", true) -> true
    value is String && value.equals("false", true) -> false
    else -> null
}

private fun write(value: Any?): String = when (value) {
    null, JSONObject.NULL -> "null"
    is JSONObject, is JSONArray, is Boolean, is Int, is Long, is Short, is Byte -> value.toString()
    is Number -> value.toDouble().let { if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString() }
    else -> quote(value.toString())
}

private fun quote(text: String): String = buildString {
    append('"')
    for (c in text) when {
        c == '"' || c == '\\' -> { append('\\'); append(c) }
        c == '\n' -> append("\\n")
        c == '\r' -> append("\\r")
        c == '\t' -> append("\\t")
        c < ' ' || c == '\u2028' || c == '\u2029' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
        else -> append(c)
    }
    append('"')
}

private class Parser(private val text: String) {
    private var at = 0

    fun document(): Any? { val v = value(0); space(); if (at != text.length) fail(); return v }

    private fun fail(): Nothing = throw JSONException("bad JSON at $at")
    private fun space() { while (at < text.length && text[at] in " \t\r\n\uFEFF") at++ }
    private fun next(c: Char): Boolean { space(); if (at < text.length && text[at] == c) { at++; return true }; return false }
    private fun need(c: Char) { if (!next(c)) fail() }

    private fun value(depth: Int): Any? {
        if (depth > 64) fail()
        space()
        if (at >= text.length) fail()
        return when (text[at]) {
            '{' -> {
                at++
                val out = JSONObject()
                if (next('}')) return out
                while (true) {
                    space(); val name = string(); need(':')
                    out.put(name, value(depth + 1) ?: JSONObject.NULL)
                    if (next('}')) return out
                    need(',')
                }
                @Suppress("UNREACHABLE_CODE") out
            }
            '[' -> {
                at++
                val out = JSONArray()
                if (next(']')) return out
                while (true) {
                    out.put(value(depth + 1) ?: JSONObject.NULL)
                    if (next(']')) return out
                    need(',')
                }
                @Suppress("UNREACHABLE_CODE") out
            }
            '"' -> string()
            else -> {
                val start = at
                while (at < text.length && text[at] !in ",]} \t\r\n") at++
                when (val word = text.substring(start, at)) {
                    "true" -> true
                    "false" -> false
                    "null" -> null
                    else -> {
                        if (!NUMBER.matches(word)) fail()
                        word.toIntOrNull() ?: word.toLongOrNull() ?: word.toDouble()
                    }
                }
            }
        }
    }

    private fun string(): String {
        if (at >= text.length || text[at++] != '"') fail()
        val out = StringBuilder()
        while (true) {
            if (at >= text.length) fail()
            val c = text[at++]
            if (c == '"') return out.toString()
            if (c != '\\') { out.append(c); continue }
            if (at >= text.length) fail()
            when (val e = text[at++]) {
                'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t')
                'b' -> out.append('\b'); 'f' -> out.append('\u000c')
                'u' -> {
                    if (at + 4 > text.length) fail()
                    out.append((text.substring(at, at + 4).toIntOrNull(16) ?: fail()).toChar()); at += 4
                }
                '"', '\\', '/' -> out.append(e)
                else -> fail()
            }
        }
    }

    private companion object { val NUMBER = Regex("-?[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)?") }
}

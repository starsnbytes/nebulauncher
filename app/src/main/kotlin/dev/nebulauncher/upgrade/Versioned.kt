package dev.nebulauncher.upgrade

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

object Versioned {
    fun write(
        version: Int,
        data: Any,
    ): String = JSONObject().put("v", version).put("data", data).toString()

    fun read(
        text: String?,
        current: Int,
        migrate: (from: Int, data: Any) -> Any = { from, _ -> error("no migration from v$from") },
    ): Any? {
        if (text.isNullOrBlank()) return null
        return try {
            val root = JSONTokener(text).nextValue() as? JSONObject
            if (root == null || !root.has("v") || !root.has("data")) error("no version wrapper")
            var data = root.get("data")
            var version = root.getInt("v")
            while (version < current) data = migrate(version++, data)
            data
        } catch (e: Exception) {
            Log.w("versioned", "unreadable document", e)
            null
        }
    }

    fun readFile(
        file: File,
        current: Int,
    ): JSONObject? = read(readWithoutFollowing(file, MAX_FILE_BYTES)?.let { String(it) }, current) as? JSONObject

    fun writeFile(
        file: File,
        version: Int,
        data: Any,
    ) = writeAtomically(file, write(version, data).toByteArray())

    private const val MAX_FILE_BYTES = 16 shl 20
}

fun <T : Any> JSONArray.mapObjects(parse: (JSONObject) -> T?): List<T> =
    (0 until length()).mapNotNull { i -> runCatching { optJSONObject(i)?.let(parse) }.getOrNull() }

fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

fun <T : Any> JSONObject.mapEntries(parse: (String, JSONObject) -> T?): Map<String, T> =
    keys().asSequence().mapNotNull { k -> runCatching { optJSONObject(k)?.let { parse(k, it) } }.getOrNull()?.let { k to it } }.toMap()

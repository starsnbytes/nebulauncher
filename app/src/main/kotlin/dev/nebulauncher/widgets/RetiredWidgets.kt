package dev.nebulauncher.widgets

import androidx.annotation.WorkerThread
import dev.nebulauncher.upgrade.Versioned
import dev.nebulauncher.upgrade.mapEntries
import dev.nebulauncher.upgrade.writeAtomically
import org.json.JSONObject
import java.io.File

class RetiredWidgets(
    private val file: File,
) {
    class Entry(
        val at: Long,
        val places: Map<Screen, Place>,
    )

    data class Place(
        val page: Int?,
        val cell: Cell?,
        val columns: Int,
    )

    private val entries = HashMap<String, Entry>()

    @WorkerThread
    fun load() {
        val data = runCatching { Versioned.readFile(file, VERSION) }.getOrNull() ?: return
        entries.putAll(data.mapEntries { _, o -> parse(o) })
    }

    operator fun contains(name: String) = name in entries

    fun retire(
        name: String,
        at: Long,
        places: Map<Screen, Place>,
    ) {
        entries[name] = Entry(at, places)
    }

    fun take(name: String): Entry? = entries.remove(name)

    fun expire(
        before: Long,
        keep: (String) -> Boolean,
    ): List<String> {
        val gone = entries.filter { (name, e) -> e.at < before && !keep(name) }.keys.toList()
        for (name in gone) entries.remove(name)
        return gone
    }

    fun text(): String {
        val data = JSONObject()
        for ((name, e) in entries) {
            val places = JSONObject()
            for ((screen, p) in e.places) {
                val o = JSONObject().put("columns", p.columns)
                p.page?.let { o.put("page", it) }
                p.cell?.let { o.put("x", it.x).put("y", it.y).put("w", it.w).put("h", it.h) }
                places.put(screen.key, o)
            }
            data.put(name, JSONObject().put("at", e.at).put("places", places))
        }
        return Versioned.write(VERSION, data)
    }

    @WorkerThread
    fun write(text: String) = writeAtomically(file, text.toByteArray())

    private fun parse(o: JSONObject): Entry {
        val places = o.optJSONObject("places")?.mapEntries { key, p ->
            val screen = Screen.entries.firstOrNull { it.key == key } ?: return@mapEntries null
            val cell = if (p.has("x")) Cell(p.getInt("x"), p.getInt("y"), p.getInt("w"), p.getInt("h")) else null
            screen to Place(if (p.has("page")) p.getInt("page") else null, cell, p.optInt("columns", CLASSIC_COLUMNS))
        }
        return Entry(o.getLong("at"), places.orEmpty().values.toMap())
    }

    companion object {
        const val FILE = "widget-retired.json"

        const val KEPT_MS = 30L * 24 * 60 * 60 * 1000

        private const val VERSION = 1

        fun cellOn(
            place: Place,
            columns: Int,
            minWidth: Int,
            taken: List<Cell>,
        ): Cell? {
            val c = place.cell?.rescaled(place.columns, columns, minWidth) ?: return null
            return c.takeIf { it.right <= columns && taken.none(it::overlaps) }
        }
    }
}

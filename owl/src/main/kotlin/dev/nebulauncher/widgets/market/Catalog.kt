package dev.nebulauncher.widgets.market

import dev.nebulauncher.widgets.lang.AIRPODS_COMMAND
import dev.nebulauncher.widgets.lang.CALLS_COMMAND
import dev.nebulauncher.widgets.lang.Compiler
import dev.nebulauncher.widgets.lang.POST_METHODS
import dev.nebulauncher.widgets.lang.SMS_COMMAND
import dev.nebulauncher.widgets.lang.SMS_SEND_COMMAND
import dev.nebulauncher.widgets.lang.Json
import dev.nebulauncher.widgets.lang.Lst
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Bool
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.Str
import dev.nebulauncher.widgets.lang.Value
import dev.nebulauncher.widgets.lang.WidgetError
import dev.nebulauncher.widgets.lang.num

/** One widget in the store's index.json, built by the store repo's CI. */
data class CatalogEntry(
    val id: String,
    val name: String,
    val author: String,
    val version: String,
    val description: String,
    val license: String,
    val path: String,
    val sha256: String,
    val size: Pair<Int, Int>?,
    val requires: Map<String, List<String>>,
    val commands: List<String>,
    val preview: String?,
    val owl: Int = 1,
    val category: String? = null,
    val themePreviews: Map<String, String> = emptyMap(),
    /** The UTC day git says it was added to the store repo, as `YYYY-MM-DD`; null when git couldn't tell. */
    val added: String? = null,
    val new: Boolean = false,
    val icon: String? = null,
    val iconFile: String? = null,
    val screens: Map<String, List<String>> = emptyMap(),
    /** Launchers from before pages install only [path]. */
    val pages: List<FacePage> = emptyList(),
    val elo: Int? = null,
    val stars: Double? = null,
    /** Launchers from before this field show [elo] and [stars], which stay Claude's. */
    val ratings: Map<String, Int> = emptyMap(),
) {
    fun previewFor(theme: String?) = themePreviews[theme] ?: preview

    fun screensFor(theme: String?) = screens[theme] ?: screens[Catalog.DEFAULT_THEME].orEmpty()

    val supported get() = owl <= Compiler.STORE_LEVEL

    val needsLinux get() = requires.isNotEmpty() || commands.any { c -> ANDROID_COMMANDS.none { c.startsWith(it) } && !c.startsWith(Compiler.IF_LINUX) }
}

data class FacePage(
    val path: String,
    val sha256: String,
)

private val ANDROID_COMMANDS =
    POST_METHODS.map { "http $it " } +
        listOf(
            "http GET ", "websocket ", "browser GET ", "image GET ", "sound GET ", "font GET ",
            "read Android notifications", "read installed Android apps", "read the recently opened apps", "read the launcher's apps",
            "listen through the microphone", "read the phone's approximate location", "read events in the phone's calendars",
            "read how the phone is tilted", CALLS_COMMAND, SMS_COMMAND, SMS_SEND_COMMAND, AIRPODS_COMMAND,
            "read an app's shortcuts", "read the clipboard", "show photos you pick on Android", "reply to notifications as you",
            "press the buttons on notifications", "place phone calls", "delete calls from the call log", "act on an app from the drawer's menu",
        )

object Catalog {
    /**
     * Bumped only for changes older launchers can't read; new optional
     * fields don't need it. Per-widget compatibility is [CatalogEntry.owl].
     */
    const val FORMAT = 1

    /** The Omarchy theme the store draws a widget's preview.png in. */
    const val DEFAULT_THEME = "tokyo-night"

    /** The model whose rank file gives the store's order and elo/stars. In the store repo each model's votes and rank files are under rankings/<id>/ (rank.txt, rank-votes.jsonl). */
    const val DEFAULT_RANKING = "claude-sonnet"

    val RANKING_ID = Regex("""[a-z0-9][a-z0-9.-]{0,40}""")

    val CATEGORIES = listOf("news", "dev", "productivity", "drawer", "time", "world", "sport", "finance", "media", "games", "pets", "fun", "home", "system")

    private val ID = Regex("""[a-z0-9][a-z0-9-]{0,38}/[a-z0-9][a-z0-9-]{0,38}""")

    fun parse(
        text: String,
        list: String = "widgets",
    ): List<CatalogEntry> {
        val root = Json.parse(text) as? Obj ?: throw WidgetError("the catalog isn't an object")
        val format = root.fields["format"]?.num()?.toInt() ?: throw WidgetError("the catalog has no format")
        if (format > FORMAT) throw WidgetError("the store needs a newer launcher; update it to browse $list again")
        return (root.fields[list] as? Lst)?.items.orEmpty().mapNotNull { (it as? Obj)?.let(::entry) }
    }

    private fun entry(o: Obj): CatalogEntry? {
        val f = o.fields
        fun s(k: String) = (f[k] as? Str)?.v
        val size = (f["size"] as? Lst)?.items?.mapNotNull { it.num()?.toInt() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
        val requires =
            (f["requires"] as? Obj)?.fields.orEmpty().mapValues { (_, v) -> (v as? Lst)?.items.orEmpty().mapNotNull { (it as? Str)?.v } }
                .filterValues { it.isNotEmpty() }
        // Both name the installed file (Market.fileFor), so only what Review lets into the store.
        val id = s("id")?.takeIf { it.matches(ID) } ?: return null
        val author = s("author")?.takeIf { it == id.substringBefore('/') } ?: return null
        val pages =
            (f["pages"] as? Lst)?.items.orEmpty().map { v ->
                val p = (v as? Obj)?.fields ?: return null
                FacePage((p["path"] as? Str)?.v ?: return null, (p["sha256"] as? Str)?.v ?: return null)
            }
        return CatalogEntry(
            id = id,
            name = s("name") ?: return null,
            author = author,
            version = s("version") ?: return null,
            description = s("description").orEmpty(),
            license = s("license").orEmpty(),
            path = s("path") ?: return null,
            sha256 = s("sha256") ?: return null,
            size = size,
            requires = requires,
            commands = (f["commands"] as? Lst)?.items.orEmpty().mapNotNull { (it as? Str)?.v },
            preview = s("preview"),
            owl = f["owl"]?.num()?.toInt() ?: 1,
            category = s("category"),
            themePreviews = (f["themes"] as? Obj)?.fields.orEmpty().mapNotNull { (k, v) -> (v as? Str)?.v?.let { k to it } }.toMap(),
            added = s("added"),
            new = (f["new"] as? Bool)?.v == true,
            icon = s("icon"),
            iconFile = s("iconFile"),
            screens =
                ((f[WIDGET_SCREENS] ?: f["screens"]) as? Obj)?.fields.orEmpty().mapValues { (_, v) -> (v as? Lst)?.items.orEmpty().mapNotNull { (it as? Str)?.v } }
                    .filterValues { it.isNotEmpty() },
            pages = pages,
            elo = f["elo"]?.num()?.toInt(),
            stars = f["stars"]?.num()?.takeIf { it in 0.0..5.0 },
            ratings =
                (f["ratings"] as? Obj)?.fields.orEmpty().mapNotNull { (k, v) ->
                    v.num()?.toInt()?.takeIf { k.matches(RANKING_ID) }?.let { k to it }
                }.toMap(),
        )
    }

    fun stars(elos: Map<String, Int>): Map<String, Double> {
        val best = elos.entries.sortedByDescending { it.value }
        val last = (best.size - 1).coerceAtLeast(1)
        return best.withIndex().associate { (i, e) -> e.key to Math.round((5.0 - 1.2 * i / last) * 10) / 10.0 }
    }

    /**
     * A widget's screens, under their own key: launchers up to 1.14.0 read `screens` for widgets too and squeeze
     * each picture into the tile's shape, so they mustn't see them. Apps and faces keep `screens`.
     */
    const val WIDGET_SCREENS = "widgetScreens"

    fun compareVersions(
        a: String,
        b: String,
    ): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    fun metaText(v: Value?): String? =
        when (v) {
            is Str -> v.v.trim()
            is Num -> v.toString()
            else -> null
        }
}

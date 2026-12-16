package dev.nebulauncher.linux

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.nebulauncher.R
import dev.nebulauncher.upgrade.Versioned
import dev.nebulauncher.upgrade.mapObjects
import dev.nebulauncher.upgrade.strings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val TAG = "updates"

private const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

private const val RETRY_MS = 15 * 60 * 1000L

data class ToolUpdate(
    val name: String,
    val current: String,
    val latest: String,
)

data class PendingUpdates(
    val packages: List<String>,
    val tools: List<ToolUpdate>,
    val checkedAt: Long,
    @StringRes val error: Int? = null,
) {
    val count get() = packages.size + tools.size
}

class SystemUpdates(
    private val proot: Proot,
    private val pacman: Pacman,
    private val agents: AgentStore,
    private val metered: () -> Boolean,
    private val saver: () -> Boolean,
) {
    private val file = File(proot.filesDir, "updates.json")

    var pending by mutableStateOf<PendingUpdates?>(null)
        private set

    var checking by mutableStateOf(false)
        private set

    var job by mutableStateOf<JobState>(JobState.Idle)
        private set

    fun load() {
        val data = Versioned.readFile(file, VERSION) ?: return
        pending =
            PendingUpdates(
                packages = data.optJSONArray("packages")?.strings().orEmpty(),
                tools =
                    data.optJSONArray("tools")?.mapObjects { ToolUpdate(it.getString("name"), it.getString("current"), it.getString("latest")) }.orEmpty(),
                checkedAt = data.optLong("checkedAt"),
            )
    }

    fun forget() {
        file.delete()
        pending = null
        job = JobState.Idle
        lastAttempt = 0L
    }

    private var lastAttempt = 0L

    suspend fun check(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (checking || job is JobState.Working) return
        if (!force && !checkDue(now, pending?.checkedAt ?: 0L, lastAttempt, metered(), saver())) return
        lastAttempt = now
        checking = true
        try {
            val result = withContext(Dispatchers.IO) { runCheck() }
            pending = result
            if (result.error == null) withContext(Dispatchers.IO) { save(result) }
        } finally {
            checking = false
        }
    }

    private fun runCheck(): PendingUpdates {
        val out = StringBuilder()
        val code = runCatching { proot.run(CHECK_SCRIPT) { out.appendLine(it) } }.getOrElse { -1 }
        val text = out.toString()
        val now = System.currentTimeMillis()
        if (code != 0 || "#pacman-error" in text) {
            Log.w(TAG, "check failed ($code): ${text.takeLast(300)}")
            return PendingUpdates(pending?.packages.orEmpty(), pending?.tools.orEmpty(), pending?.checkedAt ?: 0L, error = R.string.linux_updates_unreachable)
        }
        val packages =
            text
                .substringAfter("#pacman\n")
                .substringBefore("#mise")
                .lines()
                .map { it.trim() }
                .filter { it.contains(" -> ") }
                .map { it.replace(" -> ", " → ") }
        return PendingUpdates(packages, parseMise(text.substringAfter("#mise\n", "")), now)
    }

    private fun parseMise(json: String): List<ToolUpdate> {
        val root = runCatching { JSONObject(json.trim().ifEmpty { "{}" }) }.getOrElse { return emptyList() }
        return root.keys().asSequence().mapNotNull { key ->
            val o = root.optJSONObject(key) ?: return@mapNotNull null
            val latest = o.optString("latest").ifEmpty { return@mapNotNull null }
            val name = AGENTS.firstOrNull { it.pkg == key || it.pkg == o.optString("name") }?.name ?: key
            ToolUpdate(name, o.optString("current").ifEmpty { "?" }, latest)
        }.toList()
    }

    private fun save(p: PendingUpdates) {
        val data =
            JSONObject()
                .put("packages", JSONArray(p.packages))
                .put("tools", JSONArray(p.tools.map { JSONObject().put("name", it.name).put("current", it.current).put("latest", it.latest) }))
                .put("checkedAt", p.checkedAt)
        runCatching { Versioned.writeFile(file, VERSION, data) }
    }

    suspend fun updateAll(): Boolean {
        if (job is JobState.Working) return false
        job = JobState.Working(R.string.linux_job_waiting, emptyList())
        val (ok, _) = agents.lock.withLock { proot.trackedJob(R.string.linux_job_updating, UPDATE_SCRIPT, pacman.lock) { job = it } }
        withContext(Dispatchers.IO) { agents.load() }
        check(force = true)
        return ok
    }

    internal companion object {
        private const val VERSION = 1

        fun checkDue(
            now: Long,
            checkedAt: Long,
            lastAttempt: Long,
            metered: Boolean,
            saver: Boolean,
        ) = !metered && !saver && now - checkedAt >= CHECK_INTERVAL_MS && now - lastAttempt >= RETRY_MS

        /**
         * pacman against a private copy of the sync databases kept in /var/cache, so its conditional
         * downloads carry over between launches (what checkupdates does,
         * without fakeroot): the real ones stay as they are, so this can't cause a partial
         * upgrade and never waits on pacman's lock. Then mise, if it's installed. A check Android killed
         * leaves its own lock behind; [check] never runs
         * two at once, so a lock no pacman holds is that leftover and goes (#322).
         */
        val CHECK_SCRIPT =
            """
            t=/var/cache/nebulauncher-updates
            mkdir -p "${'$'}t"
            ln -sfn /var/lib/pacman/local "${'$'}t/local"
            pgrep -x pacman >/dev/null || rm -f "${'$'}t/db.lck"
            if pacman -Sy --dbpath "${'$'}t" --logfile /dev/null >/dev/null 2>&1; then
              echo '#pacman'
              pacman -Qu --dbpath "${'$'}t" 2>/dev/null
            else
              echo '#pacman-error'
            fi
            echo '#mise'
            if command -v mise >/dev/null; then mise outdated --json 2>/dev/null; fi
            true
            """.trimIndent()

        val UPDATE_SCRIPT =
            "pacman -Syyu --noconfirm && $CLEAN_PACMAN_CACHE && " +
                "if command -v mise >/dev/null; then $MISE_SELF_UPDATE && $MISE_NODE_FOR_AGENTS && mise upgrade; " +
                "ok=\$?; $MISE_PRUNE; $MISE_CLEANUP; [ \$ok -eq 0 ]; fi && $OWN_UPDATES"
    }
}

package dev.nebulauncher.linux

import android.Manifest
import android.content.Context
import android.os.FileObserver
import android.os.SystemClock
import android.util.Log
import androidx.annotation.AnyThread
import dev.nebulauncher.BuildConfig
import dev.nebulauncher.storage.PhoneFolders
import dev.nebulauncher.PickActivity
import dev.nebulauncher.R
import dev.nebulauncher.storage.mimeOf
import dev.nebulauncher.widgets.lang.Str
import dev.nebulauncher.widgets.runtime.battery
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import androidx.core.content.FileProvider
import dev.nebulauncher.system.hasPermission
import dev.nebulauncher.system.postLinuxNotification
import dev.nebulauncher.upgrade.Managed
import dev.nebulauncher.upgrade.Policy
import dev.nebulauncher.upgrade.writeAtomically
import dev.nebulauncher.widgets.lang.Bool
import dev.nebulauncher.widgets.lang.Json
import dev.nebulauncher.widgets.lang.Lst
import dev.nebulauncher.widgets.lang.Null
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.Value
import dev.nebulauncher.widgets.lang.bool
import dev.nebulauncher.widgets.runtime.Aap
import dev.nebulauncher.widgets.runtime.AirPods
import dev.nebulauncher.widgets.runtime.PhoneCalendar
import dev.nebulauncher.widgets.runtime.PhoneLocation
import dev.nebulauncher.widgets.runtime.StepCounter
import dev.nebulauncher.widgets.runtime.Surroundings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

private const val TAG = "phone"

internal const val MAX_LAST_CALL_KEYS = 64

internal fun allowedCall(
    calls: MutableMap<String, Long>,
    key: String,
    minMs: Long,
    now: Long,
): Boolean {
    val last = calls[key]
    if (last != null && now - last < minMs) return false
    calls[key] = now
    return true
}

internal fun takeRequest(
    request: File,
    held: File,
    maxBytes: Int,
): ByteArray? {
    try {
        Files.move(request.toPath(), held.toPath(), StandardCopyOption.ATOMIC_MOVE)
    } catch (e: NoSuchFileException) {
        return null
    }
    try {
        val attributes = Files.readAttributes(held.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!attributes.isRegularFile) throw IOException("not a file")
        if (attributes.size() > maxBytes) throw IOException("over $maxBytes bytes")
        val bytes = ByteArray(attributes.size().toInt())
        DataInputStream(FileInputStream(held)).use { it.readFully(bytes) }
        return bytes
    } finally {
        deleteWithoutFollowing(held)
    }
}

internal fun cappedCallMap(): LinkedHashMap<String, Long> =
    object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>) = size > MAX_LAST_CALL_KEYS
    }

class PhoneBridge(
    private val context: Context,
    private val proot: Proot,
    private val location: PhoneLocation,
    private val visible: () -> Boolean,
    private val calendar: PhoneCalendar,
    private val steps: StepCounter,
    private val airpods: () -> AirPods,
    private val surroundings: () -> Surroundings,
    private val folders: PhoneFolders,
    private val screen: () -> ScreenCommands,
    private val scope: CoroutineScope,
) {
    private val inbox = File(proot.runtimeDir, "phone")
    private val held = File(proot.filesDir, "phone-requests")
    private var observer: FileObserver? = null
    private var lastCalendarAt = 0L

    private val lastCall = cappedCallMap()

    private val _recentActivity = MutableStateFlow<List<Entry>>(emptyList())

    val recentActivity = _recentActivity.asStateFlow()

    data class Entry(
        val time: Long,
        val command: String,
        val result: String,
    )

    fun managed(): List<Managed> {
        val bin = File(proot.rootfs, "usr/local/bin")
        return listOf(
            Managed.asset(context, SCRIPT, File(bin, COMMAND), Policy.Owned, executable = true),
            Managed.text(File(bin, OLD_COMMAND), Policy.Owned, executable = true) {
                "#!/bin/sh\n# nebulauncher: phone was the name of nebulauncher until 0.20\nexec $COMMAND \"$@\"\n"
            },
            Managed.text(File(bin, UPSTREAM_COMMAND), Policy.Owned, executable = true) { "#!/bin/sh\nexec $COMMAND \"$@\"\n" },
        )
    }

    @AnyThread
    fun start() {
        if (observer != null) return
        inbox.mkdirs()
        inbox.listFiles()?.forEach { it.delete() }
        held.mkdirs()
        held.listFiles()?.forEach(::deleteWithoutFollowing)
        observer =
            object : FileObserver(inbox, CLOSE_WRITE or MOVED_TO) {
                override fun onEvent(
                    event: Int,
                    path: String?,
                ) {
                    if (path == null || !path.endsWith(".req") || '/' in path) return
                    val id = path.removeSuffix(".req")
                    runCatching { File(inbox, "$id.ack").createNewFile() }
                    scope.launch { receive(id) }
                }
            }.also { it.startWatching() }
    }

    private suspend fun receive(id: String) {
        val request = withContext(Dispatchers.IO) { runCatching { takeRequest(File(inbox, "$id.req"), File(held, "$id.req"), MAX_REQUEST_BYTES) } }
        val bytes = request.getOrElse { return send(id, Answer.Usage("the request can't be read: ${it.message}")) } ?: return
        val args = String(bytes).removeSuffix("\u0000").split('\u0000')
        val reply =
            try {
                when (args[0]) {
                    "location" -> if (allow("location", LOCATION_RATE_MS)) location() else rateLimited("location")
                    "calendar" -> if (allow("calendar", CALENDAR_RATE_MS)) calendar(args.getOrNull(1)) else rateLimited("calendar")
                    "battery" -> battery()
                    "environment" -> environment()
                    "steps" -> steps()
                    "share" -> share(args.drop(1).filter { it.isNotEmpty() })
                    "version" -> Answer.Ok(Obj(mapOf("version" to Str(BuildConfig.VERSION_NAME), "versionCode" to Num(BuildConfig.VERSION_CODE.toDouble()), "commands" to Lst(COMMANDS.map(::Str)))))
                    "notify" -> notify(args.getOrNull(1).orEmpty(), args.getOrNull(2)?.takeIf { it.isNotEmpty() })
                    "airpods" -> airpods(args.getOrNull(1)?.takeIf { it.isNotEmpty() }, args.getOrNull(2))
                    "folders" -> withContext(Dispatchers.IO) { folders() }
                    "ls" -> withContext(Dispatchers.IO) { ls(args.getOrNull(1).orEmpty()) }
                    "get" -> withContext(Dispatchers.IO) { get(args.drop(1)) }
                    "put" -> withContext(Dispatchers.IO) { put(args.drop(1)) }
                    "pick" -> pick(args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: Proot.GUEST_DOWNLOADS)
                    "screen" -> withContext(Dispatchers.Default) { screen().run(args.drop(1)) }
                    else -> Answer.Usage("unknown command '${args[0]}'")
                }
            } catch (e: Exception) {
                Log.w(TAG, "phone ${args[0]} failed", e)
                Answer.Error("${args[0]} failed: ${e.message}")
            }
        record(args[0], reply)
        send(id, reply)
    }

    private suspend fun send(
        id: String,
        reply: Answer,
    ) = withContext(Dispatchers.IO) {
        if (File(inbox, "$id.ack").exists()) runCatching { writeAtomically(File(inbox, "$id.done"), (reply.text + "\n").toByteArray()) }
    }

    private fun allow(
        key: String,
        minMs: Long,
        now: Long = SystemClock.elapsedRealtime(),
    ): Boolean = allowedCall(lastCall, key, minMs, now)

    private fun rateLimited(command: String) = Answer.Denied("too many '$command' requests; wait a moment and ask again")

    private fun record(
        command: String,
        reply: Answer,
    ) {
        val result =
            when (reply) {
                is Answer.Ok, is Answer.OkJson -> "ok"
                is Answer.Denied -> "denied"
                is Answer.Error -> "error"
                is Answer.Usage -> "usage"
            }
        _recentActivity.update { (it + Entry(System.currentTimeMillis(), command, result)).takeLast(MAX_ACTIVITY) }
    }
    private var lastLocation: Answer? = null
    private var lastLocationAt = 0L

    private suspend fun location(): Answer {
        if (!visible()) return Answer.Denied(NOT_IN_FRONT)
        val now = SystemClock.elapsedRealtime()
        lastLocation?.let {
            if (now - lastLocationAt < LOCATION_EVERY_MS && (it !is Answer.Ok || context.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION))) return it
        }
        location.recheck()
        val v = location.updates().settle(LOCATION_MS) { !it.flag("granted") || it.flag("available") }
        if (!visible()) return Answer.Denied(NOT_IN_FRONT)
        val answer =
            when {
                v == null || !v.flag("granted") -> Answer.Denied(NOT_ALLOWED.format("location"))
                !v.flag("available") -> Answer.Error("no location yet; is location on?")
                else -> Answer.Ok(v.without("granted", "available"))
            }
        lastLocation = answer
        lastLocationAt = now
        return answer
    }

    private suspend fun calendar(days: String?): Answer {
        if (!visible()) return Answer.Denied(NOT_IN_FRONT)
        val n = if (days.isNullOrEmpty()) DAYS else days.toIntOrNull()?.takeIf { it in 1..MAX_DAYS } ?: return Answer.Usage("days: 1 to $MAX_DAYS")
        val now = SystemClock.elapsedRealtime()
        if (now - lastCalendarAt < CALENDAR_EVERY_MS) return Answer.Denied(TOO_SOON.format("calendar", CALENDAR_EVERY_MS / 1000))
        val before = lastCalendarAt
        lastCalendarAt = now
        val events = calendar.read(n, MAX_EVENTS) ?: run {
            lastCalendarAt = before
            return Answer.Denied(NOT_ALLOWED.format("calendar"))
        }
        if (!visible()) return Answer.Denied(NOT_IN_FRONT)
        return Answer.Ok(Lst(events))
    }

    private fun notify(
        title: String,
        text: String?,
    ): Answer {
        if (title.isBlank()) return Answer.Usage("notify: a title")
        val posted = context.postLinuxNotification(title, text)
        return if (posted) Answer.Ok(null) else Answer.Denied(NO_NOTIFICATIONS)
    }

    private suspend fun environment(): Answer {
        val v = withTimeoutOrNull(ENVIRONMENT_MS) { surroundings().updates().first() } ?: return Answer.Error("the sensors didn't answer")
        if ((v as Obj).fields.values.all { it == Null }) return Answer.Error("this phone has no air pressure, light, temperature or humidity sensor")
        return Answer.Ok(v)
    }

    private fun steps(): Answer {
        steps.recheck()
        val v = steps.now() as Obj
        return when {
            v.fields["granted"] != bool(true) -> Answer.Denied(NOT_ALLOWED.format("physical activity"))
            v.fields["available"] != bool(true) -> Answer.Error("this phone has no step counter")
            v.fields["since"] == Null -> Answer.Error("no steps counted yet; the launcher counts from when it was allowed")
            else -> Answer.Ok(v.without("granted", "available"))
        }
    }

    private fun battery(): Answer {
        val saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val v = battery(context) as Obj
        return Answer.Ok(Obj(v.fields + ("saver" to bool(saver))))
    }

    private suspend fun share(paths: List<String>): Answer {
        if (paths.isEmpty()) return Answer.Usage("share: one or more files")
        val uris = ArrayList<Uri>()
        val mimes = HashSet<String>()
        for (path in paths) {
            val file = withContext(Dispatchers.IO) { proot.guestFile(path)?.takeIf { it.isFile } }
            val uri = file?.let { runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", it) }.getOrNull() } ?: return Answer.Error("share: $path can't be handed to Android")
            uris += uri
            mimes += mimeOf(file.name) ?: "*/*"
        }
        val mime = mimes.singleOrNull() ?: mimes.map { it.substringBefore('/') }.toSet().singleOrNull()?.let { "$it/*" } ?: "*/*"
        val send =
            if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }.setType(mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply { clipData = ClipData.newUri(context.contentResolver, "", uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } } }
        return try {
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            Answer.Ok(null)
        } catch (e: ActivityNotFoundException) {
            Answer.Error("share: no app to share with")
        }
    }

    private fun folders(): Answer = Answer.Ok(Lst(folders.folders().map { Obj(mapOf("name" to Str(it.name))) }))

    private fun ls(path: String): Answer {
        if (path.isEmpty()) return folders()
        val doc = folders.find(path) ?: return noSuch(path)
        val docs = if (doc.isDir) folders.list(doc) else listOf(doc)
        return Answer.Ok(
            Lst(
                docs.map {
                    Obj(mapOf("name" to Str(it.name), "dir" to bool(it.isDir), "size" to Num(it.size.toDouble()), "modified" to Num((it.modified / 1000).toDouble())))
                },
            ),
        )
    }

    private fun get(args: List<String>): Answer {
        if (args.size < 2) return Answer.Usage("get: <folder>/<path>... <linux path>")
        val all = folders.folders()
        val docs = args.dropLast(1).map { folders.find(it, all) ?: return noSuch(it) }
        val dest = proot.guestFs.normalize(args.last())
        val destFile = proot.guestFile(dest) ?: return Answer.Error("get: $dest is out of Linux")
        val into = destFile.isDirectory
        if (docs.size > 1 && !into) return Answer.Usage("get: $dest isn't a folder")
        val written = ArrayList<Value>()
        for (doc in docs) {
            val (file, path) = if (into) File(destFile, doc.name) to proot.guestFs.child(dest, doc.name) else destFile to dest
            if (file.parentFile?.isDirectory != true) return Answer.Error("get: no folder ${dest.substringBeforeLast('/')}")
            folders.copyIn(doc, file)
            written += Str(path)
        }
        return Answer.Ok(Lst(written))
    }

    private fun put(args: List<String>): Answer {
        if (args.size < 2) return Answer.Usage("put: <linux path>... <folder>[/path]")
        val sources = args.dropLast(1).map { p -> (proot.guestFile(p)?.takeIf { it.exists() } ?: return Answer.Error("put: $p can't be read from Linux")) }
        val dest = args.last().trim('/')
        val all = folders.folders()
        val there = folders.find(dest, all)
        val written = ArrayList<Value>()
        if (there?.isDir == true) {
            for (src in sources) written += Str(folders.copyOut(src, there).path)
        } else {
            val parent = dest.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { folders.find(it, all) }
            if (sources.size > 1 || parent == null || !parent.isDir) return noSuch(dest)
            written += Str(folders.copyOut(sources[0], parent, dest.substringAfterLast('/')).path)
        }
        return Answer.Ok(Lst(written))
    }

    private suspend fun pick(dir: String): Answer {
        val into = withContext(Dispatchers.IO) { proot.guestFile(dir)?.takeIf { it.isDirectory || (dir == Proot.GUEST_DOWNLOADS && it.mkdirs()) } } ?: return Answer.Usage("pick: $dir isn't a folder")
        val picked = PickActivity.picked()
        try {
            context.startActivity(Intent(context, PickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            return Answer.Error("pick: no file picker")
        }
        val uris = withTimeoutOrNull(PICK_MS) { picked.await() } ?: emptyList()
        if (uris.isEmpty()) return Answer.Error("nothing picked")
        val paths = withContext(Dispatchers.IO) { uris.map { Str(proot.guestFs.child(dir, folders.copyIn(it, into).name)) } }
        return Answer.Ok(Lst(paths))
    }

    private fun noSuch(path: String): Answer {
        val name = path.trim('/').substringBefore('/')
        return if (folders.folders().none { it.name == name }) {
            Answer.Denied("no phone folder '$name'; `nebulauncher folders` lists them, and the launcher's settings (permissions) add one")
        } else {
            Answer.Error("no $path")
        }
    }

    private suspend fun airpods(
        word: String?,
        arg: String?,
    ): Answer {
        if (word != null && word !in CONTROLS) return Answer.Usage("airpods: one of ${CONTROLS.joinToString(", ")}")
        val pods = airpods()
        pods.recheck()
        if (!pods.supported) return Answer.Error("this phone can't link to AirPods (Android 16 QPR3 or later)")
        if (!pods.granted) return Answer.Denied(NOT_ALLOWED.format("Bluetooth"))
        if (!pods.enabled) return Answer.Error("Bluetooth is off")
        val updates = pods.updates()
        val v = updates.settle(AIRPODS_MS) { it.flag("connected") && (it.has("left") || it.has("right") || it.has("headset")) }
        if (v == null || !v.flag("connected")) return Answer.Error("no AirPods connected")
        if (word == null) return Answer.Ok(v.without("supported", "granted"))
        pods.control(word, arg?.takeIf { it.isNotEmpty() }?.let(::argument))
        val after = updates.settle(CONTROL_MS) { it != v } ?: v
        return Answer.Ok(after.without("supported", "granted"))
    }

    internal sealed class Answer(
        val text: String,
    ) {
        class Ok(
            value: Value?,
        ) : Answer("ok" + (value?.let { "\n" + (Json.write(it) ?: "null") } ?: ""))

        class OkJson(
            json: String,
        ) : Answer("ok\n$json")

        /** Nothing to say: exit code 1. */
        class Error(
            message: String,
        ) : Answer("error: $message")

        class Usage(
            message: String,
        ) : Answer("usage: $message")

        class Denied(
            message: String,
        ) : Answer("denied: $message")
    }

    private companion object {
        const val COMMAND = "nebulauncher"
        const val OLD_COMMAND = "phone"
        const val UPSTREAM_COMMAND = "omalauncher"
        const val SCRIPT = "$COMMAND.sh"
        const val MAX_REQUEST_BYTES = 256 * 1024
        val COMMANDS = listOf("location", "calendar", "airpods", "battery", "environment", "steps", "notify", "share", "folders", "ls", "get", "put", "pick", "screen", "version")
        const val NO_NOTIFICATIONS = "the launcher may not post notifications; turn them on in its settings (permissions), or the \"agents and scripts\" ones in Android's"
        const val NOT_ALLOWED = "the launcher isn't allowed the %s; a widget that shows it asks, or Android's settings for the app"
        const val TOO_SOON = "the %s was just read; wait at least %d seconds and ask again"
        const val NOT_IN_FRONT = "the launcher isn't on screen, so no widget could be showing this; bring it to the front and ask again"
        const val LOCATION_MS = 10_000L
        const val LOCATION_EVERY_MS = 5_000L
        const val CALENDAR_EVERY_MS = 60_000L
        const val AIRPODS_MS = 12_000L
        const val CONTROL_MS = 2_000L
        const val ENVIRONMENT_MS = 3_000L
        /** Under the script's 2 minutes, so a picker left open says nothing was picked. */
        const val PICK_MS = 110_000L
        const val DAYS = 14
        const val MAX_DAYS = 366
        const val MAX_EVENTS = 1000
        const val LOCATION_RATE_MS = 2_000L
        const val CALENDAR_RATE_MS = 2_000L
        const val MAX_ACTIVITY = 50
        val CONTROLS = Aap.MODES + listOf("next", "conversation", "oneBud", "earDetection", "adaptiveLevel")

        fun argument(text: String): Value =
            when (text) {
                "on" -> bool(true)
                "off" -> bool(false)
                else -> Json.parseOrText(text)
            }

        fun Value.flag(key: String) = ((this as? Obj)?.fields?.get(key) as? Bool)?.v == true

        fun Value.has(key: String) = (this as? Obj)?.fields?.get(key).let { it != null && it != Null && !(it is Num && it.v.isNaN()) }

        fun Value.without(vararg keys: String): Value = (this as? Obj)?.let { o -> Obj(o.fields - keys.toSet()) } ?: this

        suspend fun <T> Flow<T>.settle(
            ms: Long,
            done: (T) -> Boolean,
        ): T? {
            var last: T? = null
            return withTimeoutOrNull(ms) { onEach { last = it }.first(done) } ?: last
        }
    }
}

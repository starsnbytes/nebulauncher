package dev.nebulauncher.widgets.runtime

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Build
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import dev.nebulauncher.apps.AppLabels
import dev.nebulauncher.widgets.lang.Lst
import dev.nebulauncher.widgets.lang.Null
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.Str
import dev.nebulauncher.widgets.lang.Value
import dev.nebulauncher.widgets.lang.bool
import dev.nebulauncher.widgets.lang.num
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import dev.nebulauncher.widgets.lang.textOrNull

class Notifications(
    private val context: Context,
    private val media: Media,
    private val profile: (UserHandle) -> String?,
) {
    private val worker = Dispatchers.Default.limitedParallelism(1)

    private val labels = AppLabels(context)

    private val bitmaps = ConcurrentHashMap<String, Bitmap>()

    private val pictures = HashMap<String, Pair<List<Any?>, String>>()

    private val seen = HashSet<String>()

    private var pictureSerial = 0

    fun art(src: String): Bitmap? = bitmaps[src]

    private fun shown(): List<StatusBarNotification> {
        val listener = MediaListener.connected ?: return emptyList()
        val all = runCatching { listener.activeNotifications }.getOrNull().orEmpty()
        return all.filter(::listed).sortedByDescending { it.postTime }
    }

    fun value(): Value {
        val available = media.granted && MediaListener.connected != null
        val shown = if (available) shown() else emptyList()
        lastShown = shown.mapTo(HashSet()) { it.key }
        seen.clear()
        val items =
            shown.take(MAX_ITEMS).map { sbn ->
                val kind = profile(sbn.user)
                Obj(
                    mapOf(
                        "key" to Str(sbn.key),
                        "app" to Str(labels[sbn.packageName]),
                        "package" to Str(sbn.packageName),
                        "profile" to (kind?.let(::Str) ?: Null),
                        "icon" to Str("app:" + sbn.packageName + (kind?.let { "@$it" } ?: "")),
                        "title" to Str(title(sbn).orEmpty()),
                        "text" to Str(text(sbn).orEmpty()),
                        "picture" to (picture(sbn.key, "picture", bitmap(sbn, Notification.EXTRA_PICTURE))?.let(::Str) ?: Null),
                        "largeIcon" to (picture(sbn.key, "large", largeIcon(sbn))?.let(::Str) ?: Null),
                        "time" to Num(Math.floor(sbn.postTime / 1000.0)),
                        "clearable" to bool(sbn.isClearable),
                        "actions" to Lst(actions(sbn).map(::action)),
                    ),
                )
            }
        pictures.keys.retainAll(seen)
        bitmaps.keys.retainAll(pictures.values.mapTo(HashSet()) { it.second })
        return Obj(mapOf("available" to bool(available), "count" to Num(shown.size.toDouble()), "items" to Lst(items)))
    }

    private fun largeIcon(sbn: StatusBarNotification): Bitmap? = bitmap(sbn, Notification.EXTRA_LARGE_ICON) ?: bitmap(sbn, Notification.EXTRA_LARGE_ICON_BIG)

    private fun bitmap(
        sbn: StatusBarNotification,
        name: String,
    ): Bitmap? =
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                sbn.notification.extras.getParcelable(name, Bitmap::class.java)
            } else {
                @Suppress("DEPRECATION")
                sbn.notification.extras.getParcelable<Bitmap>(name)
            }
        }.getOrNull()

    private fun picture(
        key: String,
        kind: String,
        bitmap: Bitmap?,
    ): String? {
        val field = "$key\u0000$kind"
        seen += field
        if (bitmap == null) {
            pictures.remove(field)
            return null
        }
        val id = listOf<Any?>(bitmap.width, bitmap.height, bitmap.byteCount, bitmap.generationId)
        pictures[field]?.let { (was, src) -> if (was == id) return src }
        val src = "notification:${++pictureSerial}"
        pictures[field] = id to src
        bitmaps[src] = bitmap
        return src
    }

    private fun actions(sbn: StatusBarNotification): List<Notification.Action> = sbn.notification.actions.orEmpty().toList()

    private fun replies(a: Notification.Action) = a.remoteInputs.orEmpty().any { it.allowFreeFormInput }

    private fun action(a: Notification.Action) = Obj(mapOf("title" to Str(a.title?.toString().orEmpty()), "reply" to bool(replies(a))))

    fun updates(): Flow<Value> = MediaListener.changes.map { withContext(worker) { value() } }.distinctUntilChanged()

    fun control(
        command: String,
        key: String?,
        arg: Value?,
    ) {
        val listener = MediaListener.connected
        if (!media.granted || listener == null) return media.openAccessSettings()
        if (command == "clear") return listener.cancelAllNotifications()
        if (command == "snoozeAll") {
            val ms = snoozeMs(key?.toDoubleOrNull()) ?: return
            for (sbn in shown()) if (sbn.isClearable) runCatching { listener.snoozeNotification(sbn.key, ms) }
            return
        }
        // Android has no unsnooze for apps, but snoozing a snoozed one again replaces its time: a moment, and it's back.
        if (command == "unsnooze" || command == "unsnoozeAll") {
            val snoozed = runCatching { listener.snoozedNotifications }.getOrNull().orEmpty()
            for (sbn in snoozed) if (command == "unsnoozeAll" || sbn.key == key) runCatching { listener.snoozeNotification(sbn.key, UNSNOOZE_MS) }
            return
        }
        val sbn = key?.let { runCatching { listener.getActiveNotifications(arrayOf(it)) }.getOrNull()?.firstOrNull() } ?: return
        when (command) {
            "open" -> if (send(sbn.notification.contentIntent)) autoCancel(listener, sbn)
            "dismiss" -> listener.cancelNotification(sbn.key)
            "snooze" -> snoozeMs(arg?.num())?.let { if (sbn.isClearable) runCatching { listener.snoozeNotification(sbn.key, it) } }
            "action" -> {
                val action = arg?.num()?.toInt()?.let { actions(sbn).getOrNull(it) } ?: return
                if (!replies(action)) send(action.actionIntent)
            }
            "reply" -> {
                val text = arg.textOrNull()?.takeIf { it.isNotBlank() } ?: return
                val action = actions(sbn).firstOrNull(::replies) ?: return
                val inputs = action.remoteInputs.filter { it.allowFreeFormInput }.toTypedArray()
                val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                RemoteInput.addResultsToIntent(inputs, fill, Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } })
                RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
                send(action.actionIntent, fill)
            }
        }
    }

    /** Android's shortest snooze that still reliably ends. */
    private val UNSNOOZE_MS = 1000L

    private fun snoozeMs(seconds: Double?) = seconds?.takeIf { it > 0 }?.coerceIn(60.0, 7 * 24 * 3600.0)?.let { (it * 1000).toLong() }

    private fun send(
        intent: PendingIntent?,
        fill: Intent? = null,
    ): Boolean {
        intent ?: return false
        val options =
            if (Build.VERSION.SDK_INT >= 34) {
                @Suppress("DEPRECATION")
                ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
            } else {
                null
            }
        return runCatching { intent.send(context, 0, fill, null, null, null, options) }.isSuccess
    }

    private fun autoCancel(
        listener: MediaListener,
        sbn: StatusBarNotification,
    ) {
        if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) listener.cancelNotification(sbn.key)
    }

    companion object {
        private const val MAX_ITEMS = 50

        private const val HIDDEN = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY

        @Volatile
        private var lastShown: Set<String> = emptySet()

        fun listable(
            flags: Int,
            titled: Boolean,
        ) = flags and HIDDEN == 0 && titled

        fun matters(
            flags: Int,
            titled: Boolean,
            key: String,
            shown: Set<String>,
        ) = listable(flags, titled) || key in shown

        fun matters(sbn: StatusBarNotification) = matters(sbn.notification.flags, title(sbn) != null || text(sbn) != null, sbn.key, lastShown)

        private fun listed(sbn: StatusBarNotification) = listable(sbn.notification.flags, title(sbn) != null || text(sbn) != null)

        private fun title(sbn: StatusBarNotification) = extra(sbn, Notification.EXTRA_TITLE)

        private fun text(sbn: StatusBarNotification) = extra(sbn, Notification.EXTRA_TEXT)

        private fun extra(
            sbn: StatusBarNotification,
            name: String,
        ) = runCatching { sbn.notification.extras.getCharSequence(name) }.getOrNull()?.toString()?.takeIf { it.isNotBlank() }
    }
}

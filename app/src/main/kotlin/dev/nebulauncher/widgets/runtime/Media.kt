package dev.nebulauncher.widgets.runtime

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import dev.nebulauncher.apps.AppLabels
import dev.nebulauncher.widgets.lang.Lst
import dev.nebulauncher.widgets.lang.Null
import dev.nebulauncher.widgets.lang.Num
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.Str
import dev.nebulauncher.widgets.lang.Value
import dev.nebulauncher.widgets.lang.bool
import dev.nebulauncher.widgets.lang.num
import dev.nebulauncher.widgets.lang.textOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android requires notification access before an app may see other apps' media sessions. */
class MediaListener : NotificationListenerService() {
    override fun onListenerConnected() {
        connected = this
        NotificationDots.connected(this)
        VoipCalls.connected(this)
        changes.update { it + 1 }
    }

    override fun onListenerDisconnected() {
        gone()
        VoipCalls.disconnected(this)
        changes.update { it + 1 }
    }

    override fun onNotificationPosted(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
    ) {
        if (sbn != null && rankingMap != null) NotificationDots.posted(this, sbn, rankingMap)
        if (sbn != null) VoipCalls.posted(this, sbn)
        if (sbn == null || Notifications.matters(sbn)) changes.update { it + 1 }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
    ) {
        if (sbn != null) NotificationDots.removed(sbn.key)
        if (sbn != null) VoipCalls.removed(this, sbn)
        if (sbn == null || Notifications.matters(sbn)) changes.update { it + 1 }
    }

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        if (rankingMap != null) NotificationDots.ranked(rankingMap)
    }

    override fun onDestroy() {
        gone()
        super.onDestroy()
    }

    private fun gone() {
        if (connected !== this) return
        connected = null
        NotificationDots.disconnected()
    }

    companion object {
        @Volatile
        var connected: MediaListener? = null
            private set

        val changes = MutableStateFlow(0)
    }
}

fun mediaPosition(
    positionMs: Long,
    updatedAt: Long,
    speed: Float,
    playing: Boolean,
    now: Long,
    durationMs: Long?,
): Double {
    val drift = if (playing && updatedAt > 0) (now - updatedAt) * speed.toDouble() else 0.0
    val ms = (positionMs + drift).coerceAtLeast(0.0)
    return Math.floor((durationMs?.let { ms.coerceAtMost(it.toDouble()) } ?: ms) / 1000.0)
}

class Media(
    private val context: Context,
) {
    private val component = ComponentName(context, MediaListener::class.java)
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    val granted get() = notifications.isNotificationListenerAccessGranted(component)

    /** Android may not have bound the listener yet after a start, or may have let it go, though access is granted. */
    fun reconnect() {
        runCatching { NotificationListenerService.requestRebind(component) }.onFailure { Log.w("widgets", "rebind: ${it.message}") }
    }

    private val worker = Dispatchers.Default.limitedParallelism(1)

    @Volatile
    private var art: Pair<String, Bitmap>? = null

    private var artTrack: List<Any?>? = null
    private var artSerial = 0

    fun art(src: String): Bitmap? = art?.takeIf { it.first == src }?.second

    fun playingPackage(): String? = controller()?.packageName

    @Volatile
    private var shown: MediaSession.Token? = null

    private fun controller(prefer: MediaSession.Token? = null): MediaController? {
        if (!granted) return null
        val all = runCatching { sessions.getActiveSessions(component) }.getOrNull().orEmpty()
        return prefer?.let { t -> all.firstOrNull { it.sessionToken == t } }
            ?: all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: all.firstOrNull()
    }

    private class Shown(
        val fields: Map<String, Value>,
        val state: PlaybackState?,
        val durationMs: Long?,
    ) {
        val playing get() = state?.state == PlaybackState.STATE_PLAYING

        fun value(): Value {
            if ("position" !in fields) return Obj(fields)
            val s = state ?: return Obj(fields)
            val at = mediaPosition(s.position, s.lastPositionUpdateTime, s.playbackSpeed, playing, SystemClock.elapsedRealtime(), durationMs)
            return Obj(fields + ("position" to Num(at)))
        }
    }

    @Volatile
    private var last: Shown? = null

    @Volatile
    private var stale = true

    fun value(): Value {
        stale = false
        return read().also { last = it }.value()
    }

    private fun current(): Value = last?.takeUnless { stale }?.value() ?: value()

    private fun read(): Shown {
        val c = controller()
        shown = c?.sessionToken
        if (c == null) return Shown(mapOf("available" to bool(granted), "playing" to bool(false)), null, null)
        val m = c.metadata
        val s = c.playbackState
        val playing = s?.state == PlaybackState.STATE_PLAYING
        val durationMs = m?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
        val duration = durationMs?.let { it / 1000.0 }
        val bitmap =
            m?.let {
                it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: it.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            }
        fun text(key: String) = m?.getString(key)?.takeIf { it.isNotBlank() }?.let(::Str) ?: Null
        // Android gives a fresh parcel with a fresh Bitmap for every c.metadata.
        val artKey =
            bitmap?.let { b ->
                val track = listOf(MediaMetadata.METADATA_KEY_MEDIA_ID, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM).map { m.getString(it) }
                listOf(c.packageName, track, b.width, b.height)
            }
        if (artKey != artTrack) {
            artTrack = artKey
            art = bitmap?.let { "media:art:${++artSerial}" to it }
        }
        val artSrc = art?.first
        val app = labels[c.packageName]
        return Shown(
            mapOf(
                "available" to bool(true),
                "playing" to bool(playing),
                "title" to (text(MediaMetadata.METADATA_KEY_TITLE).takeIf { it != Null } ?: text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)),
                "artist" to (text(MediaMetadata.METADATA_KEY_ARTIST).takeIf { it != Null } ?: text(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)),
                "album" to text(MediaMetadata.METADATA_KEY_ALBUM),
                "app" to Str(app),
                "package" to Str(c.packageName),
                "position" to Null,
                "duration" to (duration?.let { Num(Math.floor(it)) } ?: Null),
                "art" to (artSrc?.let(::Str) ?: Null),
                // Android's media notification shows a seek bar only for a session that can seek.
                "canSeek" to bool(s != null && s.actions and PlaybackState.ACTION_SEEK_TO != 0L),
                "speed" to (s?.playbackSpeed?.takeIf { it > 0f }?.let { Num(it.toDouble()) } ?: Null),
                "actions" to Lst(s?.customActions.orEmpty().map { Obj(mapOf("id" to Str(it.action), "title" to Str(it.name.toString()))) }),
            ),
            s,
            durationMs,
        )
    }

    fun updates(): Flow<Value> =
        callbackFlow {
            var current: MediaController? = null

            fun refresh() {
                stale = true
                trySend(Unit)
            }
            val callback =
                object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()

                    override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()

                    override fun onSessionDestroyed() = refresh()
                }

            fun rebind(next: MediaController?) {
                if (next?.sessionToken == current?.sessionToken) return
                current?.unregisterCallback(callback)
                current = next
                next?.registerCallback(callback, main)
            }
            val changed =
                MediaSessionManager.OnActiveSessionsChangedListener {
                    launch {
                        rebind(controller())
                        refresh()
                    }
                }
            var listening = false

            fun listen() {
                if (listening || !granted) return
                listening = runCatching { sessions.addOnActiveSessionsChangedListener(changed, component, main) }.isSuccess
                rebind(controller())
            }
            listen()
            refresh()
            val ticker =
                launch {
                    var wasGranted = granted
                    var ticks = 0
                    while (true) {
                        val playing = last?.playing == true
                        delay(if (playing) 1000 else 5000)
                        if (!playing || ++ticks % 5 == 0) {
                            val now = granted
                            if (now != wasGranted) {
                                wasGranted = now
                                listen()
                                refresh()
                            }
                        }
                        if (!playing && listening) {
                            val next = controller()
                            if (next?.sessionToken != current?.sessionToken) {
                                rebind(next)
                                refresh()
                            }
                        }
                        if (last?.playing == true) trySend(Unit)
                    }
                }
            awaitClose {
                ticker.cancel()
                current?.unregisterCallback(callback)
                if (listening) sessions.removeOnActiveSessionsChangedListener(changed)
            }
        }
            .flowOn(worker)
            .conflate()
            .map { withContext(worker) { current() } }
            .distinctUntilChanged()

    fun control(
        command: String,
        value: Value? = null,
    ) {
        if (!granted) {
            openAccessSettings()
            return
        }
        val c = controller(shown) ?: return
        val t = c.transportControls
        val s = c.playbackState
        val canPlay = s?.state != PlaybackState.STATE_ERROR && (s == null || s.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L)
        when (command) {
            "play" -> if (canPlay) play(c) else open(c)
            "pause" -> t.pause()
            "toggle" -> if (s?.state == PlaybackState.STATE_PLAYING) t.pause() else if (canPlay) play(c) else open(c)
            "next" -> t.skipToNext()
            "previous" -> t.skipToPrevious()
            "seek" -> value?.num()?.takeIf { it.isFinite() }?.let { t.seekTo((it.coerceAtLeast(0.0) * 1000).toLong()) }
            "speed" -> value?.num()?.takeIf { it.isFinite() && it > 0 }?.let { t.setPlaybackSpeed(it.toFloat()) }
            "action" -> s?.customActions?.firstOrNull { it.action == value.textOrNull() }?.let { t.sendCustomAction(it, null) }
            "open" -> open(c)
        }
    }

    // Android freezes an app paused for a while, and the play command waits until something thaws it, such as
    // opening the app (Spotify after a long pause).
    private fun play(c: MediaController) {
        c.transportControls.play()
        main.postDelayed({
            if (c.playbackState?.state !in starting) open(c)
        }, 2000)
    }

    private val starting = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING, PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS, PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM)

    private fun open(c: MediaController) {
        if (send(c.sessionActivity) || send(notificationIntent(c))) return
        context.packageManager.getLaunchIntentForPackage(c.packageName)?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    private fun send(intent: PendingIntent?) = intent != null && runCatching { intent.send(context, 0, null, null, null, null, allowLaunch()) }.isSuccess

    private fun notificationIntent(c: MediaController): PendingIntent? {
        val posted = MediaListener.connected?.let { runCatching { it.activeNotifications }.getOrNull() } ?: return null
        return posted.firstOrNull { sessionOf(it.notification) == c.sessionToken }?.notification?.contentIntent
    }

    private fun sessionOf(n: Notification): MediaSession.Token? =
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
            } else {
                @Suppress("DEPRECATION")
                n.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
            }
        }.getOrNull()

    private fun allowLaunch(): Bundle? {
        if (Build.VERSION.SDK_INT < 34) return null
        val mode = if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        return ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
    }

    fun openAccessSettings() {
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT < 30) return context.startActivity(list)
        val detail =
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(detail) }.onFailure { context.startActivity(list) }
    }

    private val labels = AppLabels(context)
}

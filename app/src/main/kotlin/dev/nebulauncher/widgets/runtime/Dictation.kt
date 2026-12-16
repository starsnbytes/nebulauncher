package dev.nebulauncher.widgets.runtime

import android.Manifest
import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.nebulauncher.R
import dev.nebulauncher.voice.Speech
import dev.nebulauncher.widgets.lang.Null
import dev.nebulauncher.widgets.lang.Obj
import dev.nebulauncher.widgets.lang.Str
import dev.nebulauncher.widgets.lang.Value
import dev.nebulauncher.widgets.lang.bool
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import dev.nebulauncher.system.hasPermission

@MainThread
class Dictation(
    private val context: Context,
) {
    private val speech = Speech(context)

    private var owner by mutableStateOf<Any?>(null)

    private var final by mutableStateOf("")

    var askMic: ((granted: (Boolean) -> Unit) -> Unit)? = null

    fun heard(owner: Any) = final.takeIf { this.owner === owner && it.isNotEmpty() }

    fun updates(owner: Any): Flow<Value> {
        val available = speech.available
        return snapshotFlow { value(owner, available) }.onCompletion {
            if (this@Dictation.owner !== owner) return@onCompletion
            speech.cancel()
            this@Dictation.owner = null
            final = ""
        }
    }

    fun value(
        owner: Any,
        available: Boolean = speech.available,
    ): Value {
        val mine = this.owner === owner
        return Obj(
            mapOf(
                "available" to bool(available),
                "listening" to bool(mine && speech.listening),
                "text" to Str(if (mine) speech.text else ""),
                "final" to Str(if (mine) final else ""),
                "error" to (speech.error?.takeIf { mine }?.let(::Str) ?: Null),
            ),
        )
    }

    fun act(
        owner: Any,
        word: String,
    ) {
        val mine = this.owner === owner && speech.listening
        when (word) {
            "start" -> start(owner)
            "toggle" -> if (mine) speech.stop() else start(owner)
            "stop" -> if (mine) speech.stop()
            "cancel" -> if (mine) speech.cancel()
        }
    }

    private fun start(owner: Any) {
        if (!context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            val ask = askMic
            if (ask != null) {
                ask { granted -> if (granted) listen(owner) else denied(owner) }
            } else {
                denied(owner)
            }
            return
        }
        listen(owner)
    }

    private fun listen(owner: Any) {
        this.owner = owner
        final = ""
        speech.start(hold = true) { heard -> if (this.owner === owner) final = heard }
    }

    private fun denied(owner: Any) {
        speech.cancel()
        this.owner = owner
        final = ""
        speech.error = context.getString(R.string.prompt_speech_mic_permission)
    }
}

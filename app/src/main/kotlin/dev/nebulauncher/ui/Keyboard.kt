package dev.nebulauncher.ui

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.TextAttribute
import android.widget.EditText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import dev.nebulauncher.preset.Style
import dev.nebulauncher.wayland.GuestImages
import dev.nebulauncher.wayland.Keys
import dev.nebulauncher.widgets.lang.KeyNames
import kotlin.concurrent.thread
import dev.nebulauncher.ui.LauncherStyle

enum class Latch { Off, Once, Locked }

class StickyModifier(
    val code: Int,
) {
    var latch by mutableStateOf(Latch.Off)
}

interface KeyTarget {
    fun key(
        code: Int,
        pressed: Boolean,
    )

    fun typeCodePoint(cp: Int)

    fun paste(text: String)

    fun composing(text: CharSequence) = Unit
}

class KeyboardBridge(
    private val wm: WindowManager,
    private val images: GuestImages,
) {
    var onShortcut: (Int) -> Boolean = { false }

    var flush: () -> Unit = {}

    var target: KeyTarget? = null
        set(value) {
            if (value === field) return
            releaseHeld()
            field = value
        }

    val ctrl = StickyModifier(Keys.KEY_LEFTCTRL)
    val alt = StickyModifier(Keys.KEY_LEFTALT)
    val shift = StickyModifier(Keys.KEY_LEFTSHIFT)
    private val sticky = listOf(ctrl, alt, shift)

    val latches = mapOf("ctrl" to ctrl, "alt" to alt, "shift" to shift)

    private var swallowUp: Int? = null

    fun handle(event: KeyEvent): Boolean {
        if (event.isMetaPressed && event.action == KeyEvent.ACTION_DOWN && onShortcut(event.keyCode)) return true
        if (event.keyCode in volumeKeys || event.keyCode == KeyEvent.KEYCODE_BACK || KeyEvent.isGamepadButton(event.keyCode)) return false
        val code = Keys.evdev(event) ?: event.scanCode.takeIf { it > 0 } ?: return false
        if (wm.focused == null && target == null) return false
        if (!Keys.isModifier(code)) {
            holdImplied(event.metaState)
        } else if (event.action == KeyEvent.ACTION_DOWN) {
            implied -= code
        }
        forward(event, code)
        if (event.action == KeyEvent.ACTION_UP) liftImplied()
        return true
    }

    private fun forward(
        event: KeyEvent,
        code: Int,
    ) {
        if (event.action == KeyEvent.ACTION_UP && code == swallowUp) {
            swallowUp = null
            return
        }
        if (event.action == KeyEvent.ACTION_UP && code !in down) return
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && latched() && !Keys.isModifier(code)) {
            tap(code)
            swallowUp = code
            return
        }
        if (event.repeatCount > 0) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                key(code, false)
                key(code, true)
            }
            return
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> key(code, true)
            KeyEvent.ACTION_UP -> key(code, false)
        }
    }

    fun type(text: CharSequence) {
        liftImplied()
        for (cp in text.codePoints().toArray()) {
            val mapped = if (cp <= 0xffff) KeyNames.forChar(cp.toChar()) else null
            if (mapped == null) {
                if (!Character.isISOControl(cp)) target?.typeCodePoint(cp) ?: wm.server.postInput { insert(cp) }
                continue
            }
            val (code, shift) = mapped
            val heldShifts = down.filter { it == Keys.KEY_LEFTSHIFT || it == Keys.KEY_RIGHTSHIFT }
            withLatched {
                for ((k, pressed) in typingKeys(code, shift, heldShifts)) key(k, pressed)
            }
        }
    }

    fun insertImage(
        uri: Uri,
        mime: String,
        done: () -> Unit,
    ) = insertImages(listOf(uri), mime, done)

    fun insertImages(
        uris: List<Uri>,
        mime: String? = null,
        done: () -> Unit = {},
    ) {
        thread(name = "keyboard-image", isDaemon = true) {
            val paths = uris.mapNotNull { images.save(it, mime)?.let(images::guestPath) }
            done()
            if (paths.isEmpty()) return@thread
            val text = paths.joinToString(" ")
            main.post {
                target?.paste(text) ?: run {
                    wm.server.insertText(text)
                    tap(Keys.KEY_INSERT, Keys.KEY_LEFTSHIFT)
                }
            }
        }
    }

    var imagePicker: ImagePicker? = null

    fun pickImages() {
        imagePicker?.launch()
    }

    private val main = Handler(Looper.getMainLooper())

    fun tap(
        code: Int,
        held: Int? = null,
    ) = withLatched {
        held?.let { key(it, true) }
        key(code, true)
        key(code, false)
        held?.let { key(it, false) }
    }

    fun press(combo: KeyNames.Combo) {
        val held = combo.held.filter { code -> sticky.none { it.code == code && it.latch != Latch.Off } }
        withLatched {
            held.forEach { key(it, true) }
            key(combo.code, true)
            key(combo.code, false)
            held.asReversed().forEach { key(it, false) }
        }
    }

    fun latch(
        name: String,
        how: String?,
    ) {
        val m = latches[name] ?: return
        m.latch =
            when (how) {
                "once" -> Latch.Once
                "locked" -> Latch.Locked
                "off" -> Latch.Off
                else -> if (m.latch == Latch.Off) Latch.Once else Latch.Off
            }
    }

    fun clearLatches() = sticky.forEach { it.latch = Latch.Off }

    private fun latched() = sticky.any { it.latch != Latch.Off }

    private inline fun withLatched(block: () -> Unit) {
        val held = sticky.filter { it.latch != Latch.Off }
        held.forEach { key(it.code, true) }
        block()
        held.forEach { key(it.code, false) }
        held.filter { it.latch == Latch.Once }.forEach { it.latch = Latch.Off }
    }

    private val implied = mutableSetOf<Int>()

    /**
     * Some keyboard apps keep a hardware Shift for themselves, like FlorisBoard, which uses it for its own shift key:
     * only the shifted letter comes through, and without this Shift+X typed x (#160). Others send a Ctrl+C as one key
     * with Ctrl in its meta state.
     */
    private fun holdImplied(metaState: Int) {
        for ((mask, left, right) in impliedModifiers) {
            if (metaState and mask != 0 && left !in down && right !in down) {
                key(left, true)
                implied += left
            }
        }
    }

    private fun liftImplied() = implied.toList().forEach { key(it, false) }

    fun releaseHeld() = down.toList().forEach { key(it, false) }

    private val down = mutableSetOf<Int>()

    private fun key(
        code: Int,
        pressed: Boolean,
    ) {
        if (pressed) {
            down += code
        } else {
            down -= code
            implied -= code
        }
        target?.key(code, pressed) ?: wm.server.postInput { key(code, pressed) }
    }

    fun composing(text: CharSequence) {
        val t = target
        if (t != null) {
            t.composing(text)
            return
        }
        if (wm.focused == null) return
        wm.server.postInput { preedit(text.toString()) }
    }
}

class KeyboardSink(
    context: Context,
    private val bridge: KeyboardBridge,
) : View(context) {
    private var softKeyboard by mutableStateOf(false)

    val wanted get() = softKeyboard

    val showing get() = ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    init {
        isFocusable = false
    }

    private var cjk = false

    private val subtypeObserver =
        object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (softKeyboard && cjkKeyboard() != cjk) imm().restartInput(this@KeyboardSink)
            }
        }

    private var composing: CharSequence = ""
        set(value) {
            field = value
            bridge.composing(value)
        }

    private val flushComposing: () -> Unit = {
        val text = composing
        if (text.isNotEmpty()) {
            composing = ""
            bridge.type(text)
            imm().restartInput(this)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        bridge.flush = flushComposing
        val uri = Settings.Secure.getUriFor(Settings.Secure.SELECTED_INPUT_METHOD_SUBTYPE)
        context.contentResolver.registerContentObserver(uri, false, subtypeObserver)
    }

    override fun onDetachedFromWindow() {
        if (bridge.flush === flushComposing) bridge.flush = {}
        context.contentResolver.unregisterContentObserver(subtypeObserver)
        super.onDetachedFromWindow()
    }

    override fun onCheckIsTextEditor() = softKeyboard

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (!softKeyboard) return
        info.className = EditText::class.java.name
        info.isEditable = true
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT)
        AccessibilityNodeInfoCompat.wrap(info).addAction(AccessibilityActionCompat.ACTION_IME_ENTER)
    }

    override fun performAccessibilityAction(
        action: Int,
        arguments: Bundle?,
    ): Boolean {
        if (softKeyboard) {
            when (action) {
                AccessibilityNodeInfo.ACTION_SET_TEXT -> {
                    val text = arguments?.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE) ?: return false
                    bridge.type(text)
                    return true
                }
                AccessibilityActionCompat.ACTION_IME_ENTER.id -> {
                    bridge.tap(Keys.KEY_ENTER)
                    return true
                }
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        cjk = cjkKeyboard()
        outAttrs.inputType = terminalInputType(cjk || LauncherStyle.style[Style.TERMINAL_SUGGESTIONS])
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        outAttrs.contentMimeTypes = arrayOf("image/*")
        return object : BaseInputConnection(this, false) {
            override fun setComposingText(
                text: CharSequence,
                newCursorPosition: Int,
            ): Boolean {
                composing = text
                return true
            }

            override fun finishComposingText(): Boolean {
                bridge.type(composing)
                composing = ""
                return true
            }

            override fun commitText(
                text: CharSequence,
                newCursorPosition: Int,
            ): Boolean {
                composing = ""
                bridge.type(text)
                return true
            }

            override fun getTextBeforeCursor(
                length: Int,
                flags: Int,
            ): CharSequence? = null

            override fun deleteSurroundingText(
                beforeLength: Int,
                afterLength: Int,
            ): Boolean {
                repeat(beforeLength.coerceAtLeast(1)) { bridge.tap(Keys.KEY_BACKSPACE) }
                return true
            }

            override fun replaceText(
                start: Int,
                end: Int,
                text: CharSequence,
                newCursorPosition: Int,
                textAttribute: TextAttribute?,
            ): Boolean {
                composing = ""
                repeat(end - start) { bridge.tap(Keys.KEY_BACKSPACE) }
                bridge.type(text)
                return true
            }

            override fun commitContent(
                info: InputContentInfo,
                flags: Int,
                opts: Bundle?,
            ): Boolean {
                val description = info.description
                val mime = (0 until description.mimeTypeCount).map(description::getMimeType).firstOrNull { it.startsWith("image/") }
                if (mime == null) return false
                if (flags and INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0) {
                    runCatching { info.requestPermission() }.onFailure { return false }
                }
                bridge.insertImage(info.contentUri, mime) { info.releasePermission() }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_MULTIPLE && event.keyCode == KeyEvent.KEYCODE_UNKNOWN) {
                    event.characters?.let(bridge::type)
                } else {
                    bridge.handle(event)
                }
                return true
            }
        }
    }

    private fun imm() = context.getSystemService(InputMethodManager::class.java)

    private fun cjkKeyboard(): Boolean {
        val subtype = imm().currentInputMethodSubtype ?: return false
        @Suppress("DEPRECATION")
        val language = subtype.languageTag.ifEmpty { subtype.locale }.substringBefore('-').substringBefore('_')
        return language in cjkLanguages
    }

    fun toggle() = if (softKeyboard) hide() else show()

    fun show() {
        val imm = imm()
        softKeyboard = true
        isFocusable = true
        isFocusableInTouchMode = true
        requestFocus()
        imm.restartInput(this)
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hide() {
        if (!softKeyboard) return
        val imm = imm()
        imm.hideSoftInputFromWindow(windowToken, 0)
        softKeyboard = false
        bridge.clearLatches()
        imm.restartInput(this)
        clearFocus()
        isFocusable = false
    }
}

internal fun terminalInputType(plain: Boolean) =
    if (plain) {
        InputType.TYPE_CLASS_TEXT
    } else {
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

/**
 * The key presses that type the US key [code], shifted or not, while the keyboard's own Shift keys [heldShifts] are
 * down: a Russian layout types "," with Shift held, which the US comma key gives only without it (#418).
 */
internal fun typingKeys(
    code: Int,
    shift: Boolean,
    heldShifts: List<Int>,
): List<Pair<Int, Boolean>> =
    buildList {
        val lifted = if (shift) emptyList() else heldShifts
        val added = shift && heldShifts.isEmpty()
        lifted.forEach { add(it to false) }
        if (added) add(Keys.KEY_LEFTSHIFT to true)
        add(code to true)
        add(code to false)
        if (added) add(Keys.KEY_LEFTSHIFT to false)
        lifted.forEach { add(it to true) }
    }

private val cjkLanguages = setOf("zh", "ja", "ko")

private val impliedModifiers =
    listOf(
        Triple(KeyEvent.META_SHIFT_ON, Keys.KEY_LEFTSHIFT, Keys.KEY_RIGHTSHIFT),
        Triple(KeyEvent.META_CTRL_ON, Keys.KEY_LEFTCTRL, Keys.KEY_RIGHTCTRL),
        Triple(KeyEvent.META_ALT_ON, Keys.KEY_LEFTALT, Keys.KEY_RIGHTALT),
    )

private val volumeKeys = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)

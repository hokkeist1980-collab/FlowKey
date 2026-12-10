package com.flowkey.keyboard.ime

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.inputmethodservice.Keyboard
import android.inputmethodservice.KeyboardView
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Build
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.flowkey.keyboard.R
import com.flowkey.keyboard.data.Dictionary
import com.flowkey.keyboard.data.SettingsStore
import com.flowkey.keyboard.ui.SettingsActivity
import kotlin.math.abs

@Suppress("DEPRECATION")
class FlowKeyImeService : InputMethodService(), KeyboardView.OnKeyboardActionListener {

    private lateinit var keyboardView: KeyboardView
    private lateinit var suggestion1: TextView
    private lateinit var suggestion2: TextView
    private lateinit var suggestion3: TextView
    private lateinit var emojiPanel: View
    private lateinit var emojiRow: LinearLayout
    private lateinit var root: LinearLayout
    private lateinit var suggestionBar: LinearLayout
    private lateinit var settings: SettingsStore

    private var ruKeyboard: Keyboard? = null
    private var enKeyboard: Keyboard? = null
    private var symbolsKeyboard: Keyboard? = null
    private var symbolsMoreKeyboard: Keyboard? = null

    private var isRu = true
    private var isCaps = false
    private var isSymbols = false
    private var isSymbolsMore = false
    private var lastShiftTime = 0L
    private var currentWord = StringBuilder()

    private var spaceDownX = 0f
    private var spaceDownTime = 0L
    private var spaceMoved = false

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        isRu = settings.lastLanguage != "en"
    }

    override fun onCreateInputView(): View {
        val view = layoutInflater.inflate(R.layout.keyboard_view, null)
        root = view.findViewById(R.id.keyboardRoot)
        suggestionBar = view.findViewById(R.id.suggestionBar)
        keyboardView = view.findViewById(R.id.keyboardView)
        suggestion1 = view.findViewById(R.id.suggestion1)
        suggestion2 = view.findViewById(R.id.suggestion2)
        suggestion3 = view.findViewById(R.id.suggestion3)
        emojiPanel = view.findViewById(R.id.emojiPanel)
        emojiRow = view.findViewById(R.id.emojiRow)

        view.findViewById<TextView>(R.id.clipboardBtn).setOnClickListener { onClipboardClick() }
        view.findViewById<TextView>(R.id.settingsBtn).setOnClickListener { openSettings() }
        suggestion1.setOnClickListener { applySuggestion(suggestion1.text.toString()) }
        suggestion2.setOnClickListener { applySuggestion(suggestion2.text.toString()) }
        suggestion3.setOnClickListener { applySuggestion(suggestion3.text.toString()) }

        buildKeyboards()
        applyTheme()
        setupEmojiPanel()
        showMainKeyboard()
        keyboardView.setOnKeyboardActionListener(this)
        setupSpaceSwipe()
        return view
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        currentWord.clear()
        updateSuggestions()
        if (this::keyboardView.isInitialized) {
            applyTheme()
            showMainKeyboard()
        }
    }

    private fun buildKeyboards() {
        ruKeyboard = Keyboard(this, R.xml.qwerty_ru)
        enKeyboard = Keyboard(this, R.xml.qwerty_en)
        symbolsKeyboard = Keyboard(this, R.xml.symbols)
        symbolsMoreKeyboard = Keyboard(this, R.xml.symbols_more)
    }

    private fun showMainKeyboard() {
        isSymbols = false
        isSymbolsMore = false
        val kb = if (isRu) ruKeyboard else enKeyboard
        keyboardView.keyboard = kb
        keyboardView.isShifted = isCaps
        applyKeyboardHeight()
        keyboardView.invalidateAllKeys()
    }

    private fun showSymbols(more: Boolean) {
        isSymbols = true
        isSymbolsMore = more
        keyboardView.keyboard = if (more) symbolsMoreKeyboard else symbolsKeyboard
        applyKeyboardHeight()
        keyboardView.invalidateAllKeys()
    }

    private fun applyKeyboardHeight() {
        val heightDp = when (settings.heightMode) {
            0 -> 48
            2 -> 60
            else -> 52
        }
        val kb = keyboardView.keyboard ?: return
        for (key in kb.keys) {
            key.height = dp(heightDp)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun applyTheme() {
        val dark = settings.darkTheme
        val bg = if (dark) R.color.keyboard_bg_dark else R.color.keyboard_bg_light
        val sBg = if (dark) R.color.suggestion_bg_dark else R.color.suggestion_bg_light
        val text = if (dark) R.color.key_text_dark else R.color.key_text_light
        root.setBackgroundResource(bg)
        suggestionBar.setBackgroundResource(sBg)
        emojiPanel.setBackgroundResource(sBg)
        keyboardView.setBackgroundResource(bg)
        val tColor = resources.getColor(text, theme)
        suggestion1.setTextColor(tColor)
        suggestion3.setTextColor(tColor)
    }

    private fun setupEmojiPanel() {
        emojiRow.removeAllViews()
        val emojis = listOf("😀","😂","😍","👍","🙏","🔥","🎉","❤️","🤔","😭","😎","👌","✨","💪","🥳","😅","🤷","👀","💯","🚀")
        for (e in emojis) {
            val tv = TextView(this)
            tv.text = e
            tv.textSize = 22f
            tv.setPadding(dp(8), dp(4), dp(8), dp(4))
            tv.setOnClickListener {
                commitText(e)
                hideEmojiPanel()
            }
            emojiRow.addView(tv)
        }
    }

    private fun hideEmojiPanel() {
        emojiPanel.visibility = View.GONE
    }

    private fun toggleEmojiPanel() {
        emojiPanel.visibility = if (emojiPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun setupSpaceSwipe() {
        keyboardView.setOnTouchListener { v, event ->
            val key = keyAt(event.x, event.y)
            if (key?.codes?.firstOrNull() == 32) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        spaceDownX = event.x
                        spaceDownTime = System.currentTimeMillis()
                        spaceMoved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - spaceDownX
                        if (abs(dx) > dp(28)) {
                            if (dx > 0) moveCursor(1) else moveCursor(-1)
                            spaceDownX = event.x
                            spaceMoved = true
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (spaceMoved) {
                            spaceMoved = false
                            return@setOnTouchListener true
                        }
                    }
                }
            }
            false
        }
    }

    private fun keyAt(x: Float, y: Float): Keyboard.Key? {
        val kb = keyboardView.keyboard ?: return null
        for (key in kb.keys) {
            if (key.isInside(x.toInt(), y.toInt())) return key
        }
        return null
    }

    private fun moveCursor(direction: Int) {
        val ic = currentInputConnection ?: return
        if (direction < 0) {
            val before = ic.getTextBeforeCursor(1, 0)
            if (!TextUtils.isEmpty(before)) ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
        } else {
            val after = ic.getTextAfterCursor(1, 0)
            if (!TextUtils.isEmpty(after)) ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        }
        playFeedback(0)
    }

    override fun onKey(primaryCode: Int, keyCodes: IntArray?) {
        val ic = currentInputConnection ?: return
        playFeedback(primaryCode)
        when (primaryCode) {
            Keyboard.KEYCODE_DELETE -> handleDelete()
            Keyboard.KEYCODE_SHIFT -> handleShift()
            Keyboard.KEYCODE_DONE -> handleEnter()
            -2 -> showSymbols(false)
            -10 -> showMainKeyboard()
            -11 -> showSymbols(true)
            -100 -> switchLanguage()
            -101 -> toggleEmojiPanel()
            32 -> handleSpace()
            else -> {
                if (primaryCode == 10) {
                    handleEnter()
                } else {
                    val code = if (isCaps && Character.isLetter(primaryCode)) {
                        Character.toUpperCase(primaryCode)
                    } else primaryCode
                    val text = code.toChar().toString()
                    commitText(text)
                }
            }
        }
    }

    private fun handleDelete() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!TextUtils.isEmpty(selected)) {
            ic.commitText("", 1)
            currentWord.clear()
        } else {
            if (currentWord.isNotEmpty()) currentWord.deleteCharAt(currentWord.length - 1)
            ic.deleteSurroundingText(1, 0)
        }
        updateSuggestions()
    }

    private fun handleShift() {
        val now = System.currentTimeMillis()
        if (now - lastShiftTime < 350) {
            isCaps = true
        } else {
            isCaps = !isCaps
        }
        lastShiftTime = now
        keyboardView.isShifted = isCaps
        keyboardView.invalidateAllKeys()
        val kb = keyboardView.keyboard ?: return
        val shifted = Keyboard(this, if (isRu) R.xml.qwerty_ru else R.xml.qwerty_en)
        shifted.isShifted = isCaps
        keyboardView.keyboard = shifted
        applyKeyboardHeight()
        keyboardView.invalidateAllKeys()
    }

    private fun handleEnter() {
        val ic = currentInputConnection ?: return
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
        currentWord.clear()
        updateSuggestions()
    }

    private fun handleSpace() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        if (before == " ") {
            // double space -> period + space (common behavior)
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            currentWord.clear()
        } else {
            ic.commitText(" ", 1)
            currentWord.clear()
        }
        updateSuggestions()
    }

    private fun switchLanguage() {
        isRu = !isRu
        settings.lastLanguage = if (isRu) "ru" else "en"
        currentWord.clear()
        showMainKeyboard()
        updateSuggestions()
    }

    private fun commitText(text: String) {
        val ic = currentInputConnection ?: return
        ic.commitText(text, 1)
        if (text.length == 1 && text[0].isLetter()) {
            currentWord.append(text.lowercase())
        } else {
            if (text == "'" || text == "-") {
                // keep in word
                currentWord.append(text)
            } else {
                currentWord.clear()
            }
        }
        if (isCaps && !keyboardView.isShifted) {
            // no-op
        }
        // auto unshift after single letter (simple behavior)
        if (isCaps && text.length == 1 && text[0].isLetter() && lastShiftTime == 0L) {
            // keep caps
        } else if (keyboardView.isShifted && isCaps && text.length == 1 && text[0].isLetter()) {
            // caps lock stays
        } else if (keyboardView.keyboard != symbolsKeyboard && keyboardView.keyboard != symbolsMoreKeyboard) {
            // single shift: turn off after letter
            if (!isCapsLockMode()) {
                // handled by isCaps flag; we treat isCaps as shift state
            }
        }
        // simple: if was one-tap shift (not caps lock), turn off after letter
        if (text.length == 1 && text[0].isLetter() && isCaps && (System.currentTimeMillis() - lastShiftTime > 350)) {
            isCaps = false
            keyboardView.isShifted = false
            val shifted = Keyboard(this, if (isRu) R.xml.qwerty_ru else R.xml.qwerty_en)
            shifted.isShifted = false
            keyboardView.keyboard = shifted
            applyKeyboardHeight()
            keyboardView.invalidateAllKeys()
        }
        updateSuggestions()
    }

    private fun isCapsLockMode(): Boolean = isCaps && (System.currentTimeMillis() - lastShiftTime < 350)

    private fun updateSuggestions() {
        val word = currentWord.toString()
        val suggestions = Dictionary.suggest(word, if (isRu) "ru" else "en")
        suggestion1.text = suggestions.getOrNull(0) ?: ""
        suggestion2.text = suggestions.getOrNull(1) ?: ""
        suggestion3.text = suggestions.getOrNull(2) ?: ""
    }

    private fun applySuggestion(suggestion: String) {
        if (suggestion.isBlank()) return
        val ic = currentInputConnection ?: return
        val word = currentWord.toString()
        if (word.isNotEmpty()) {
            ic.deleteSurroundingText(word.length, 0)
        }
        ic.commitText(suggestion + " ", 1)
        currentWord.clear()
        updateSuggestions()
    }

    private fun onClipboardClick() {
        val history = settings.getClipboardHistory()
        val text = history.firstOrNull()
        if (text.isNullOrBlank()) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
            if (!clip.isNullOrBlank()) {
                settings.addClipboard(clip)
                commitText(clip)
            } else {
                android.widget.Toast.makeText(this, R.string.clipboard_empty, android.widget.Toast.LENGTH_SHORT).show()
            }
        } else {
            currentWord.clear()
            currentInputConnection?.commitText(text, 1)
            updateSuggestions()
        }
    }

    private fun openSettings() {
        try {
            val intent = Intent(this, SettingsActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun playFeedback(primaryCode: Int) {
        if (settings.vibrationEnabled) vibrate()
        if (settings.soundEnabled) playSound(primaryCode)
    }

    private fun vibrate() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(12)
                }
            }
        } catch (_: Exception) { }
    }

    private fun playSound(primaryCode: Int) {
        try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            val sound = when (primaryCode) {
                Keyboard.KEYCODE_DELETE -> AudioManager.FX_KEYPRESS_DELETE
                Keyboard.KEYCODE_DONE, 10 -> AudioManager.FX_KEYPRESS_RETURN
                32 -> AudioManager.FX_KEYPRESS_SPACEBAR
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
            am.playSoundEffect(sound, 0.5f)
        } catch (_: Exception) { }
    }

    override fun onPress(primaryCode: Int) {}
    override fun onRelease(primaryCode: Int) {}
    override fun onText(text: CharSequence?) {
        currentInputConnection?.commitText(text, 1)
        currentWord.clear()
        updateSuggestions()
    }
    override fun swipeLeft() {}
    override fun swipeRight() {}
    override fun swipeDown() { requestHideSelf(0) }
    override fun swipeUp() {}
}

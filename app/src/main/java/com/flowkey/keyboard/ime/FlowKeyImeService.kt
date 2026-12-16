package com.flowkey.keyboard.ime

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.inputmethodservice.Keyboard
import android.inputmethodservice.KeyboardView
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.flowkey.keyboard.R
import com.flowkey.keyboard.data.Dictionary
import com.flowkey.keyboard.data.SettingsStore
import com.flowkey.keyboard.ui.SettingsActivity
import kotlin.math.abs

@Suppress("DEPRECATION")
class FlowKeyImeService : InputMethodService(), KeyboardView.OnKeyboardActionListener {

    private enum class ShiftState { OFF, ONCE, LOCKED }

    private lateinit var keyboardView: KeyboardView
    private lateinit var suggestion1: TextView
    private lateinit var suggestion2: TextView
    private lateinit var suggestion3: TextView
    private lateinit var emojiPanel: View
    private lateinit var emojiRow: LinearLayout
    private lateinit var root: LinearLayout
    private lateinit var suggestionBar: LinearLayout
    private lateinit var clipboardBtn: TextView
    private lateinit var settingsBtn: TextView
    private lateinit var settings: SettingsStore
    private lateinit var dictionary: Dictionary

    private var ruKeyboard: Keyboard? = null
    private var enKeyboard: Keyboard? = null
    private var symbolsKeyboard: Keyboard? = null
    private var symbolsMoreKeyboard: Keyboard? = null

    private var isRu = true
    private var shiftState = ShiftState.OFF
    private var lastShiftTapAt = 0L
    private var isSymbolsLayout = false
    private var currentWord = StringBuilder()

    // Space swipe tracking
    private var spaceDownX = 0f
    private var spaceDownY = 0f
    private var spaceSwipeActive = false
    private var spaceSwiping = false

    // Applied config (to detect changes)
    private var appliedDark = false
    private var appliedHeight = -1

    private val prefsListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (!this::keyboardView.isInitialized) return@OnSharedPreferenceChangeListener
            when (key) {
                SettingsStore.KEY_DARK, SettingsStore.KEY_HEIGHT, SettingsStore.KEY_NUMBER_ROW -> {
                    // Rebuild keyboards/view to apply theme/height/layout.
                    buildKeyboards()
                    if (appliedDark != settings.darkTheme) {
                        // Full view rebuild so KeyboardView picks up colors cleanly.
                        setInputView(onCreateInputView())
                    } else {
                        showMainKeyboard()
                        applyTheme()
                    }
                    appliedDark = settings.darkTheme
                    appliedHeight = settings.heightMode
                }
                SettingsStore.KEY_SUGGESTIONS -> {
                    val visible = settings.suggestionsEnabled && !isSensitiveInput()
                    suggestionBar.visibility = if (visible) View.VISIBLE else View.GONE
                    if (!visible) currentInputConnection?.finishComposingText()
                    updateSuggestions()
                }
                SettingsStore.KEY_SOUND, SettingsStore.KEY_VIBRATION -> {
                    // read on use
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        dictionary = Dictionary(this)
        isRu = settings.lastLanguage != "en"
        settings.registerListener(prefsListener)
    }

    override fun onDestroy() {
        settings.unregisterListener(prefsListener)
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val themeRes = if (settings.darkTheme) {
            R.style.ThemeOverlay_FlowKey_Keyboard_Dark
        } else {
            R.style.ThemeOverlay_FlowKey_Keyboard_Light
        }
        val themedContext = ContextThemeWrapper(this, themeRes)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.keyboard_view, null)
        bindViews(view)
        buildKeyboards()
        applyTheme()
        setupEmojiPanel()
        showMainKeyboard()
        keyboardView.setOnKeyboardActionListener(this)
        setupSpaceSwipe()
        appliedDark = settings.darkTheme
        appliedHeight = settings.heightMode
        return view
    }

    private fun bindViews(view: View) {
        root = view.findViewById(R.id.keyboardRoot)
        suggestionBar = view.findViewById(R.id.suggestionBar)
        keyboardView = view.findViewById(R.id.keyboardView)
        suggestion1 = view.findViewById(R.id.suggestion1)
        suggestion2 = view.findViewById(R.id.suggestion2)
        suggestion3 = view.findViewById(R.id.suggestion3)
        emojiPanel = view.findViewById(R.id.emojiPanel)
        emojiRow = view.findViewById(R.id.emojiRow)
        clipboardBtn = view.findViewById(R.id.clipboardBtn)
        settingsBtn = view.findViewById(R.id.settingsBtn)

        clipboardBtn.setOnClickListener { onClipboardClick() }
        clipboardBtn.setOnLongClickListener { showClipboardHistory(); true }
        settingsBtn.setOnClickListener { openSettings() }
        suggestion1.setOnClickListener { applySuggestion(suggestion1.text.toString()) }
        suggestion2.setOnClickListener { applySuggestion(suggestion2.text.toString()) }
        suggestion3.setOnClickListener { applySuggestion(suggestion3.text.toString()) }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        currentWord.clear()
        if (!this::keyboardView.isInitialized) return

        // Rebuild view if theme/height changed in settings.
        if (appliedDark != settings.darkTheme || appliedHeight != settings.heightMode) {
            setInputView(onCreateInputView())
        }

        applyInputMode(attribute)
        updateSuggestions()
        showMainKeyboard()
        updateShiftFromEditor()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        applyInputMode(info)
        emojiPanel.visibility = View.GONE
        updateShiftFromEditor()
        updateSuggestions()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        currentWord.clear()
        emojiPanel.visibility = View.GONE
        spaceSwipeActive = false
        spaceSwiping = false
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (currentWord.isNotEmpty()) {
            val moved = newSelStart != oldSelStart || newSelEnd != oldSelEnd
            val hasSelection = newSelStart != newSelEnd
            val composingOk = candidatesStart != -1 && candidatesEnd != -1 &&
                candidatesStart == newSelStart - currentWord.length && candidatesEnd == newSelEnd
            if (hasSelection || (moved && !composingOk)) {
                currentWord.clear()
                currentInputConnection?.finishComposingText()
                updateSuggestions()
            }
        }
        updateShiftFromEditor()
    }

    private fun isSensitiveInput(attribute: EditorInfo? = currentInputEditorInfo): Boolean {
        val info = attribute ?: return false
        val inputType = info.inputType
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val isPassword =
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                (inputClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        val noLearning = (info.imeOptions and IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
        return isPassword || noLearning
    }

    private fun applyInputMode(attribute: EditorInfo?) {
        val sensitive = isSensitiveInput(attribute) || !settings.suggestionsEnabled
        if (this::suggestionBar.isInitialized) {
            suggestionBar.visibility = if (sensitive) View.GONE else View.VISIBLE
            if (sensitive) emojiPanel.visibility = View.GONE
        }
        if (isSensitiveInput(attribute)) {
            currentWord.clear()
        }
    }

    private fun buildKeyboards() {
        val scale = heightScaleFor(settings.heightMode)
        val ruLayout = if (settings.numberRowEnabled) R.xml.qwerty_ru_num else R.xml.qwerty_ru
        val enLayout = if (settings.numberRowEnabled) R.xml.qwerty_en_num else R.xml.qwerty_en
        ruKeyboard = ScaledKeyboard(this, ruLayout, scale)
        enKeyboard = ScaledKeyboard(this, enLayout, scale)
        symbolsKeyboard = ScaledKeyboard(this, R.xml.symbols, scale)
        symbolsMoreKeyboard = ScaledKeyboard(this, R.xml.symbols_more, scale)
    }

    private fun heightScaleFor(mode: Int): Float = when (mode) {
        0 -> 0.9f
        2 -> 1.15f
        else -> 1.0f
    }

    private fun showMainKeyboard() {
        isSymbolsLayout = false
        val kb = if (isRu) ruKeyboard else enKeyboard
        keyboardView.keyboard = kb
        syncShiftState()
    }

    private fun showSymbols(more: Boolean) {
        isSymbolsLayout = true
        keyboardView.keyboard = if (more) symbolsMoreKeyboard else symbolsKeyboard
        keyboardView.isShifted = false
        keyboardView.invalidateAllKeys()
    }

    private fun applyTheme() {
        val dark = settings.darkTheme
        val bg = if (dark) R.color.keyboard_bg_dark else R.color.keyboard_bg_light
        val sBg = if (dark) R.color.suggestion_bg_dark else R.color.suggestion_bg_light
        val text = if (dark) R.color.key_text_dark else R.color.key_text_light
        val tColor = ContextCompat.getColor(this, text)

        root.setBackgroundResource(bg)
        suggestionBar.setBackgroundResource(sBg)
        emojiPanel.setBackgroundResource(sBg)
        keyboardView.setBackgroundResource(bg)

        suggestion1.setTextColor(tColor)
        suggestion2.setTextColor(ContextCompat.getColor(this, R.color.accent))
        suggestion3.setTextColor(tColor)
        clipboardBtn.setTextColor(tColor)
        settingsBtn.setTextColor(tColor)

        for (i in 0 until emojiRow.childCount) {
            (emojiRow.getChildAt(i) as? TextView)?.setTextColor(tColor)
        }
    }

    private fun setupEmojiPanel() {
        emojiRow.removeAllViews()
        val dark = settings.darkTheme
        val tColor = ContextCompat.getColor(this, if (dark) R.color.key_text_dark else R.color.key_text_light)
        val base = listOf("😀","😂","😍","👍","🙏","🔥","🎉","❤️","🤔","😭","😎","👌","✨","💪","🥳","😅","🤷","👀","💯","🚀","🙂","😉","🤗","😴","🤯","😡","🥺","👏","🙌","🤝","💔","💖","😜","😇","🤩","😬")
        val recents = settings.getRecentEmojis()
        val emojis = (recents + base).distinct().take(48)

        for (e in emojis) {
            val tv = TextView(this)
            tv.text = e
            tv.textSize = 22f
            tv.setPadding(dp(8), dp(8), dp(8), dp(8))
            tv.minWidth = dp(44)
            tv.minHeight = dp(44)
            tv.gravity = android.view.Gravity.CENTER
            tv.setTextColor(tColor)
            tv.setOnClickListener {
                settings.addRecentEmoji(e)
                commitEmoji(e)
                emojiPanel.visibility = View.GONE
                setupEmojiPanel() // refresh recents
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
        keyboardView.setOnTouchListener { _, event ->
            val key = keyAtPoint(event.x.toInt(), event.y.toInt())
            val isSpace = key?.codes?.firstOrNull() == 32
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (isSpace) {
                        spaceDownX = event.x
                        spaceDownY = event.y
                        spaceSwipeActive = true
                        spaceSwiping = false
                    } else {
                        spaceSwipeActive = false
                        spaceSwiping = false
                    }
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (spaceSwipeActive) {
                        val dx = event.x - spaceDownX
                        val dy = event.y - spaceDownY
                        if (!spaceSwiping && abs(dx) > dp(28) && abs(dx) > abs(dy)) {
                            spaceSwiping = true
                            // Cancel the key press in KeyboardView so space isn't inserted on UP.
                            val cancel = MotionEvent.obtain(event)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            keyboardView.onTouchEvent(cancel)
                            cancel.recycle()
                        }
                        if (spaceSwiping) {
                            if (abs(dx) >= dp(28)) {
                                if (dx > 0) moveCursor(1) else moveCursor(-1)
                                spaceDownX = event.x
                            }
                            return@setOnTouchListener true
                        }
                    }
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (spaceSwiping) {
                        spaceSwipeActive = false
                        spaceSwiping = false
                        return@setOnTouchListener true
                    }
                    spaceSwipeActive = false
                    spaceSwiping = false
                    false
                }
                else -> false
            }
        }
    }

    private fun keyAtPoint(x: Int, y: Int): Keyboard.Key? {
        val kb = keyboardView.keyboard ?: return null
        return kb.keys.firstOrNull { it.isInside(x, y) }
    }

    private fun moveCursor(direction: Int) {
        val ic = currentInputConnection ?: return
        val extracted = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
        if (extracted != null) {
            val selStart = extracted.selectionStart
            val selEnd = extracted.selectionEnd
            if (selStart != selEnd) return
            val newPos = (selStart + direction).coerceIn(0, extracted.text?.length ?: 0)
            ic.setSelection(newPos, newPos)
        } else {
            // Fallback: DPAD with both DOWN and UP.
            val keyCode = if (direction < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        playFeedback(0)
    }

    override fun onKey(primaryCode: Int, keyCodes: IntArray?) {
        val ic = currentInputConnection ?: return
        playFeedback(primaryCode)
        when (primaryCode) {
            Keyboard.KEYCODE_DELETE -> handleDelete(ic)
            Keyboard.KEYCODE_SHIFT -> handleShift()
            Keyboard.KEYCODE_DONE -> handleEnter(ic)
            KEY_SYMBOLS -> {
                commitCurrentWord(ic)
                showSymbols(false)
            }
            KEY_ABC -> {
                showMainKeyboard()
                updateShiftFromEditor()
            }
            KEY_SYMBOLS_MORE -> showSymbols(true)
            KEY_LANG_SWITCH -> switchLanguage()
            KEY_EMOJI -> toggleEmojiPanel()
            32 -> handleSpace(ic)
            10 -> handleEnter(ic)
            else -> handleCharacter(ic, primaryCode)
        }
    }

    private fun handleCharacter(ic: InputConnection, primaryCode: Int) {
        if (primaryCode <= 0) return
        val isLetter = Character.isLetter(primaryCode)
        val code = if (isLetter && shiftState != ShiftState.OFF) {
            Character.toUpperCase(primaryCode)
        } else {
            primaryCode
        }
        val text = String(Character.toChars(code))

        if (isLetter) {
            currentWord.append(text.lowercase())
            ic.setComposingText(currentWord.toString(), 1)
            if (shiftState == ShiftState.ONCE) {
                shiftState = ShiftState.OFF
                syncShiftState()
            }
        } else if (text == "'" || text == "-") {
            // Keep composing inside a word.
            if (currentWord.isNotEmpty()) {
                currentWord.append(text)
                ic.setComposingText(currentWord.toString(), 1)
            } else {
                ic.commitText(text, 1)
            }
        } else {
            commitCurrentWord(ic)
            ic.commitText(text, 1)
        }
        updateSuggestions()
    }

    private fun handleDelete(ic: InputConnection) {
        val selected = ic.getSelectedText(0)
        if (!TextUtils.isEmpty(selected)) {
            commitCurrentWord(ic)
            ic.commitText("", 1)
            currentWord.clear()
        } else if (currentWord.isNotEmpty()) {
            currentWord.deleteCharAt(currentWord.length - 1)
            if (currentWord.isEmpty()) {
                ic.commitText("", 1) // clear composing
            } else {
                ic.setComposingText(currentWord.toString(), 1)
            }
        } else {
            ic.deleteSurroundingText(1, 0)
        }
        updateSuggestions()
    }

    private fun handleShift() {
        if (isSymbolsLayout) return
        val now = SystemClock.uptimeMillis()
        shiftState = when {
            shiftState == ShiftState.LOCKED -> ShiftState.OFF
            now - lastShiftTapAt < DOUBLE_TAP_MS -> ShiftState.LOCKED
            shiftState == ShiftState.ONCE -> ShiftState.OFF
            else -> ShiftState.ONCE
        }
        lastShiftTapAt = now
        syncShiftState()
    }

    private fun syncShiftState() {
        if (isSymbolsLayout) return
        keyboardView.isShifted = shiftState != ShiftState.OFF
        updateShiftKeyLabel()
        keyboardView.invalidateAllKeys()
    }

    private fun updateShiftKeyLabel() {
        val kb = keyboardView.keyboard ?: return
        val label = when (shiftState) {
            ShiftState.OFF -> "⇧"
            ShiftState.ONCE -> "⇧"
            ShiftState.LOCKED -> "⇪"
        }
        kb.keys.filter { it.codes.firstOrNull() == Keyboard.KEYCODE_SHIFT }.forEach { it.label = label }
    }

    private fun updateShiftFromEditor() {
        if (isSymbolsLayout || !this::keyboardView.isInitialized) return
        if (shiftState == ShiftState.LOCKED || shiftState == ShiftState.ONCE) return
        val ic = currentInputConnection ?: return
        val inputType = currentInputEditorInfo?.inputType ?: EditorInfo.TYPE_CLASS_TEXT
        val caps = try {
            ic.getCursorCapsMode(inputType)
        } catch (_: Exception) {
            0
        }
        if (caps != 0) {
            // Auto-capitalize for one letter without entering explicit ONCE state timer.
            shiftState = ShiftState.ONCE
            lastShiftTapAt = 0L
            keyboardView.isShifted = true
        } else {
            keyboardView.isShifted = false
        }
        keyboardView.invalidateAllKeys()
    }

    private fun handleEnter(ic: InputConnection) {
        commitCurrentWord(ic)
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
            ?: EditorInfo.IME_ACTION_NONE
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
        currentWord.clear()
        if (shiftState != ShiftState.LOCKED) shiftState = ShiftState.OFF
        updateSuggestions()
        updateShiftFromEditor()
    }

    private fun handleSpace(ic: InputConnection) {
        val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        if (currentWord.isEmpty() && before.endsWith(" ") && !before.endsWith("  ")) {
            // Double-space-to-period: replace last space with ". "
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            if (shiftState != ShiftState.LOCKED) shiftState = ShiftState.OFF
            currentWord.clear()
            updateSuggestions()
            updateShiftFromEditor()
            return
        }

        if (currentWord.isNotEmpty()) {
            val raw = currentWord.toString()
            val correction = if (!isSensitiveInput() && settings.suggestionsEnabled) {
                dictionary.autoCorrect(raw, if (isRu) "ru" else "en")
            } else null
            val wordToCommit = correction ?: raw
            currentWord.clear()
            ic.commitText("$wordToCommit ", 1)
            learnWord(wordToCommit)
            updateSuggestions()
            updateShiftFromEditor()
            return
        }

        commitCurrentWord(ic)
        ic.commitText(" ", 1)
        currentWord.clear()
        updateSuggestions()
        updateShiftFromEditor()
    }

    private fun switchLanguage() {
        commitCurrentWord(currentInputConnection)
        isRu = !isRu
        settings.lastLanguage = if (isRu) "ru" else "en"
        currentWord.clear()
        showMainKeyboard()
        updateSuggestions()
        updateShiftFromEditor()
    }

    private fun commitCurrentWord(ic: InputConnection?) {
        if (currentWord.isEmpty()) return
        val word = currentWord.toString()
        ic?.finishComposingText()
        learnWord(word)
        currentWord.clear()
    }

    private fun learnWord(word: String) {
        if (isSensitiveInput()) return
        if (!settings.suggestionsEnabled) return
        val clean = word.trim().lowercase()
        if (clean.length < 3) return
        if (!clean.all { it.isLetter() || it == '\'' }) return
        dictionary.learn(clean, if (isRu) "ru" else "en")
    }

    private fun commitEmoji(emoji: String) {
        val ic = currentInputConnection ?: return
        commitCurrentWord(ic)
        ic.commitText(emoji, 1)
        currentWord.clear()
        updateSuggestions()
    }

    private fun updateSuggestions() {
        if (!this::suggestion1.isInitialized) return
        val sensitive = suggestionBar.visibility != View.VISIBLE
        if (sensitive) {
            suggestion1.text = ""
            suggestion2.text = ""
            suggestion3.text = ""
            return
        }
        val word = currentWord.toString()
        val suggestions = dictionary.suggest(word, if (isRu) "ru" else "en")
        if (word.isEmpty()) {
            suggestion1.text = ""
            suggestion2.text = ""
            suggestion3.text = ""
            return
        }
        // Middle slot shows the typed word (tap to keep it), sides show suggestions/correction.
        suggestion1.text = suggestions.getOrNull(0) ?: ""
        suggestion2.text = word
        suggestion3.text = suggestions.getOrNull(1) ?: suggestions.getOrNull(0)?.let { "" } ?: ""
        if (suggestion3.text == suggestion1.text) suggestion3.text = suggestions.getOrNull(2) ?: ""
    }

    private fun applySuggestion(suggestion: String) {
        if (suggestion.isBlank()) return
        val ic = currentInputConnection ?: return
        val safe = suggestion.trim()
        if (currentWord.isNotEmpty()) {
            currentWord.clear()
        }
        ic.commitText("$safe ", 1)
        learnWord(safe)
        updateSuggestions()
        updateShiftFromEditor()
    }

    private fun onClipboardClick() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!clip.isNullOrBlank()) {
            val normalized = clip.take(MAX_CLIP_CHARS)
            settings.addClipboard(normalized)
            commitEmoji(normalized) // commits text safely (finishes composing)
            return
        }

        val history = settings.getClipboardHistory()
        val text = history.firstOrNull()
        if (text.isNullOrBlank()) {
            Toast.makeText(this, R.string.clipboard_empty, Toast.LENGTH_SHORT).show()
        } else {
            commitEmoji(text)
        }
    }

    private fun showClipboardHistory() {
        val history = settings.getClipboardHistory()
        if (history.isEmpty()) {
            Toast.makeText(this, R.string.clipboard_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val items = history.toMutableList()
        items.add(getString(R.string.clipboard_clear))
        val listView = ListView(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items)
        listView.adapter = adapter
        val popup = PopupWindow(listView, dp(260), dp(220), true)
        popup.isOutsideTouchable = true
        popup.elevation = dp(4).toFloat()
        listView.setOnItemClickListener { _, _, position, _ ->
            if (position == items.lastIndex) {
                settings.clearClipboard()
                Toast.makeText(this, R.string.clipboard_cleared, Toast.LENGTH_SHORT).show()
            } else {
                commitEmoji(items[position])
            }
            popup.dismiss()
        }
        popup.showAsDropDown(suggestionBar, dp(4), 0)
    }

    private fun openSettings() {
        try {
            val intent = Intent(this, SettingsActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Exception) {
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
        } catch (_: Exception) {
        }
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
        } catch (_: Exception) {
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onPress(primaryCode: Int) {}
    override fun onRelease(primaryCode: Int) {}
    override fun onText(text: CharSequence?) {
        val ic = currentInputConnection ?: return
        commitCurrentWord(ic)
        ic.commitText(text ?: return, 1)
        currentWord.clear()
        updateSuggestions()
    }

    override fun swipeLeft() {}
    override fun swipeRight() {}
    override fun swipeDown() {
        requestHideSelf(0)
    }

    override fun swipeUp() {}

    companion object {
        private const val DOUBLE_TAP_MS = 280L
        private const val MAX_CLIP_CHARS = 2000
        private const val KEY_SYMBOLS = -2
        private const val KEY_ABC = -10
        private const val KEY_SYMBOLS_MORE = -11
        private const val KEY_LANG_SWITCH = -100
        private const val KEY_EMOJI = -101
        // EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING (API 26); inlined for minSdk 24.
        private const val IME_FLAG_NO_PERSONALIZED_LEARNING = 0x01000000
    }
}

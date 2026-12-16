package com.flowkey.keyboard.data

import android.content.Context

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("flowkey_settings", Context.MODE_PRIVATE)

    var soundEnabled: Boolean
        get() = prefs.getBoolean(KEY_SOUND, true)
        set(value) = prefs.edit().putBoolean(KEY_SOUND, value).apply()

    var vibrationEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIBRATION, true)
        set(value) = prefs.edit().putBoolean(KEY_VIBRATION, value).apply()

    var darkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK, false)
        set(value) = prefs.edit().putBoolean(KEY_DARK, value).apply()

    var heightMode: Int
        get() = prefs.getInt(KEY_HEIGHT, 1)
        set(value) = prefs.edit().putInt(KEY_HEIGHT, value).apply()

    var lastLanguage: String
        get() = prefs.getString(KEY_LANG, "ru") ?: "ru"
        set(value) = prefs.edit().putString(KEY_LANG, value).apply()

    var suggestionsEnabled: Boolean
        get() = prefs.getBoolean(KEY_SUGGESTIONS, true)
        set(value) = prefs.edit().putBoolean(KEY_SUGGESTIONS, value).apply()

    var numberRowEnabled: Boolean
        get() = prefs.getBoolean(KEY_NUMBER_ROW, false)
        set(value) = prefs.edit().putBoolean(KEY_NUMBER_ROW, value).apply()

    fun registerListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun getClipboardHistory(): MutableList<String> {
        val raw = prefs.getString(KEY_CLIPBOARD, "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return raw.split(SEPARATOR).filter { it.isNotBlank() }.toMutableList()
    }

    fun addClipboard(text: String) {
        val clean = text.trim().take(MAX_ITEM_CHARS)
        if (clean.isEmpty()) return
        val list = getClipboardHistory()
        list.remove(clean)
        list.add(0, clean)
        val trimmed = list.take(MAX_ITEMS)
        prefs.edit().putString(KEY_CLIPBOARD, trimmed.joinToString(SEPARATOR)).apply()
    }

    fun clearClipboard() {
        prefs.edit().remove(KEY_CLIPBOARD).apply()
    }

    fun getRecentEmojis(): List<String> {
        val raw = prefs.getString(KEY_RECENT_EMOJI, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(SEPARATOR).filter { it.isNotBlank() }
    }

    fun addRecentEmoji(emoji: String) {
        val e = emoji.trim()
        if (e.isEmpty()) return
        val list = getRecentEmojis().toMutableList()
        list.remove(e)
        list.add(0, e)
        prefs.edit().putString(KEY_RECENT_EMOJI, list.take(24).joinToString(SEPARATOR)).apply()
    }

    companion object {
        const val KEY_SOUND = "sound"
        const val KEY_VIBRATION = "vibration"
        const val KEY_DARK = "dark"
        const val KEY_HEIGHT = "height"
        const val KEY_LANG = "lang"
        const val KEY_SUGGESTIONS = "suggestions"
        const val KEY_NUMBER_ROW = "number_row"
        private const val KEY_CLIPBOARD = "clipboard"
        private const val KEY_RECENT_EMOJI = "recent_emoji"
        private const val SEPARATOR = "\u0001"
        private const val MAX_ITEMS = 15
        private const val MAX_ITEM_CHARS = 2000
    }
}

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

    fun getClipboardHistory(): MutableList<String> {
        val raw = prefs.getString(KEY_CLIPBOARD, "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return raw.split("\u0001").filter { it.isNotBlank() }.toMutableList()
    }

    fun addClipboard(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val list = getClipboardHistory()
        list.remove(clean)
        list.add(0, clean)
        val trimmed = list.take(10)
        prefs.edit().putString(KEY_CLIPBOARD, trimmed.joinToString("\u0001")).apply()
    }

    companion object {
        private const val KEY_SOUND = "sound"
        private const val KEY_VIBRATION = "vibration"
        private const val KEY_DARK = "dark"
        private const val KEY_HEIGHT = "height"
        private const val KEY_LANG = "lang"
        private const val KEY_CLIPBOARD = "clipboard"
    }
}

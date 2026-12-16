package com.flowkey.keyboard.ui

import android.os.Bundle
import android.widget.RadioButton
import android.widget.RadioGroup
import androidx.appcompat.app.AppCompatActivity
import com.flowkey.keyboard.R
import com.flowkey.keyboard.data.SettingsStore
import com.google.android.material.switchmaterial.SwitchMaterial

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val store = SettingsStore(this)
        val sound = findViewById<SwitchMaterial>(R.id.switchSound)
        val vib = findViewById<SwitchMaterial>(R.id.switchVibration)
        val dark = findViewById<SwitchMaterial>(R.id.switchDark)
        val suggestions = findViewById<SwitchMaterial>(R.id.switchSuggestions)
        val numberRow = findViewById<SwitchMaterial>(R.id.switchNumberRow)
        val heightGroup = findViewById<RadioGroup>(R.id.heightGroup)

        sound.isChecked = store.soundEnabled
        vib.isChecked = store.vibrationEnabled
        dark.isChecked = store.darkTheme
        suggestions.isChecked = store.suggestionsEnabled
        numberRow.isChecked = store.numberRowEnabled

        when (store.heightMode) {
            0 -> findViewById<RadioButton>(R.id.heightSmall).isChecked = true
            2 -> findViewById<RadioButton>(R.id.heightLarge).isChecked = true
            else -> findViewById<RadioButton>(R.id.heightMedium).isChecked = true
        }

        sound.setOnCheckedChangeListener { _, checked -> store.soundEnabled = checked }
        vib.setOnCheckedChangeListener { _, checked -> store.vibrationEnabled = checked }
        dark.setOnCheckedChangeListener { _, checked -> store.darkTheme = checked }
        suggestions.setOnCheckedChangeListener { _, checked -> store.suggestionsEnabled = checked }
        numberRow.setOnCheckedChangeListener { _, checked -> store.numberRowEnabled = checked }
        heightGroup.setOnCheckedChangeListener { _, checkedId ->
            store.heightMode = when (checkedId) {
                R.id.heightSmall -> 0
                R.id.heightLarge -> 2
                else -> 1
            }
        }
    }
}

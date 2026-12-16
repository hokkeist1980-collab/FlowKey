package com.flowkey.keyboard.ime

import android.content.Context
import android.inputmethodservice.Keyboard

/**
 * Keyboard that applies a vertical scale factor. AOSP Keyboard computes total height
 * once during XML parsing and KeyboardView only scales width on resize, so height
 * changes require scaling key positions/sizes and overriding getHeight().
 */
@Suppress("DEPRECATION")
class ScaledKeyboard(
    context: Context,
    xmlLayoutResId: Int,
    private val heightScale: Float,
) : Keyboard(context, xmlLayoutResId) {

    private val scaledHeight: Int

    init {
        if (heightScale != 1f) {
            for (key in keys) {
                key.height = (key.height * heightScale).toInt()
                key.y = (key.y * heightScale).toInt()
            }
        }
        scaledHeight = (super.getHeight() * heightScale).toInt()
    }

    override fun getHeight(): Int = scaledHeight
}

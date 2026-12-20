package com.pabz.mostroalert

import android.os.Bundle
import android.widget.FrameLayout

/** Modo claro / oscuro / del sistema, elegido con una rueda. */
class ModeActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mode)
        val prefs = Prefs(this)
        val modes = listOf("light" to R.string.mode_light, "dark" to R.string.mode_dark, "system" to R.string.mode_system)
        val start = modes.indexOfFirst { it.first == prefs.themeMode }.let { if (it < 0) 2 else it }
        val wheel = WheelPicker(this, 0, modes.lastIndex, start, { i -> str(modes[i].second) },
            { getColor(R.color.text) }, rowDp = 44, visible = 3)
        findViewById<FrameLayout>(R.id.wheel).addView(wheel)
        // Se aplica cuando la rueda se para, para no redibujar la pantalla en cada paso.
        val apply = Runnable {
            val mode = modes[wheel.value].first
            if (mode != prefs.themeMode) { prefs.themeMode = mode; recreate() }
        }
        wheel.onChange = { wheel.removeCallbacks(apply); wheel.postDelayed(apply, 500) }
    }
}

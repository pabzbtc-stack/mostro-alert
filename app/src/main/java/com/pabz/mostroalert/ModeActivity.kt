package com.pabz.mostroalert

import android.os.Bundle
import android.widget.RadioGroup

class ModeActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mode)
        val prefs = Prefs(this)
        val group = findViewById<RadioGroup>(R.id.options)
        group.check(
            when (prefs.themeMode) { "light" -> R.id.modeLight; "dark" -> R.id.modeDark; else -> R.id.modeSystem }
        )
        group.setOnCheckedChangeListener { _, id ->
            val mode = when (id) { R.id.modeLight -> "light"; R.id.modeDark -> "dark"; else -> "system" }
            if (mode != prefs.themeMode) {
                prefs.themeMode = mode
                recreate()
            }
        }
    }
}

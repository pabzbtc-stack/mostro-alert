package com.pabz.mostroalert

import android.os.Bundle
import android.widget.RadioGroup

class LanguageActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_language)
        val prefs = Prefs(this)
        val group = findViewById<RadioGroup>(R.id.options)
        group.check(when (prefs.language) { "es" -> R.id.langEs; "en" -> R.id.langEn; else -> R.id.langSystem })
        group.setOnCheckedChangeListener { _, id ->
            val lang = when (id) { R.id.langEs -> "es"; R.id.langEn -> "en"; else -> "system" }
            if (lang != prefs.language) {
                prefs.language = lang
                Checker.ensureChannel(Localizer.wrap(applicationContext, withTheme = false))
                recreate()
            }
        }
    }
}

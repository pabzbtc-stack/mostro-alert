package com.pabz.mostroalert

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Página con todos los ajustes de la app. */
class SettingsActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
    }

    override fun onResume() {
        super.onResume()
        val prefs = Prefs(this)
        val conn = findViewById<LinearLayout>(R.id.listConnection)
        val app = findViewById<LinearLayout>(R.id.listApp)
        val priv = findViewById<LinearLayout>(R.id.listPrivacy)
        val alerts = findViewById<LinearLayout>(R.id.listAlerts)
        listOf(conn, alerts, app, priv).forEach { it.removeAllViews() }

        val active = prefs.relays.size
        add(conn, str(R.string.relays), str(R.string.set_relays_sub, active, prefs.relayList.size), RelaysActivity::class.java)
        add(
            conn, str(R.string.nodes_title),
            str(R.string.nodes_sub, prefs.knownNodes.size, prefs.userTrustedNodes.size),
            NodesActivity::class.java
        )
        add(
            conn, str(R.string.frequency),
            if (prefs.hasActiveAlarms) FrequencyActivity.label(this, prefs.intervalMinutes) else str(R.string.off_suffix),
            FrequencyActivity::class.java, enabled = prefs.hasActiveAlarms
        )
        add(
            alerts, str(R.string.sound_title),
            str(R.string.sound_sub, AlertSound.label(this, prefs.alertTone), prefs.alertVolume, prefs.vibrationStrength),
            SoundActivity::class.java
        )
        add(
            app, str(R.string.menu_mode),
            str(when (prefs.themeMode) { "light" -> R.string.mode_light; "dark" -> R.string.mode_dark; else -> R.string.mode_system }),
            ModeActivity::class.java
        )
        add(
            app, str(R.string.language),
            when (prefs.language) { "es" -> "Español"; "en" -> "English"; else -> str(R.string.lang_system) },
            LanguageActivity::class.java
        )
        add(
            priv, str(R.string.seed_title_menu),
            str(if (SeedStore.has(this)) R.string.seed_saved else R.string.seed_none),
            SeedActivity::class.java
        )
    }

    private fun add(parent: LinearLayout, title: String, subtitle: String, target: Class<*>, enabled: Boolean = true) {
        val v = layoutInflater.inflate(R.layout.item_setting, parent, false)
        v.findViewById<TextView>(R.id.title).text = title
        v.findViewById<TextView>(R.id.subtitle).text = subtitle
        if (enabled) v.setOnClickListener { startActivity(Intent(this, target)) }
        else v.alpha = 0.5f
        parent.addView(v)
    }
}

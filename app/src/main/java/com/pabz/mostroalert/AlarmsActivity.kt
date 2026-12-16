package com.pabz.mostroalert

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class AlarmsActivity : BaseActivity() {
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alarms)
        prefs = Prefs(this)

        val enabled = findViewById<Switch>(R.id.enabled)
        enabled.isChecked = prefs.enabled
        enabled.setOnCheckedChangeListener { _, on ->
            prefs.enabled = on
            if (on) Scheduler.scheduleNext(this, 2_000L) else Scheduler.cancel(this)
            updateStatus()
        }
        findViewById<Button>(R.id.addAlarm).setOnClickListener {
            startActivity(Intent(this, AlarmEditActivity::class.java))
        }
        findViewById<Button>(R.id.battery).setOnClickListener { askBattery() }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
        showAlarms()
    }

    private fun showAlarms() {
        val list = findViewById<LinearLayout>(R.id.alarmList)
        list.removeAllViews()
        val alarms = prefs.alarms
        findViewById<TextView>(R.id.noAlarms).visibility = if (alarms.isEmpty()) View.VISIBLE else View.GONE
        for (a in alarms) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_alarm, list, false)
            v.findViewById<TextView>(R.id.name).text = a.name
            v.findViewById<TextView>(R.id.summary).text = a.spec.summary()
            val toggle = v.findViewById<Switch>(R.id.toggle)
            toggle.isChecked = a.enabled
            toggle.setOnCheckedChangeListener { _, on -> prefs.saveAlarm(a.copy(enabled = on)); updateStatus() }
            v.setOnClickListener {
                startActivity(Intent(this, AlarmEditActivity::class.java).putExtra(AlarmEditActivity.EXTRA_ID, a.id))
            }
            list.addView(v)
        }
    }

    private fun updateStatus() {
        val active = prefs.alarms.count { it.enabled }
        val estado = if (prefs.enabled) "Vigilando cada ${FrequencyActivity.label(prefs.intervalMinutes)} · $active alarmas activas"
        else "Detenido: no se enviarán avisos"
        val ultima = prefs.lastCheck.ifEmpty { "todavía ninguna" }
        findViewById<TextView>(R.id.status).text = "$estado\nÚltima revisión: $ultima"
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Ya está permitido", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }
}

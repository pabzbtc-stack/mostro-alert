package com.pabz.mostroalert

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class AlarmsActivity : BaseActivity() {
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alarms)
        prefs = Prefs(this)

        Scheduler.sync(this)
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
            v.findViewById<TextView>(R.id.summary).text = a.spec.summary(this)
            // Icono de alarma: naranja si está activa, gris si no. Al pulsarlo se enciende o apaga.
            val toggle = v.findViewById<android.widget.ImageButton>(R.id.toggle)
            fun paint(on: Boolean) {
                toggle.imageTintList = android.content.res.ColorStateList.valueOf(if (on) getColor(R.color.orange) else 0xFF9E9E9E.toInt())
                toggle.alpha = if (on) 1f else 0.7f
            }
            paint(a.enabled)
            toggle.setOnClickListener {
                val current = prefs.alarms.firstOrNull { it.id == a.id } ?: return@setOnClickListener
                val on = !current.enabled
                // Al activar una alerta con los tres avisos apagados, vuelve a notificar.
                prefs.saveAlarm(
                    if (on && !current.notify && !current.sound && !current.vibrate) current.copy(enabled = true, notify = true)
                    else current.copy(enabled = on)
                )
                paint(on)
                Toast.makeText(this, str(if (on) R.string.toggle_on else R.string.toggle_off, current.name), Toast.LENGTH_SHORT).show()
                Scheduler.sync(this, startSoon = on)
                updateStatus()
            }
            fun confirmDelete(reset: () -> Unit) {
                AlertDialog.Builder(this)
                    .setIcon(R.drawable.ic_trash_big)
                    .setTitle(a.name)
                    .setMessage(str(R.string.delete_alarm_q, a.name))
                    .setPositiveButton(R.string.delete_alarm) { _, _ ->
                        prefs.deleteAlarm(a.id)
                        Scheduler.sync(this)
                        updateStatus()
                        showAlarms()
                    }
                    .setNegativeButton(R.string.cancel) { _, _ -> reset() }
                    .setOnCancelListener { reset() }
                    .show()
            }
            list.addView(Swipe.wrap(v,
                onTap = { startActivity(Intent(this, AlarmEditActivity::class.java).putExtra(AlarmEditActivity.EXTRA_ID, a.id)) },
                onHold = { confirmDelete {} },
                onLeft = { reset -> confirmDelete(reset) }))
        }
    }

    private fun updateStatus() {
        val active = prefs.alarms.count { it.enabled }
        val estado = when {
            active == 0 -> str(R.string.status_no_alarms)
            prefs.intervalMinutes == 0 -> str(R.string.status_never)
            else -> str(R.string.status_on, FrequencyActivity.label(this, prefs.intervalMinutes), active)
        }
        findViewById<View>(R.id.battery).visibility = if (prefs.shouldRun) View.VISIBLE else View.GONE
        val ultima = prefs.lastCheck.ifEmpty { str(R.string.none_yet) }
        findViewById<TextView>(R.id.status).text = estado + "\n" + str(R.string.last_check, ultima)
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, R.string.already_allowed, Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }
}

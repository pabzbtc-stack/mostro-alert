package com.pabz.mostroalert

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: Prefs
    private lateinit var form: FilterForm

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        prefs.migrate()
        Checker.ensureChannel(this)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        form = FilterForm(this, findViewById(R.id.searchForm), scope)
        form.load(prefs.searchSpec)
        findViewById<Button>(R.id.search).setOnClickListener { search() }
        findViewById<Button>(R.id.searchToAlarm).setOnClickListener {
            prefs.searchSpec = form.read()
            startActivity(Intent(this, AlarmEditActivity::class.java).putExtra(AlarmEditActivity.EXTRA_FROM_SEARCH, true))
        }

        val enabled = findViewById<Switch>(R.id.enabled)
        enabled.isChecked = prefs.enabled
        enabled.setOnCheckedChangeListener { _, on ->
            prefs.enabled = on
            if (on) Scheduler.scheduleNext(this, 2_000L) else Scheduler.cancel(this)
            updateStatus()
        }

        val spinner = findViewById<Spinner>(R.id.interval)
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            INTERVALS.map { if (it < 60) "$it minutos" else "${it / 60} h" }
        )
        spinner.setSelection(INTERVALS.indexOfFirst { it >= prefs.intervalMinutes }.let { if (it < 0) INTERVALS.lastIndex else it })
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (prefs.intervalMinutes != INTERVALS[pos]) {
                    prefs.intervalMinutes = INTERVALS[pos]
                    if (prefs.enabled) Scheduler.scheduleNext(this@MainActivity)
                    updateStatus()
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.addAlarm).setOnClickListener {
            startActivity(Intent(this, AlarmEditActivity::class.java))
        }
        findViewById<Button>(R.id.battery).setOnClickListener { askBattery() }

        val relays = findViewById<EditText>(R.id.relays)
        relays.setText(prefs.relaysText)
        findViewById<Button>(R.id.saveRelays).setOnClickListener {
            prefs.relaysText = relays.text.toString().ifBlank { Prefs.DEFAULT_RELAYS }
            relays.setText(prefs.relaysText)
            Toast.makeText(this, "Relays guardados", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
        showAlarms()
    }

    override fun onPause() {
        prefs.searchSpec = form.read()
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun search() {
        val spec = form.read()
        prefs.searchSpec = spec
        val summary = findViewById<TextView>(R.id.summary)
        val list = findViewById<LinearLayout>(R.id.results)
        summary.visibility = View.VISIBLE
        summary.text = "Consultando relays…"
        list.removeAllViews()
        scope.launch {
            val res = withContext(Dispatchers.IO) { NostrClient.fetchPending(prefs.relays) }
            prefs.remember(res.orders)
            val f = spec.toFilters()
            val matching = res.orders.filter { f.matches(it) }
            summary.text = "${matching.size} de ${res.orders.size} órdenes cumplen la búsqueda " +
                "(${res.okRelays}/${prefs.relays.size} relays)"
            OrderViews.fill(this@MainActivity, list, matching, prefs.relays)
        }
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
            toggle.setOnCheckedChangeListener { _, on -> prefs.saveAlarm(a.copy(enabled = on)) }
            v.setOnClickListener {
                startActivity(Intent(this, AlarmEditActivity::class.java).putExtra(AlarmEditActivity.EXTRA_ID, a.id))
            }
            list.addView(v)
        }
    }

    private fun updateStatus() {
        val active = prefs.alarms.count { it.enabled }
        val estado = if (prefs.enabled) "Vigilando cada ${prefs.intervalMinutes} min · $active alarmas activas"
        else "Detenido"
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

    companion object {
        val INTERVALS = listOf(1, 2, 3, 5, 10, 15, 30, 60, 120, 360)
    }
}

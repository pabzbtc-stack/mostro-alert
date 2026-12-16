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
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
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

    private fun edit(id: Int) = findViewById<EditText>(id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        Checker.ensureChannel(this)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        load()

        findViewById<Button>(R.id.save).setOnClickListener { save() }
        findViewById<Button>(R.id.test).setOnClickListener { save(); test() }
        findViewById<Button>(R.id.battery).setOnClickListener { askBattery() }
        findViewById<Switch>(R.id.enabled).setOnCheckedChangeListener { _, _ -> save() }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun load() {
        findViewById<Switch>(R.id.enabled).isChecked = prefs.enabled
        edit(R.id.interval).setText(prefs.intervalMinutes.toString())
        findViewById<RadioGroup>(R.id.type).check(
            when (prefs.fType) { "sell" -> R.id.typeSell; "buy" -> R.id.typeBuy; else -> R.id.typeAny }
        )
        edit(R.id.currencies).setText(prefs.fCurrencies)
        edit(R.id.minPremium).setText(prefs.fMinPremium)
        edit(R.id.maxPremium).setText(prefs.fMaxPremium)
        edit(R.id.minAmount).setText(prefs.fMinAmount)
        edit(R.id.maxAmount).setText(prefs.fMaxAmount)
        edit(R.id.methods).setText(prefs.fMethods)
        edit(R.id.nodes).setText(prefs.fNodes)
        edit(R.id.relays).setText(prefs.relaysText)
    }

    private fun save() {
        prefs.intervalMinutes = edit(R.id.interval).text.toString().toIntOrNull() ?: 5
        prefs.fType = when (findViewById<RadioGroup>(R.id.type).checkedRadioButtonId) {
            R.id.typeSell -> "sell"; R.id.typeBuy -> "buy"; else -> ""
        }
        prefs.fCurrencies = edit(R.id.currencies).text.toString()
        prefs.fMinPremium = edit(R.id.minPremium).text.toString()
        prefs.fMaxPremium = edit(R.id.maxPremium).text.toString()
        prefs.fMinAmount = edit(R.id.minAmount).text.toString()
        prefs.fMaxAmount = edit(R.id.maxAmount).text.toString()
        prefs.fMethods = edit(R.id.methods).text.toString()
        prefs.fNodes = edit(R.id.nodes).text.toString()
        prefs.relaysText = edit(R.id.relays).text.toString().ifBlank { Prefs.DEFAULT_RELAYS }

        val enabled = findViewById<Switch>(R.id.enabled).isChecked
        prefs.enabled = enabled
        if (enabled) Scheduler.scheduleNext(this, 2_000L) else Scheduler.cancel(this)
        edit(R.id.interval).setText(prefs.intervalMinutes.toString())
        updateStatus()
        Toast.makeText(this, "Guardado", Toast.LENGTH_SHORT).show()
    }

    private fun updateStatus() {
        val estado = if (prefs.enabled) "Activo, cada ${prefs.intervalMinutes} min" else "Detenido"
        val ultima = prefs.lastCheck.ifEmpty { "todavía ninguna" }
        findViewById<TextView>(R.id.status).text = "$estado\nÚltima revisión: $ultima"
    }

    @SuppressLint("SetTextI18n")
    private fun test() {
        val out = findViewById<TextView>(R.id.results)
        out.text = "Consultando relays…"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                NostrClient.fetchPending(prefs.relays)
            }
            val f = prefs.filters
            val matching = res.orders.filter { f.matches(it) }
                .sortedWith(compareBy({ it.currency }, { it.type }, { it.premium }))
            val sb = StringBuilder()
            sb.append("${res.orders.size} órdenes pendientes, ${matching.size} cumplen tus filtros ")
            sb.append("(${res.okRelays}/${prefs.relays.size} relays)\n\n")
            for (o in matching) {
                sb.append("${o.actionText} · ${o.amountText} ${o.currency} · ${o.premiumText}\n")
                sb.append("   ${o.methods.joinToString(", ")} · ${o.node}\n")
            }
            out.text = sb.toString()
        }
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Ya está permitido", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        )
    }
}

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
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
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
import java.text.DateFormat
import java.util.Date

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

    private fun test() {
        val summary = findViewById<TextView>(R.id.summary)
        val list = findViewById<LinearLayout>(R.id.results)
        summary.text = "Consultando relays…"
        list.removeAllViews()
        scope.launch {
            val res = withContext(Dispatchers.IO) { NostrClient.fetchPending(prefs.relays) }
            val f = prefs.filters
            val matching = res.orders.filter { f.matches(it) }
                .sortedWith(compareBy({ it.currency }, { it.type }, { it.premium }))
            summary.text = "${res.orders.size} órdenes pendientes, ${matching.size} cumplen tus filtros " +
                "(${res.okRelays}/${prefs.relays.size} relays)"
            for (o in matching) list.addView(card(list, o))
        }
    }

    private fun card(parent: LinearLayout, o: Order): View {
        val v = LayoutInflater.from(this).inflate(R.layout.item_order, parent, false)
        val action = v.findViewById<TextView>(R.id.action)
        action.text = o.actionText.uppercase()
        action.setBackgroundResource(if (o.type == "sell") R.drawable.chip_sell else R.drawable.chip_buy)

        val premium = v.findViewById<TextView>(R.id.premium)
        premium.text = "Prima ${o.premiumText}"
        premium.setTextColor(
            when {
                o.premium > 0 -> Color.parseColor("#C62828")
                o.premium < 0 -> Color.parseColor("#2E7D32")
                else -> Color.parseColor("#616161")
            }
        )

        v.findViewById<TextView>(R.id.amount).text = "${o.amountText} ${o.currency}"

        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val lines = mutableListOf<String>()
        lines += "💳 " + o.methods.joinToString(", ").ifEmpty { "Sin método indicado" }
        lines += "🏛 Nodo: ${o.node}"
        if (o.ratingScore != null) {
            val parts = mutableListOf("%.1f/5".format(o.ratingScore))
            o.ratingReviews?.let { parts += "$it valoraciones" }
            o.ratingDays?.let { parts += "$it días en Mostro" }
            lines += "⭐ " + parts.joinToString(" · ")
        } else {
            lines += "⭐ Sin valoraciones"
        }
        o.makerName?.let { lines += "👤 $it" }
        lines += "⚡ " + (if (o.sats > 0) "${o.sats} sats" else "Sats a precio de mercado") +
            listOf(o.layer, o.network).filter { it.isNotEmpty() && it != "mainnet" }
                .joinToString("") { " · $it" }
        o.bond?.takeIf { it != "0" }?.let { lines += "🔒 Fianza: $it" }
        lines += "🕒 Publicada: " + df.format(Date(o.createdAt * 1000))
        o.expiresAt?.let { lines += "⌛ Caduca: " + df.format(Date(it * 1000)) }
        v.findViewById<TextView>(R.id.details).text = lines.joinToString("\n")

        Checker.mostroIntent(this, o)?.let { intent ->
            val open = v.findViewById<TextView>(R.id.open)
            open.visibility = View.VISIBLE
            v.setOnClickListener { startActivity(intent) }
        }
        return v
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

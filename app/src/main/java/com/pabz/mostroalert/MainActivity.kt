package com.pabz.mostroalert

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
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
        prefs.migrate3()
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
        val spinner = findViewById<Spinner>(R.id.interval)
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            INTERVALS.map { if (it < 60) "$it min" else "${it / 60} h" }
        )
        val idx = INTERVALS.indexOfFirst { it >= prefs.intervalMinutes }.let { if (it < 0) INTERVALS.lastIndex else it }
        spinner.setSelection(idx)
        findViewById<RadioGroup>(R.id.type).check(
            when (prefs.fType) { "sell" -> R.id.typeSell; "buy" -> R.id.typeBuy; else -> R.id.typeAny }
        )
        findViewById<TextView>(R.id.currencies).setOnClickListener { pickCurrencies() }
        findViewById<TextView>(R.id.nodes).setOnClickListener { pickNodes() }
        findViewById<TextView>(R.id.methods).setOnClickListener { pickMethods() }
        showPicks()
        edit(R.id.minPremium).setText(prefs.fMinPremium)
        edit(R.id.maxPremium).setText(prefs.fMaxPremium)
        edit(R.id.minAmount).setText(prefs.fMinAmount)
        edit(R.id.maxAmount).setText(prefs.fMaxAmount)
        edit(R.id.relays).setText(prefs.relaysText)
    }

    private fun save() {
        prefs.intervalMinutes = INTERVALS[findViewById<Spinner>(R.id.interval).selectedItemPosition]
        prefs.fType = when (findViewById<RadioGroup>(R.id.type).checkedRadioButtonId) {
            R.id.typeSell -> "sell"; R.id.typeBuy -> "buy"; else -> ""
        }
        prefs.fMinPremium = edit(R.id.minPremium).text.toString()
        prefs.fMaxPremium = edit(R.id.maxPremium).text.toString()
        prefs.fMinAmount = edit(R.id.minAmount).text.toString()
        prefs.fMaxAmount = edit(R.id.maxAmount).text.toString()
        prefs.relaysText = edit(R.id.relays).text.toString().ifBlank { Prefs.DEFAULT_RELAYS }

        val enabled = findViewById<Switch>(R.id.enabled).isChecked
        prefs.enabled = enabled
        if (enabled) Scheduler.scheduleNext(this, 2_000L) else Scheduler.cancel(this)
        updateStatus()
        Toast.makeText(this, "Guardado", Toast.LENGTH_SHORT).show()
    }

    private fun showPicks() {
        val cur = prefs.fCurrencies.split("|").filter { it.isNotEmpty() }
        val nodes = prefs.fNodes.split("|").filter { it.isNotEmpty() }
        findViewById<TextView>(R.id.currencies).text = if (cur.isEmpty()) "Todas" else cur.joinToString(", ")
        findViewById<TextView>(R.id.nodes).text = if (nodes.isEmpty()) "Todos" else nodes.joinToString(", ")
        val pmC = prefs.fMethods.split("|").filter { it.isNotEmpty() }
        val pmO = prefs.fMethodsOther.split("|").filter { it.isNotEmpty() }
        val pm = pmC + pmO
        findViewById<TextView>(R.id.methods).text = if (pm.isEmpty()) "Todos" else pm.joinToString(", ")
    }

    private fun pickCurrencies() {
        val options = (COMMON_CURRENCIES + prefs.knownCurrencies).toSortedSet().toList()
        multiPick("Monedas", options, prefs.fCurrencies) { prefs.fCurrencies = it; showPicks() }
    }

    /** Una sola lista: primero los métodos habituales, después los demás que aparecen en las órdenes. */
    private fun pickMethods() {
        val show = {
            val common = PaymentMethods.COMMON.keys.toList()
            val others = prefs.knownMethods.filter { !PaymentMethods.isCommon(it) }
                .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
            val current = (prefs.fMethods.split("|") + prefs.fMethodsOther.split("|"))
                .filter { it.isNotEmpty() }.joinToString("|")
            multiPick("Métodos de pago", common + others, current) { picked ->
                val sel = picked.split("|").filter { it.isNotEmpty() }
                prefs.fMethods = sel.filter { it in PaymentMethods.COMMON }.joinToString("|")
                prefs.fMethodsOther = sel.filter { it !in PaymentMethods.COMMON }.joinToString("|")
                showPicks()
            }
        }
        if (prefs.knownMethods.isNotEmpty()) { show(); return }
        scope.launch {
            val res = withContext(Dispatchers.IO) { NostrClient.fetchPending(prefs.relays) }
            prefs.remember(res.orders)
            show()
        }
    }

    private fun pickNodes() {
        val show = { list: List<String> ->
            if (list.isEmpty()) {
                Toast.makeText(this, "No se pudo obtener la lista de nodos", Toast.LENGTH_SHORT).show()
            } else {
                multiPick("Nodos Mostro", list, prefs.fNodes) { prefs.fNodes = it; showPicks() }
            }
        }
        val known = prefs.knownNodes.sortedBy { it.lowercase() }
        if (known.isNotEmpty()) { show(known); return }
        Toast.makeText(this, "Buscando nodos…", Toast.LENGTH_SHORT).show()
        scope.launch {
            val res = withContext(Dispatchers.IO) { NostrClient.fetchPending(prefs.relays) }
            prefs.remember(res.orders)
            show(prefs.knownNodes.sortedBy { it.lowercase() })
        }
    }

    /** Lista de selección múltiple. Sin nada marcado = sin filtro. Guarda los valores separados por "|". */
    private fun multiPick(title: String, options: List<String>, current: String, onDone: (String) -> Unit) {
        val selected = current.split("|").filter { it.isNotEmpty() }.toSet()
        val checked = BooleanArray(options.size) { options[it] in selected }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMultiChoiceItems(options.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Aceptar") { _, _ ->
                onDone(options.filterIndexed { i, _ -> checked[i] }.joinToString("|"))
            }
            .setNeutralButton("Todas") { _, _ -> onDone("") }
            .setNegativeButton("Cancelar", null)
            .show()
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
            prefs.remember(res.orders)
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

    companion object {
        val INTERVALS = listOf(1, 2, 3, 5, 10, 15, 30, 60, 120, 360)
        val COMMON_CURRENCIES = setOf(
            "EUR", "USD", "GBP", "CHF", "ARS", "BRL", "BOB", "CLP", "COP", "CRC", "CUP",
            "DOP", "GTQ", "MXN", "NIO", "PEN", "PYG", "UYU", "VES", "USDT"
        )
    }
}

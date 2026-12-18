package com.pabz.mostroalert

import android.app.AlertDialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Publicar órdenes: prepara una o varias órdenes (con copias y condición de precio de BTC)
 * y las envía a Mostro con tus 12 palabras. Tomarlas, pagar y chatear se hace en la app de Mostro.
 */
class PublishActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private var node = NostrClient.MOSTRO_OFFICIAL
    private var currency = "EUR"
    private var prices: Map<String, Double> = emptyMap()
    private var publishing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_publish)
        prefs = Prefs(this)
        prices = prefs.cachedPrices
        currency = prefs.raw("po_cur") ?: prefs.priceCurrency
        node = prefs.raw("po_node") ?: NostrClient.MOSTRO_OFFICIAL

        findViewById<RadioGroup>(R.id.kind).check(R.id.kindBuy)
        findViewById<RadioGroup>(R.id.cond).check(R.id.condNow)
        findViewById<EditText>(R.id.methods).setText(prefs.raw("po_methods") ?: "")
        findViewById<TextView>(R.id.node).setOnClickListener { pickNode() }
        findViewById<TextView>(R.id.currency).setOnClickListener { pickCurrency() }
        findViewById<Switch>(R.id.range).setOnCheckedChangeListener { _, on ->
            findViewById<View>(R.id.amountMax).visibility = if (on) View.VISIBLE else View.GONE
            findViewById<EditText>(R.id.amount).hint = if (on) str(R.string.po_min) else ""
            findViewById<TextView>(R.id.amountLabel).text = str(if (on) R.string.po_amount_range else R.string.po_amount)
        }
        findViewById<RadioGroup>(R.id.cond).setOnCheckedChangeListener { _, id ->
            findViewById<View>(R.id.condPrice).visibility = if (id == R.id.condNow) View.GONE else View.VISIBLE
        }
        findViewById<RadioGroup>(R.id.kind).setOnCheckedChangeListener { _, _ -> showPremiumInfo() }
        findViewById<EditText>(R.id.premium).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = showPremiumInfo()
        })
        findViewById<Button>(R.id.add).setOnClickListener { addToDraft() }
        findViewById<Button>(R.id.publish).setOnClickListener { publishDraft() }
        showPicks()
        refreshLists()

        // Precios al día para el texto de la prima y las condiciones.
        scope.launch {
            NostrClient.fetchRates(prefs.relays)?.let { r ->
                prices = r.prices
                showPremiumInfo()
            }
            // Si se abrió desde el aviso de condición cumplida, publica las programadas que ya tocan.
            if (intent.getBooleanExtra(EXTRA_DUE, false)) publishDueScheduled()
        }
    }

    override fun onResume() {
        super.onResume()
        findViewById<View>(R.id.needSeed).visibility = if (SeedStore.has(this)) View.GONE else View.VISIBLE
    }

    private fun showPicks() {
        findViewById<TextView>(R.id.node).text = prefs.nodeName(node)
        findViewById<TextView>(R.id.currency).text = Currencies.label(currency)
        showPremiumInfo()
    }

    private fun showPremiumInfo() {
        val p = findViewById<EditText>(R.id.premium).text.toString().toIntOrNull() ?: 0
        val price = prices[currency]
        val info = findViewById<TextView>(R.id.premiumInfo)
        info.text = if (price == null) "" else {
            val nf = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 0 }
            str(R.string.po_premium_info, Currencies.format(nf.format(price * (1 + p / 100.0)), currency),
                Currencies.format(nf.format(price), currency))
        }
    }

    private fun pickNode() {
        // Nodos de confianza conocidos, con el oficial siempre disponible.
        val nodes = (listOf(NostrClient.MOSTRO_OFFICIAL) + prefs.trustedPubkeys.filter { it in prefs.knownNodes }).distinct()
        AlertDialog.Builder(this)
            .setTitle(R.string.po_node)
            .setSingleChoiceItems(nodes.map { prefs.nodeName(it) }.toTypedArray(), nodes.indexOf(node)) { d, i ->
                node = nodes[i]; prefs.setRaw("po_node", node); showPicks(); d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pickCurrency() {
        val options = Currencies.ordered(prices.keys.filter { it != "BTC" } + FilterForm.COMMON_CURRENCIES)
        val size = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
        AlertDialog.Builder(this)
            .setTitle(R.string.currency)
            .setSingleChoiceItems(options.map { Currencies.labelWithIcon(this, it, size) }.toTypedArray(), options.indexOf(currency)) { d, i ->
                currency = options[i]; prefs.setRaw("po_cur", currency); showPicks(); d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_LONG).show()

    private fun addToDraft() {
        val range = findViewById<Switch>(R.id.range).isChecked
        val a1 = findViewById<EditText>(R.id.amount).text.toString().toLongOrNull()
        val a2 = findViewById<EditText>(R.id.amountMax).text.toString().toLongOrNull()
        val methods = findViewById<EditText>(R.id.methods).text.toString()
            .split(",").map { it.replace(Regex("[\"\\\\\\[\\]{}]"), " ").trim() }.filter { it.isNotEmpty() }.joinToString(",")
        val premium = findViewById<EditText>(R.id.premium).text.toString().toIntOrNull()
        if (a1 == null || a1 <= 0 || (range && (a2 == null || a2 <= a1))) return toast(R.string.po_err_amount)
        if (methods.isEmpty()) return toast(R.string.po_err_methods)
        if (premium == null || premium < -50 || premium > 50) return toast(R.string.po_err_premium)
        val condId = findViewById<RadioGroup>(R.id.cond).checkedRadioButtonId
        val op = when (condId) { R.id.condBelow -> "below"; R.id.condAbove -> "above"; else -> "" }
        val cp = findViewById<EditText>(R.id.condPrice).text.toString().replace(",", ".").toDoubleOrNull() ?: 0.0
        if (op.isNotEmpty() && cp <= 0) return toast(R.string.po_err_cond)
        val copies = (findViewById<EditText>(R.id.copies).text.toString().toIntOrNull() ?: 1).coerceIn(1, 20)
        prefs.setRaw("po_methods", methods)
        val kind = if (findViewById<RadioGroup>(R.id.kind).checkedRadioButtonId == R.id.kindSell) "sell" else "buy"
        val new = (1..copies).map {
            PlannedOrder(
                node = node, kind = kind, fiatCode = currency,
                fiatAmount = if (range) 0 else a1, minAmount = if (range) a1 else null, maxAmount = if (range) a2 else null,
                methods = methods, premium = premium, condOp = op, condPrice = cp, condCurrency = currency,
            )
        }
        Publisher.setDraft(this, Publisher.draft(this) + new)
        refreshLists()
        Toast.makeText(this, str(R.string.po_added, copies), Toast.LENGTH_SHORT).show()
    }

    private fun describe(o: PlannedOrder): String {
        val what = str(if (o.kind == "sell") R.string.po_kind_sell else R.string.po_kind_buy)
        val amount = if (o.minAmount != null) "${o.minAmount}–${o.maxAmount} ${o.fiatCode}" else "${o.fiatAmount} ${o.fiatCode}"
        val prem = (if (o.premium > 0) "+" else "") + o.premium + " %"
        val cond = when (o.condOp) {
            "below" -> " · " + str(R.string.po_cond_below_n, Currencies.format(o.condPrice.toLong().toString(), o.condCurrency))
            "above" -> " · " + str(R.string.po_cond_above_n, Currencies.format(o.condPrice.toLong().toString(), o.condCurrency))
            else -> ""
        }
        return "$what · $amount · $prem\n${o.methods} · ${prefs.nodeName(o.node)}$cond"
    }

    private fun row(parent: LinearLayout, o: PlannedOrder, onDelete: () -> Unit) {
        val v = layoutInflater.inflate(R.layout.item_setting, parent, false)
        v.findViewById<TextView>(R.id.title).apply {
            text = describe(o).substringBefore("\n")
            setTextColor(if (o.kind == "sell") 0xFFE53935.toInt() else 0xFF43A047.toInt())
        }
        v.findViewById<TextView>(R.id.subtitle).text = describe(o).substringAfter("\n")
        v.onHold {
            AlertDialog.Builder(this)
                .setMessage(R.string.po_delete_q)
                .setPositiveButton(R.string.delete) { _, _ -> onDelete(); refreshLists() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        parent.addView(v)
    }

    private fun refreshLists() {
        val draft = Publisher.draft(this)
        val list = findViewById<LinearLayout>(R.id.draftList)
        list.removeAllViews()
        draft.forEach { o -> row(list, o) { Publisher.setDraft(this, Publisher.draft(this).filter { it.id != o.id }) } }
        findViewById<TextView>(R.id.draftTitle).text = str(R.string.po_sec_draft, draft.size)
        findViewById<View>(R.id.draftCard).visibility = if (draft.isEmpty()) View.GONE else View.VISIBLE

        val sched = Publisher.scheduled(this)
        val sl = findViewById<LinearLayout>(R.id.schedList)
        sl.removeAllViews()
        sched.forEach { o -> row(sl, o) { Publisher.setScheduled(this, Publisher.scheduled(this).filter { it.id != o.id }) } }
        findViewById<TextView>(R.id.schedTitle).text = str(R.string.po_sec_sched, sched.size)
        findViewById<View>(R.id.schedCard).visibility = if (sched.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun publishDraft() {
        if (!SeedStore.has(this)) return toast(R.string.po_need_seed)
        val draft = Publisher.draft(this)
        if (draft.isEmpty() || publishing) return
        AlertDialog.Builder(this)
            .setTitle(R.string.po_publish)
            .setMessage(str(R.string.po_publish_q, draft.size))
            .setPositiveButton(R.string.po_publish) { _, _ -> doPublish(draft, fromDraft = true) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun publishDueScheduled() {
        val due = Publisher.scheduled(this).filter { it.conditionMet(prices) == true }
        if (due.isNotEmpty() && SeedStore.has(this)) doPublish(due, fromDraft = false)
    }

    /** Publica las que cumplen su condición ahora; las demás pasan a programadas. */
    private fun doPublish(orders: List<PlannedOrder>, fromDraft: Boolean) {
        publishing = true
        val status = findViewById<TextView>(R.id.status)
        findViewById<Button>(R.id.publish).isEnabled = false
        scope.launch {
            NostrClient.fetchRates(prefs.relays)?.let { prices = it.prices }
            val now = orders.filter { it.conditionMet(prices) == true }
            val later = orders - now.toSet()
            if (fromDraft) {
                Publisher.setDraft(this@PublishActivity, emptyList())
                if (later.isNotEmpty()) Publisher.setScheduled(this@PublishActivity, Publisher.scheduled(this@PublishActivity) + later)
            }
            refreshLists()
            val results = mutableListOf<String>()
            val bonds = mutableListOf<Publisher.Outcome.Bond>()
            var done = 0
            var okCount = 0
            if (now.isNotEmpty()) {
                status.text = str(R.string.po_publishing, 0, now.size)
                withContext(Dispatchers.Default) {
                    Publisher.publish(applicationContext, now) { o, out ->
                        done++
                        // Las programadas que ya se enviaron salen de la lista.
                        if (!fromDraft) Publisher.setScheduled(applicationContext, Publisher.scheduled(applicationContext).filter { it.id != o.id })
                        val line = describe(o).substringBefore("\n") + " → " + when (out) {
                            is Publisher.Outcome.Published -> { okCount++; str(R.string.po_ok) }
                            is Publisher.Outcome.Bond -> { bonds += out; str(R.string.po_bond) }
                            is Publisher.Outcome.Failed -> MostroApi.reasonText(this@PublishActivity, out.reason)
                        }
                        results += line
                        runOnUiThread { status.text = str(R.string.po_publishing, done, now.size) }
                    }
                }
            }
            publishing = false
            findViewById<Button>(R.id.publish).isEnabled = true
            refreshLists()
            status.text = ""
            val msg = buildString {
                if (results.isNotEmpty()) append(results.joinToString("\n")).append("\n\n")
                if (later.isNotEmpty()) append(str(R.string.po_scheduled_n, later.size)).append("\n\n")
                if (okCount > 0 || bonds.isNotEmpty()) append(str(R.string.po_refresh_mostro))
            }.trim()
            AlertDialog.Builder(this@PublishActivity)
                .setTitle(R.string.po_result_title)
                .setMessage(msg)
                .setPositiveButton(R.string.close) { _, _ -> payBonds(bonds) }
                .setCancelable(false)
                .show()
        }
    }

    /** Fianzas pendientes: una tras otra, con las billeteras instaladas. */
    private fun payBonds(bonds: List<Publisher.Outcome.Bond>) {
        val b = bonds.firstOrNull() ?: return
        Wallets.pay(this, b.invoice, b.amount, str(R.string.po_bond_title)) { payBonds(bonds.drop(1)) }
    }

    companion object {
        const val EXTRA_DUE = "due"
    }
}

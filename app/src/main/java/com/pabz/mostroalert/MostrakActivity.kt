package com.pabz.mostroalert

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

/** MOSTRAK: registro de tus compras en Mostro y su balance de ganancias y pérdidas. */
class MostrakActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private var prices: Map<String, Double> = emptyMap()
    private var scanning = false
    private var expanded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Que no se vean las palabras en capturas ni en la lista de apps recientes.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(R.layout.activity_mostrak)
        prefs = Prefs(this)
        prices = prefs.cachedPrices
        findViewById<Button>(R.id.addSeed).setOnClickListener { askSeed() }
        findViewById<Button>(R.id.scan).setOnClickListener { scan() }
        findViewById<Button>(R.id.addManual).setOnClickListener { addManual() }
        findViewById<Button>(R.id.removeSeed).setOnClickListener { removeSeed() }
        findViewById<View>(R.id.summaryCard).onHold { pickSummaryCurrency() }
        findViewById<View>(R.id.moreTrades).setOnClickListener { toggleTrades() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        scope.launch {
            val r = withContext(Dispatchers.IO) { NostrClient.fetchRates(prefs.relays) }
            if (r != null) {
                prices = r.prices
                refresh()
            }
        }
    }

    // ---------- Palabras de recuperación ----------

    private fun askSeed() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val input = EditText(this).apply {
            hint = str(R.string.mk_seed_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            minLines = 3
            gravity = Gravity.TOP
            setTextColor(getColor(R.color.text))
        }
        val box = LinearLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.mk_add_seed)
            .setMessage(R.string.mk_seed_msg)
            .setView(box)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val phrase = input.text.toString()
                when (val p = Bip39.problem(phrase)) {
                    null -> {
                        SeedStore.save(this, phrase)
                        input.setText("")
                        dlg.dismiss()
                        refresh()
                        scan()
                    }
                    "count" -> input.error = str(R.string.mk_err_count)
                    "checksum" -> input.error = str(R.string.mk_err_checksum)
                    else -> input.error = str(R.string.mk_err_word, p)
                }
            }
        }
        dlg.show()
    }

    private fun removeSeed() {
        AlertDialog.Builder(this)
            .setTitle(R.string.mk_remove_seed)
            .setMessage(R.string.mk_remove_q)
            .setPositiveButton(R.string.mk_remove_keep) { _, _ -> SeedStore.clear(this); refresh() }
            .setNeutralButton(R.string.mk_remove_all) { _, _ -> SeedStore.clear(this); prefs.clearMostrak(); refresh() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun scan() {
        if (scanning) return
        val phrase = SeedStore.load(this)
        if (phrase == null) {
            Toast.makeText(this, R.string.mk_err_load, Toast.LENGTH_LONG).show()
            return
        }
        scanning = true
        val status = findViewById<TextView>(R.id.status)
        val btn = findViewById<Button>(R.id.scan)
        btn.isEnabled = false
        status.text = str(R.string.mk_scanning)
        scope.launch {
            val res = try {
                withContext(Dispatchers.Default) { Mostrak.scan(applicationContext, phrase) }
            } catch (e: Exception) { null }
            scanning = false
            btn.isEnabled = true
            refresh()
            status.text = when {
                res == null -> str(R.string.mk_scan_error)
                res.okRelays == 0 -> str(R.string.mk_scan_no_relay)
                else -> str(R.string.mk_scan_done, res.newTrades, res.total, res.lastIndex) + "\n" +
                    str(R.string.mk_scan_detail, res.scanned, res.messages, res.orders, res.buys)
            }
        }
    }

    private fun addManual() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        fun field(hintRes: Int, type: Int, value: String = "") = EditText(this).apply {
            hint = str(hintRes); inputType = type; setText(value); setTextColor(getColor(R.color.text))
        }
        val num = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val fiat = field(R.string.mk_m_fiat, num)
        val code = field(R.string.mk_m_code, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, prefs.priceCurrency)
        val sats = field(R.string.mk_m_sats, InputType.TYPE_CLASS_NUMBER)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0)
            addView(fiat); addView(code); addView(sats)
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.mk_add_manual)
            .setView(box)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val fa = fiat.text.toString().replace(",", ".").toDoubleOrNull()
                val c = code.text.toString().trim().uppercase()
                val s = sats.text.toString().toLongOrNull()
                when {
                    fa == null || fa <= 0 -> fiat.error = str(R.string.mk_m_invalid)
                    c.length !in 3..5 -> code.error = str(R.string.mk_m_invalid)
                    s == null || s <= 0 -> sats.error = str(R.string.mk_m_invalid)
                    else -> {
                        val t = Trade("manual-" + System.currentTimeMillis(), "", c, fa, s, System.currentTimeMillis() / 1000, true)
                        prefs.mostrakTrades = (prefs.mostrakTrades + t).sortedByDescending { it.at }
                        dlg.dismiss()
                        refresh()
                    }
                }
            }
        }
        dlg.show()
    }

    // ---------- Pantalla ----------

    private fun money(v: Double, code: String): String {
        val nf = NumberFormat.getNumberInstance()
        val d = if (Math.abs(v) >= 1000) 0 else 2
        nf.maximumFractionDigits = d; nf.minimumFractionDigits = d
        return Currencies.format(nf.format(v), code)
    }

    private fun sats(v: Long): String = NumberFormat.getNumberInstance().format(v) + " sats"

    private fun pct(v: Double): String {
        val nf = NumberFormat.getNumberInstance()
        nf.maximumFractionDigits = 2; nf.minimumFractionDigits = 2
        return (if (v > 0) "+" else "") + nf.format(v) + " %"
    }

    private fun plColor(v: Double) = when {
        v > 0 -> Color.parseColor("#2E7D32")
        v < 0 -> Color.parseColor("#C62828")
        else -> getColor(R.color.text)
    }

    private fun row(parent: LinearLayout, label: String, value: String, color: Int? = null, big: Boolean = false) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * resources.displayMetrics.density).toInt(), 0, 0)
        }
        r.addView(TextView(this).apply {
            text = label; textSize = if (big) 15f else 14f; setTextColor(getColor(R.color.text2))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        r.addView(TextView(this).apply {
            text = value; textSize = if (big) 18f else 15f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(color ?: getColor(R.color.text)); gravity = Gravity.END
        })
        parent.addView(r)
    }

    private class Stats(val invested: Double, val sats: Long, val value: Double?)

    private fun refresh() {
        val hasSeed = SeedStore.has(this)
        val trades = prefs.mostrakTrades
        findViewById<View>(R.id.setupCard).visibility = if (hasSeed) View.GONE else View.VISIBLE
        findViewById<View>(R.id.scan).visibility = if (hasSeed) View.VISIBLE else View.GONE
        findViewById<View>(R.id.removeSeed).visibility = if (hasSeed) View.VISIBLE else View.GONE
        findViewById<View>(R.id.tradesCard).visibility = if (hasSeed || trades.isNotEmpty()) View.VISIBLE else View.GONE
        if (!scanning) {
            val last = prefs.mostrakLastScan
            findViewById<TextView>(R.id.status).text = if (last == 0L) "" else str(
                R.string.mk_last_scan,
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last))
            )
        }

        // Por divisa
        val byCur = trades.groupBy { it.fiatCode }.mapValues { (c, ts) ->
            val s = ts.sumOf { it.sats }
            Stats(ts.sumOf { it.fiatAmount }, s, prices[c]?.let { s * it / 1e8 })
        }

        // Total en la moneda del precio (cada divisa convertida con los precios actuales de BTC)
        val pc = prefs.mostrakCurrency
        val summaryCard = findViewById<View>(R.id.summaryCard)
        summaryCard.visibility = if (trades.isEmpty()) View.GONE else View.VISIBLE
        val summary = findViewById<LinearLayout>(R.id.summary)
        summary.removeAllViews()
        val note = findViewById<TextView>(R.id.summaryNote)
        val pPc = prices[pc]
        findViewById<TextView>(R.id.summaryTitle).text = str(R.string.mk_summary, pc)
        if (trades.isNotEmpty()) {
            val totalSats = trades.sumOf { it.sats }
            val convertible = byCur.filter { (c, _) -> c == pc || (pPc != null && prices[c] != null) }
            val invested = convertible.entries.sumOf { (c, st) -> if (c == pc) st.invested else st.invested * pPc!! / prices[c]!! }
            val satsConv = convertible.values.sumOf { it.sats }
            row(summary, str(R.string.mk_invested), money(invested, pc), big = true)
            row(summary, str(R.string.mk_sats), sats(totalSats), big = true)
            if (pPc != null) {
                val value = satsConv * pPc / 1e8
                val pl = value - invested
                row(summary, str(R.string.mk_value_now), money(value, pc), big = true)
                row(summary, str(R.string.mk_pl), money(pl, pc) + "  (" + pct(if (invested > 0) pl / invested * 100 else 0.0) + ")", plColor(pl), big = true)
                row(summary, str(R.string.mk_avg_price), money(invested / (satsConv / 1e8), pc) + "/BTC")
                row(summary, str(R.string.mk_btc_price), money(pPc, pc) + "/BTC")
            } else row(summary, str(R.string.mk_value_now), "…")
            val skipped = byCur.keys - convertible.keys
            note.visibility = if (byCur.size > 1 || skipped.isNotEmpty()) View.VISIBLE else View.GONE
            note.text = str(R.string.mk_summary_note) + if (skipped.isNotEmpty()) "\n" + str(R.string.mk_skipped, skipped.joinToString(", ")) else ""
        }

        val curList = findViewById<LinearLayout>(R.id.currencyList)
        curList.removeAllViews()
        if (byCur.size > 1) {
            for ((c, st) in byCur.entries.sortedByDescending { it.value.sats }) {
                val card = layoutInflater.inflate(R.layout.card_currency, curList, false) as LinearLayout
                card.findViewById<TextView>(R.id.title).text = Currencies.flag(c) + " " + c
                val body = card.findViewById<LinearLayout>(R.id.body)
                row(body, str(R.string.mk_invested), money(st.invested, c))
                row(body, str(R.string.mk_sats), sats(st.sats))
                if (st.value != null) {
                    val pl = st.value - st.invested
                    row(body, str(R.string.mk_value_now), money(st.value, c))
                    row(body, str(R.string.mk_pl), money(pl, c) + "  (" + pct(pl / st.invested * 100) + ")", plColor(pl))
                }
                curList.addView(card)
            }
        }

        // Lista de compras: solo la última, o todas si se despliega
        val list = findViewById<LinearLayout>(R.id.tradeList)
        list.removeAllViews()
        findViewById<View>(R.id.noTrades).visibility = if (trades.isEmpty()) View.VISIBLE else View.GONE
        val more = findViewById<TextView>(R.id.moreTrades)
        more.visibility = if (trades.size > 1) View.VISIBLE else View.GONE
        more.text = if (expanded) str(R.string.mk_less) else str(R.string.mk_more, trades.size)
        val df = DateFormat.getDateInstance(DateFormat.SHORT)
        for (t in if (expanded) trades else trades.take(1)) {
            val v = layoutInflater.inflate(R.layout.item_trade, list, false)
            v.findViewById<TextView>(R.id.top).text = str(
                R.string.mk_trade_top, df.format(Date(t.at * 1000)), money(t.fiatAmount, t.fiatCode), sats(t.sats)
            ) + if (t.manual) "  ✍️" else ""
            val paid = t.fiatAmount / (t.sats / 1e8)
            val now = prices[t.fiatCode]?.let { t.sats * it / 1e8 }
            val line2 = StringBuilder(str(R.string.mk_trade_paid, money(paid, t.fiatCode)))
            val bottom = v.findViewById<TextView>(R.id.bottom)
            if (now != null) {
                val pl = now - t.fiatAmount
                line2.append("\n").append(str(R.string.mk_trade_now, money(now, t.fiatCode), pct(pl / t.fiatAmount * 100)))
                bottom.setTextColor(plColor(pl))
            }
            bottom.text = line2
            v.onHold(onTap = { toggleTrades() }) { showTrade(t) }
            list.addView(v)
        }
    }

    private fun toggleTrades() {
        if (prefs.mostrakTrades.size <= 1) return
        expanded = !expanded
        refresh()
    }

    private fun pickSummaryCurrency() {
        val available = prices.keys.filter { it != "BTC" }
        val common = FilterForm.COMMON_CURRENCIES.filter { it in available }
        val options = (listOf("USD", "EUR") + common.sorted() + available.sorted()).filter { it in available }.distinct()
        if (options.isEmpty()) return
        val size = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
        AlertDialog.Builder(this)
            .setTitle(R.string.mk_summary_currency)
            .setSingleChoiceItems(
                options.map { Currencies.labelWithIcon(this, it, size) }.toTypedArray(),
                options.indexOf(prefs.mostrakCurrency)
            ) { d, i ->
                prefs.mostrakCurrency = options[i]
                refresh()
                d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Ventana con todos los detalles de una compra y la opción de borrarla. */
    private fun showTrade(t: Trade) {
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        val lines = mutableListOf<String>()
        lines += str(R.string.mk_d_date, df.format(Date(t.at * 1000)))
        lines += str(R.string.mk_d_paid, money(t.fiatAmount, t.fiatCode))
        lines += str(R.string.mk_d_sats, sats(t.sats))
        lines += str(R.string.mk_d_price, money(t.fiatAmount / (t.sats / 1e8), t.fiatCode))
        prices[t.fiatCode]?.let { p ->
            val now = t.sats * p / 1e8
            val pl = now - t.fiatAmount
            lines += str(R.string.mk_d_now, money(now, t.fiatCode))
            lines += str(R.string.mk_d_pl, money(pl, t.fiatCode), pct(pl / t.fiatAmount * 100))
            lines += str(R.string.mk_d_btc, money(p, t.fiatCode))
        }
        if (t.manual) lines += str(R.string.mk_d_manual)
        else {
            if (t.node.isNotEmpty()) lines += str(R.string.mk_d_node, prefs.nodeName(t.node))
            lines += str(R.string.mk_d_order, t.orderId)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val text = TextView(this).apply {
            setPadding(pad, pad / 2, pad, pad / 2)
            textSize = 14f
            setTextColor(getColor(R.color.text))
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.2f)
            this.text = lines.joinToString("\n")
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.mk_d_title)
            .setView(android.widget.ScrollView(this).apply { addView(text) })
            .setPositiveButton(R.string.close, null)
            .setNeutralButton(R.string.mk_delete_title) { _, _ -> confirmDelete(t) }
            .show()
    }

    private fun confirmDelete(t: Trade) {
        AlertDialog.Builder(this)
            .setTitle(R.string.mk_delete_title)
            .setMessage(str(R.string.mk_delete_q, money(t.fiatAmount, t.fiatCode), sats(t.sats)))
            .setPositiveButton(R.string.delete) { _, _ ->
                prefs.mostrakTrades = prefs.mostrakTrades.filter { it.orderId != t.orderId }
                if (!t.manual) prefs.mostrakDeleted = prefs.mostrakDeleted + t.orderId
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}

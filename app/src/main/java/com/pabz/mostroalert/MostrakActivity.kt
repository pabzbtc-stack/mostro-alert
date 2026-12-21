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
    private val GREEN = Color.parseColor("#2E7D32")
    private val RED = Color.parseColor("#C62828")

    private lateinit var prefs: Prefs
    private var prices: Map<String, Double> = emptyMap()
    private var scanning = false
    /** Operaciones que se ven en la lista: 25 al abrir y 100 más cada vez que se tira hacia arriba al final. */
    private var shown = FIRST_PAGE
    private var pullStartY = -1f

    /** Tirar hacia arriba al llegar al final carga 100 operaciones más (hasta mostrarlas todas). */
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        val scroll = findViewById<android.widget.ScrollView>(R.id.scroll)
        val threshold = 90 * resources.displayMetrics.density
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> pullStartY = -1f
            android.view.MotionEvent.ACTION_MOVE -> when {
                scroll.canScrollVertically(1) -> pullStartY = -1f
                pullStartY < 0 -> pullStartY = e.rawY
                pullStartY - e.rawY > threshold && shown < prefs.mostrakTrades.size -> {
                    pullStartY = Float.MAX_VALUE / 2
                    scroll.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    shown += NEXT_PAGE
                    refresh()
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> pullStartY = -1f
        }
        return super.dispatchTouchEvent(e)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Que no se vean las palabras en capturas ni en la lista de apps recientes.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(R.layout.activity_mostrak)
        prefs = Prefs(this)
        prices = prefs.cachedPrices
        findViewById<Button>(R.id.addSeed).setOnClickListener { startActivity(android.content.Intent(this, SeedActivity::class.java)) }
        findViewById<Button>(R.id.scan).setOnClickListener { scan() }
        // Tirar hacia abajo desde arriba: busca operaciones nuevas, como el botón.
        val pull = findViewById<androidx.swiperefreshlayout.widget.SwipeRefreshLayout>(R.id.refresh)
        pull.setColorSchemeColors(0xFFF7931A.toInt())
        pull.setOnRefreshListener {
            if (!SeedStore.has(this) || scanning) pull.isRefreshing = false
            else scan { pull.isRefreshing = false }
        }
        findViewById<Button>(R.id.addManual).setOnClickListener { addManual() }
        findViewById<View>(R.id.summaryCard).onHold { pickSummaryCurrency() }
        findViewById<View>(R.id.trash).setOnClickListener { showTrash() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        // Palabras recién añadidas en Ajustes: primera búsqueda automática.
        if (SeedStore.has(this) && prefs.mostrakLastScan == 0L) scan()
        scope.launch {
            val r = withContext(Dispatchers.IO) { NostrClient.fetchRates(prefs.relays) }
            if (r != null) {
                prices = r.prices
                refresh()
            }
        }
    }

    private fun scan(onDone: () -> Unit = {}) {
        if (scanning) return onDone()
        val phrase = SeedStore.load(this)
        if (phrase == null) {
            Toast.makeText(this, R.string.mk_err_load, Toast.LENGTH_LONG).show()
            return onDone()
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
                    str(R.string.mk_scan_detail, res.scanned, res.messages, res.orders, res.buys, res.sells)
            }
            onDone()
        }
    }

    private fun addManual() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        fun field(hintRes: Int, type: Int, value: String = "") = EditText(this).apply {
            hint = str(hintRes); inputType = type; setText(value); setTextColor(getColor(R.color.text))
        }
        val kind = android.widget.RadioGroup(this).apply { orientation = android.widget.RadioGroup.HORIZONTAL }
        val rbBuy = android.widget.RadioButton(this).apply { id = View.generateViewId(); text = str(R.string.mk_buy); setTextColor(getColor(R.color.text)) }
        val rbSell = android.widget.RadioButton(this).apply { id = View.generateViewId(); text = str(R.string.mk_sell); setTextColor(getColor(R.color.text)) }
        kind.addView(rbBuy); kind.addView(rbSell); kind.check(rbBuy.id)
        val num = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val fiat = field(R.string.mk_m_fiat, num)
        val code = field(R.string.mk_m_code, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, prefs.mostrakCurrency)
        val sats = field(R.string.mk_m_sats, InputType.TYPE_CLASS_NUMBER)
        kind.setOnCheckedChangeListener { _, id ->
            val sell = id == rbSell.id
            fiat.hint = str(if (sell) R.string.mk_m_fiat_sell else R.string.mk_m_fiat)
            sats.hint = str(if (sell) R.string.mk_m_sats_sell else R.string.mk_m_sats)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0)
            addView(kind); addView(fiat); addView(code); addView(sats)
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
                        val t = Trade(
                            "manual-" + System.currentTimeMillis(), "", c, fa, s,
                            System.currentTimeMillis() / 1000, manual = true, sell = kind.checkedRadioButtonId == rbSell.id
                        )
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

    /**
     * Cuentas de una divisa. Coste medio: lo invertido entre los sats comprados.
     * Ganancia realizada = recibido − coste de los sats vendidos; no realizada = valor de los que quedan − su coste.
     */
    private class Stats(
        val invested: Double, val bought: Long, val received: Double, val sold: Long, val price: Double?,
    ) {
        val held get() = bought - sold
        val avg get() = if (bought > 0) invested / bought else 0.0
        val realized get() = received - sold * avg
        val value get() = price?.let { held * it / 1e8 }
        val unrealized get() = value?.let { it - held * avg }
        val total get() = unrealized?.let { it + realized }
    }

    private fun stats(ts: List<Trade>, price: Double?) = Stats(
        ts.filter { !it.sell }.sumOf { it.fiatAmount }, ts.filter { !it.sell }.sumOf { it.sats },
        ts.filter { it.sell }.sumOf { it.fiatAmount }, ts.filter { it.sell }.sumOf { it.sats }, price,
    )

    /** Filas de cuentas comunes al resumen y a las tarjetas por divisa. */
    private fun statRows(parent: LinearLayout, st: Stats, code: String, big: Boolean, hasSells: Boolean, conv: Double = 1.0) {
        fun m(v: Double) = money(v * conv, code)
        row(parent, str(R.string.mk_invested), m(st.invested), big = big)
        if (hasSells) row(parent, str(R.string.mk_received), m(st.received), big = big)
        row(parent, str(if (hasSells) R.string.mk_bought else R.string.mk_sats), sats(st.bought), big = big)
        if (hasSells) {
            row(parent, str(R.string.mk_sold), sats(st.sold), big = big)
            row(parent, str(R.string.mk_held), sats(st.held), big = big)
        }
        val v = st.value
        if (v == null) { row(parent, str(R.string.mk_value_now), "…", big = big); return }
        row(parent, str(R.string.mk_value_now), m(v), big = big)
        val basis = st.invested
        if (hasSells) {
            row(parent, str(R.string.mk_realized), m(st.realized), plColor(st.realized), big = big)
            val u = st.unrealized!!
            val held = st.held * st.avg
            row(parent, str(R.string.mk_unrealized), m(u) + "  (" + pct(if (held > 0) u / held * 100 else 0.0) + ")", plColor(u), big = big)
        }
        val t = st.total!!
        row(parent, str(if (hasSells) R.string.mk_total_pl else R.string.mk_pl), m(t) + "  (" + pct(if (basis > 0) t / basis * 100 else 0.0) + ")", plColor(t), big = big)
    }

    private fun refresh() {
        val hasSeed = SeedStore.has(this)
        val trades = prefs.mostrakTrades
        findViewById<View>(R.id.setupCard).visibility = if (hasSeed) View.GONE else View.VISIBLE
        findViewById<View>(R.id.scan).visibility = if (hasSeed) View.VISIBLE else View.GONE
        findViewById<View>(R.id.tradesCard).visibility = if (hasSeed || trades.isNotEmpty()) View.VISIBLE else View.GONE
        if (!scanning) {
            val last = prefs.mostrakLastScan
            findViewById<TextView>(R.id.status).text = if (last == 0L) "" else str(
                R.string.mk_last_scan,
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last))
            )
        }
        val hasSells = trades.any { it.sell }

        // Por divisa
        val byCur = trades.groupBy { it.fiatCode }.mapValues { (c, ts) -> stats(ts, prices[c]) }

        // Total en la moneda del resumen: cada divisa se convierte con los precios actuales de BTC
        val pc = prefs.mostrakCurrency
        val summaryCard = findViewById<View>(R.id.summaryCard)
        summaryCard.visibility = if (trades.isEmpty()) View.GONE else View.VISIBLE
        val summary = findViewById<LinearLayout>(R.id.summary)
        summary.removeAllViews()
        val note = findViewById<TextView>(R.id.summaryNote)
        val pPc = prices[pc]
        findViewById<TextView>(R.id.summaryTitle).text = str(R.string.mk_summary, pc)
        if (trades.isNotEmpty()) {
            val convertible = byCur.filter { (c, _) -> c == pc || (pPc != null && prices[c] != null) }
            fun k(c: String) = if (c == pc) 1.0 else pPc!! / prices[c]!!
            // Sumamos cantidades ya convertidas a la moneda del resumen
            val invested = convertible.entries.sumOf { (c, st) -> st.invested * k(c) }
            val received = convertible.entries.sumOf { (c, st) -> st.received * k(c) }
            val bought = convertible.values.sumOf { it.bought }
            val sold = convertible.values.sumOf { it.sold }
            val held = bought - sold
            // Ganancia realizada y coste de lo que queda: por divisa (cada una con su coste medio), convertido y sumado
            val realized = convertible.entries.sumOf { (c, st) -> st.realized * k(c) }
            val heldCost = convertible.entries.sumOf { (c, st) -> st.held * st.avg * k(c) }
            row(summary, str(R.string.mk_invested), money(invested, pc), big = true)
            if (hasSells) row(summary, str(R.string.mk_received), money(received, pc), big = true)
            row(summary, str(if (hasSells) R.string.mk_bought else R.string.mk_sats), sats(bought), big = true)
            if (hasSells) {
                row(summary, str(R.string.mk_sold), sats(sold), big = true)
                row(summary, str(R.string.mk_held), sats(held), big = true)
            }
            if (pPc != null) {
                val value = held * pPc / 1e8
                val unrealized = value - heldCost
                val totalPl = realized + unrealized
                row(summary, str(R.string.mk_value_now), money(value, pc), big = true)
                if (hasSells) {
                    row(summary, str(R.string.mk_realized), money(realized, pc), plColor(realized), big = true)
                    row(summary, str(R.string.mk_unrealized), money(unrealized, pc) + "  (" + pct(if (heldCost > 0) unrealized / heldCost * 100 else 0.0) + ")", plColor(unrealized), big = true)
                }
                row(summary, str(if (hasSells) R.string.mk_total_pl else R.string.mk_pl), money(totalPl, pc), plColor(totalPl), big = true)
                showPctBadge(pct(if (invested > 0) totalPl / invested * 100 else 0.0), plColor(totalPl))
            } else {
                row(summary, str(R.string.mk_value_now), "…", big = true)
                findViewById<View>(R.id.summaryPct).visibility = View.GONE
            }
            if (bought > 0) row(summary, str(R.string.mk_avg_price), money(invested / (bought / 1e8), pc) + "/BTC")
            if (pPc != null) row(summary, str(R.string.mk_btc_price), money(pPc, pc) + "/BTC")
            val skipped = byCur.keys - convertible.keys
            note.visibility = if (byCur.size > 1 || skipped.isNotEmpty()) View.VISIBLE else View.GONE
            note.text = str(R.string.mk_summary_note) + if (skipped.isNotEmpty()) "\n" + str(R.string.mk_skipped, skipped.joinToString(", ")) else ""
        }

        val curList = findViewById<LinearLayout>(R.id.currencyList)
        curList.removeAllViews()
        if (byCur.size > 1) {
            for ((c, st) in byCur.entries.sortedByDescending { it.value.bought }) {
                val card = layoutInflater.inflate(R.layout.card_currency, curList, false) as LinearLayout
                card.findViewById<TextView>(R.id.title).text = Currencies.flag(c) + " " + c
                statRows(card.findViewById(R.id.body), st, c, false, st.sold > 0)
                curList.addView(card)
            }
        }

        // Lista de operaciones: las más recientes primero, por páginas
        val list = findViewById<LinearLayout>(R.id.tradeList)
        list.removeAllViews()
        findViewById<View>(R.id.noTrades).visibility = if (trades.isEmpty()) View.VISIBLE else View.GONE
        val more = findViewById<TextView>(R.id.moreTrades)
        val left = trades.size - shown
        more.visibility = if (left > 0) View.VISIBLE else View.GONE
        if (left > 0) more.text = str(R.string.mk_more_pull, minOf(left, NEXT_PAGE), left)
        val inTrash = prefs.mostrakTrash.size
        findViewById<TextView>(R.id.trashCount).text = if (inTrash > 0) inTrash.toString() else ""
        for (t in trades.take(shown)) {
            val v = tradeRow(list, t)
            list.addView(Swipe.wrap(v, onHold = { showTrade(t) },
                onLeft = { reset -> confirmDelete(t, reset) }))
        }
    }

    /** Fila de una operación; la usan la lista y la papelera. */
    private fun tradeRow(list: LinearLayout, t: Trade): View {
        val df = DateFormat.getDateInstance(DateFormat.SHORT)
        run {
            val v = layoutInflater.inflate(R.layout.item_trade, list, false)
            val label = str(if (t.sell) R.string.mk_sell else R.string.mk_buy).uppercase()
            val top = android.text.SpannableStringBuilder(label + "  ")
            top.setSpan(android.text.style.ForegroundColorSpan(if (t.sell) RED else GREEN), 0, label.length, 0)
            top.setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, label.length, 0)
            top.append(str(R.string.mk_trade_top, df.format(Date(t.at * 1000)), money(t.fiatAmount, t.fiatCode), sats(t.sats)))
            if (t.manual) top.append("  ✍️")
            v.findViewById<TextView>(R.id.top).text = top
            v.findViewById<View>(R.id.bar).setBackgroundColor(if (t.sell) RED else GREEN)
            val price = t.fiatAmount / (t.sats / 1e8)
            val now = prices[t.fiatCode]?.let { t.sats * it / 1e8 }
            val bottom = v.findViewById<TextView>(R.id.bottom)
            val line2 = StringBuilder(str(if (t.sell) R.string.mk_trade_sold_at else R.string.mk_trade_paid, money(price, t.fiatCode)))
            if (now != null) {
                if (t.sell) {
                    // Cuánto valdrían hoy los sats vendidos
                    line2.append("\n").append(str(R.string.mk_trade_sold_now, money(now, t.fiatCode)))
                } else {
                    val pl = now - t.fiatAmount
                    line2.append("\n").append(str(R.string.mk_trade_now, money(now, t.fiatCode), pct(pl / t.fiatAmount * 100)))
                    bottom.setTextColor(plColor(pl))
                }
            }
            bottom.text = line2
            return v
        }
    }

    // ---------- Papelera ----------

    private fun labelText(l: String) = when (l) {
        "not_done" -> str(R.string.mk_lbl_not_done)
        "hide" -> str(R.string.mk_lbl_hide)
        else -> str(R.string.mk_lbl_none)
    }

    private fun labelIcon(l: String) = when (l) {
        "not_done" -> R.drawable.ic_not_paid
        "hide" -> R.drawable.ic_eye_off
        else -> null
    }

    private var trashDialog: AlertDialog? = null

    /** Operaciones borradas: se pueden etiquetar o recuperar. */
    private fun showTrash() {
        trashDialog?.dismiss()
        val trash = prefs.mostrakTrash.sortedByDescending { it.first.at }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad)
        }
        if (trash.isEmpty()) {
            box.addView(TextView(this).apply {
                text = str(R.string.mk_trash_empty)
                setTextColor(getColor(R.color.muted))
                textSize = 14f
            })
        }
        for ((t, l) in trash) {
            val row = tradeRow(box, t) as LinearLayout
            // Etiqueta como icono abajo a la derecha.
            labelIcon(l)?.let { ic ->
                val size = (24 * resources.displayMetrics.density).toInt()
                row.addView(android.widget.ImageView(this).apply {
                    setImageResource(ic)
                    contentDescription = labelText(l)
                    layoutParams = LinearLayout.LayoutParams(size, size).apply {
                        gravity = android.view.Gravity.BOTTOM
                        setMargins(0, 0, pad / 2, pad / 2)
                    }
                })
            }
            row.setOnClickListener { trashOptions(t, l) }
            box.addView(row)
        }
        val b = AlertDialog.Builder(this)
            .setTitle(str(R.string.mk_trash_title, trash.size))
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.close, null)
        if (trash.isNotEmpty()) b.setMessage(R.string.mk_trash_help)
        trashDialog = b.show()
    }

    private fun trashOptions(t: Trade, current: String) {
        val opts = listOf(
            Triple("not_done", str(R.string.mk_lbl_not_done), R.drawable.ic_not_paid),
            Triple("hide", str(R.string.mk_lbl_hide), R.drawable.ic_eye_off),
            Triple("", str(R.string.mk_lbl_clear), R.drawable.ic_label_off),
            Triple("restore", str(R.string.mk_trash_restore), R.drawable.ic_restore),
        ).filter { it.first != current }
        val d = resources.displayMetrics.density
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(str(R.string.mk_trade_top, DateFormat.getDateInstance(DateFormat.SHORT).format(Date(t.at * 1000)),
                money(t.fiatAmount, t.fiatCode), sats(t.sats)))
            .setView(list)
            .setNegativeButton(R.string.cancel, null)
            .create()
        for ((k, text, icon) in opts) {
            val tv = TextView(this).apply {
                this.text = text
                textSize = 16f
                setTextColor(if (k == "restore") 0xFF43A047.toInt() else getColor(R.color.text))
                if (k == "restore") setTypeface(typeface, Typeface.BOLD)
                setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
                compoundDrawablePadding = (16 * d).toInt()
                gravity = android.view.Gravity.CENTER_VERTICAL
                minHeight = (52 * d).toInt()
                setPadding((24 * d).toInt(), 0, (24 * d).toInt(), 0)
                val tval = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, tval, true)
                setBackgroundResource(tval.resourceId)
                setOnClickListener {
                    dialog.dismiss()
                    if (k == "restore") confirmRestore(t)
                    else {
                        prefs.mostrakTrash = prefs.mostrakTrash.filter { it.first.orderId != t.orderId } + (t to k)
                        showTrash()
                    }
                }
            }
            list.addView(tv)
        }
        dialog.show()
    }

    private fun confirmRestore(t: Trade) {
        AlertDialog.Builder(this)
            .setTitle(R.string.mk_restore_title)
            .setMessage(str(R.string.mk_restore_q, money(t.fiatAmount, t.fiatCode), sats(t.sats)))
            .setPositiveButton(R.string.mk_restore_ok) { _, _ ->
                prefs.mostrakTrash = prefs.mostrakTrash.filter { it.first.orderId != t.orderId }
                prefs.mostrakDeleted = prefs.mostrakDeleted - t.orderId
                prefs.mostrakTrades = (prefs.mostrakTrades.filter { it.orderId != t.orderId } + t)
                    .sortedByDescending { it.at }
                refresh()
                showTrash()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }



    /** % de ganancia o pérdida arriba a la derecha del resumen: casilla con borde y texto del mismo color. */
    private fun showPctBadge(text: String, color: Int) {
        val d = resources.displayMetrics.density
        findViewById<TextView>(R.id.summaryPct).apply {
            this.text = text
            setTextColor(color)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0); setStroke((2 * d).toInt(), color); cornerRadius = 8 * d
            }
            visibility = View.VISIBLE
        }
    }

    private fun pickSummaryCurrency() {
        val available = prices.keys.filter { it != "BTC" }
        val options = Currencies.ordered(available)
        if (options.isEmpty()) return
        CurrencyWheel.pick(this, R.string.mk_summary_currency, options, prefs.mostrakCurrency) { c ->
            prefs.mostrakCurrency = c
            refresh()
        }
    }

    /** Ventana con todos los detalles de una operación y la opción de borrarla. */
    private fun showTrade(t: Trade) {
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        val lines = mutableListOf<String>()
        lines += str(R.string.mk_d_type, str(if (t.sell) R.string.mk_sell else R.string.mk_buy))
        lines += str(R.string.mk_d_date, df.format(Date(t.at * 1000)))
        val price = t.fiatAmount / (t.sats / 1e8)
        val p = prices[t.fiatCode]
        if (t.sell) {
            lines += str(R.string.mk_d_received, money(t.fiatAmount, t.fiatCode))
            lines += str(R.string.mk_d_sats_sold, sats(t.sats))
            lines += str(R.string.mk_d_sell_price, money(price, t.fiatCode))
            // Ganancia de esta venta frente a tu precio medio de compra en esa divisa
            val st = stats(prefs.mostrakTrades.filter { it.fiatCode == t.fiatCode }, p)
            if (st.bought > 0) {
                val r = t.fiatAmount - t.sats * st.avg
                lines += str(R.string.mk_d_avg, money(st.avg * 1e8, t.fiatCode))
                lines += str(R.string.mk_d_realized, money(r, t.fiatCode), pct(r / (t.sats * st.avg) * 100))
            }
            p?.let {
                lines += str(R.string.mk_d_sold_now, money(t.sats * it / 1e8, t.fiatCode))
                lines += str(R.string.mk_d_btc, money(it, t.fiatCode))
            }
        } else {
            lines += str(R.string.mk_d_paid, money(t.fiatAmount, t.fiatCode))
            lines += str(R.string.mk_d_sats, sats(t.sats))
            lines += str(R.string.mk_d_price, money(price, t.fiatCode))
            p?.let {
                val now = t.sats * it / 1e8
                val pl = now - t.fiatAmount
                lines += str(R.string.mk_d_now, money(now, t.fiatCode))
                lines += str(R.string.mk_d_pl, money(pl, t.fiatCode), pct(pl / t.fiatAmount * 100))
                lines += str(R.string.mk_d_btc, money(it, t.fiatCode))
            }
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
            .setTitle(if (t.sell) R.string.mk_d_title_sell else R.string.mk_d_title)
            .setView(android.widget.ScrollView(this).apply { addView(text) })
            .setPositiveButton(R.string.close, null)
            .setNeutralButton(R.string.mk_delete_title) { _, _ -> confirmDelete(t) }
            .show()
    }

    private fun confirmDelete(t: Trade, reset: () -> Unit = {}) {
        AlertDialog.Builder(this)
            .setIcon(R.drawable.ic_trash_big)
            .setTitle(R.string.mk_delete_title)
            .setMessage(str(R.string.mk_delete_q, money(t.fiatAmount, t.fiatCode), sats(t.sats)))
            .setPositiveButton(R.string.delete) { _, _ ->
                prefs.mostrakTrades = prefs.mostrakTrades.filter { it.orderId != t.orderId }
                if (!t.manual) prefs.mostrakDeleted = prefs.mostrakDeleted + t.orderId
                // A la papelera, por si quieres recuperarla o etiquetarla.
                prefs.mostrakTrash = prefs.mostrakTrash.filter { it.first.orderId != t.orderId } + (t to "")
                refresh()
            }
            .setNegativeButton(R.string.cancel) { _, _ -> reset() }
            .setOnCancelListener { reset() }
            .show()
    }

    companion object {
        private const val FIRST_PAGE = 25
        private const val NEXT_PAGE = 100
    }
}

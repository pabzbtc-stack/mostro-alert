package com.pabz.mostroalert

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.text.NumberFormat

/**
 * Publicar una orden paso a paso:
 * 1 comprar o vender · 2 nodo · 3 moneda · 4 importe (con o sin rango) · 5 prima (con estimación)
 * · 6 métodos de pago · 7 cuándo (ya, con condición de precio o guardarla en «Órdenes sin publicar»).
 */
class PublishActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private var step = 1
    private var node = NostrClient.MOSTRO_OFFICIAL
    private var currency = "EUR"
    private var prices: Map<String, Double> = emptyMap()
    private var nodeList: List<String> = emptyList()

    private val steps by lazy {
        listOf(R.id.stepKind, R.id.step1, R.id.step2, R.id.step3, R.id.step4, R.id.step5, R.id.step6).map { findViewById<View>(it) }
    }
    private val titles = listOf(R.string.po_s0, R.string.po_s1, R.string.po_s2, R.string.po_s3, R.string.po_s4, R.string.po_s5, R.string.po_s6)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_publish)
        prefs = Prefs(this)
        prices = prefs.cachedPrices
        currency = prefs.raw("po_cur") ?: prefs.priceCurrency
        // Siempre empieza con el nodo oficial de Mostro; se cambia tocando la casilla del paso 1.
        node = NostrClient.MOSTRO_OFFICIAL
        findViewById<TextView>(R.id.nodeBox).setOnClickListener { pickNode() }
        // Pop up sobre la pantalla de Órdenes: casi todo el ancho y algo más de la mitad del alto.
        val dm = resources.displayMetrics
        window.setLayout((dm.widthPixels * 0.94).toInt(), (dm.heightPixels * 0.72).toInt())
        findViewById<Button>(R.id.cancel).setOnClickListener { finish() }

        findViewById<RadioGroup>(R.id.kind).check(R.id.kindBuy)
        findViewById<RadioGroup>(R.id.whenGroup).check(R.id.whenNow)
        findViewById<EditText>(R.id.methods).setText(prefs.raw("po_methods") ?: "")
        findViewById<TextView>(R.id.currency).setOnClickListener { pickCurrency() }
        findViewById<Switch>(R.id.range).setOnCheckedChangeListener { _, on ->
            findViewById<View>(R.id.amountMax).visibility = if (on) View.VISIBLE else View.GONE
            findViewById<EditText>(R.id.amount).hint = if (on) str(R.string.po_min) else ""
            findViewById<TextView>(R.id.amountLabel).text = str(if (on) R.string.po_amount_range else R.string.po_amount)
            showAmount()
        }
        findViewById<RadioGroup>(R.id.whenGroup).setOnCheckedChangeListener { _, id ->
            findViewById<View>(R.id.condPrice).visibility =
                if (id == R.id.whenBelow || id == R.id.whenAbove) View.VISIBLE else View.GONE
            updateNextLabel()
        }
        findViewById<EditText>(R.id.premium).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { showEstimate(); showPremium() }
        })
        findViewById<Button>(R.id.premMinus).setOnClickListener { bumpPremium(-1) }
        findViewById<Button>(R.id.premPlus).setOnClickListener { bumpPremium(1) }
        findViewById<Button>(R.id.pickMethods).setOnClickListener { pickMethods() }
        findViewById<Button>(R.id.back).setOnClickListener { if (step > 1) go(step - 1) else finish() }
        findViewById<Button>(R.id.next).setOnClickListener { next() }
        findViewById<TextView>(R.id.amountBox).setOnClickListener { pickAmount() }
        // Paso 7 (Publicar): cada casilla hace su acción directamente.
        val whenGroup = findViewById<RadioGroup>(R.id.whenGroup)
        findViewById<View>(R.id.actNow).setOnClickListener { whenGroup.check(R.id.whenNow); finishWizard() }
        findViewById<View>(R.id.actSave).setOnClickListener { whenGroup.check(R.id.whenSave); finishWizard() }
        findViewById<View>(R.id.actSchedule).setOnClickListener { pickSchedule() }
        findViewById<TextView>(R.id.premiumBox).setOnClickListener { pickPremium() }
        findViewById<TextView>(R.id.methodsBox).setOnClickListener { pickMethods() }
        showPremium(); showMethods()
        // Paso 1: basta con pulsar Comprar o Vender para pasar al siguiente.
        findViewById<Button>(R.id.chooseBuy).setOnClickListener { findViewById<RadioGroup>(R.id.kind).check(R.id.kindBuy); go(2) }
        findViewById<Button>(R.id.chooseSell).setOnClickListener { findViewById<RadioGroup>(R.id.kind).check(R.id.kindSell); go(2) }

        buildNodeList()
        go(1)
        scope.launch {
            NostrClient.fetchRates(prefs.relays)?.let { r -> prices = r.prices; showCurrencyInfo(); showEstimate() }
        }
        scope.launch(Dispatchers.IO) { try { prefs.refreshFees(nodeList) } catch (_: Exception) { } }
    }

    override fun onResume() {
        super.onResume()
        findViewById<View>(R.id.needSeed).visibility = if (SeedStore.has(this)) View.GONE else View.VISIBLE
    }

    // ---------- Pasos ----------

    private fun go(s: Int) {
        step = s
        steps.forEachIndexed { i, v -> v.visibility = if (i == s - 1) View.VISIBLE else View.GONE }
        findViewById<TextView>(R.id.stepNum).text = str(R.string.po_step, s, STEPS)
        findViewById<ProgressBar>(R.id.stepBar).progress = s
        findViewById<TextView>(R.id.stepTitle).text = str(titles[s - 1])
        findViewById<Button>(R.id.back).visibility = if (s == 1) View.INVISIBLE else View.VISIBLE
        // En el paso 1 se avanza pulsando Comprar/Vender, y en el último con sus casillas.
        findViewById<View>(R.id.next).visibility = if (s == 1 || s == STEPS) View.INVISIBLE else View.VISIBLE
        when (s) {
            3 -> showCurrencyInfo()
            4 -> showAmount()
            5 -> showEstimate()
            7 -> showSummary()
        }
        updateNextLabel()
    }

    private fun updateNextLabel() {
        val w = findViewById<RadioGroup>(R.id.whenGroup).checkedRadioButtonId
        findViewById<Button>(R.id.next).text = str(
            when {
                step < STEPS -> R.string.po_next
                w == R.id.whenSave -> R.string.po_save
                w == R.id.whenNow -> R.string.po_publish_now
                else -> R.string.po_schedule
            }
        )
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_LONG).show()

    private fun next() {
        when (step) {
            4 -> if (amounts() == null) return toast(R.string.po_err_amount)
            5 -> if (premium() == null) return toast(R.string.po_err_premium)
            6 -> if (methods().isEmpty()) return toast(R.string.po_err_methods)
            7 -> return finishWizard()
        }
        go(step + 1)
    }

    // ---------- Paso 1: nodo ----------

    private fun buildNodeList() {
        // Todos los nodos conocidos, primero los de confianza; el oficial siempre está.
        val all = (listOf(NostrClient.MOSTRO_OFFICIAL) + prefs.knownNodes).distinct()
        nodeList = all.sortedWith(compareBy({ !trusted(it) }, { prefs.nodeName(it).lowercase() }))
        if (node !in nodeList) node = NostrClient.MOSTRO_OFFICIAL
        showNode()
    }

    private fun trusted(pk: String) = prefs.isTrustedNode(pk) || pk == NostrClient.MOSTRO_OFFICIAL
    private fun nodeColor(pk: String) = if (trusted(pk)) 0xFF43A047.toInt() else 0xFFE53935.toInt()

    private fun showNode() {
        findViewById<TextView>(R.id.nodeBox).apply {
            text = prefs.nodeName(node)
            setTextColor(nodeColor(node))
        }
    }

    /** Rueda de nodos por nombre: los de confianza primero y en verde, el resto en rojo. */
    private fun pickNode() {
        buildNodeList()
        wheelDialog(R.string.po_s1, 0, nodeList.lastIndex, nodeList.indexOf(node).coerceAtLeast(0),
            { i -> prefs.nodeName(nodeList[i]) }, { i -> nodeColor(nodeList[i]) }) { i ->
            node = nodeList[i]
            prefs.setRaw("po_node", node)
            showNode()
        }
    }

    /** Pop up con una rueda (y Aceptar / Cancelar). */
    private fun wheelDialog(title: Int, min: Int, max: Int, start: Int, label: (Int) -> String,
                            color: (Int) -> Int, onOk: (Int) -> Unit) {
        val d = resources.displayMetrics.density
        val wheel = WheelPicker(this, min, max, start, label, color)
        val box = android.widget.FrameLayout(this).apply {
            setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), 0)
            addView(wheel)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ -> onOk(wheel.value) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------- Paso 2: moneda ----------

    private fun showCurrencyInfo() {
        findViewById<TextView>(R.id.currency).text = Currencies.label(currency)
        val p = prices[currency]
        findViewById<TextView>(R.id.currencyInfo).text =
            if (p == null) "" else str(R.string.po_btc_now, money(p, currency))
    }

    private fun pickCurrency() {
        val options = Currencies.ordered(prices.keys.filter { it != "BTC" } + FilterForm.COMMON_CURRENCIES)
        CurrencyWheel.pick(this, R.string.currency, options, currency) { c ->
            currency = c; prefs.setRaw("po_cur", currency); showCurrencyInfo()
        }
    }

    // ---------- Paso 3: importe ----------

    private val selling get() = findViewById<RadioGroup>(R.id.kind).checkedRadioButtonId == R.id.kindSell
    private val range get() = findViewById<Switch>(R.id.range).isChecked

    /** (mínimo, máximo); iguales si no es rango. Null si no es válido. */
    private fun amounts(): Pair<Long, Long>? {
        val a1 = findViewById<EditText>(R.id.amount).text.toString().toLongOrNull() ?: return null
        if (a1 <= 0) return null
        if (!range) return a1 to a1
        val a2 = findViewById<EditText>(R.id.amountMax).text.toString().toLongOrNull() ?: return null
        return if (a2 > a1) a1 to a2 else null
    }

    private fun fmtAmount(v: Long) = Currencies.format(NumberFormat.getNumberInstance().format(v), currency)

    /** Casilla del importe: el valor con su moneda, o una indicación para tocarla. */
    private fun showAmount() {
        val a1 = findViewById<EditText>(R.id.amount).text.toString().toLongOrNull()
        val a2 = findViewById<EditText>(R.id.amountMax).text.toString().toLongOrNull()
        findViewById<TextView>(R.id.amountBox).text = when {
            a1 == null -> str(R.string.po_amount_tap, currency)
            range && a2 != null -> fmtAmount(a1) + " – " + fmtAmount(a2)
            else -> fmtAmount(a1)
        }
    }

    /** Pop up para escribir el importe (o mínimo y máximo), con el símbolo de la moneda al lado. */
    private fun pickAmount() {
        val d = resources.displayMetrics.density
        val sym = Currencies.symbol(currency)
        val after = Currencies.symbolAfter(currency)
        fun field(hint: Int, value: String) = EditText(this).apply {
            setHint(hint)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(value)
            setTextColor(getColor(R.color.text))
            background = null
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun boxed(f: EditText) = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.picker_bg)
            setPadding((12 * d).toInt(), 0, (12 * d).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            val label = TextView(this@PublishActivity).apply {
                text = sym; textSize = 16f; setTextColor(getColor(R.color.muted))
                setPadding((4 * d).toInt(), 0, (4 * d).toInt(), 0)
            }
            if (after) { addView(f); addView(label) } else { addView(label); addView(f) }
        }
        val minF = field(if (range) R.string.po_min else R.string.po_amount, findViewById<EditText>(R.id.amount).text.toString())
        val maxF = field(R.string.po_max, findViewById<EditText>(R.id.amountMax).text.toString())
        val row = LinearLayout(this).apply {
            setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), 0)
            addView(boxed(minF))
            if (range) {
                addView(View(this@PublishActivity), LinearLayout.LayoutParams((10 * d).toInt(), 1))
                addView(boxed(maxF))
            }
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(str(if (range) R.string.po_amount_range else R.string.po_amount) + " (" + currency + ")")
            .setView(row)
            .setPositiveButton(R.string.ok) { _, _ ->
                findViewById<EditText>(R.id.amount).setText(minF.text.toString().trim())
                findViewById<EditText>(R.id.amountMax).setText(maxF.text.toString().trim())
                showAmount()
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        minF.requestFocus()
    }

    // ---------- Paso 4: prima ----------

    private fun premium(): Int? = findViewById<EditText>(R.id.premium).text.toString().toIntOrNull()?.takeIf { it in -50..50 }

    /** Casilla de la prima: el valor con su unidad (%). */
    private fun showPremium() {
        val p = premium() ?: 0
        findViewById<TextView>(R.id.premiumBox).text = (if (p > 0) "+" else "") + p + " %"
    }

    /** Rueda para elegir la prima, de −50 % a +50 %. */
    private fun pickPremium() {
        wheelDialog(R.string.po_s4, -50, 50, premium() ?: 0,
            { v -> (if (v > 0) "+" else if (v < 0) "−" else "") + kotlin.math.abs(v) + " %" },
            { v -> getColor(if (v == 0) R.color.muted else R.color.text) }) { v ->
            findViewById<EditText>(R.id.premium).setText(v.toString())
        }
    }

    private fun bumpPremium(d: Int) {
        findViewById<EditText>(R.id.premium).setText(((premium() ?: 0) + d).coerceIn(-50, 50).toString())
    }

    private fun money(v: Double, code: String): String {
        val nf = NumberFormat.getNumberInstance()
        val d = if (Math.abs(v) >= 1000) 0 else 2
        nf.maximumFractionDigits = d; nf.minimumFractionDigits = d
        return Currencies.format(nf.format(v), code)
    }

    /** Sats que comprarías o venderías y cómo de favorable es frente al precio de mercado. */
    private fun showEstimate() {
        val tv = findViewById<TextView>(R.id.estimate)
        val p = premium()
        val price = prices[currency]
        val am = amounts()
        if (p == null || price == null || am == null) { tv.text = str(R.string.po_est_none); return }
        val half = (prefs.nodeFees[node] ?: 0.0) / 2
        val orderPrice = price * (1 + p / 100.0)
        fun sats(f: Long) = f / orderPrice * 1e8 * (if (selling) 1 + half else 1 - half)
        val nf = NumberFormat.getIntegerInstance()
        val satsTxt = if (am.first == am.second) nf.format(Math.round(sats(am.first)))
        else "${nf.format(Math.round(sats(am.first)))}–${nf.format(Math.round(sats(am.second)))}"
        // Ventaja: compras → valor de mercado de lo que recibes frente a lo que pagas; ventas → lo que recibes frente al valor de lo que envías.
        val gain = if (selling) ((1 + p / 100.0) / (1 + half) - 1) * 100 else ((1 - half) / (1 + p / 100.0) - 1) * 100
        val color = when {
            gain >= 0 -> 0xFF43A047.toInt()
            !selling && gain >= -6 -> 0xFFFB8C00.toInt()
            else -> 0xFFE53935.toInt()
        }
        val pf = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
        val gainTxt = (if (gain > 0) "+" else "") + pf.format(gain) + " %"
        val sb = android.text.SpannableStringBuilder()
        sb.append(str(if (selling) R.string.po_est_sell else R.string.po_est_buy, satsTxt)).append("\n")
        sb.append(str(R.string.po_est_price, money(orderPrice, currency), money(price, currency))).append("\n")
        if (prefs.nodeFees[node] == null) sb.append(str(R.string.po_est_nofee)).append("\n")
        val start = sb.length
        sb.append(str(R.string.po_est_gain, gainTxt))
        sb.setSpan(android.text.style.ForegroundColorSpan(color), start, sb.length, 0)
        sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, sb.length, 0)
        sb.append("\n").append(str(if (gain >= 0) R.string.po_est_good else R.string.po_est_bad))
        tv.text = sb
    }

    // ---------- Paso 5: métodos de pago ----------

    private fun methods(): String = findViewById<EditText>(R.id.methods).text.toString()
        .split(",").map { it.replace(Regex("[\"\\\\\\[\\]{}]"), " ").trim() }.filter { it.isNotEmpty() }.joinToString(",")

    private fun pickMethods() {
        val options = PaymentMethods.ranked((prefs.knownMethods + COMMON_METHODS).filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }, prefs.methodUse)
        val current = methods().split(",").map { it.lowercase() }.toSet()
        val checked = BooleanArray(options.size) { options[it].lowercase() in current }
        AlertDialog.Builder(this)
            .setTitle(R.string.po_s5)
            .setMultiChoiceItems(options.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(R.string.ok) { _, _ ->
                // Se conservan los métodos escritos a mano que no están en la lista.
                val custom = methods().split(",").filter { m -> m.isNotBlank() && options.none { it.equals(m, true) } }
                setMethods(options.filterIndexed { i, _ -> checked[i] } + custom)
            }
            .setNeutralButton(R.string.po_other_method) { _, _ -> addCustomMethod() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun setMethods(list: List<String>) {
        findViewById<EditText>(R.id.methods).setText(list.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.joinToString(", "))
        showMethods()
    }

    /** Casilla de métodos: los elegidos separados por comas, o una indicación para tocarla. */
    private fun showMethods() {
        val m = methods()
        findViewById<TextView>(R.id.methodsBox).text = if (m.isEmpty()) str(R.string.po_methods_tap) else m.replace(",", ", ")
    }

    /** Pop up para escribir un método que no está en la lista. */
    private fun addCustomMethod() {
        val d = resources.displayMetrics.density
        val field = EditText(this).apply {
            setHint(R.string.po_methods_hint)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setTextColor(getColor(R.color.text))
        }
        val box = LinearLayout(this).apply {
            setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
            addView(field, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.po_other_method)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                setMethods(methods().split(",") + field.text.toString().split(","))
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        field.requestFocus()
    }

    // ---------- Paso 6: cuándo ----------

    private fun build(): List<PlannedOrder>? {
        val am = amounts() ?: return null
        val p = premium() ?: return null
        val m = methods().ifEmpty { return null }
        val whenId = findViewById<RadioGroup>(R.id.whenGroup).checkedRadioButtonId
        val op = when (whenId) { R.id.whenBelow -> "below"; R.id.whenAbove -> "above"; else -> "" }
        val cp = findViewById<EditText>(R.id.condPrice).text.toString().replace(",", ".").toDoubleOrNull() ?: 0.0
        val copies = (findViewById<EditText>(R.id.copies).text.toString().toIntOrNull() ?: 1).coerceIn(1, 20)
        return (1..copies).map {
            PlannedOrder(
                node = node, kind = if (selling) "sell" else "buy", fiatCode = currency,
                fiatAmount = if (range) 0 else am.first, minAmount = if (range) am.first else null,
                maxAmount = if (range) am.second else null, methods = m, premium = p,
                condOp = op, condPrice = cp, condCurrency = currency,
                cancelMin = cancelMin, cancelUp = cancelUp, cancelDown = cancelDown,
            )
        }
    }

    private fun showSummary() {
        val o = build()?.firstOrNull() ?: return
        val (a, b) = PublishFlow.describe(this, o.copy(condOp = ""))
        findViewById<TextView>(R.id.summary).text = "$a\n$b"
    }

    /** Cierre programado elegido en el segundo pop up de «Programar» (se guarda con la orden). */
    private var cancelMin = 0
    private var cancelUp = 0
    private var cancelDown = 0

    /**
     * Programar, en dos pop ups: primero cuándo se publica (ya, o cuando BTC baje de / suba de un
     * precio) y después, si se quiere, cuándo se cierra (cuenta atrás y/o límite de precio).
     */
    private fun pickSchedule() {
        val d = resources.displayMetrics.density
        val group = RadioGroup(this)
        listOf(R.string.po_when_now, R.string.po_when_below, R.string.po_when_above).forEachIndexed { i, label ->
            group.addView(RadioButton(this).apply {
                id = 7200 + i; text = str(label); textSize = 15f; setTextColor(getColor(R.color.text))
                minHeight = (44 * d).toInt()
            })
        }
        val prev = findViewById<RadioGroup>(R.id.whenGroup).checkedRadioButtonId
        group.check(when (prev) { R.id.whenBelow -> 7201; R.id.whenAbove -> 7202; else -> 7200 })
        val price = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = str(R.string.po_cond_price) + " (" + currency + ")"
            setTextColor(getColor(R.color.text))
            // Ojo: dentro de apply, findViewById sería el del propio campo (null); se pide a la pantalla.
            setText(this@PublishActivity.findViewById<EditText>(R.id.condPrice).text)
            visibility = if (group.checkedRadioButtonId == 7200) View.GONE else View.VISIBLE
        }
        group.setOnCheckedChangeListener { _, id -> price.visibility = if (id == 7200) View.GONE else View.VISIBLE }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
            addView(TextView(this@PublishActivity).apply {
                text = str(R.string.po_sched_when); textSize = 13f; setTextColor(getColor(R.color.muted))
            })
            addView(group); addView(price)
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.po_act_schedule)
            .setView(box)
            .setPositiveButton(R.string.po_next, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dlg.show()
        // «Siguiente» comprueba el precio antes de cerrar este pop up y abrir el del cierre.
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val sel = group.checkedRadioButtonId
            val cp = price.text.toString().replace(",", ".").toDoubleOrNull() ?: 0.0
            if (sel != 7200 && cp <= 0) return@setOnClickListener toast(R.string.po_err_cond)
            findViewById<EditText>(R.id.condPrice).setText(if (sel == 7200) "" else price.text.toString())
            findViewById<RadioGroup>(R.id.whenGroup).check(when (sel) { 7201 -> R.id.whenBelow; 7202 -> R.id.whenAbove; else -> R.id.whenNow })
            dlg.dismiss()
            pickClose()
        }
    }

    /** Segundo pop up: cierre de la orden por cuenta atrás, por límite de precio o por ambos (o ninguno). */
    private fun pickClose() {
        val o = build()?.firstOrNull() ?: return
        val amount = if (o.minAmount != null) "${o.minAmount}–${o.maxAmount} $currency" else "${o.fiatAmount} $currency"
        CancelDialog.show(this, currency, amount, null,
            onSave = { dl, up, down, _ ->
                cancelMin = dl?.let { ((it - System.currentTimeMillis()) / 60_000.0).roundToInt() } ?: 0
                cancelUp = up; cancelDown = down
                finishWizard()
            },
            onRemove = {}, onDone = {}, allowEmpty = true, title = R.string.po_close_title)
    }

    private fun finishWizard() {
        val orders = build() ?: return
        if (orders.first().condOp.isNotEmpty() && orders.first().condPrice <= 0) return toast(R.string.po_err_cond)
        prefs.setRaw("po_methods", orders.first().methods)
        when (findViewById<RadioGroup>(R.id.whenGroup).checkedRadioButtonId) {
            R.id.whenSave -> {
                Publisher.setDraft(this, Publisher.draft(this) + orders)
                Toast.makeText(this, R.string.po_saved, Toast.LENGTH_LONG).show()
                startActivity(Intent(this, MyOrdersActivity::class.java))
                finish()
            }
            R.id.whenBelow, R.id.whenAbove -> {
                Publisher.setScheduled(this, Publisher.scheduled(this) + orders)
                Toast.makeText(this, R.string.po_scheduled_ok, Toast.LENGTH_LONG).show()
                startActivity(Intent(this, MyOrdersActivity::class.java))
                finish()
            }
            else -> {
                if (!SeedStore.has(this)) return toast(R.string.po_need_seed)
                // Se guardan primero: si algo falla, quedan en «Órdenes sin publicar».
                Publisher.setDraft(this, Publisher.draft(this) + orders)
                findViewById<Button>(R.id.next).isEnabled = false
                findViewById<Button>(R.id.back).isEnabled = false
                listOf(R.id.actNow, R.id.actSchedule, R.id.actSave).forEach { findViewById<View>(it).isEnabled = false }
                val status = findViewById<TextView>(R.id.status)
                PublishFlow.run(this, orders, onStatus = { status.text = it }, onSent = { o ->
                    Publisher.setDraft(this, Publisher.draft(this).filter { it.id != o.id })
                }) {
                    if (Publisher.draft(this).any { d -> orders.any { it.id == d.id } }) {
                        startActivity(Intent(this, MyOrdersActivity::class.java))
                    }
                    finish()
                }
            }
        }
    }

    companion object {
        val COMMON_METHODS = listOf("SEPA", "Bizum", "Revolut", "Wise", "PayPal", "Efectivo", "Transferencia bancaria")
        private const val STEPS = 7
    }
}

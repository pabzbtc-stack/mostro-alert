package com.pabz.mostroalert

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.EditText
import android.widget.CheckBox
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Formulario de parámetros (layout filter_form), usado en la búsqueda y en cada alarma. */
class FilterForm(
    private val activity: Activity,
    private val root: View,
    private val scope: CoroutineScope,
) {
    private val prefs = Prefs(activity)
    private var currencies = ""
    private var methods = ""
    private var methodsOther = ""
    private var nodes = ""

    private fun edit(id: Int) = root.findViewById<EditText>(id)
    private fun text(id: Int) = root.findViewById<TextView>(id)

    private val locale = activity.resources.configuration.locales[0]
    private val minAmount = AmountFormatter(edit(R.id.minAmount), locale)
    private val maxAmount = AmountFormatter(edit(R.id.maxAmount), locale)

    init {
        text(R.id.currencies).setOnClickListener { pickCurrencies() }
        text(R.id.methods).setOnClickListener { pickMethods() }
        text(R.id.nodes).setOnClickListener { pickNodes() }
        text(R.id.nodesWarning).setOnClickListener {
            AlertDialog.Builder(activity)
                .setTitle("⚠️  " + activity.str(R.string.danger_title))
                .setMessage(R.string.danger_text)
                .setPositiveButton(R.string.understood, null)
                .show()
        }
    }

    fun load(spec: FilterSpec) {
        // Comprar y Vender se marcan por separado; sin filtro de tipo, ambos quedan apagados.
        root.findViewById<CheckBox>(R.id.typeSell).isChecked = spec.type == "sell"
        root.findViewById<CheckBox>(R.id.typeBuy).isChecked = spec.type == "buy"
        // Ahora solo se elige una moneda: si había varias guardadas, nos quedamos con la primera.
        currencies = FilterSpec.split(spec.currencies).firstOrNull() ?: ""
        methods = spec.methods
        methodsOther = spec.methodsOther
        nodes = spec.nodes
        edit(R.id.minPremium).setText(spec.minPremium)
        edit(R.id.maxPremium).setText(spec.maxPremium)
        minAmount.setValue(spec.minAmount)
        maxAmount.setValue(spec.maxAmount)
        showPicks()
    }

    fun read() = FilterSpec(
        type = typeFromChecks(
            root.findViewById<CheckBox>(R.id.typeSell).isChecked,
            root.findViewById<CheckBox>(R.id.typeBuy).isChecked
        ),
        currencies = currencies,
        minPremium = edit(R.id.minPremium).text.toString().trim(),
        maxPremium = edit(R.id.maxPremium).text.toString().trim(),
        minAmount = minAmount.value(),
        maxAmount = maxAmount.value(),
        methods = methods,
        methodsOther = methodsOther,
        nodes = nodes,
    )

    private fun showPicks() {
        fun show(id: Int, items: List<String>, empty: String) {
            text(id).text = if (items.isEmpty()) empty else items.joinToString(", ")
        }
        val all = activity.str(R.string.all_f)
        val allM = activity.str(R.string.all_m)
        text(R.id.currencies).text = if (currencies.isEmpty()) all
        else Currencies.labelWithIcon(activity, currencies, text(R.id.currencies).textSize)
        showAffixes()
        val none = activity.str(R.string.none_m)
        text(R.id.methods).text = when {
            methods == FilterSpec.ALL -> allM
            else -> (FilterSpec.split(methods).map { PaymentMethods.label(activity, it) } + FilterSpec.split(methodsOther))
                .joinToString(", ").ifEmpty { none }
        }
        showNodes()
    }

    /** Ejecuta [block] con las listas conocidas; si aún no hay, consulta los relays primero. */
    private fun withKnown(block: () -> Unit) {
        if (prefs.knownNodes.isNotEmpty()) { block(); return }
        Toast.makeText(activity, R.string.loading_options, Toast.LENGTH_SHORT).show()
        scope.launch {
            val res = withContext(Dispatchers.IO) { NostrClient.fetchPending(prefs.relays) }
            prefs.remember(res.orders)
            block()
        }
    }

    /** Símbolo de la moneda delante del importe (o detrás, en el caso del euro). */
    private fun showAffixes() {
        val code = currencies
        val sym = if (code.isEmpty()) "" else Currencies.symbol(code)
        val after = Currencies.symbolAfter(code)
        for ((pre, suf) in listOf(R.id.minPrefix to R.id.minSuffix, R.id.maxPrefix to R.id.maxSuffix)) {
            text(pre).text = sym
            text(suf).text = sym
            text(pre).visibility = if (sym.isNotEmpty() && !after) View.VISIBLE else View.GONE
            text(suf).visibility = if (sym.isNotEmpty() && after) View.VISIBLE else View.GONE
        }
    }

    /** Lista de una sola moneda, con su bandera. */
    private fun pickCurrencies() = withKnown {
        val options = Currencies.ordered(COMMON_CURRENCIES + prefs.knownCurrencies)
        val current = options.indexOf(currencies)
        AlertDialog.Builder(activity)
            .setTitle(R.string.currency)
            .setSingleChoiceItems(options.map { Currencies.labelWithIcon(activity, it, text(R.id.currencies).textSize) }.toTypedArray(), current) { d, i ->
                currencies = options[i]
                showPicks()
                d.dismiss()
            }
            .setNeutralButton(R.string.all_f) { _, _ -> currencies = ""; showPicks() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * Caja de nodos: "Todos los nodos de confianza" en verde, "Todos los nodos" en rojo,
     * o la lista con los de confianza en verde y el resto en rojo. Si entra algún nodo que no es
     * de confianza, el borde se pone rojo y aparece el aviso ⚠️.
     */
    private fun showNodes() {
        val box = text(R.id.nodes)
        val selected = FilterSpec.split(nodes)
        val risky: Boolean
        when (nodes) {
            FilterSpec.TRUSTED -> {
                box.text = colored(activity.str(R.string.all_trusted_nodes), GREEN)
                risky = false
            }
            FilterSpec.ALL -> {
                box.text = colored(activity.str(R.string.all_nodes), RED)
                risky = true
            }
            else -> {
                box.text = if (selected.isEmpty()) activity.str(R.string.none_m) else nodeLabels(selected)
                risky = selected.any { !prefs.isTrustedNode(it) }
            }
        }
        box.setBackgroundResource(if (risky) R.drawable.picker_bg_danger else R.drawable.picker_bg)
        text(R.id.nodesWarning).visibility = if (risky) View.VISIBLE else View.GONE
    }

    private fun colored(t: String, color: Int): CharSequence {
        val sb = SpannableStringBuilder(t)
        sb.setSpan(ForegroundColorSpan(color), 0, sb.length, 0)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, sb.length, 0)
        return sb
    }

    /** Nombre para mostrar; si dos nodos se llaman igual, se añade el inicio de su pubkey. */
    private fun nodeDisplay(pubkey: String): String {
        val name = prefs.nodeName(pubkey)
        val clash = prefs.nodeNames.count { it.value == name } > 1
        return if (clash) "$name (${pubkey.take(8)}…)" else name
    }

    /** Nombres de nodo separados por comas; los de confianza en verde. */
    private fun nodeLabels(pubkeys: List<String>): CharSequence {
        val sb = SpannableStringBuilder()
        pubkeys.forEachIndexed { i, pk ->
            if (i > 0) sb.append(", ")
            val start = sb.length
            sb.append(nodeDisplay(pk))
            sb.setSpan(ForegroundColorSpan(if (prefs.isTrustedNode(pk)) GREEN else RED), start, sb.length, 0)
        }
        return sb
    }

    private fun pickNodes() = withKnown {
        val options = prefs.knownNodes.sortedWith(
            compareBy({ !prefs.isTrustedNode(it) }, { prefs.nodeName(it).lowercase() })
        )
        if (options.isEmpty()) {
            Toast.makeText(activity, R.string.nodes_error, Toast.LENGTH_SHORT).show()
            return@withKnown
        }
        val labels = options.map { pk ->
            val name = nodeDisplay(pk)
            if (!prefs.isTrustedNode(pk)) colored(name, RED) else {
                val sb = SpannableStringBuilder(name)
                sb.setSpan(ForegroundColorSpan(GREEN), 0, sb.length, 0)
                sb.setSpan(StyleSpan(Typeface.BOLD), 0, sb.length, 0)
                val badgeStart = sb.length
                sb.append("   ✓ ").append(activity.str(R.string.trusted))
                sb.setSpan(ForegroundColorSpan(GREEN), badgeStart, sb.length, 0)
                sb.setSpan(RelativeSizeSpan(0.8f), badgeStart, sb.length, 0)
                sb
            }
        }
        val trustedOptions = options.filter { prefs.isTrustedNode(it) }.toSet()
        val current = if (nodes == FilterSpec.TRUSTED) trustedOptions.joinToString("|") else nodes
        multiPick(
            activity.str(R.string.nodes), options, labels, current,
            extraLabel = activity.str(R.string.only_trusted),
            extraSelect = { prefs.isTrustedNode(it) },
            onLongPress = { i -> NodeInfoDialog.show(activity, scope, options[i]) },
        ) { picked ->
            val sel = FilterSpec.split(picked).toSet()
            nodes = when {
                picked == FilterSpec.ALL -> FilterSpec.ALL
                sel.isNotEmpty() && sel == trustedOptions -> FilterSpec.TRUSTED
                else -> picked
            }
            showPicks()
        }
    }

    /** Primero los métodos habituales y después los demás que aparecen en las órdenes. */
    private fun pickMethods() = withKnown {
        val common = PaymentMethods.COMMON.keys.toList()
        val others = prefs.knownMethods.filter { !PaymentMethods.isCommon(it) }
            .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
        val options = common + others
        val current = if (methods == FilterSpec.ALL) FilterSpec.ALL
        else (FilterSpec.split(methods) + FilterSpec.split(methodsOther)).joinToString("|")
        multiPick(activity.str(R.string.methods), options, options.map { PaymentMethods.label(activity, it) }, current) { picked ->
            if (picked == FilterSpec.ALL) {
                methods = FilterSpec.ALL
                methodsOther = ""
            } else {
                val sel = FilterSpec.split(picked)
                methods = sel.filter { it in PaymentMethods.COMMON }.joinToString("|")
                methodsOther = sel.filter { it !in PaymentMethods.COMMON }.joinToString("|")
            }
            showPicks()
        }
    }

    /**
     * Lista de selección múltiple con botón "Seleccionar todos" (y un botón extra opcional).
     * Todo marcado = ALL (todas, también las futuras). Nada marcado = ninguna.
     */
    private fun multiPick(
        title: String,
        options: List<String>,
        labels: List<CharSequence>,
        current: String,
        extraLabel: String? = null,
        extraSelect: ((String) -> Boolean)? = null,
        onLongPress: ((Int) -> Unit)? = null,
        onDone: (String) -> Unit,
    ) {
        val selected = FilterSpec.split(current).toSet()
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_multi, null)
        val list = view.findViewById<ListView>(R.id.list)
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE
        list.adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_multiple_choice, labels)
        options.forEachIndexed { i, o -> list.setItemChecked(i, current == FilterSpec.ALL || o in selected) }

        if (onLongPress != null) {
            holdToOpen(list, onLongPress)
            view.findViewById<TextView>(R.id.hint).apply {
                text = activity.str(R.string.nodes_hint)
                visibility = View.VISIBLE
            }
        }

        val allBtn = view.findViewById<Button>(R.id.selectAll)
        fun allChecked() = options.indices.all { list.isItemChecked(it) }
        fun refreshAllBtn() {
            allBtn.text = activity.str(if (allChecked()) R.string.deselect_all else R.string.select_all)
        }
        refreshAllBtn()
        list.setOnItemClickListener { _, _, _, _ -> refreshAllBtn() }
        allBtn.setOnClickListener {
            val target = !allChecked()
            options.indices.forEach { list.setItemChecked(it, target) }
            refreshAllBtn()
        }
        val extraBtn = view.findViewById<Button>(R.id.extra)
        if (extraLabel != null && extraSelect != null) {
            extraBtn.text = extraLabel
            extraBtn.setOnClickListener {
                options.forEachIndexed { i, o -> list.setItemChecked(i, extraSelect(o)) }
                refreshAllBtn()
            }
        } else {
            extraBtn.visibility = View.GONE
        }

        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(R.string.ok) { _, _ ->
                onDone(
                    if (allChecked()) FilterSpec.ALL
                    else options.filterIndexed { i, _ -> list.isItemChecked(i) }.joinToString("|")
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Mantener pulsado un elemento 0,7 segundos abre [action] (sin marcar ni desmarcar el elemento). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun holdToOpen(list: ListView, action: (Int) -> Unit) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var fired = false
        var pending: Runnable? = null
        var downX = 0f
        var downY = 0f
        val slop = android.view.ViewConfiguration.get(activity).scaledTouchSlop
        list.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    fired = false
                    downX = e.x; downY = e.y
                    val pos = list.pointToPosition(e.x.toInt(), e.y.toInt())
                    if (pos != ListView.INVALID_POSITION) {
                        pending = Runnable {
                            fired = true
                            list.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                            action(pos)
                        }.also { handler.postDelayed(it, HOLD_MS) }
                    }
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) {
                        pending?.let { handler.removeCallbacks(it) }
                    }
                    false
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    pending?.let { handler.removeCallbacks(it) }
                    if (fired) {
                        // No marcar/desmarcar el elemento al soltar tras abrir la información.
                        list.cancelPendingInputEvents()
                        val cancel = android.view.MotionEvent.obtain(e)
                        cancel.action = android.view.MotionEvent.ACTION_CANCEL
                        list.onTouchEvent(cancel)
                        cancel.recycle()
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    companion object {
        /** Solo uno marcado filtra por ese tipo; los dos o ninguno = cualquier tipo. */
        fun typeFromChecks(buyBtc: Boolean, sellBtc: Boolean) = when {
            buyBtc && !sellBtc -> "sell"
            sellBtc && !buyBtc -> "buy"
            else -> ""
        }

        private const val GREEN = 0xFF43A047.toInt()
        private const val RED = 0xFFE53935.toInt()

        val COMMON_CURRENCIES = setOf(
            "EUR", "USD", "GBP", "CHF", "ARS", "BRL", "BOB", "CLP", "COP", "CRC", "CUP",
            "DOP", "GTQ", "MXN", "NIO", "PEN", "PYG", "UYU", "VES", "USDT", "BTC"
        )
    }
}

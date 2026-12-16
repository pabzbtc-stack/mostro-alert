package com.pabz.mostroalert

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.widget.EditText
import android.widget.RadioGroup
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

    init {
        text(R.id.currencies).setOnClickListener { pickCurrencies() }
        text(R.id.methods).setOnClickListener { pickMethods() }
        text(R.id.nodes).setOnClickListener { pickNodes() }
    }

    fun load(spec: FilterSpec) {
        root.findViewById<RadioGroup>(R.id.type).check(
            when (spec.type) { "sell" -> R.id.typeSell; "buy" -> R.id.typeBuy; else -> R.id.typeAny }
        )
        // Ahora solo se elige una moneda: si había varias guardadas, nos quedamos con la primera.
        currencies = FilterSpec.split(spec.currencies).firstOrNull() ?: ""
        methods = spec.methods
        methodsOther = spec.methodsOther
        nodes = spec.nodes
        edit(R.id.minPremium).setText(spec.minPremium)
        edit(R.id.maxPremium).setText(spec.maxPremium)
        edit(R.id.minAmount).setText(spec.minAmount)
        edit(R.id.maxAmount).setText(spec.maxAmount)
        showPicks()
    }

    fun read() = FilterSpec(
        type = when (root.findViewById<RadioGroup>(R.id.type).checkedRadioButtonId) {
            R.id.typeSell -> "sell"; R.id.typeBuy -> "buy"; else -> ""
        },
        currencies = currencies,
        minPremium = edit(R.id.minPremium).text.toString().trim(),
        maxPremium = edit(R.id.maxPremium).text.toString().trim(),
        minAmount = edit(R.id.minAmount).text.toString().trim(),
        maxAmount = edit(R.id.maxAmount).text.toString().trim(),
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
        show(R.id.methods, FilterSpec.split(methods).map { PaymentMethods.label(activity, it) } + FilterSpec.split(methodsOther), allM)
        show(R.id.nodes, FilterSpec.split(nodes), allM)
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
        val options = (COMMON_CURRENCIES + prefs.knownCurrencies).filter { it.isNotBlank() }.toSortedSet().toList()
        val current = options.indexOf(currencies)
        AlertDialog.Builder(activity)
            .setTitle(R.string.currency)
            .setSingleChoiceItems(options.map { Currencies.labelWithIcon(activity, it, text(R.id.currencies).textSize) }.toTypedArray(), current) { d, i ->
                currencies = options[i]
                showPicks()
                d.dismiss()
            }
            .setNeutralButton(R.string.clear_filter) { _, _ -> currencies = ""; showPicks() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pickNodes() = withKnown {
        val options = prefs.knownNodes.sortedBy { it.lowercase() }
        if (options.isEmpty()) {
            Toast.makeText(activity, R.string.nodes_error, Toast.LENGTH_SHORT).show()
        } else {
            multiPick(activity.str(R.string.nodes), options, nodes) { nodes = it; showPicks() }
        }
    }

    /** Primero los métodos habituales y después los demás que aparecen en las órdenes. */
    private fun pickMethods() = withKnown {
        val common = PaymentMethods.COMMON.keys.toList()
        val others = prefs.knownMethods.filter { !PaymentMethods.isCommon(it) }
            .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
        val current = (FilterSpec.split(methods) + FilterSpec.split(methodsOther)).joinToString("|")
        multiPick(activity.str(R.string.methods), common + others, current) { picked ->
            val sel = FilterSpec.split(picked)
            methods = sel.filter { it in PaymentMethods.COMMON }.joinToString("|")
            methodsOther = sel.filter { it !in PaymentMethods.COMMON }.joinToString("|")
            showPicks()
        }
    }

    /** Lista de selección múltiple. Nada marcado = sin filtro. */
    private fun multiPick(title: String, options: List<String>, current: String, onDone: (String) -> Unit) {
        val selected = FilterSpec.split(current).toSet()
        val all = (options + selected.filter { it !in options })
        val checked = BooleanArray(all.size) { all[it] in selected }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMultiChoiceItems(all.map { PaymentMethods.label(activity, it) }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(R.string.ok) { _, _ -> onDone(all.filterIndexed { i, _ -> checked[i] }.joinToString("|")) }
            .setNeutralButton(R.string.clear_filter) { _, _ -> onDone("") }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    companion object {
        val COMMON_CURRENCIES = setOf(
            "EUR", "USD", "GBP", "CHF", "ARS", "BRL", "BOB", "CLP", "COP", "CRC", "CUP",
            "DOP", "GTQ", "MXN", "NIO", "PEN", "PYG", "UYU", "VES", "USDT", "BTC"
        )
    }
}

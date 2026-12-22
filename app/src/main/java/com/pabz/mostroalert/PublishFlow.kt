package com.pabz.mostroalert

import android.app.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Envío de órdenes con progreso, resumen del resultado y pago de fianzas. Lo usan el asistente y «Órdenes sin publicar». */
object PublishFlow {
    fun describe(a: BaseActivity, o: PlannedOrder): Pair<String, String> {
        val prefs = Prefs(a)
        val what = a.str(if (o.kind == "sell") R.string.po_kind_sell else R.string.po_kind_buy)
        val amount = if (o.minAmount != null) "${o.minAmount}–${o.maxAmount} ${o.fiatCode}" else "${o.fiatAmount} ${o.fiatCode}"
        val prem = (if (o.premium > 0) "+" else "") + o.premium + " %"
        val cond = when (o.condOp) {
            "below" -> " · " + a.str(R.string.po_cond_below_n, Currencies.format(o.condPrice.toLong().toString(), o.condCurrency))
            "above" -> " · " + a.str(R.string.po_cond_above_n, Currencies.format(o.condPrice.toLong().toString(), o.condCurrency))
            else -> ""
        }
        val sched = if (!o.hasPubSchedule) "" else " · " + a.str(R.string.ps_when_n, buildList {
            if (o.pubAt > 0) add(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                .format(java.util.Date(o.pubAt)))
            if (o.pubUp > 0) add("BTC ≥ " + CancelPlans.money(o.pubUp, o.condCurrency))
            if (o.pubDown > 0) add("BTC ≤ " + CancelPlans.money(o.pubDown, o.condCurrency))
        }.joinToString(" " + a.str(R.string.ps_or_short) + " "))
        return "$what · $amount · $prem" to "${o.methods} · ${prefs.nodeName(o.node)}$cond$sched"
    }

    /** Publica [orders]; [onStatus] recibe el progreso y [onDone] se llama al cerrar el resumen. */
    fun run(a: BaseActivity, orders: List<PlannedOrder>, onStatus: (String) -> Unit, onSent: (PlannedOrder) -> Unit, onDone: () -> Unit) {
        a.scope.launch {
            val results = mutableListOf<String>()
            val bonds = mutableListOf<Publisher.Outcome.Bond>()
            var done = 0
            var ok = 0
            onStatus(a.str(R.string.po_publishing, 0, orders.size))
            withContext(Dispatchers.Default) {
                Publisher.publish(a.applicationContext, orders) { o, out ->
                    done++
                    val line = describe(a, o).first + " → " + when (out) {
                        is Publisher.Outcome.Published -> { ok++; a.str(R.string.po_ok) }
                        is Publisher.Outcome.Bond -> { bonds += out; a.str(R.string.po_bond) }
                        is Publisher.Outcome.Failed -> MostroApi.reasonText(a, out.reason)
                    }
                    results += line
                    a.runOnUiThread {
                        // Las enviadas salen de la lista; las fallidas se quedan para reintentarlas.
                        if (out !is Publisher.Outcome.Failed) onSent(o)
                        onStatus(a.str(R.string.po_publishing, done, orders.size))
                    }
                }
            }
            onStatus("")
            val msg = buildString {
                append(results.joinToString("\n"))
                if (ok > 0 || bonds.isNotEmpty()) append("\n\n").append(a.str(R.string.po_refresh_mostro))
            }.trim()
            AlertDialog.Builder(a)
                .setTitle(R.string.po_result_title)
                .setMessage(msg)
                .setPositiveButton(R.string.close) { _, _ -> payBonds(a, bonds, onDone) }
                .setCancelable(false)
                .show()
        }
    }

    private fun payBonds(a: BaseActivity, bonds: List<Publisher.Outcome.Bond>, onDone: () -> Unit) {
        val b = bonds.firstOrNull() ?: return onDone()
        Wallets.pay(a, b.invoice, b.amount, a.str(R.string.po_bond_title)) { payBonds(a, bonds.drop(1), onDone) }
    }
}

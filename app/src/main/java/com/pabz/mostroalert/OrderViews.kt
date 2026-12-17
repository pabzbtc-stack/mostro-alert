package com.pabz.mostroalert

import android.app.Activity
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.app.AlertDialog
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

/** Tarjeta con los detalles de una orden (layout item_order). */
object OrderViews {
    fun card(activity: Activity, parent: LinearLayout, o: Order, relays: List<String>): View {
        val v = LayoutInflater.from(activity).inflate(R.layout.item_order, parent, false)
        val action = v.findViewById<TextView>(R.id.action)
        action.text = o.actionText(activity).uppercase()
        action.setBackgroundResource(if (o.type == "sell") R.drawable.chip_sell else R.drawable.chip_buy)

        val premium = v.findViewById<TextView>(R.id.premium)
        premium.text = activity.str(R.string.premium_lbl, o.premiumText)
        premium.setTextColor(
            when {
                o.premium > 0 -> Color.parseColor("#C62828")
                o.premium < 0 -> Color.parseColor("#2E7D32")
                else -> Color.parseColor("#616161")
            }
        )
        v.findViewById<TextView>(R.id.amount).text = o.amountWithCurrency

        v.findViewById<TextView>(R.id.breakdown).text = breakdown(activity, o).joinToString("\n")

        if (Checker.canOpenInMostro(activity, o, relays)) {
            v.findViewById<ImageButton>(R.id.open).apply {
                visibility = View.VISIBLE
                setOnClickListener { activity.startActivity(Checker.mostroIntent(o, relays)) }
            }
        }
        holdToOpen(v) { showDetails(activity, o, relays) }
        return v
    }

    /**
     * Desglose del importe pagado: parte que compra BTC a precio de mercado, prima y
     * comisión del nodo (cada parte paga la mitad de la comisión, cobrada sobre los sats).
     * Si T es el total, M = T / (1 + prima) es su valor a precio de mercado,
     * prima = T − M, comisión = M × fee / 2 y BTC efectivo = M − comisión.
     */
    private fun breakdown(a: Activity, o: Order): List<String> {
        val prefs = Prefs(a)
        var p = o.premium
        if (o.sats > 0) {
            // Orden con sats fijos: la prima real sale del precio de mercado
            val price = if (o.currency == "BTC") 1e8 else prefs.cachedPrices[o.currency]
            if (price != null && price > 0 && o.faMin > 0) {
                val market = o.sats * price / 1e8
                p = (o.faMin / market - 1) * 100
            }
        }
        val fee = prefs.nodeFees[o.pubkey]
        val half = (fee ?: 0.0) / 2
        fun parts(t: Double): Triple<Double, Double, Double> {
            val m = t / (1 + p / 100)
            val f = m * half
            return Triple(m - f, t - m, f)
        }
        val lo = parts(o.faMin)
        val hi = parts(o.faMax)
        val ranged = o.faMin != o.faMax
        fun money(x: Double, y: Double) =
            if (ranged) "${fmtMoney(x, o.currency)}–${fmtMoney(y, o.currency)}" else fmtMoney(x, o.currency)
        val total = o.faMax.takeIf { it > 0 } ?: 1.0
        fun pct(x: Double) = fmtPct(x / total * 100)

        val premLbl = when {
            p == 0.0 -> R.string.bd_premium
            (p > 0) == (o.type == "sell") -> R.string.bd_premium_you_pay
            else -> R.string.bd_premium_in_favor
        }
        val out = mutableListOf<String>()
        out += a.str(R.string.bd_btc, money(lo.first, hi.first), pct(hi.first))
        out += a.str(premLbl, money(Math.abs(lo.second), Math.abs(hi.second)), pct(Math.abs(hi.second)))
        out += if (fee == null) a.str(R.string.bd_fee_unknown)
        else a.str(R.string.bd_fee, money(lo.third, hi.third), pct(hi.third), fmtPct(fee * 100))
        return out
    }

    private fun fmtMoney(d: Double, cur: String): String {
        val nf = java.text.NumberFormat.getNumberInstance()
        nf.isGroupingUsed = true
        nf.maximumFractionDigits = if (cur == "BTC") 0 else 2
        nf.minimumFractionDigits = nf.maximumFractionDigits
        return if (cur == "BTC") "${nf.format(d)} sats" else "${nf.format(d)} $cur"
    }

    private fun fmtPct(d: Double): String {
        val nf = java.text.NumberFormat.getNumberInstance()
        nf.maximumFractionDigits = 2
        nf.minimumFractionDigits = 0
        return nf.format(d) + " %"
    }

    /** Ventana con toda la información de la orden (al mantener pulsada la tarjeta 0,7 s). */
    private fun showDetails(activity: Activity, o: Order, relays: List<String>) {
        val prefs = Prefs(activity)
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val lines = mutableListOf<String>()
        lines += "${o.actionText(activity).uppercase()} · ${o.amountWithCurrency}"
        lines += activity.str(R.string.premium_lbl, o.premiumText)
        lines += ""
        lines += activity.str(R.string.bd_title)
        lines += breakdown(activity, o)
        lines += ""
        lines += "💳 " + o.methods.joinToString(", ").ifEmpty { activity.str(R.string.no_method) }
        lines += activity.str(R.string.d_node, o.node) + if (prefs.isTrustedNode(o.pubkey)) " ✅" else " ⚠️"
        lines += "⭐ " + o.ratingText(activity)
        o.makerName?.let { lines += "👤 $it" }
        lines += "⚡ " + (if (o.sats > 0) activity.str(R.string.sats, o.sats) else activity.str(R.string.sats_market)) +
            listOf(o.layer, o.network).filter { it.isNotEmpty() && it != "mainnet" }.joinToString("") { " · $it" }
        o.bond?.takeIf { it != "0" }?.let { lines += activity.str(R.string.d_bond, it) }
        lines += activity.str(R.string.d_published, df.format(Date(o.createdAt * 1000)))
        o.expiresAt?.let { lines += activity.str(R.string.d_expires, df.format(Date(it * 1000))) }
        lines += "🆔 ${o.id}"

        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val text = TextView(activity).apply {
            setPadding(pad, pad / 2, pad, pad / 2)
            textSize = 14f
            setTextColor(activity.getColor(R.color.text))
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.15f)
            this.text = lines.joinToString("\n")
        }
        val scroll = ScrollView(activity).apply { addView(text) }
        val b = AlertDialog.Builder(activity)
            .setTitle(R.string.order_details)
            .setView(scroll)
            .setNegativeButton(R.string.close, null)
        if (Checker.canOpenInMostro(activity, o, relays))
            b.setPositiveButton(R.string.open_in_mostro_link) { _, _ -> activity.startActivity(Checker.mostroIntent(o, relays)) }
        b.show()
    }

    /** Ejecuta action si se mantiene pulsada la vista 0,7 segundos sin moverse. */
    private fun holdToOpen(v: View, action: () -> Unit) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val slop = android.view.ViewConfiguration.get(v.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        val pending = Runnable {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            action()
        }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = e.x; downY = e.y
                    handler.postDelayed(pending, 700)
                }
                android.view.MotionEvent.ACTION_MOVE ->
                    if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) handler.removeCallbacks(pending)
                else -> handler.removeCallbacks(pending)
            }
            true
        }
    }

    /** Ordena y pinta una lista de órdenes; devuelve el texto de resumen. */
    fun fill(activity: Activity, list: LinearLayout, orders: List<Order>, relays: List<String>) {
        list.removeAllViews()
        orders.sortedWith(compareBy({ it.currency }, { it.type }, { it.premium }))
            .forEach { list.addView(card(activity, list, it, relays)) }
    }
}

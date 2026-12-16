package com.pabz.mostroalert

import android.app.Activity
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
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
        v.findViewById<TextView>(R.id.amount).text = "${o.amountText} ${o.currency}"

        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val lines = mutableListOf<String>()
        lines += "💳 " + o.methods.joinToString(", ").ifEmpty { activity.str(R.string.no_method) }
        lines += activity.str(R.string.d_node, o.node)
        lines += "⭐ " + o.ratingText(activity)
        o.makerName?.let { lines += "👤 $it" }
        lines += "⚡ " + (if (o.sats > 0) activity.str(R.string.sats, o.sats) else activity.str(R.string.sats_market)) +
            listOf(o.layer, o.network).filter { it.isNotEmpty() && it != "mainnet" }.joinToString("") { " · $it" }
        o.bond?.takeIf { it != "0" }?.let { lines += activity.str(R.string.d_bond, it) }
        lines += activity.str(R.string.d_published, df.format(Date(o.createdAt * 1000)))
        o.expiresAt?.let { lines += activity.str(R.string.d_expires, df.format(Date(it * 1000))) }
        v.findViewById<TextView>(R.id.details).text = lines.joinToString("\n")

        if (Checker.canOpenInMostro(activity, o, relays)) {
            v.findViewById<TextView>(R.id.open).visibility = View.VISIBLE
            v.setOnClickListener { activity.startActivity(Checker.mostroIntent(o, relays)) }
        }
        return v
    }

    /** Ordena y pinta una lista de órdenes; devuelve el texto de resumen. */
    fun fill(activity: Activity, list: LinearLayout, orders: List<Order>, relays: List<String>) {
        list.removeAllViews()
        orders.sortedWith(compareBy({ it.currency }, { it.type }, { it.premium }))
            .forEach { list.addView(card(activity, list, it, relays)) }
    }
}

package com.pabz.mostroalert

import android.app.Activity
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.app.AlertDialog
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

/** Tarjeta con los detalles de una orden (layout item_order). */
object OrderViews {
    fun card(
        activity: Activity, parent: LinearLayout, o: Order, relays: List<String>,
        onSwipeLeft: ((reset: () -> Unit) -> Unit)? = null,
    ): View {
        val v = LayoutInflater.from(activity).inflate(R.layout.item_order, parent, false)
        val action = v.findViewById<TextView>(R.id.action)
        action.text = o.actionText(activity).uppercase()
        action.setBackgroundResource(if (o.type == "sell") R.drawable.chip_sell else R.drawable.chip_buy)

        val premium = v.findViewById<TextView>(R.id.premium)
        premium.text = activity.str(R.string.premium_lbl, o.premiumText)
        premium.setTextColor(premiumColor(o))
        v.findViewById<TextView>(R.id.amount).text = o.amountWithCurrency

        // Arriba a la derecha: cuánto valen hoy los sats frente al dinero de la orden.
        val gain = v.findViewById<TextView>(R.id.gain)
        val g = gainPct(activity, o)
        if (g == null) gain.visibility = View.GONE
        else {
            gain.text = (if (g > 0) "+" else "") + fmtPct(g)
            gain.setTextColor(gainColor(o, g))
        }

        // Compras: sats que recibes y lo que valen hoy. Ventas: sats que envías y lo que cuestan hoy.
        v.findViewById<TextView>(R.id.breakdown).text =
            tradeInfo(activity, o)

        val prefs = Prefs(activity)
        // Aviso en toda orden de un nodo que no está en la lista oficial (confíes en él a mano o no).
        if (!prefs.isOfficiallyTrusted(o.pubkey)) {
            val mine = o.pubkey in prefs.userTrustedNodes
            v.findViewById<View>(R.id.userTrustWarn).apply {
                visibility = View.VISIBLE
                setOnClickListener {
                    AlertDialog.Builder(activity)
                        .setTitle("⚠️  " + activity.str(R.string.user_trust_title))
                        .setMessage(activity.str(if (mine) R.string.user_trust_text else R.string.untrusted_text, prefs.nodeName(o.pubkey)))
                        .setPositiveButton(R.string.understood, null)
                        .show()
                }
            }
        }
        // La cara de Mostro ya no va en la tarjeta: aparece en la caja verde al deslizar a la derecha (ver fill).
        v.onHold(onSwipeLeft = onSwipeLeft) { showDetails(activity, o, relays) }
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

    /**
     * Sats de la operación y su valor al precio actual de BTC, en la moneda de la orden.
     * Si compras (orden de venta): sats que recibes, ya restada tu mitad de la comisión;
     * verde si valen lo mismo o más de lo que pagas, naranja hasta un 6 % menos, rojo si menos aún.
     * Si vendes (orden de compra): sats que envías, con tu mitad de la comisión;
     * verde si lo que recibes es igual o mayor que lo que valen, rojo si es menor.
     */
    private fun tradeInfo(a: Activity, o: Order): CharSequence {
        val prefs = Prefs(a)
        val price = if (o.currency == "BTC") 1e8 else prefs.cachedPrices[o.currency]
        val half = (prefs.nodeFees[o.pubkey] ?: 0.0) / 2
        if (price == null || price <= 0) return a.str(R.string.buy_no_price)
        val buying = o.type == "sell"
        // Sats brutos de la orden para un importe t.
        fun gross(t: Double): Double =
            if (o.sats > 0) o.sats.toDouble() else t / (1 + o.premium / 100) / price * 1e8
        fun net(t: Double) = gross(t) * (if (buying) 1 - half else 1 + half)
        val ranged = o.faMin != o.faMax && o.sats <= 0
        val nf = java.text.NumberFormat.getIntegerInstance()
        val satsTxt = if (ranged) "${nf.format(Math.round(net(o.faMin)))}–${nf.format(Math.round(net(o.faMax)))}"
        else nf.format(Math.round(net(o.faMax)))
        val line1 = a.str(if (buying) R.string.buy_sats else R.string.sell_sats, satsTxt)
        val vLo = net(o.faMin) * price / 1e8
        val vHi = net(o.faMax) * price / 1e8
        val valueTxt = if (ranged) "${fmtMoney(vLo, o.currency)}–${fmtMoney(vHi, o.currency)}" else fmtMoney(vHi, o.currency)
        val money = o.faMax.takeIf { it > 0 } ?: return line1
        // Valor de mercado de los sats frente al dinero de la orden.
        val ratio = vHi / money
        val color = Color.parseColor(
            if (buying) when {
                ratio >= 1.0 -> "#43A047"
                ratio >= 0.94 -> "#FB8C00"
                else -> "#E53935"
            } else if (ratio <= 1.0) "#43A047" else "#E53935"
        )
        val line2 = a.str(if (buying) R.string.buy_value else R.string.sell_value, valueTxt)
        val sb = android.text.SpannableStringBuilder(line1).append("\n")
        val start = sb.length
        sb.append(line2)
        sb.setSpan(android.text.style.ForegroundColorSpan(color), start, sb.length, 0)
        sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, sb.length, 0)
        return sb
    }

    /**
     * Ventaja de la operación, en %, a precio actual y con tu mitad de la comisión.
     * Compras: valor de los sats que recibes frente a lo que pagas.
     * Ventas: lo que recibes frente al valor de los sats que envías.
     */
    /** % de beneficio para ordenar y filtrar; sin precio para calcularlo, se usa la prima. */
    fun score(c: android.content.Context, o: Order): Double =
        gainPct(c, o) ?: if (o.type == "buy") o.premium else -o.premium

    fun gainPct(a: android.content.Context, o: Order): Double? {
        val prefs = Prefs(a)
        val price = if (o.currency == "BTC") 1e8 else prefs.cachedPrices[o.currency] ?: return null
        if (price <= 0 || o.faMax <= 0) return null
        val half = (prefs.nodeFees[o.pubkey] ?: 0.0) / 2
        val buying = o.type == "sell"
        val gross = if (o.sats > 0) o.sats.toDouble() else o.faMax / (1 + o.premium / 100) / price * 1e8
        val value = gross * (if (buying) 1 - half else 1 + half) * price / 1e8
        if (value <= 0) return null
        return if (buying) (value / o.faMax - 1) * 100 else (o.faMax / value - 1) * 100
    }

    /** Del Mostro más enfadado al más feliz según el porcentaje de la esquina (positivo = favorable). */
    fun moodIcon(pct: Double) = when {
        pct < -6 -> R.drawable.ic_mostro_1
        pct < 0 -> R.drawable.ic_mostro_2
        pct < 2 -> R.drawable.ic_mostro
        pct < 5 -> R.drawable.ic_mostro_4
        else -> R.drawable.ic_mostro_5
    }

    /** Compras: verde ≥ 0, naranja hasta −6 %, rojo por debajo. Ventas: verde ≥ 0, rojo por debajo. */
    fun gainColor(o: Order, g: Double): Int = Color.parseColor(
        when {
            g >= 0 -> "#43A047"
            o.type == "sell" && g >= -6 -> "#FB8C00"
            else -> "#E53935"
        }
    )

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

    /** Ventana con toda la información de la orden (al mantener pulsada la tarjeta). */
    fun showDetails(activity: Activity, o: Order, relays: List<String>) {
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

    /**
     * Color de la prima según lo que te conviene.
     * Si vendes (orden de compra): > 10 % verde oscuro, 0–10 % verde claro, 0 a −5 % rojo claro, < −5 % rojo oscuro.
     * Si compras (orden de venta): lo mismo al revés.
     */
    fun premiumColor(o: Order): Int {
        val p = if (o.type == "buy") o.premium else -o.premium
        return Color.parseColor(
            when {
                p > 10 -> "#1B5E20"
                p >= 0 -> "#43A047"
                p >= -5 -> "#E57373"
                else -> "#B71C1C"
            }
        )
    }

    /** Ordena y pinta una lista de órdenes; devuelve el texto de resumen. */
    fun fill(activity: Activity, list: LinearLayout, orders: List<Order>, relays: List<String>, special: List<Order> = emptyList()) {
        list.removeAllViews()
        // Primero las órdenes abiertas desde una notificación, con borde naranja; luego el resto.
        val specialKeys = special.map { it.key }.toSet()
        for (o in special) {
            val v = card(activity, list, o, relays)
            v.setBackgroundResource(R.drawable.card_special_bg)
            val sc = gainPct(activity, o) ?: if (o.type == "buy") o.premium else -o.premium
            val canOpen = Checker.canOpenInMostro(activity, o, relays)
            list.addView(Swipe.wrap(v,
                onHold = { showDetails(activity, o, relays) },
                onRight = if (canOpen) { reset -> confirmOpen(activity, o, relays, reset) } else null,
                rightIcon = moodIcon(sc), rightTinted = false))
        }
        @Suppress("NAME_SHADOWING") val orders = orders.filter { it.key !in specialKeys }
        // Una sola lista, de más a menos conveniente según el porcentaje de arriba a la derecha.
        // Sin precio para calcularlo, se usa la prima.
        val score = orders.associate { o ->
            o.key to (gainPct(activity, o) ?: if (o.type == "buy") o.premium else -o.premium)
        }
        orders.sortedByDescending { score[it.key] ?: 0.0 }
            .forEach { o ->
                val v = card(activity, list, o, relays)
                val canOpen = Checker.canOpenInMostro(activity, o, relays)
                list.addView(Swipe.wrap(v,
                    onHold = { showDetails(activity, o, relays) },
                    onRight = if (canOpen) { reset -> confirmOpen(activity, o, relays, reset) } else null,
                    rightIcon = moodIcon(score[o.key] ?: 0.0), rightTinted = false))
            }
    }

    /** Confirmación, con el logo de Mostro, antes de abrir la orden en la app de Mostro. */
    private fun confirmOpen(activity: Activity, o: Order, relays: List<String>, reset: () -> Unit) {
        AlertDialog.Builder(activity)
            .setIcon(R.drawable.ic_mostro)
            .setTitle(R.string.open_in_mostro)
            .setMessage(activity.str(R.string.open_in_mostro_q, o.actionText(activity), o.amountWithCurrency))
            .setPositiveButton(R.string.open_in_mostro) { _, _ ->
                reset()
                // Al tomarla, deja de ser especial (la próxima vez sale como una orden normal).
                MainActivity.specials.remove(o.key)
                activity.startActivity(Checker.mostroIntent(o, relays))
            }
            .setNegativeButton(R.string.cancel) { _, _ -> reset() }
            .setOnCancelListener { reset() }
            .show()
    }
}

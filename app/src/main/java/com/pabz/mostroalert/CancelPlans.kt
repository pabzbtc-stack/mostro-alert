package com.pabz.mostroalert

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject

/**
 * Cancelación programada de una orden publicada: por tiempo ([deadline]), por precio
 * (si BTC sube [upPct] % o baja [downPct] % respecto a [refPrice]) o por ambos; lo que ocurra antes.
 * 0 en un % significa que ese límite no se usa.
 */
data class CancelPlan(
    val orderId: String,
    val pubkey: String,
    val currency: String,
    val deadline: Long?,
    val upPct: Int,
    val downPct: Int,
    val refPrice: Double,
    val created: Long,
) {
    val upPrice: Double? get() = if (upPct > 0 && refPrice > 0) refPrice * (1 + upPct / 100.0) else null
    val downPrice: Double? get() = if (downPct > 0 && refPrice > 0) refPrice * (1 - downPct / 100.0) else null
    val usesPrice: Boolean get() = upPct > 0 || downPct > 0

    fun toJson(): JSONObject = JSONObject()
        .put("id", orderId).put("pk", pubkey).put("cur", currency)
        .put("dl", deadline ?: 0L).put("up", upPct).put("down", downPct)
        .put("ref", refPrice).put("at", created)

    companion object {
        fun fromJson(j: JSONObject) = CancelPlan(
            j.getString("id"), j.optString("pk"), j.optString("cur"),
            j.optLong("dl").takeIf { it > 0 }, j.optInt("up"), j.optInt("down"),
            j.optDouble("ref", 0.0), j.optLong("at"),
        )
    }
}

object CancelPlans {
    private const val KEY = "cancel_plans"
    private const val NOTIF_BASE = 7800
    /** Si la orden ya no aparece como pendiente, el plan se olvida pasado este tiempo. */
    private const val FORGET_MS = 2 * 24 * 3600_000L

    fun all(c: Context): List<CancelPlan> = try {
        val arr = JSONArray(Prefs(c).raw(KEY) ?: "[]")
        (0 until arr.length()).map { CancelPlan.fromJson(arr.getJSONObject(it)) }
    } catch (_: Exception) { emptyList() }

    private fun save(c: Context, list: List<CancelPlan>) {
        Prefs(c).setRaw(KEY, if (list.isEmpty()) null else JSONArray(list.map { it.toJson() }).toString())
    }

    fun get(c: Context, orderId: String): CancelPlan? = all(c).firstOrNull { it.orderId == orderId }

    fun put(c: Context, p: CancelPlan) {
        save(c, all(c).filter { it.orderId != p.orderId } + p)
        Scheduler.sync(c, startSoon = p.deadline != null && p.deadline - System.currentTimeMillis() < 60_000)
    }

    fun remove(c: Context, orderId: String) {
        val list = all(c)
        if (list.none { it.orderId == orderId }) return
        save(c, list.filter { it.orderId != orderId })
        Scheduler.sync(c)
    }

    /** Quita los planes de órdenes que ya no están entre tus órdenes pendientes. */
    fun keepOnly(c: Context, ids: Set<String>) {
        val list = all(c)
        val kept = list.filter { it.orderId in ids }
        if (kept.size != list.size) { save(c, kept); Scheduler.sync(c) }
    }

    /** El plazo más cercano, para que la revisión en segundo plano llegue a tiempo. */
    fun nextDeadline(c: Context): Long? = all(c).mapNotNull { it.deadline }.minOrNull()

    /** Por qué toca cancelar ahora, o null si todavía no. */
    fun reason(c: Context, p: CancelPlan, price: Double?, now: Long = System.currentTimeMillis()): String? {
        if (p.deadline != null && now >= p.deadline) return c.str(R.string.cp_why_time)
        if (price != null) {
            p.upPrice?.let { if (price >= it) return c.str(R.string.cp_why_up, money(price, p.currency)) }
            p.downPrice?.let { if (price <= it) return c.str(R.string.cp_why_down, money(price, p.currency)) }
        }
        return null
    }

    /** Una línea para la tarjeta de la orden: «⏱ Cancelación programada: en 2 h 05 min · si BTC > …». */
    fun cardText(c: Context, p: CancelPlan): String {
        val parts = buildList {
            p.deadline?.let {
                val m = ((it - System.currentTimeMillis() + 59_999) / 60_000).coerceAtLeast(0)
                add(c.str(R.string.cp_card_time, "%d h %02d min".format(m / 60, m % 60)))
            }
            p.upPrice?.let { add(c.str(R.string.cp_card_up, money(it, p.currency))) }
            p.downPrice?.let { add(c.str(R.string.cp_card_down, money(it, p.currency))) }
        }
        return c.str(R.string.cp_card, parts.joinToString(" · "))
    }

    fun money(v: Double, code: String): String {
        val nf = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 0; isGroupingUsed = true }
        return Currencies.format(nf.format(v), code)
    }

    /**
     * Revisión en segundo plano: cancela en Mostro las órdenes cuyo plan ya se cumple.
     * Solo se cancela una orden que sigue pendiente en los relays ([pending]): si alguien la ha tomado,
     * cancelar abriría una cancelación de la operación, y eso no se hace nunca solo.
     */
    suspend fun process(context: Context, pending: List<Order>) {
        val plans = all(context)
        if (plans.isEmpty()) return
        val prefs = Prefs(context)
        val now = System.currentTimeMillis()
        val live = pending.associateBy { it.id }

        var prices: Map<String, Double>? = null
        if (plans.any { it.usesPrice && it.orderId in live }) {
            try {
                NostrClient.fetchRates(prefs.relays, 4000)?.let { r ->
                    prices = r.prices
                    prefs.ratesCache = JSONObject().put("prices", JSONObject(r.prices as Map<*, *>))
                        .put("at", r.updatedAt).toString()
                }
            } catch (_: Exception) { }
        }

        val phrase = SeedStore.load(context) ?: return
        val keys by lazy { MostroApi.Keys(phrase) }
        for (p in plans) {
            val o = live[p.orderId]
            if (o == null) {
                if (now - p.created > FORGET_MS && (p.deadline == null || now > p.deadline)) remove(context, p.orderId)
                continue
            }
            val why = reason(context, p, prices?.get(p.currency)) ?: continue
            val index = prefs.myOrderIndex[p.orderId]
            if (index == null) { remove(context, p.orderId); notify(context, p, null, context.str(R.string.my_cancel_noindex)); continue }
            try {
                val node = MostroApi.node(prefs.relays, o.pubkey)
                MostroApi.cancel(prefs.relays, node, keys, index, o.id)
                remove(context, p.orderId)
                notify(context, p, why, null)
            } catch (e: MostroApi.MostroException) {
                // Mostro la rechaza (ya tomada, ya cancelada…): no se reintenta.
                remove(context, p.orderId)
                notify(context, p, why, MostroApi.reasonText(context, e.reason))
            } catch (_: Exception) {
                // Sin conexión o sin respuesta: se vuelve a intentar en la próxima revisión.
            }
        }
    }

    private fun notify(context: Context, p: CancelPlan, why: String?, error: String?) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        Checker.ensureChannel(context)
        val id = NOTIF_BASE + (p.orderId.hashCode() and 0xff)
        val pi = PendingIntent.getActivity(
            context, id,
            Intent(context, MyOrdersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (error == null) context.str(R.string.cp_done_text, why ?: "") else context.str(R.string.cp_fail_text, error)
        val n = NotificationCompat.Builder(context, Checker.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFF7931A.toInt())
            .setContentTitle(context.str(if (error == null) R.string.cp_done_title else R.string.cp_fail_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try { NotificationManagerCompat.from(context).notify(id, n) } catch (_: SecurityException) { }
        AlertSound.vibrate(context, Prefs(context).vibrationStrength)
    }
}

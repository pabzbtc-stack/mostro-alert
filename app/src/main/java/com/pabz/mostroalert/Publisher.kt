package com.pabz.mostroalert

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Orden preparada para publicar en Mostro. Con condición de precio solo se publica
 * cuando el precio de BTC (en [condCurrency]) está por debajo o por encima de [condPrice].
 */
data class PlannedOrder(
    val id: String = UUID.randomUUID().toString(),
    val node: String,
    val kind: String,           // "buy" = compras sats, "sell" = vendes sats
    val fiatCode: String,
    val fiatAmount: Long,
    val minAmount: Long? = null,
    val maxAmount: Long? = null,
    val methods: String,
    val premium: Int,
    val condOp: String = "",    // "", "below", "above"
    val condPrice: Double = 0.0,
    val condCurrency: String = "",
    /** Cierre programado tras publicarla: minutos (0 = sin plazo) y % de subida / bajada de BTC (0 = sin límite). */
    val cancelMin: Int = 0,
    val cancelUp: Int = 0,
    val cancelDown: Int = 0,
) {
    val hasCancel: Boolean get() = cancelMin > 0 || cancelUp > 0 || cancelDown > 0

    fun toJson(): JSONObject = JSONObject().put("id", id).put("node", node).put("kind", kind).put("f", fiatCode)
        .put("fa", fiatAmount).put("min", minAmount ?: JSONObject.NULL).put("max", maxAmount ?: JSONObject.NULL)
        .put("pm", methods).put("p", premium).put("op", condOp).put("cp", condPrice).put("cc", condCurrency)
        .put("cm", cancelMin).put("cu", cancelUp).put("cd", cancelDown)

    /** ¿Se cumple la condición de precio con estos precios? */
    fun conditionMet(prices: Map<String, Double>): Boolean? {
        if (condOp.isEmpty()) return true
        val p = prices[condCurrency] ?: return null
        return if (condOp == "below") p <= condPrice else p >= condPrice
    }

    companion object {
        fun fromJson(o: JSONObject) = PlannedOrder(
            o.getString("id"), o.getString("node"), o.getString("kind"), o.getString("f"), o.getLong("fa"),
            if (o.isNull("min")) null else o.getLong("min"), if (o.isNull("max")) null else o.getLong("max"),
            o.optString("pm"), o.optInt("p"), o.optString("op"), o.optDouble("cp", 0.0), o.optString("cc"),
            o.optInt("cm"), o.optInt("cu"), o.optInt("cd"),
        )
    }
}

/** Publica órdenes preparadas con las claves de las 12 palabras. */
object Publisher {
    sealed class Outcome {
        class Published(val orderId: String) : Outcome()
        /** El nodo pide una fianza: hay que pagar esta factura para que la orden se publique. */
        class Bond(val invoice: String, val amount: Long) : Outcome()
        class Failed(val reason: String) : Outcome()
    }

    private fun load(c: Context, key: String): List<PlannedOrder> = try {
        val arr = JSONArray(Prefs(c).raw(key) ?: "[]")
        (0 until arr.length()).map { PlannedOrder.fromJson(arr.getJSONObject(it)) }
    } catch (e: Exception) { emptyList() }

    private fun save(c: Context, key: String, v: List<PlannedOrder>) =
        Prefs(c).setRaw(key, JSONArray(v.map { it.toJson() }).toString())

    /** Órdenes en preparación (aún no enviadas). */
    fun draft(c: Context) = load(c, "po_draft")
    fun setDraft(c: Context, v: List<PlannedOrder>) = save(c, "po_draft", v)

    /** Órdenes programadas: esperan a que se cumpla su condición de precio (las revisa la búsqueda en segundo plano). */
    fun scheduled(c: Context) = load(c, "po_sched")
    fun setScheduled(c: Context, v: List<PlannedOrder>) = save(c, "po_sched", v)

    /** Siguiente índice libre de clave de operación (mayor que todo lo usado y que lo que conoce el nodo). */
    private suspend fun nextIndex(c: Context, relays: List<String>, node: MostroApi.Node, keys: MostroApi.Keys): Int {
        val prefs = Prefs(c)
        val fromNode = try { MostroApi.lastTradeIndex(relays, node, keys) } catch (e: Exception) { 0 }
        val local = prefs.raw("po_last_index")?.toIntOrNull() ?: 0
        return maxOf(fromNode, local, prefs.mostrakLastIndex) + 1
    }

    /** Publica una lista de órdenes, una detrás de otra, cada una con una clave nueva. */
    suspend fun publish(c: Context, orders: List<PlannedOrder>, onEach: (PlannedOrder, Outcome) -> Unit) {
        val prefs = Prefs(c)
        val phrase = SeedStore.load(c) ?: run { orders.forEach { onEach(it, Outcome.Failed("no_seed")) }; return }
        val keys = MostroApi.Keys(phrase)
        val relays = prefs.relays
        val nodes = HashMap<String, MostroApi.Node>()
        var index = -1
        // Para el cierre por precio se toma el precio de BTC del momento de publicar.
        var prices: Map<String, Double> = prefs.cachedPrices
        if (orders.any { it.cancelUp > 0 || it.cancelDown > 0 }) {
            try { NostrClient.fetchRates(relays, 4000)?.let { prices = it.prices } } catch (_: Exception) { }
        }
        for (o in orders) {
            val outcome = try {
                val node = nodes.getOrPut(o.node) { MostroApi.node(relays, o.node) }
                if (index < 0) index = nextIndex(c, relays, node, keys) else index++
                // Se reserva antes de enviar: aunque falle, ese índice no se vuelve a usar.
                prefs.setRaw("po_last_index", index.toString())
                val r = MostroApi.newOrder(
                    relays, node, keys, index,
                    MostroApi.NewOrder(o.kind, o.fiatCode, o.fiatAmount, o.minAmount, o.maxAmount, o.methods, o.premium),
                )
                when (r) {
                    is MostroApi.Created.Order -> {
                        prefs.mostrakMyOrders = prefs.mostrakMyOrders + r.id
                        prefs.myOrderIndex = prefs.myOrderIndex + (r.id to index)
                        if (o.hasCancel) {
                            val ref = prices[o.fiatCode] ?: 0.0
                            CancelPlans.put(c, CancelPlan(
                                r.id, o.node, o.fiatCode,
                                if (o.cancelMin > 0) System.currentTimeMillis() + o.cancelMin * 60_000L else null,
                                if (ref > 0) o.cancelUp else 0, if (ref > 0) o.cancelDown else 0, ref,
                                System.currentTimeMillis(),
                            ))
                        }
                        Outcome.Published(r.id)
                    }
                    is MostroApi.Created.BondRequired -> Outcome.Bond(r.invoice, r.amount)
                }
            } catch (e: MostroApi.MostroException) {
                Outcome.Failed(e.reason)
            } catch (e: Exception) {
                Outcome.Failed(e.message ?: "error")
            }
            onEach(o, outcome)
        }
    }
}

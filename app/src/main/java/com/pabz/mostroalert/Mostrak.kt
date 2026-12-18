package com.pabz.mostroalert

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Una operación de bitcoin registrada en el resumen.
 * Compra: fiatAmount pagado y sats recibidos. Venta: fiatAmount recibido y sats que salieron (con la comisión).
 */
data class Trade(
    val orderId: String,
    val node: String,
    val fiatCode: String,
    val fiatAmount: Double,
    val sats: Long,
    val at: Long,
    val manual: Boolean = false,
    val sell: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("id", orderId).put("node", node).put("f", fiatCode)
        .put("fa", fiatAmount).put("sats", sats).put("at", at).put("manual", manual).put("sell", sell)

    companion object {
        fun fromJson(o: JSONObject) = Trade(
            o.getString("id"), o.optString("node"), o.getString("f"), o.getDouble("fa"),
            o.getLong("sats"), o.optLong("at"), o.optBoolean("manual"), o.optBoolean("sell"),
        )
    }
}

/**
 * Busca en los relays los mensajes cifrados de tus operaciones en Mostro.
 * Las claves de cada operación salen de las 12 palabras (m/44'/1237'/38383'/0/i).
 * Lee los dos formatos: v2 (kind 14, NIP-44 directo) y v1 (kind 1059, gift wrap NIP-59).
 */
object Mostrak {
    private const val ACCOUNT_PATH = "m/44'/1237'/38383'/0"
    private const val BATCH = 50
    /** Siempre se revisan al menos estas claves: las operaciones antiguas pueden haber desaparecido de los relays. */
    private const val MIN_SCAN = 300
    /** Claves seguidas sin mensajes tras la última activa antes de parar. */
    private const val GAP = 50
    private const val MAX_INDEX = 3000

    class ScanResult(
        val newTrades: Int, val total: Int, val lastIndex: Int, val okRelays: Int,
        val scanned: Int, val messages: Int, val orders: Int, val buys: Int, val sells: Int,
    )

    /** Datos que vamos juntando de cada orden a partir de sus mensajes. */
    private class Acc(val id: String) {
        var node = ""
        var buyer: Boolean? = null
        var fiatCode: String? = null
        var fiatAmount = 0.0
        var amount = 0L
        var invoiceAmount = 0L
        var holdAmount = 0L
        var completed = false
        var at = 0L
        /** La publicaste tú (Mostro te confirmó la orden nueva). */
        var maker = false
        var status = ""
        /** Índice de la clave de operación (para cancelarla). */
        var index = 0
    }

    private class Key(val index: Int, val priv: ByteArray)

    suspend fun scan(context: Context, phrase: String): ScanResult {
        val prefs = Prefs(context)
        val account = Bip32.master(Bip39.seed(phrase)).derive(ACCOUNT_PATH)
        val relays = prefs.relays
        val accs = HashMap<String, Acc>()
        val convCache = HashMap<String, ByteArray>()
        fun conv(priv: ByteArray, pubHex: String): ByteArray =
            convCache.getOrPut(priv.hex() + pubHex) { Nip44.conversationKey(priv, pubHex.unhex()) }

        var lastActive = 0
        var okRelays = 0
        var messages = 0
        var start = 1
        val minScan = maxOf(MIN_SCAN, prefs.mostrakLastIndex + GAP)
        while (start <= MAX_INDEX && (start <= minScan || start <= lastActive + GAP + 1)) {
            val keys = HashMap<String, Key>()
            for (i in start until start + BATCH) {
                val k = account.child(i.toLong()).key
                keys[Secp256k1.xOnly(k).hex()] = Key(i, k)
            }
            val pubs = JSONArray(keys.keys.toList())
            val incoming = JSONObject().put("kinds", JSONArray().put(14).put(1059)).put("#p", pubs).put("limit", 2000)
            val outgoing = JSONObject().put("kinds", JSONArray().put(14)).put("authors", pubs).put("limit", 2000)
            val (events, ok) = NostrClient.query(relays, listOf(incoming, outgoing), 15000)
            okRelays = maxOf(okRelays, ok)
            for (ev in events) {
                val m = try { open(ev, keys, ::conv) } catch (e: Exception) { null } ?: continue
                messages++
                lastActive = maxOf(lastActive, m.index)
                absorb(accs, m)
            }
            start += BATCH
        }

        // Estado público de las órdenes (kind 38383): confirma las completadas y rellena huecos.
        if (accs.isNotEmpty()) {
            accs.keys.chunked(100).forEach { ids ->
                val f = JSONObject().put("kinds", JSONArray().put(38383)).put("#d", JSONArray(ids)).put("limit", 1000)
                NostrClient.query(relays, f).first.sortedBy { it.optLong("created_at") }.forEach { ev ->
                    val tags = tagMap(ev)
                    val a = accs[tags["d"] ?: return@forEach] ?: return@forEach
                    tags["s"]?.let { a.status = it }
                    if (tags["s"] == "success") { a.completed = true; if (a.at == 0L) a.at = ev.optLong("created_at") }
                    if (a.fiatCode == null) a.fiatCode = tags["f"]
                    if (a.fiatAmount <= 0) a.fiatAmount = tags["fa"]?.toDoubleOrNull() ?: 0.0
                    if (a.amount <= 0) a.amount = tags["amt"]?.toLongOrNull() ?: 0L
                    if (a.node.isEmpty()) a.node = ev.optString("pubkey")
                }
            }
        }

        // Órdenes que publicaste tú: «Mis operaciones» consulta luego su estado.
        val made = accs.values.filter { it.maker }
        if (made.isNotEmpty()) {
            prefs.mostrakMyOrders = prefs.mostrakMyOrders + made.map { it.id }
            prefs.myOrderIndex = prefs.myOrderIndex + made.filter { it.index > 0 }.associate { it.id to it.index }
        }

        val done = accs.values.filter { it.buyer != null && it.completed }
        val buys = done.filter { it.buyer == true }
        prefs.refreshFees(done.map { it.node }.filter { it.isNotEmpty() })
        val fees = prefs.nodeFees
        val found = done.mapNotNull { a ->
            val code = a.fiatCode ?: return@mapNotNull null
            if (a.fiatAmount <= 0) return@mapNotNull null
            val half = Math.round(a.amount * (fees[a.node] ?: 0.0) / 2)
            val sats = if (a.buyer == true) when {
                // Compra: lo que llegó a tu factura (importe menos tu mitad de la comisión)
                a.invoiceAmount > 0 -> a.invoiceAmount
                a.amount > 0 -> a.amount - half
                else -> return@mapNotNull null
            } else when {
                // Venta: lo que pagaste en la factura de retención (importe más tu mitad de la comisión)
                a.holdAmount > 0 -> a.holdAmount
                a.amount > 0 -> a.amount + half
                else -> return@mapNotNull null
            }
            Trade(a.id, a.node, code, a.fiatAmount, sats, a.at, sell = a.buyer == false)
        }

        val existing = prefs.mostrakTrades
        val known = existing.map { it.orderId }.toSet()
        val merged = existing.filter { t -> t.manual || found.none { it.orderId == t.orderId } } + found
        val deleted = prefs.mostrakDeleted
        prefs.mostrakTrades = merged.filter { it.orderId !in deleted }.sortedByDescending { it.at }
        // Las borradas antes de existir la papelera vuelven a aparecer en ella al encontrarlas.
        val trash = prefs.mostrakTrash
        val inTrash = trash.map { it.first.orderId }.toSet()
        val recovered = found.filter { it.orderId in deleted && it.orderId !in inTrash }
        if (recovered.isNotEmpty()) prefs.mostrakTrash = trash + recovered.map { it to "" }
        prefs.mostrakLastIndex = maxOf(prefs.mostrakLastIndex, lastActive)
        prefs.mostrakLastScan = System.currentTimeMillis()
        return ScanResult(
            found.count { it.orderId !in known }, prefs.mostrakTrades.size, lastActive, okRelays,
            start - 1, messages, accs.size, buys.size, done.size - buys.size,
        )
    }

    /** Tus órdenes publicadas que siguen pendientes (nadie las ha tomado). */
    suspend fun myPending(context: Context): Pair<List<Order>, Int> {
        val prefs = Prefs(context)
        val ids = prefs.mostrakMyOrders
        if (ids.isEmpty()) return emptyList<Order>() to prefs.relays.size
        val latest = HashMap<String, Order>()
        var ok = 0
        ids.toList().chunked(100).forEach { chunk ->
            val f = JSONObject().put("kinds", JSONArray().put(38383)).put("#d", JSONArray(chunk)).put("limit", 1000)
            val (events, n) = NostrClient.query(prefs.relays, f)
            ok = maxOf(ok, n)
            for (ev in events) {
                val o = Order.parse(ev) ?: continue
                val prev = latest[o.id]
                if (prev == null || o.createdAt > prev.createdAt) latest[o.id] = o
            }
        }
        val now = System.currentTimeMillis() / 1000
        // Las que ya no están pendientes o caducaron se olvidan.
        val alive = latest.values.filter { it.status == "pending" && (it.expiresAt ?: Long.MAX_VALUE) > now }
        if (ok > 0) {
            val gone = latest.values.filter { it !in alive }.map { it.id }.toSet()
            if (gone.isNotEmpty()) prefs.mostrakMyOrders = prefs.mostrakMyOrders - gone
        }
        return alive.sortedByDescending { it.createdAt } to ok
    }

    private class Msg(val index: Int, val fromMe: Boolean, val node: String, val at: Long, val body: JSONArray)

    private fun tagMap(ev: JSONObject): Map<String, String> {
        val out = HashMap<String, String>()
        val tags = ev.optJSONArray("tags") ?: return out
        for (i in 0 until tags.length()) {
            val t = tags.optJSONArray(i) ?: continue
            if (t.length() > 1) out.putIfAbsent(t.getString(0), t.getString(1))
        }
        return out
    }

    /** Descifra un evento y devuelve el array de contenido de Mostro. */
    private fun open(ev: JSONObject, keys: Map<String, Key>, conv: (ByteArray, String) -> ByteArray): Msg? {
        val tags = tagMap(ev)
        val author = ev.getString("pubkey")
        val at = ev.optLong("created_at")
        return when (ev.optInt("kind")) {
            14 -> {
                val mine = keys[author]
                if (mine != null) {
                    val node = tags["p"] ?: return null
                    Msg(mine.index, true, node, at, JSONArray(Nip44.decrypt(ev.getString("content"), conv(mine.priv, node))))
                } else {
                    val k = keys[tags["p"] ?: return null] ?: return null
                    Msg(k.index, false, author, at, JSONArray(Nip44.decrypt(ev.getString("content"), conv(k.priv, author))))
                }
            }
            1059 -> {
                val k = keys[tags["p"] ?: return null] ?: return null
                val seal = JSONObject(Nip44.decrypt(ev.getString("content"), conv(k.priv, author)))
                val node = seal.getString("pubkey")
                val rumor = JSONObject(Nip44.decrypt(seal.getString("content"), conv(k.priv, node)))
                Msg(k.index, false, node, rumor.optLong("created_at", at), JSONArray(rumor.getString("content")))
            }
            else -> null
        }
    }

    private fun absorb(accs: HashMap<String, Acc>, m: Msg) {
        val first = m.body.optJSONObject(0) ?: return
        val wrapper = first.keys().asSequence().firstOrNull() ?: return
        val msg = first.optJSONObject(wrapper) ?: return
        val action = msg.optString("action")
        val payload = msg.optJSONObject("payload")
        val order = payload?.optJSONObject("order")
            ?: payload?.optJSONArray("payment_request")?.optJSONObject(0)
        val id = msg.optString("id").ifEmpty { order?.optString("id").orEmpty() }
        if (id.isEmpty() || id == "null") return
        val a = accs.getOrPut(id) { Acc(id) }
        if (a.node.isEmpty()) a.node = m.node
        if (a.index == 0) a.index = m.index
        order?.let { o ->
            o.optString("fiat_code").takeIf { it.isNotEmpty() && it != "null" }?.let { a.fiatCode = it }
            o.optDouble("fiat_amount").takeIf { !it.isNaN() && it > 0 }?.let { a.fiatAmount = it }
            o.optLong("amount").takeIf { it > 0 }?.let { if (action != "add-invoice" && action != "pay-invoice") a.amount = it }
            if (action == "new-order") a.buyer = o.optString("kind") == "buy"
        }
        // Orden de rango: el importe elegido viaja en el payload al tomarla
        payload?.optDouble("amount")?.takeIf { !it.isNaN() && it > 0 && order == null && m.fromMe }
            ?.let { if (a.fiatAmount <= 0) a.fiatAmount = it }
        when (action) {
            "new-order" -> a.maker = true
            "take-sell" -> if (m.fromMe) a.buyer = true
            "take-buy" -> if (m.fromMe) a.buyer = false
            "add-invoice" -> if (!m.fromMe) {
                a.buyer = true
                order?.optLong("amount")?.takeIf { it > 0 }?.let { a.invoiceAmount = it }
            }
            "pay-invoice" -> if (!m.fromMe) {
                // La factura de retención ya incluye la mitad de la comisión del vendedor
                a.buyer = false
                order?.optLong("amount")?.takeIf { it > 0 }?.let { a.holdAmount = it }
            }
            "release" -> if (m.fromMe) { a.buyer = false; a.completed = true; a.at = maxOf(a.at, m.at) }
            "hold-invoice-payment-settled" -> if (!m.fromMe) { a.buyer = false; a.completed = true; a.at = maxOf(a.at, m.at) }
            "purchase-completed" -> { a.buyer = true; a.completed = true; a.at = maxOf(a.at, m.at) }
            "released" -> if (!m.fromMe) { a.buyer = true; a.completed = true; if (a.at == 0L) a.at = m.at }
        }
        if (a.at == 0L && a.completed) a.at = m.at
    }
}

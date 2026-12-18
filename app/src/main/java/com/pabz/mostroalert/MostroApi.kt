package com.pabz.mostroalert

import android.content.Context
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * Envío de mensajes a un nodo Mostro con las claves de tus 12 palabras, igual que la app de Mostro
 * en modo reputación: identidad = índice 0, clave de operación = índice i (m/44'/1237'/38383'/0/i).
 * Transporte v2 (kind 14, NIP-44 directo) o v1 (gift wrap) según el protocol_version del nodo.
 */
object MostroApi {
    private const val ACCOUNT_PATH = "m/44'/1237'/38383'/0"

    class Keys(phrase: String) {
        private val account = Bip32.master(Bip39.seed(phrase)).derive(ACCOUNT_PATH)
        val identity: ByteArray = account.child(0).key
        fun trade(i: Int): ByteArray = account.child(i.toLong()).key
    }

    class Node(val pubkey: String, val pow: Int, val version: Int)

    /** Respuesta de Mostro: acción, id de orden y el mensaje completo. */
    class Reply(val action: String, val id: String?, val msg: JSONObject, val tradeIndex: Long?)

    class MostroException(val reason: String) : Exception(reason)

    suspend fun node(relays: List<String>, pubkey: String): Node {
        val info = NostrClient.fetchNodeInfo(relays, pubkey)
        val pow = info?.tags?.get("pow")?.firstOrNull()?.toIntOrNull() ?: 0
        val ver = info?.tags?.get("protocol_version")?.firstOrNull()?.toIntOrNull() ?: 2
        return Node(pubkey, pow, ver)
    }

    private fun sha256(s: String): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

    private fun mostroSign(text: String, priv: ByteArray): String = Secp256k1.schnorrSign(sha256(text), priv).hex()

    /** Construye y firma el evento que lleva el mensaje. */
    private fun wrap(node: Node, trade: ByteArray, identity: ByteArray, wrapper: String, msg: Map<String, Any?>): Nostr.Event {
        val tradePub = Secp256k1.xOnly(trade).hex()
        val messageJson = Json.str(linkedMapOf(wrapper to msg))
        val tradeSig = mostroSign(messageJson, trade)
        return if (node.version != 1) {
            val proof = listOf(
                Secp256k1.xOnly(identity).hex(),
                mostroSign("mostro-transport-v2-identity:$tradePub:$messageJson", identity),
            )
            val tuple = "[" + messageJson + "," + Json.str(tradeSig) + "," + Json.str(proof) + "]"
            val content = Nip44.encrypt(tuple, Nip44.conversationKey(trade, node.pubkey.unhex()))
            Nostr.sign(trade, 14, listOf(listOf("p", node.pubkey)), content, difficulty = node.pow)
        } else {
            // v1: rumor (firmado con la clave de operación) → seal (identidad) → gift wrap (clave de un solo uso)
            val now = System.currentTimeMillis() / 1000
            val rumor = Nostr.sign(trade, 1, listOf(listOf("p", node.pubkey)), "[" + messageJson + "," + Json.str(tradeSig) + "]", now)
            val rumorEnc = Nip44.encrypt(rumor.json(), Nip44.conversationKey(identity, node.pubkey.unhex()))
            val rnd = java.security.SecureRandom()
            val seal = Nostr.sign(identity, 13, emptyList(), rumorEnc, now - rnd.nextInt(172800))
            val eph = ByteArray(32).also { rnd.nextBytes(it) }
            val sealEnc = Nip44.encrypt(seal.json(), Nip44.conversationKey(eph, node.pubkey.unhex()))
            Nostr.sign(eph, 1059, listOf(listOf("p", node.pubkey)), sealEnc, now - rnd.nextInt(172800), difficulty = node.pow)
        }
    }

    /**
     * Envía un mensaje y espera la respuesta de Mostro a esa clave de operación (hasta [waitMs]).
     * [accept] decide qué respuesta vale; una «cant-do» lanza MostroException con su motivo.
     */
    suspend fun request(
        relays: List<String>, node: Node, trade: ByteArray, identity: ByteArray,
        wrapper: String, msg: Map<String, Any?>, waitMs: Long = 25000, accept: (Reply) -> Boolean,
    ): Reply {
        val since = System.currentTimeMillis() / 1000 - 5
        val ev = wrap(node, trade, identity, wrapper, msg)
        val ok = NostrClient.publish(relays, ev.json(), ev.id)
        if (ok == 0) throw MostroException("no_relay")
        val tradePub = Secp256k1.xOnly(trade).hex()
        val conv = Nip44.conversationKey(trade, node.pubkey.unhex())
        val deadline = System.currentTimeMillis() + waitMs
        val seen = HashSet<String>()
        while (System.currentTimeMillis() < deadline) {
            delay(2000)
            val f = JSONObject().put("kinds", JSONArray().put(14).put(1059))
                .put("#p", JSONArray().put(tradePub)).put("since", since)
            val (events, _) = NostrClient.query(relays, f, 6000)
            for (e in events.sortedBy { it.optLong("created_at") }) {
                if (!seen.add(e.optString("id"))) continue
                val r = try { open(e, trade, conv, node.pubkey) } catch (_: Exception) { null } ?: continue
                if (r.action == "cant-do") {
                    val reason = r.msg.optJSONObject("payload")?.optString("cant_do").orEmpty().ifEmpty { "cant_do" }
                    throw MostroException(reason)
                }
                if (accept(r)) return r
            }
        }
        throw MostroException("timeout")
    }

    /** Descifra una respuesta del nodo dirigida a la clave de operación. */
    private fun open(e: JSONObject, trade: ByteArray, conv: ByteArray, nodePub: String): Reply? {
        val body: JSONArray = when (e.optInt("kind")) {
            14 -> {
                if (e.optString("pubkey") != nodePub) return null
                JSONArray(Nip44.decrypt(e.getString("content"), conv))
            }
            1059 -> {
                val seal = JSONObject(Nip44.decrypt(e.getString("content"), Nip44.conversationKey(trade, e.getString("pubkey").unhex())))
                if (seal.optString("pubkey") != nodePub) return null
                val rumor = JSONObject(Nip44.decrypt(seal.getString("content"), conv))
                JSONArray(rumor.getString("content"))
            }
            else -> return null
        }
        val first = body.optJSONObject(0) ?: return null
        val key = first.keys().asSequence().firstOrNull() ?: return null
        val m = first.optJSONObject(key) ?: return null
        val action = if (key == "cant-do") "cant-do" else m.optString("action")
        return Reply(action, m.optString("id").takeIf { it.isNotEmpty() && it != "null" }, m,
            if (m.isNull("trade_index")) null else m.optLong("trade_index"))
    }

    private fun message(version: Int, requestId: Long?, tradeIndex: Int?, id: String?, action: String, payload: Any?): Map<String, Any?> {
        val m = linkedMapOf<String, Any?>("version" to version, "request_id" to requestId, "trade_index" to tradeIndex)
        if (id != null) m["id"] = id
        m["action"] = action
        m["payload"] = payload
        return m
    }

    /** Último índice de operación que el nodo tiene registrado para tu identidad (0 si no hay ninguno). */
    suspend fun lastTradeIndex(relays: List<String>, node: Node, keys: Keys): Int = try {
        val r = request(relays, node, keys.trade(1), keys.identity, "restore",
            message(if (node.version == 1) 1 else 2, null, null, null, "last-trade-index", null)) { it.action == "last-trade-index" }
        (r.tradeIndex ?: 0L).toInt()
    } catch (e: MostroException) {
        if (e.reason == "not_found" || e.reason == "invalid_trade_index") 0 else throw e
    }

    /** Cancela una orden tuya pendiente con su clave de operación. */
    suspend fun cancel(relays: List<String>, node: Node, keys: Keys, index: Int, orderId: String) {
        request(relays, node, keys.trade(index), keys.identity, "order",
            message(if (node.version == 1) 1 else 2, null, index, orderId, "cancel", null)) {
            it.action == "canceled" || it.action == "cancel"
        }
    }

    /** Datos de una orden nueva. Importe fijo en fiat o rango (min–max); amount 0 = a precio de mercado. */
    class NewOrder(
        val kind: String, val fiatCode: String, val fiatAmount: Long, val minAmount: Long?, val maxAmount: Long?,
        val paymentMethod: String, val premium: Int, val amount: Long = 0,
    )

    sealed class Created {
        class Order(val id: String) : Created()
        class BondRequired(val invoice: String, val amount: Long) : Created()
    }

    /** Publica una orden con la clave de operación [index]: devuelve su id, o la factura de fianza si el nodo la pide. */
    suspend fun newOrder(relays: List<String>, node: Node, keys: Keys, index: Int, o: NewOrder): Created {
        val order = linkedMapOf<String, Any?>(
            "kind" to o.kind, "status" to "pending", "amount" to o.amount, "fiat_code" to o.fiatCode,
            "min_amount" to o.minAmount, "max_amount" to o.maxAmount,
            "fiat_amount" to if (o.minAmount != null) 0L else o.fiatAmount,
            "payment_method" to o.paymentMethod, "premium" to o.premium,
            "created_at" to 0, "expires_at" to null,
        )
        val requestId = (System.nanoTime() and 0x7fffffffL)
        val r = request(relays, node, keys.trade(index), keys.identity, "order",
            message(if (node.version == 1) 1 else 2, requestId, index, null, "new-order", linkedMapOf("order" to order)),
            waitMs = 30000) { (it.action == "new-order" && it.id != null) || it.action == "pay-bond-invoice" }
        if (r.action == "pay-bond-invoice") {
            val pr = r.msg.optJSONObject("payload")?.optJSONArray("payment_request")
            val inv = pr?.optString(1).orEmpty()
            if (inv.isEmpty() || inv == "null") throw MostroException("bond_without_invoice")
            return Created.BondRequired(inv, pr?.optLong(2) ?: 0L)
        }
        return Created.Order(r.id!!)
    }

    /** Texto para el usuario a partir del motivo de error de Mostro. */
    fun reasonText(c: Context, reason: String): String = when (reason) {
        "no_relay" -> c.str(R.string.mk_scan_no_relay)
        "timeout" -> c.str(R.string.po_err_timeout)
        "invalid_trade_index" -> c.str(R.string.po_err_index)
        "out_of_range_sats_amount", "out_of_range_fiat_amount" -> c.str(R.string.po_err_range)
        "invalid_fiat_currency" -> c.str(R.string.po_err_currency)
        "not_allowed_by_status", "is_not_your_order" -> c.str(R.string.po_err_status)
        else -> c.str(R.string.po_err_other, reason)
    }
}

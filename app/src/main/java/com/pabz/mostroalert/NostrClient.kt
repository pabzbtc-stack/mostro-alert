package com.pabz.mostroalert

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

object NostrClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    /** Información pública del relay (NIP-11): nombre, descripción, software, NIPs, límites… */
    fun relayInfo(url: String): JSONObject? = try {
        val httpUrl = url.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://")
        val req = okhttp3.Request.Builder().url(httpUrl).header("Accept", "application/nostr+json").build()
        http.newCall(req).execute().use { r -> if (r.isSuccessful) JSONObject(r.body?.string() ?: "") else null }
    } catch (_: Exception) { null }

    private val ordersFilter: JSONObject
        get() = JSONObject()
            .put("kinds", JSONArray().put(38383))
            .put("#s", JSONArray().put("pending"))
            .put("#y", JSONArray().put("mostro"))
            .put("limit", 2000)

    class Result(val orders: List<Order>, val okRelays: Int)

    /** Descarga las órdenes pendientes de todos los relays y quita duplicados. */
    suspend fun fetchPending(relays: List<String>, timeoutMs: Long = 8000): Result = coroutineScope {
        val perRelay = relays.map { url -> async { fetchRelay(url, ordersFilter, timeoutMs) } }.awaitAll()
        val latest = HashMap<String, Order>()
        for (events in perRelay.filterNotNull()) {
            for (ev in events) {
                val o = Order.parse(ev) ?: continue
                val prev = latest[o.key]
                if (prev == null || o.createdAt > prev.createdAt) latest[o.key] = o
            }
        }
        val now = System.currentTimeMillis() / 1000
        val pending = latest.values.filter { it.status == "pending" && (it.expiresAt ?: Long.MAX_VALUE) > now }
        Result(pending, perRelay.count { it != null })
    }

    /** Número de órdenes que devuelve un relay, o null si no responde. */
    suspend fun ping(url: String): Int? = fetchRelay(url, ordersFilter, 8000)?.size

    /**
     * Nombre de cada nodo (tag "y") a partir de sus órdenes recientes, en cualquier estado.
     * Sirve para reconocer los nodos de confianza aunque ahora no tengan órdenes pendientes.
     */
    /** Devuelve pubkey -> nombre. */
    suspend fun fetchNodeNames(relays: List<String>, pubkeys: Collection<String>, timeoutMs: Long = 8000): Map<String, String> =
        coroutineScope {
            val filter = JSONObject()
                .put("kinds", JSONArray().put(38383))
                .put("authors", JSONArray(pubkeys.toList()))
                .put("limit", 500)
            val names = HashMap<String, String>()
            relays.map { url -> async { fetchRelay(url, filter, timeoutMs) } }.awaitAll()
                .filterNotNull().flatten()
                .sortedBy { it.optLong("created_at") }
                .forEach { ev -> Order.parse(ev)?.let { o -> names[o.pubkey] = o.node } }
            names
        }

    /** Comisión de cada nodo (tag "fee" de su evento de info, kind 38385), p. ej. 0.006 = 0,6 %. */
    suspend fun fetchNodeFees(relays: List<String>, pubkeys: Collection<String>, timeoutMs: Long = 8000): Map<String, Double> =
        coroutineScope {
            if (pubkeys.isEmpty()) return@coroutineScope emptyMap()
            val filter = JSONObject()
                .put("kinds", JSONArray().put(38385))
                .put("authors", JSONArray(pubkeys.toList()))
                .put("limit", pubkeys.size * 3)
            val fees = HashMap<String, Pair<Long, Double>>()
            relays.map { url -> async { fetchRelay(url, filter, timeoutMs) } }.awaitAll()
                .filterNotNull().flatten().forEach { ev ->
                    val tags = ev.optJSONArray("tags") ?: return@forEach
                    for (i in 0 until tags.length()) {
                        val t = tags.optJSONArray(i) ?: continue
                        if (t.length() > 1 && t.getString(0) == "fee") {
                            val fee = t.getString(1).toDoubleOrNull() ?: continue
                            val at = ev.optLong("created_at")
                            val pk = ev.getString("pubkey")
                            if ((fees[pk]?.first ?: -1) < at) fees[pk] = at to fee
                        }
                    }
                }
            fees.mapValues { it.value.second }
        }

    /** Información pública de un nodo: evento de info (kind 38385) y perfil (kind 0). */
    class NodeInfo(val tags: Map<String, List<String>>, val profile: JSONObject?)

    suspend fun fetchNodeInfo(relays: List<String>, pubkey: String, timeoutMs: Long = 8000): NodeInfo? =
        coroutineScope {
            fun filter(kind: Int) = JSONObject()
                .put("kinds", JSONArray().put(kind))
                .put("authors", JSONArray().put(pubkey))
                .put("limit", 1)
            val info = relays.map { url -> async { fetchRelay(url, filter(38385), timeoutMs) } }
            val prof = relays.map { url -> async { fetchRelay(url, filter(0), timeoutMs) } }
            val infoEv = info.awaitAll().filterNotNull().flatten().maxByOrNull { it.optLong("created_at") }
            val profEv = prof.awaitAll().filterNotNull().flatten().maxByOrNull { it.optLong("created_at") }
            if (infoEv == null && profEv == null) return@coroutineScope null
            val tags = HashMap<String, List<String>>()
            infoEv?.optJSONArray("tags")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val t = arr.optJSONArray(i) ?: continue
                    if (t.length() > 0) tags[t.getString(0)] = (1 until t.length()).map { t.getString(it) }
                }
            }
            val profile = try { profEv?.getString("content")?.let { JSONObject(it) } } catch (e: Exception) { null }
            NodeInfo(tags, profile)
        }

    /** Pubkey del nodo oficial de Mostro (sus tasas de cambio son las que usa la app Mostro). */
    const val MOSTRO_OFFICIAL = "82fa8cb978b43c79b2156585bac2c011176a21d2aead6d9f7c575c005be88390"

    class Rates(val prices: Map<String, Double>, val updatedAt: Long)

    /**
     * Precio de 1 BTC en cada moneda. Los nodos Mostro publican sus tasas en Nostr
     * (kind 30078, d = "mostro-rates", contenido {"BTC": {"USD": 50000.0, ...}}).
     * Se usa la del nodo oficial y, si no aparece, la más reciente de cualquier nodo.
     */
    suspend fun fetchRates(relays: List<String>, timeoutMs: Long = 8000): Rates? = coroutineScope {
        fun filter(official: Boolean) = JSONObject()
            .put("kinds", JSONArray().put(30078))
            .put("#d", JSONArray().put("mostro-rates"))
            .put("limit", if (official) 1 else 5)
            .also { if (official) it.put("authors", JSONArray().put(MOSTRO_OFFICIAL)) }

        suspend fun query(official: Boolean): Rates? {
            val events = relays.map { url -> async { fetchRelay(url, filter(official), timeoutMs) } }
                .awaitAll().filterNotNull().flatten()
            val ev = events.maxByOrNull { it.optLong("created_at") } ?: return null
            return try {
                val btc = JSONObject(ev.getString("content")).getJSONObject("BTC")
                val prices = btc.keys().asSequence().filter { it != "BTC" }
                    .associateWith { btc.getDouble(it) }.filterValues { it > 0 }
                if (prices.isEmpty()) null else Rates(prices, ev.optLong("created_at"))
            } catch (e: Exception) { null }
        }
        query(official = true) ?: query(official = false)
    }

    /** Consulta un filtro en todos los relays; devuelve los eventos sin duplicados y cuántos relays respondieron. */
    suspend fun query(relays: List<String>, filter: JSONObject, timeoutMs: Long = 10000): Pair<List<JSONObject>, Int> =
        query(relays, listOf(filter), timeoutMs)

    /** Igual, con varios filtros en la misma consulta (REQ con varios filtros). */
    suspend fun query(relays: List<String>, filters: List<JSONObject>, timeoutMs: Long = 10000): Pair<List<JSONObject>, Int> =
        coroutineScope {
            val per = relays.map { url -> async { fetchRelay(url, filters, timeoutMs) } }.awaitAll()
            val byId = LinkedHashMap<String, JSONObject>()
            per.filterNotNull().flatten().forEach { ev -> byId.putIfAbsent(ev.optString("id"), ev) }
            byId.values.toList() to per.count { it != null }
        }

    /** Publica un evento en todos los relays; devuelve cuántos lo aceptaron. */
    suspend fun publish(relays: List<String>, eventJson: String, eventId: String, timeoutMs: Long = 10000): Int =
        coroutineScope {
            relays.map { url -> async { publishOne(url, eventJson, eventId, timeoutMs) } }.awaitAll().count { it }
        }

    private suspend fun publishOne(url: String, eventJson: String, eventId: String, timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send("[\"EVENT\",$eventJson]")
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        try {
                            val msg = JSONArray(text)
                            if (msg.getString(0) == "OK" && msg.getString(1) == eventId) {
                                webSocket.close(1000, null)
                                if (cont.isActive) cont.resume(msg.optBoolean(2))
                            }
                        } catch (_: Exception) { }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (cont.isActive) cont.resume(false)
                    }
                })
                cont.invokeOnCancellation { ws.cancel() }
            }
        } ?: false

    /** Devuelve los eventos de un relay, o null si no respondió. */
    private suspend fun fetchRelay(url: String, filter: JSONObject, timeoutMs: Long): List<JSONObject>? =
        fetchRelay(url, listOf(filter), timeoutMs)

    private suspend fun fetchRelay(url: String, filters: List<JSONObject>, timeoutMs: Long): List<JSONObject>? {
        val events = ArrayList<JSONObject>()
        val ok = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val req = JSONArray().put("REQ").put("mostroalert")
                        filters.forEach { req.put(it) }
                        webSocket.send(req.toString())
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        try {
                            val msg = JSONArray(text)
                            when (msg.getString(0)) {
                                "EVENT" -> synchronized(events) { events.add(msg.getJSONObject(2)) }
                                "EOSE", "CLOSED" -> {
                                    webSocket.close(1000, null)
                                    if (cont.isActive) cont.resume(true)
                                }
                            }
                        } catch (_: Exception) { }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (cont.isActive) cont.resume(false)
                    }
                })
                cont.invokeOnCancellation { ws.cancel() }
            }
        }
        return synchronized(events) {
            // Si se agotó el tiempo pero llegaron eventos, los usamos igualmente.
            if (ok == true || events.isNotEmpty()) ArrayList(events) else null
        }
    }
}

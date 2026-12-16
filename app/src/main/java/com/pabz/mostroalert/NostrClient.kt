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

    private val filter: JSONObject
        get() = JSONObject()
            .put("kinds", JSONArray().put(38383))
            .put("#s", JSONArray().put("pending"))
            .put("#y", JSONArray().put("mostro"))
            .put("limit", 2000)

    class Result(val orders: List<Order>, val okRelays: Int)

    /** Descarga las órdenes pendientes de todos los relays y quita duplicados. */
    suspend fun fetchPending(relays: List<String>, timeoutMs: Long = 8000): Result = coroutineScope {
        val perRelay = relays.map { url -> async { fetchRelay(url, timeoutMs) } }.awaitAll()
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
    suspend fun ping(url: String): Int? = fetchRelay(url, 8000)?.size

    /** Devuelve los eventos de un relay, o null si no respondió. */
    private suspend fun fetchRelay(url: String, timeoutMs: Long): List<JSONObject>? {
        val events = ArrayList<JSONObject>()
        val ok = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(JSONArray().put("REQ").put("mostroalert").put(filter).toString())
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

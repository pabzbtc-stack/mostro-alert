package com.pabz.mostroalert

import org.json.JSONObject

/** Una orden de Mostro (evento Nostr kind 38383, NIP-69). */
data class Order(
    val id: String,
    val pubkey: String,
    val type: String,          // "buy" = el creador compra BTC, "sell" = vende BTC
    val currency: String,
    val faMin: Double,
    val faMax: Double,
    val premium: Double,
    val methods: List<String>,
    val node: String,
    val source: String?,
    val status: String,
    val expiresAt: Long?,
    val createdAt: Long,
    val sats: Long = 0,
    val layer: String = "",
    val network: String = "",
    val bond: String? = null,
    val makerName: String? = null,
    val ratingScore: Double? = null,
    val ratingReviews: Int? = null,
    val ratingDays: Int? = null,
) {
    val key: String get() = "$pubkey:$id"

    /** Importe con separador de miles según el idioma (1.000 en español, 1,000 en inglés). */
    val amountText: String
        get() = if (faMin == faMax) fmtAmount(faMin) else "${fmtAmount(faMin)}–${fmtAmount(faMax)}"

    /** Importe con su moneda; las órdenes en BTC van en satoshis ("sats"). */
    val amountWithCurrency: String
        get() = if (currency == "BTC") "$amountText sats" else "$amountText $currency"

    val premiumText: String
        get() = (if (premium > 0) "+" else "") + fmt(premium) + "%"

    /** Enlace para abrir la orden en la app de Mostro (mostro:<id>?relays=...&mostro=<pubkey>). */
    fun mostroLink(fallbackRelays: List<String>): String =
        source?.takeIf { it.startsWith("mostro:") }
            ?: "mostro:$id?relays=${fallbackRelays.joinToString(",")}&mostro=$pubkey"

    fun ratingText(c: android.content.Context): String =
        if (ratingScore == null) c.str(R.string.no_ratings) else buildList {
            add("%.1f/5".format(ratingScore))
            ratingReviews?.let { add(c.str(R.string.n_reviews, it)) }
            ratingDays?.let { add(c.str(R.string.n_days, it)) }
        }.joinToString(" · ")

    /** Lo que puede hacer el usuario con esta orden. */
    fun actionText(c: android.content.Context): String =
        c.str(if (type == "sell") R.string.buy_btc else R.string.sell_btc)

    companion object {
        private fun fmtAmount(d: Double): String {
            val nf = java.text.NumberFormat.getNumberInstance()
            nf.isGroupingUsed = true
            nf.maximumFractionDigits = if (d == Math.floor(d)) 0 else 2
            nf.minimumFractionDigits = nf.maximumFractionDigits
            return nf.format(d)
        }

        private fun fmt(d: Double): String =
            if (d == Math.floor(d)) d.toLong().toString() else "%.2f".format(d)

        /** El tag rating de Mostro es un JSON: ["rating",{"total_rating":4.9,"total_reviews":12,"days":30}] */
        private fun Order.withRating(raw: String?): Order {
            if (raw.isNullOrBlank()) return this
            return try {
                val t = raw.trim()
                val obj = if (t.startsWith("[")) org.json.JSONArray(t).getJSONObject(1) else JSONObject(t)
                copy(
                    ratingScore = obj.optDouble("total_rating").takeIf { !it.isNaN() },
                    ratingReviews = obj.optInt("total_reviews", -1).takeIf { it >= 0 },
                    ratingDays = obj.optInt("days", -1).takeIf { it >= 0 },
                )
            } catch (e: Exception) { this }
        }

        fun parse(ev: JSONObject): Order? = try {
            val tags = HashMap<String, List<String>>()
            val arr = ev.getJSONArray("tags")
            for (i in 0 until arr.length()) {
                val t = arr.getJSONArray(i)
                if (t.length() == 0) continue
                tags[t.getString(0)] = (1 until t.length()).map { t.getString(it) }
            }
            if (tags["z"]?.firstOrNull() != "order") null else {
                val fa = tags["fa"].orEmpty().mapNotNull { it.trim().toDoubleOrNull() }
                val methods = tags["pm"].orEmpty()
                    .flatMap { it.split(",") }.map { it.trim() }.filter { it.isNotEmpty() }
                val y = tags["y"].orEmpty()
                val pubkey = ev.getString("pubkey")
                Order(
                    id = tags["d"]!!.first(),
                    pubkey = pubkey,
                    type = tags["k"]?.firstOrNull() ?: "",
                    currency = (tags["f"]?.firstOrNull() ?: "").uppercase(),
                    faMin = fa.minOrNull() ?: 0.0,
                    faMax = fa.maxOrNull() ?: 0.0,
                    premium = tags["premium"]?.firstOrNull()?.toDoubleOrNull() ?: 0.0,
                    methods = methods,
                    node = y.getOrNull(1)?.takeIf { it.isNotBlank() } ?: pubkey.take(8),
                    source = tags["source"]?.firstOrNull(),
                    status = tags["s"]?.firstOrNull() ?: "",
                    expiresAt = tags["expires_at"]?.firstOrNull()?.toLongOrNull(),
                    createdAt = ev.optLong("created_at"),
                    sats = tags["amt"]?.firstOrNull()?.toLongOrNull() ?: 0,
                    layer = tags["layer"]?.firstOrNull() ?: "",
                    network = tags["network"]?.firstOrNull() ?: "",
                    bond = tags["bond"]?.firstOrNull(),
                    makerName = tags["name"]?.firstOrNull(),
                ).withRating(tags["rating"]?.firstOrNull())
            }
        } catch (e: Exception) {
            null
        }
    }
}

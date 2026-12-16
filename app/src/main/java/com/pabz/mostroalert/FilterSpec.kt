package com.pabz.mostroalert

import org.json.JSONObject
import java.util.UUID

/**
 * Parámetros de búsqueda tal como los elige el usuario.
 * Las listas se guardan separadas por "|" (los nombres de nodo pueden llevar comas).
 */
data class FilterSpec(
    val type: String = "",          // "", "sell" (venden BTC) o "buy" (compran BTC)
    val currencies: String = "",
    val minPremium: String = "",
    val maxPremium: String = "",
    val minAmount: String = "",
    val maxAmount: String = "",
    val methods: String = "",       // métodos habituales (ver PaymentMethods)
    val methodsOther: String = "",  // otros métodos, texto exacto
    val nodes: String = "",
) {
    fun toFilters() = Filters(
        type = type,
        currencies = split(currencies).map { it.uppercase() }.toSet(),
        minPremium = minPremium.num(),
        maxPremium = maxPremium.num(),
        minAmount = minAmount.num(),
        maxAmount = maxAmount.num(),
        methods = PaymentMethods.keywords(split(methods)),
        methodsExact = split(methodsOther).map { it.lowercase() }.toSet(),
        nodes = split(nodes).map { it.lowercase() }.toSet(),
    )

    /** Resumen corto para la lista de alarmas. */
    fun summary(): String {
        val parts = mutableListOf<String>()
        parts += when (type) { "sell" -> "Comprar BTC"; "buy" -> "Vender BTC"; else -> "Compra y venta" }
        parts += split(currencies).joinToString(", ").ifEmpty { "todas las monedas" }
        if (minAmount.isNotBlank() || maxAmount.isNotBlank()) {
            parts += "importe ${minAmount.ifBlank { "0" }}–${maxAmount.ifBlank { "∞" }}"
        }
        if (minPremium.isNotBlank() || maxPremium.isNotBlank()) {
            parts += "prima ${minPremium.ifBlank { "−∞" }}% a ${maxPremium.ifBlank { "∞" }}%"
        }
        val pm = split(methods) + split(methodsOther)
        if (pm.isNotEmpty()) parts += pm.joinToString(", ")
        val n = split(nodes)
        if (n.isNotEmpty()) parts += "nodos: " + n.joinToString(", ")
        return parts.joinToString(" · ")
    }

    fun toJson(): JSONObject = JSONObject()
        .put("type", type).put("currencies", currencies)
        .put("minPremium", minPremium).put("maxPremium", maxPremium)
        .put("minAmount", minAmount).put("maxAmount", maxAmount)
        .put("methods", methods).put("methodsOther", methodsOther).put("nodes", nodes)

    companion object {
        fun split(s: String) = s.split("|").map { it.trim() }.filter { it.isNotEmpty() }

        private fun String.num(): Double? = trim().replace(",", ".").toDoubleOrNull()

        fun fromJson(o: JSONObject?) = if (o == null) FilterSpec() else FilterSpec(
            type = o.optString("type"), currencies = o.optString("currencies"),
            minPremium = o.optString("minPremium"), maxPremium = o.optString("maxPremium"),
            minAmount = o.optString("minAmount"), maxAmount = o.optString("maxAmount"),
            methods = o.optString("methods"), methodsOther = o.optString("methodsOther"),
            nodes = o.optString("nodes"),
        )
    }
}

/** Una alarma: un nombre, sus propios parámetros y si está activa. */
data class Alarm(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Nueva alarma",
    val enabled: Boolean = true,
    val spec: FilterSpec = FilterSpec(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("enabled", enabled).put("spec", spec.toJson())

    companion object {
        fun fromJson(o: JSONObject) = Alarm(
            id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
            name = o.optString("name", "Alarma"),
            enabled = o.optBoolean("enabled", true),
            spec = FilterSpec.fromJson(o.optJSONObject("spec")),
        )
    }
}

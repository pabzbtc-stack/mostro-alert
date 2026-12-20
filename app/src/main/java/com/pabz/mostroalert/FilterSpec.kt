package com.pabz.mostroalert

import org.json.JSONObject
import java.util.UUID

/**
 * Parámetros de búsqueda tal como los elige el usuario.
 * Las listas se guardan separadas por "|" (los nombres de nodo pueden llevar comas).
 */
data class FilterSpec(
    val type: String = "sell",      // "", "sell" (venden BTC) o "buy" (compran BTC); por defecto, Comprar BTC
    val currencies: String = "",
    val minPremium: String = "",    // antiguo filtro por prima: ya no se muestra ni se aplica
    val maxPremium: String = "",
    val minGain: String = "-1",     // % de beneficio mínimo para quien toma la orden (el de la esquina de cada tarjeta)
    val maxGain: String = "",
    val minAmount: String = "",
    val maxAmount: String = "",
    val methods: String = "",       // métodos habituales (ver PaymentMethods); ALL = todos; vacío = ninguno (por defecto)
    val methodsOther: String = "",  // otros métodos, texto exacto
    val nodes: String = TRUSTED,    // pubkeys separadas por "|"; ALL = todos; TRUSTED = todos los de confianza; vacío = ninguno
) {
    val methodsAll get() = methods == ALL
    val nodesAll get() = nodes == ALL
    val nodesTrusted get() = nodes == TRUSTED

    /** [trusted]: pubkeys de confianza actuales (para la opción "todos los de confianza"). */
    fun toFilters(trusted: Set<String>) = Filters(
        type = type,
        currencies = split(currencies).map { it.uppercase() }.toSet(),
        minGain = minGain.num(),
        maxGain = maxGain.num(),
        minAmount = minAmount.num(),
        maxAmount = maxAmount.num(),
        methods = if (methodsAll) emptyList() else PaymentMethods.keywords(split(methods)),
        methodsExact = if (methodsAll) emptySet() else split(methodsOther).map { it.lowercase() }.toSet(),
        nodes = when { nodesAll -> emptySet(); nodesTrusted -> trusted; else -> split(nodes).toSet() },
        methodsAll = methodsAll,
        nodesAll = nodesAll,
    )

    /** Resumen corto para la lista de alarmas. */
    fun summary(c: android.content.Context): String {
        val parts = mutableListOf<String>()
        parts += c.str(when (type) { "sell" -> R.string.buy_btc; "buy" -> R.string.sell_btc; "none" -> R.string.no_types; else -> R.string.s_all_types })
        parts += split(currencies).joinToString(", ").ifEmpty { c.str(R.string.s_all_currencies) }
        if (minAmount.isNotBlank() || maxAmount.isNotBlank()) {
            parts += c.str(R.string.s_amount, minAmount.ifBlank { "0" }, maxAmount.ifBlank { "∞" })
        }
        if (minGain.isNotBlank() || maxGain.isNotBlank()) {
            parts += c.str(R.string.s_gain, minGain.ifBlank { "−∞" }, maxGain.ifBlank { "∞" })
        }
        if (!methodsAll) {
            val pm = split(methods).map { PaymentMethods.label(c, it) } + split(methodsOther)
            parts += if (pm.isEmpty()) c.str(R.string.s_no_methods) else pm.joinToString(", ")
        }
        if (nodesTrusted) parts += c.str(R.string.all_trusted_nodes)
        else if (!nodesAll) {
            val p = Prefs(c)
            val n = split(nodes).map { p.nodeName(it) }
            parts += if (n.isEmpty()) c.str(R.string.s_no_nodes) else c.str(R.string.s_nodes, n.joinToString(", "))
        }
        return parts.joinToString(" · ")
    }

    fun toJson(): JSONObject = JSONObject().put("v", 3)
        .put("type", type).put("currencies", currencies)
        .put("minPremium", minPremium).put("maxPremium", maxPremium)
        .put("minGain", minGain).put("maxGain", maxGain)
        .put("minAmount", minAmount).put("maxAmount", maxAmount)
        .put("methods", methods).put("methodsOther", methodsOther).put("nodes", nodes)

    companion object {
        /** Valor especial: todas las opciones (incluidas las que aparezcan más adelante). */
        const val ALL = "*"
        /** Valor especial: todos los nodos de confianza (se actualiza con la lista de mostro.community). */
        const val TRUSTED = "trusted"

        fun split(s: String) = if (s == ALL || s == TRUSTED) emptyList() else s.split("|").map { it.trim() }.filter { it.isNotEmpty() }

        private fun String.num(): Double? = trim().replace(",", ".").toDoubleOrNull()

        fun fromJson(o: JSONObject?): FilterSpec {
            if (o == null) return FilterSpec()
            // Antes de la versión 2, una lista vacía significaba "todos".
            val old = o.optInt("v", 1) < 2
            val methods = o.optString("methods")
            val methodsOther = o.optString("methodsOther")
            val nodes = o.optString("nodes")
            val methodsAll = old && methods.isEmpty() && methodsOther.isEmpty()
            return FilterSpec(
                type = o.optString("type"), currencies = o.optString("currencies"),
                minPremium = o.optString("minPremium"), maxPremium = o.optString("maxPremium"),
                // Desde la versión 3 el beneficio mínimo viene preseleccionado en −1 % y ya no hay máximo.
                minGain = if (o.optInt("v", 1) < 3) "-1" else o.optString("minGain"), maxGain = "",
                minAmount = o.optString("minAmount"), maxAmount = o.optString("maxAmount"),
                methods = if (methodsAll) ALL else methods,
                methodsOther = if (methodsAll) "" else methodsOther,
                nodes = if (old && nodes.isEmpty()) ALL else nodes,
            )
        }
    }
}

/** Una alarma: un nombre, sus propios parámetros y si está activa. */
data class Alarm(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Nueva alarma",
    val enabled: Boolean = true,
    val spec: FilterSpec = FilterSpec(),
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    val notify: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("enabled", enabled).put("spec", spec.toJson())
        .put("sound", sound).put("vibrate", vibrate).put("notify", notify)

    companion object {
        fun fromJson(o: JSONObject) = Alarm(
            id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
            name = o.optString("name", "Alarma"),
            enabled = o.optBoolean("enabled", true),
            spec = FilterSpec.fromJson(o.optJSONObject("spec")),
            sound = o.optBoolean("sound", true),
            vibrate = o.optBoolean("vibrate", true),
            notify = o.optBoolean("notify", true),
        )
    }
}

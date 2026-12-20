package com.pabz.mostroalert

/** Parámetros de alerta. Un campo vacío significa "sin filtro". */
data class Filters(
    val type: String = "",                  // "", "buy" o "sell" (tipo de la orden publicada)
    val currencies: Set<String> = emptySet(),
    val minPremium: Double? = null,
    val maxPremium: Double? = null,
    val minGain: Double? = null,            // % de beneficio para quien toma la orden
    val maxGain: Double? = null,
    val minAmount: Double? = null,
    val maxAmount: Double? = null,
    val methods: List<String> = emptyList(),    // palabras clave de los métodos habituales elegidos
    val methodsExact: Set<String> = emptySet(), // otros métodos elegidos, texto exacto en minúsculas
    val nodes: Set<String> = emptySet(),     // pubkeys de los nodos elegidos
    val methodsAll: Boolean = true,          // true = cualquier método; false + listas vacías = ninguno
    val nodesAll: Boolean = true,            // true = cualquier nodo; false + lista vacía = ninguno
) {
    val usesGain get() = minGain != null || maxGain != null

    /** [gain]: % de beneficio de la orden para quien la toma (ver OrderViews.score). */
    fun matches(o: Order, gain: (Order) -> Double? = { null }): Boolean {
        if (type.isNotEmpty() && o.type != type) return false
        if (currencies.isNotEmpty() && o.currency !in currencies) return false
        if (minPremium != null && o.premium < minPremium) return false
        if (maxPremium != null && o.premium > maxPremium) return false
        if (usesGain) {
            val g = gain(o) ?: return false
            if (minGain != null && g < minGain) return false
            if (maxGain != null && g > maxGain) return false
        }
        // El rango de la orden debe solaparse con el rango buscado.
        if (minAmount != null && o.faMax < minAmount) return false
        if (maxAmount != null && o.faMin > maxAmount) return false
        if (!methodsAll) {
            val pm = o.methods.map { it.lowercase() }
            val byKeyword = methods.any { k -> pm.any { it.contains(k) } }
            val byExact = pm.any { it in methodsExact }
            if (!byKeyword && !byExact) return false
        }
        if (!nodesAll && o.pubkey !in nodes) return false
        return true
    }

    companion object {
        fun list(text: String): List<String> =
            text.split(",", "\n").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }
}

package com.pabz.mostroalert

/**
 * Métodos de pago habituales. Los creadores de órdenes escriben el método a mano,
 * así que cada uno se reconoce por varias palabras clave.
 */
object PaymentMethods {
    val COMMON: Map<String, List<String>> = linkedMapOf(
        "SEPA" to listOf("sepa"),
        "Bizum" to listOf("bizum"),
        "Revolut" to listOf("revolut"),
        "Wise" to listOf("wise"),
        "N26" to listOf("n26"),
        "PayPal" to listOf("paypal"),
        "Transferencia bancaria" to listOf("transfer", "bank", "banco", "bancaria", "ted", "cbu", "cvu"),
        "Efectivo / en persona" to listOf("efectivo", "cash", "face to face", "en persona", "presencial", "dinheiro"),
        "PIX" to listOf("pix"),
        "Mercado Pago" to listOf("mercado pago", "mercadopago"),
        "Zelle" to listOf("zelle"),
        "Pago Móvil" to listOf("pago movil", "pago móvil", "pagomovil"),
        "Nequi" to listOf("nequi"),
        "Daviplata" to listOf("daviplata"),
        "Binance Pay" to listOf("binance"),
        "Lemon" to listOf("lemon"),
        "Strike" to listOf("strike"),
        "Cash App" to listOf("cash app", "cashapp"),
        "Venmo" to listOf("venmo"),
        "Airtm" to listOf("airtm"),
        "Skrill" to listOf("skrill"),
        "Transfermóvil" to listOf("transfermovil", "transfermóvil"),
        "EnZona" to listOf("enzona"),
        "QR" to listOf("qr"),
        "Tarjeta regalo" to listOf("gift card", "tarjeta regalo", "amazon"),
    )

    /** Nombre traducido para mostrar (la clave guardada no cambia con el idioma). */
    fun label(c: android.content.Context, name: String): String = when (name) {
        "Transferencia bancaria" -> c.str(R.string.pm_bank)
        "Efectivo / en persona" -> c.str(R.string.pm_cash)
        "Tarjeta regalo" -> c.str(R.string.pm_gift)
        else -> name
    }

    /** Órdenes que usan este método: los habituales cuentan todas sus variantes (palabras clave). */
    fun usage(name: String, use: Map<String, Int>): Int {
        val kws = COMMON[name]
        return if (kws != null) use.entries.filter { (m, _) -> kws.any { m.contains(it) } }.sumOf { it.value }
        else use[name.trim().lowercase()] ?: 0
    }

    /** Los 20 más usados primero (de más a menos), luego el resto por orden alfabético. */
    fun ranked(options: List<String>, use: Map<String, Int>, label: (String) -> String = { it }): List<String> {
        val top = options.map { it to usage(it, use) }.filter { it.second > 0 }
            .sortedByDescending { it.second }.take(20).map { it.first }
        return top + options.filter { it !in top }.sortedBy { label(it).lowercase() }
    }

    fun keywords(names: Collection<String>): List<String> =
        names.flatMap { COMMON[it].orEmpty() }

    /** True si el texto del método coincide con alguno de los habituales. */
    fun isCommon(method: String): Boolean {
        val m = method.lowercase()
        return COMMON.values.flatten().any { m.contains(it) }
    }
}

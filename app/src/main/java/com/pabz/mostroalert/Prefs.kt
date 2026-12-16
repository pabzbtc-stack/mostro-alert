package com.pabz.mostroalert

import android.content.Context
import org.json.JSONObject

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("mostroalert", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var intervalMinutes: Int
        get() = sp.getInt("interval", 5)
        set(v) = sp.edit().putInt("interval", v.coerceIn(1, 1440)).apply()

    var relaysText: String
        get() = sp.getString("relays", DEFAULT_RELAYS)!!
        set(v) = sp.edit().putString("relays", v).apply()

    val relays: List<String>
        get() = relaysText.split(",", "\n", " ").map { it.trim() }
            .filter { it.startsWith("wss://") || it.startsWith("ws://") }

    // Textos de los filtros, tal como los escribe el usuario.
    var fType: String
        get() = sp.getString("f_type", "")!!
        set(v) = sp.edit().putString("f_type", v).apply()
    var fCurrencies: String
        get() = sp.getString("f_cur", "")!!
        set(v) = sp.edit().putString("f_cur", v).apply()
    var fMinPremium: String
        get() = sp.getString("f_minp", "")!!
        set(v) = sp.edit().putString("f_minp", v).apply()
    var fMaxPremium: String
        get() = sp.getString("f_maxp", "")!!
        set(v) = sp.edit().putString("f_maxp", v).apply()
    var fMinAmount: String
        get() = sp.getString("f_mina", "")!!
        set(v) = sp.edit().putString("f_mina", v).apply()
    var fMaxAmount: String
        get() = sp.getString("f_maxa", "")!!
        set(v) = sp.edit().putString("f_maxa", v).apply()
    var fMethods: String
        get() = sp.getString("f_pm", "")!!
        set(v) = sp.edit().putString("f_pm", v).apply()
    var fMethodsOther: String
        get() = sp.getString("f_pm_other", "")!!
        set(v) = sp.edit().putString("f_pm_other", v).apply()
    var fNodes: String
        get() = sp.getString("f_nodes", "")!!
        set(v) = sp.edit().putString("f_nodes", v).apply()

    val filters: Filters
        get() = Filters(
            type = fType,
            currencies = fCurrencies.split("|", ",").map { it.trim() }.filter { it.isNotEmpty() }.map { it.uppercase() }.toSet(),
            minPremium = fMinPremium.num(),
            maxPremium = fMaxPremium.num(),
            minAmount = fMinAmount.num(),
            maxAmount = fMaxAmount.num(),
            methods = PaymentMethods.keywords(splitList(fMethods)),
            methodsExact = splitList(fMethodsOther).map { it.lowercase() }.toSet(),
            nodes = splitList(fNodes).map { it.lowercase() }.toSet(),
        )

    /** Monedas y nodos vistos en las órdenes, para ofrecerlos en las listas. */
    var knownCurrencies: Set<String>
        get() = sp.getStringSet("known_cur", emptySet())!!
        set(v) = sp.edit().putStringSet("known_cur", v).apply()
    var knownMethods: Set<String>
        get() = sp.getStringSet("known_pm", emptySet())!!
        set(v) = sp.edit().putStringSet("known_pm", v).apply()
    var knownNodes: Set<String>
        get() = sp.getStringSet("known_nodes", emptySet())!!
        set(v) = sp.edit().putStringSet("known_nodes", v).apply()

    /** Versión 1 guardaba monedas y nodos como texto libre: lo convertimos al formato de listas. */
    fun migrate() {
        if (sp.getInt("schema", 1) >= 2) return
        fCurrencies = fCurrencies.split(",", "|").map { it.trim().uppercase() }.filter { it.isNotEmpty() }
            .joinToString("|")
        fNodes = ""
        sp.edit().putInt("schema", 2).apply()
    }

    /** Versión 2 guardaba los métodos como texto libre: pasan a ser listas. */
    fun migrate3() {
        if (sp.getInt("schema", 1) >= 3) return
        migrate()
        fMethods = ""
        sp.edit().putInt("schema", 3).apply()
    }

    fun remember(orders: List<Order>) {
        if (orders.isEmpty()) return
        knownCurrencies = knownCurrencies + orders.map { it.currency }.filter { it.isNotBlank() }
        knownNodes = knownNodes + orders.map { it.node }.filter { it.isNotBlank() }
        knownMethods = knownMethods + orders.flatMap { it.methods }.filter { it.isNotBlank() && it.length <= 40 }
    }

    var lastCheck: String
        get() = sp.getString("last_check", "")!!
        set(v) = sp.edit().putString("last_check", v).apply()

    /** Órdenes ya vistas: clave -> último momento en que se vieron (segundos). */
    var seen: MutableMap<String, Long>
        get() {
            val raw = sp.getString("seen", null) ?: return mutableMapOf()
            val o = JSONObject(raw)
            return o.keys().asSequence().associateWith { o.getLong(it) }.toMutableMap()
        }
        set(v) = sp.edit().putString("seen", JSONObject(v as Map<*, *>).toString()).apply()

    var initialized: Boolean
        get() = sp.getBoolean("initialized", false)
        set(v) = sp.edit().putBoolean("initialized", v).apply()

    // Separador "|" porque los nombres de nodo pueden llevar comas.
    private fun splitList(text: String) = text.split("|").map { it.trim() }.filter { it.isNotEmpty() }

    private fun String.num(): Double? = trim().replace(",", ".").toDoubleOrNull()

    companion object {
        const val DEFAULT_RELAYS = "wss://relay.mostro.network\nwss://nos.lol\nwss://relay.damus.io"
    }
}

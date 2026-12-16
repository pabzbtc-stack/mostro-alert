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
    var fNodes: String
        get() = sp.getString("f_nodes", "")!!
        set(v) = sp.edit().putString("f_nodes", v).apply()

    val filters: Filters
        get() = Filters(
            type = fType,
            currencies = Filters.list(fCurrencies).map { it.uppercase() }.toSet(),
            minPremium = fMinPremium.num(),
            maxPremium = fMaxPremium.num(),
            minAmount = fMinAmount.num(),
            maxAmount = fMaxAmount.num(),
            methods = Filters.list(fMethods),
            nodes = Filters.list(fNodes),
        )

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

    private fun String.num(): Double? = trim().replace(",", ".").toDoubleOrNull()

    companion object {
        const val DEFAULT_RELAYS = "wss://relay.mostro.network\nwss://nos.lol\nwss://relay.damus.io"
    }
}

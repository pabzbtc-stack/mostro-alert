package com.pabz.mostroalert

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("mostroalert", Context.MODE_PRIVATE)

    /** Interruptor general de las alarmas. */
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

    /** "es", "en" o "system". */
    var language: String
        get() = sp.getString("lang", "system")!!
        set(v) = sp.edit().putString("lang", v).apply()

    /** "light", "dark" o "system". */
    var themeMode: String
        get() = sp.getString("theme", "system")!!
        set(v) = sp.edit().putString("theme", v).apply()

    var relayList: List<String>
        get() = relays
        set(v) = sp.edit().putString("relays", v.joinToString("\n")).apply()

    /** Parámetros de la sección de búsqueda. */
    var searchSpec: FilterSpec
        get() = FilterSpec.fromJson(sp.getString("search", null)?.let { JSONObject(it) })
        set(v) = sp.edit().putString("search", v.toJson().toString()).apply()

    var alarms: List<Alarm>
        get() {
            val raw = sp.getString("alarms", null) ?: return emptyList()
            val arr = JSONArray(raw)
            return (0 until arr.length()).map { Alarm.fromJson(arr.getJSONObject(it)) }
        }
        set(v) = sp.edit().putString("alarms", JSONArray(v.map { it.toJson() }).toString()).apply()

    fun saveAlarm(a: Alarm) {
        val list = alarms.toMutableList()
        val i = list.indexOfFirst { it.id == a.id }
        if (i >= 0) list[i] = a else list += a
        alarms = list
    }

    fun deleteAlarm(id: String) {
        alarms = alarms.filter { it.id != id }
    }

    /** Monedas, nodos y métodos vistos en las órdenes, para ofrecerlos en las listas. */
    var knownCurrencies: Set<String>
        get() = sp.getStringSet("known_cur", emptySet())!!
        set(v) = sp.edit().putStringSet("known_cur", v).apply()
    var knownMethods: Set<String>
        get() = sp.getStringSet("known_pm", emptySet())!!
        set(v) = sp.edit().putStringSet("known_pm", v).apply()
    var knownNodes: Set<String>
        get() = sp.getStringSet("known_nodes", emptySet())!!
        set(v) = sp.edit().putStringSet("known_nodes", v).apply()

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

    /**
     * Las versiones anteriores tenían un único juego de filtros.
     * Pasa a ser los parámetros de búsqueda y, si las alertas estaban activas, una primera alarma.
     */
    var myAlarmName = "Mi alarma"

    fun migrate() {
        val schema = sp.getInt("schema", 1)
        if (schema >= 4) return
        if (sp.contains("f_type") || sp.contains("f_cur")) {
            val cur = (sp.getString("f_cur", "") ?: "").split(",", "|").map { it.trim().uppercase() }
                .filter { it.isNotEmpty() }.joinToString("|")
            val spec = FilterSpec(
                type = sp.getString("f_type", "") ?: "",
                currencies = cur,
                minPremium = sp.getString("f_minp", "") ?: "",
                maxPremium = sp.getString("f_maxp", "") ?: "",
                minAmount = sp.getString("f_mina", "") ?: "",
                maxAmount = sp.getString("f_maxa", "") ?: "",
                methods = if (schema >= 3) sp.getString("f_pm", "") ?: "" else "",
                methodsOther = if (schema >= 3) sp.getString("f_pm_other", "") ?: "" else "",
                nodes = if (schema >= 2) sp.getString("f_nodes", "") ?: "" else "",
            )
            searchSpec = spec
            if (enabled && alarms.isEmpty()) saveAlarm(Alarm(name = myAlarmName, spec = spec))
        }
        sp.edit().putInt("schema", 4).apply()
    }

    companion object {
        const val DEFAULT_RELAYS = "wss://relay.mostro.network\nwss://nos.lol\nwss://relay.damus.io"
    }
}

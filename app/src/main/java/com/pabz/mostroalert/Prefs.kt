package com.pabz.mostroalert

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {
    private val appContext: Context = context.applicationContext ?: context
    private val sp = context.getSharedPreferences("mostroalert", Context.MODE_PRIVATE)

    /** Valores en bruto (JSON) para datos que no son secretos. */
    fun raw(key: String): String? = sp.getString(key, null)
    fun setRaw(key: String, v: String?) = sp.edit().putString(key, v).apply()

    /** Interruptor general de las alarmas. */
    var enabled: Boolean
        // Ya no hay interruptor general: cada alerta se activa o desactiva por separado.
        get() = true
        set(@Suppress("UNUSED_PARAMETER") v) = Unit

    var intervalMinutes: Int
        get() = sp.getInt("interval", 5)
        set(v) = sp.edit().putInt("interval", v.coerceIn(0, 1440)).apply()

    /** Tono de las alertas: nombre del recurso en res/raw. */
    var alertTone: String
        get() = sp.getString("tone", AlertSound.DEFAULT_TONE)!!
        set(v) = sp.edit().putString("tone", v).apply()

    /** Volumen del tono de las alertas, 0..100. */
    var alertVolume: Int
        get() = sp.getInt("tone_vol", 80)
        set(v) = sp.edit().putInt("tone_vol", v.coerceIn(0, 100)).apply()

    /** Intensidad de la vibración de las alertas, 1..100. */
    var vibrationStrength: Int
        get() = sp.getInt("vib_str", 70)
        set(v) = sp.edit().putInt("vib_str", v.coerceIn(1, 100)).apply()

    /** "es", "en" o "system". */
    var language: String
        get() = sp.getString("lang", "system")!!
        set(v) = sp.edit().putString("lang", v).apply()

    /** "light", "dark" o "system". */
    var themeMode: String
        get() = sp.getString("theme", "dark")!!
        set(v) = sp.edit().putString("theme", v).apply()

    /** Todos los relays de la lista (activos o no). */
    var relayList: List<String>
        get() = (sp.getString("relays", null) ?: DEFAULT_RELAYS.joinToString("\n"))
            .split(",", "\n", " ").map { it.trim() }
            .filter { it.startsWith("wss://") || it.startsWith("ws://") }.distinct()
        set(v) = sp.edit().putString("relays", v.joinToString("\n")).apply()

    /** Relays desactivados con el interruptor. */
    var disabledRelays: Set<String>
        get() = sp.getStringSet("relays_off", emptySet())!!
        set(v) = sp.edit().putStringSet("relays_off", v).apply()

    /** Relays que se consultan: los de la lista que están activos. */
    val relays: List<String>
        get() = relayList.filter { it !in disabledRelays }

    fun resetRelays() {
        relayList = DEFAULT_RELAYS
        disabledRelays = emptySet()
    }

    /** Moneda en la que se muestra el precio de bitcoin. */
    var priceCurrency: String
        get() = sp.getString("price_cur", "USD")!!
        set(v) = sp.edit().putString("price_cur", v).apply()

    /** Segunda moneda del precio de Bitcoin (a la derecha). */
    var priceCurrency2: String
        get() = sp.getString("price_cur2", null) ?: if (priceCurrency == "EUR") "USD" else "EUR"
        set(v) = sp.edit().putString("price_cur2", v).apply()

    /** Últimas tasas conocidas, para mostrar algo al abrir la app sin conexión. */
    var ratesCache: String?
        get() = sp.getString("rates_cache", null)
        set(v) = sp.edit().putString("rates_cache", v).apply()

    /** Precios de BTC guardados (moneda -> precio), de la última consulta de tasas. */
    val cachedPrices: Map<String, Double>
        get() = try {
            val o = JSONObject(ratesCache ?: "{}").getJSONObject("prices")
            o.keys().asSequence().associateWith { o.getDouble(it) }
        } catch (e: Exception) { emptyMap() }

    /** Comisión conocida de cada nodo (pubkey -> fracción, 0.006 = 0,6 %). */
    var nodeFees: Map<String, Double>
        get() = try {
            val o = JSONObject(sp.getString("node_fees", "{}")!!)
            o.keys().asSequence().associateWith { o.getDouble(it) }
        } catch (e: Exception) { emptyMap() }
        set(v) = sp.edit().putString("node_fees", JSONObject(v as Map<*, *>).toString()).apply()

    /** Actualiza las comisiones de los nodos indicados (bloqueante en red: llamar desde IO). */
    suspend fun refreshFees(pubkeys: Collection<String>) {
        val fresh = NostrClient.fetchNodeFees(relays, pubkeys.toSet())
        if (fresh.isNotEmpty()) nodeFees = nodeFees + fresh
    }

    /**
     * Estado de MOSTRAK (compras, órdenes quitadas, último índice y última búsqueda).
     * Se guarda cifrado con AES-256-GCM y una clave del Android Keystore, fuera de la copia de seguridad.
     */
    private fun mkState(): JSONObject {
        val raw = SeedStore.loadData(appContext)
        if (raw != null) return try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
        // Migración: datos de la versión anterior, guardados sin cifrar.
        val st = JSONObject()
        if (sp.contains("mostrak_trades") || sp.contains("mostrak_last_scan")) {
            st.put("trades", JSONArray(sp.getString("mostrak_trades", "[]")))
            st.put("deleted", JSONArray(sp.getStringSet("mostrak_deleted", emptySet())!!.toList()))
            st.put("lastIndex", sp.getInt("mostrak_last_index", 0))
            st.put("lastScan", sp.getLong("mostrak_last_scan", 0L))
            SeedStore.saveData(appContext, st.toString())
            sp.edit().remove("mostrak_trades").remove("mostrak_deleted")
                .remove("mostrak_last_index").remove("mostrak_last_scan").apply()
        }
        return st
    }

    private fun mkEdit(block: (JSONObject) -> Unit) {
        val st = mkState()
        block(st)
        SeedStore.saveData(appContext, st.toString())
    }

    /** Compras registradas en MOSTRAK. */
    var mostrakTrades: List<Trade>
        get() = try {
            val arr = mkState().optJSONArray("trades") ?: JSONArray()
            (0 until arr.length()).map { Trade.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) { emptyList() }
        set(v) = mkEdit { it.put("trades", JSONArray(v.map { t -> t.toJson() })) }

    /** Papelera: operaciones borradas, con su etiqueta ("", "not_done" o "hide"). */
    var mostrakTrash: List<Pair<Trade, String>>
        get() = try {
            val arr = mkState().optJSONArray("trash") ?: JSONArray()
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Trade.fromJson(o.getJSONObject("trade")) to o.optString("label", "")
            }
        } catch (e: Exception) { emptyList() }
        set(v) = mkEdit {
            it.put("trash", JSONArray(v.map { (t, l) -> JSONObject().put("trade", t.toJson()).put("label", l) }))
        }

    /** Ids de las órdenes que publicaste tú (para «Mis operaciones»). */
    var mostrakMyOrders: Set<String>
        get() {
            val arr = mkState().optJSONArray("mine") ?: return emptySet()
            return (0 until arr.length()).map { arr.getString(it) }.toSet()
        }
        set(v) = mkEdit { it.put("mine", JSONArray(v.toList())) }

    /** Índice de la clave de operación de cada orden tuya (id -> índice). */
    var myOrderIndex: Map<String, Int>
        get() {
            val o = mkState().optJSONObject("mineIdx") ?: return emptyMap()
            return o.keys().asSequence().associateWith { o.getInt(it) }
        }
        set(v) = mkEdit { st -> st.put("mineIdx", JSONObject().also { o -> v.forEach { (k, i) -> o.put(k, i) } }) }

    /** Órdenes que el usuario quitó a mano, para no volver a añadirlas al buscar. */
    var mostrakDeleted: Set<String>
        get() {
            val arr = mkState().optJSONArray("deleted") ?: return emptySet()
            return (0 until arr.length()).map { arr.getString(it) }.toSet()
        }
        set(v) = mkEdit { it.put("deleted", JSONArray(v.toList())) }

    var mostrakLastIndex: Int
        get() = mkState().optInt("lastIndex", 0)
        set(v) = mkEdit { it.put("lastIndex", v) }

    var mostrakLastScan: Long
        get() = mkState().optLong("lastScan", 0L)
        set(v) = mkEdit { it.put("lastScan", v) }

    fun clearMostrak() = SeedStore.clearData(appContext)

    /** Moneda del resumen de operaciones (por defecto, la del precio). */
    var mostrakCurrency: String
        get() = sp.getString("mk_cur", null) ?: priceCurrency
        set(v) = sp.edit().putString("mk_cur", v).apply()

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

    /** True si hay al menos una alarma activa. */
    val hasActiveAlarms: Boolean
        get() = alarms.any { it.enabled }

    /** La app solo trabaja en segundo plano si hay alertas activas y la frecuencia no es "No buscar" (0). */
    val shouldRun: Boolean
        get() = (hasActiveAlarms && intervalMinutes > 0) || hasCancelPlans || hasScheduledOrders

    /** Hay órdenes programadas esperando su hora o su precio para publicarse. */
    val hasScheduledOrders: Boolean
        get() = (raw("po_sched") ?: "[]") != "[]"

    /** Hay órdenes publicadas con cancelación programada: se revisan aunque no haya alertas. */
    val hasCancelPlans: Boolean
        get() = (raw("cancel_plans") ?: "[]") != "[]"

    /** Minutos entre revisiones; con «No buscar» y cancelaciones pendientes, cada 15 min. */
    val effectiveInterval: Int
        get() = if (intervalMinutes > 0) intervalMinutes else 15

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
    /** Nodos conocidos: pubkey -> nombre (tag "y" de sus órdenes). Se identifican por pubkey. */
    var nodeNames: Map<String, String>
        get() {
            val raw = sp.getString("node_names", null) ?: return emptyMap()
            val o = JSONObject(raw)
            return o.keys().asSequence().associateWith { o.getString(it) }
        }
        set(v) = sp.edit().putString("node_names", JSONObject(v as Map<*, *>).toString()).apply()

    val knownNodes: Set<String> get() = nodeNames.keys

    fun nodeName(pubkey: String) = nodeNames[pubkey] ?: (pubkey.take(8) + "…")

    /** Pubkeys de confianza descargadas de mostro.community (o la lista de respaldo) + nodo oficial. */
    var trustedPubkeys: Set<String>
        get() = (sp.getStringSet("trusted_pubkeys", null) ?: TrustedNodes.FALLBACK) + TrustedNodes.OFFICIAL
        set(v) = sp.edit().putStringSet("trusted_pubkeys", v).apply()

    /** Nodos que no están en la lista oficial pero en los que has decidido confiar (Ajustes → Nodos). */
    var userTrustedNodes: Set<String>
        get() = sp.getStringSet("user_trusted_nodes", null) ?: emptySet()
        set(v) = sp.edit().putStringSet("user_trusted_nodes", v).apply()

    /** De confianza a efectos de la app: los oficiales más los que has elegido tú. */
    val effectiveTrusted: Set<String> get() = trustedPubkeys + userTrustedNodes

    fun isOfficiallyTrusted(pubkey: String) = pubkey in trustedPubkeys
    fun isTrustedNode(pubkey: String) = pubkey in effectiveTrusted

    /** Añade nodos conocidos (pubkey -> nombre). */
    fun rememberNodes(names: Map<String, String>) {
        nodeNames = nodeNames + names
    }

    fun remember(orders: List<Order>) {
        if (orders.isEmpty()) return
        nodeNames = nodeNames + orders.associate { it.pubkey to it.node }
        knownCurrencies = knownCurrencies + orders.map { it.currency }.filter { it.isNotBlank() }
        knownMethods = knownMethods + orders.flatMap { it.methods }.filter { it.isNotBlank() && it.length <= 40 }
        // Cuántas órdenes usan cada método (última búsqueda con suficientes órdenes), para ordenar las listas.
        if (orders.size >= 10) {
            methodUse = orders.flatMap { o -> o.methods.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct() }
                .groupingBy { it }.eachCount()
        }
    }

    /** Método (en minúsculas) -> número de órdenes que lo usan. */
    var methodUse: Map<String, Int>
        get() = try {
            val o = JSONObject(sp.getString("method_use", "{}")!!)
            o.keys().asSequence().associateWith { o.getInt(it) }
        } catch (_: Exception) { emptyMap() }
        set(v) = sp.edit().putString("method_use", JSONObject(v as Map<*, *>).toString()).apply()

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

    /**
     * v6: los filtros de nodo guardaban nombres; ahora guardan pubkeys (dos nodos podrían
     * llamarse igual, y la confianza depende de la pubkey).
     */
    private fun migrateNodesToPubkeys() {
        if (sp.getInt("nodes_v", 1) >= 3) return
        if (sp.getInt("nodes_v", 1) == 2) {
            // v3: la búsqueda pasa a "todos los nodos de confianza" por defecto.
            if (sp.contains("search") && searchSpec.nodesAll) searchSpec = searchSpec.copy(nodes = FilterSpec.TRUSTED)
            sp.edit().putInt("nodes_v", 3).apply()
            return
        }
        val legacy = sp.getString("node_pubkeys", null)?.let { raw ->
            val o = JSONObject(raw); o.keys().asSequence().associateWith { o.getString(it) }
        } ?: emptyMap()
        if (legacy.isNotEmpty()) nodeNames = nodeNames + legacy.entries.associate { it.value to it.key }
        fun convert(spec: FilterSpec): FilterSpec {
            if (spec.nodesAll) return spec
            val names = FilterSpec.split(spec.nodes)
            val keys = names.mapNotNull { n -> if (n.length == 64) n else legacy[n] }
            return spec.copy(nodes = if (names.isNotEmpty() && keys.isEmpty()) FilterSpec.ALL else keys.joinToString("|"))
        }
        if (sp.contains("search")) searchSpec = convert(searchSpec)
        alarms = alarms.map { it.copy(spec = convert(it.spec)) }
        if (sp.contains("search") && searchSpec.nodesAll) searchSpec = searchSpec.copy(nodes = FilterSpec.TRUSTED)
        sp.edit().putInt("nodes_v", 3).apply()
    }

    fun migrate() {
        migrateLegacy()
        migrateNodesToPubkeys()
        // Los métodos de pago de la búsqueda empiezan sin seleccionar: el usuario elige los suyos.
        if (sp.getInt("methods_v", 1) < 2) {
            if (sp.contains("search") && searchSpec.methodsAll) {
                searchSpec = searchSpec.copy(methods = "", methodsOther = "")
            }
            sp.edit().putInt("methods_v", 2).apply()
        }
    }

    private fun migrateLegacy() {
        val schema = sp.getInt("schema", 1)
        if (schema < 5) {
            // v5: añadir los relays predeterminados de Mostro a la lista que ya hubiera.
            relayList = (DEFAULT_RELAYS + relayList).distinct()
        }
        if (schema >= 5) return
        if (schema == 4) { sp.edit().putInt("schema", 5).apply(); return }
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
        sp.edit().putInt("schema", 5).apply()
    }

    companion object {
        /** Relays predeterminados de la app Mostro. Los tres primeros no se pueden borrar. */
        val DEFAULT_RELAYS = listOf(
            "wss://relay.mostro.network",
            "wss://mostro-p2p.tech",
            "wss://relay.shadowbip.com",
            "wss://relay.kilombino.com",
            "wss://nostrmxn.lulus.com.mx",
            "wss://relay.damus.io",
            "wss://relay.primal.net",
            "wss://nos.lol",
            "wss://relay.bitmaxis.com",
        )
        val LOCKED_RELAYS = DEFAULT_RELAYS.take(3).toSet()
    }
}

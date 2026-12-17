package com.pabz.mostroalert

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.app.ActionBar
import android.app.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pantalla principal: búsqueda de órdenes. El resto está en el menú de arriba a la derecha. */
class MainActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private lateinit var form: FilterForm

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        prefs.myAlarmName = str(R.string.my_alarm)
        prefs.migrate()
        Checker.ensureChannel(this)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        setupActionBar()
        form = FilterForm(this, findViewById(R.id.searchForm), scope)
        form.load(prefs.searchSpec)
        findViewById<Button>(R.id.search).setOnClickListener { search() }
        findViewById<View>(R.id.priceBox).onHold { pickPriceCurrency() }
        loadCachedRates()
        // Actualizar la lista de nodos de confianza de mostro.community al abrir la app.
        scope.launch(Dispatchers.IO) { TrustedNodes.refreshAll(applicationContext) }
        findViewById<Button>(R.id.searchToAlarm).setOnClickListener {
            prefs.searchSpec = form.read()
            startActivity(Intent(this, AlarmEditActivity::class.java).putExtra(AlarmEditActivity.EXTRA_FROM_SEARCH, true))
        }
    }

    /** Título centrado y logo de la app a la izquierda, que abre las alarmas. */
    private fun setupActionBar() {
        val bar = actionBar ?: return
        bar.setDisplayShowTitleEnabled(false)
        bar.setDisplayShowHomeEnabled(false)
        bar.setDisplayShowCustomEnabled(true)
        val v = layoutInflater.inflate(R.layout.actionbar_main, null)
        bar.setCustomView(v, ActionBar.LayoutParams(
            ActionBar.LayoutParams.MATCH_PARENT, ActionBar.LayoutParams.MATCH_PARENT
        ))
        v.findViewById<View>(R.id.abLogo).setOnClickListener {
            startActivity(Intent(this, AlarmsActivity::class.java))
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // La frecuencia solo tiene sentido con alarmas activas.
        val item = menu.findItem(R.id.menu_frequency)
        item.isEnabled = prefs.shouldRun
        item.title = if (prefs.shouldRun) str(R.string.frequency)
        else str(R.string.frequency) + " " + str(R.string.off_suffix)
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onResume() {
        super.onResume()
        Scheduler.sync(this)
        invalidateOptionsMenu()
        startPriceUpdates()
    }

    // ---------- Precio de bitcoin ----------

    private var rates: NostrClient.Rates? = null
    private var priceJob: Job? = null

    private fun loadCachedRates() {
        prefs.ratesCache?.let { raw ->
            try {
                val o = JSONObject(raw)
                val p = o.getJSONObject("prices")
                rates = NostrClient.Rates(p.keys().asSequence().associateWith { p.getDouble(it) }, o.getLong("at"))
            } catch (_: Exception) { }
        }
        showPrice()
    }

    /** Actualiza el precio al entrar y cada minuto mientras la pantalla está abierta. */
    private fun startPriceUpdates() {
        priceJob?.cancel()
        priceJob = scope.launch {
            while (isActive) {
                val r = withContext(Dispatchers.IO) { NostrClient.fetchRates(prefs.relays) }
                if (r != null) {
                    rates = r
                    prefs.ratesCache = JSONObject().put("prices", JSONObject(r.prices as Map<*, *>))
                        .put("at", r.updatedAt).toString()
                }
                showPrice(failed = r == null && rates == null)
                delay(60_000)
            }
        }
    }

    override fun onPause() {
        priceJob?.cancel()
        prefs.searchSpec = form.read()
        super.onPause()
    }

    private fun showPrice(failed: Boolean = false) {
        val code = prefs.priceCurrency
        val price = rates?.prices?.get(code)
        val priceView = findViewById<TextView>(R.id.price)
        val info = findViewById<TextView>(R.id.priceInfo)
        if (price == null) {
            priceView.text = if (failed) "—" else "…"
            info.text = if (failed) str(R.string.price_error) else ""
            return
        }
        val nf = NumberFormat.getNumberInstance()
        nf.maximumFractionDigits = if (price >= 1000) 0 else 2
        nf.minimumFractionDigits = if (price >= 1000) 0 else 2
        priceView.text = Currencies.format(nf.format(price), code)
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(rates!!.updatedAt * 1000))
        info.text = str(R.string.price_info, time)
    }

    private fun pickPriceCurrency() {
        val available = rates?.prices?.keys ?: emptySet()
        // Las más habituales primero, luego el resto por orden alfabético.
        val common = FilterForm.COMMON_CURRENCIES.filter { it in available && it != "BTC" && it != "USDT" }
        val options = (listOf("USD", "EUR") + common.sorted() + available.sorted())
            .filter { it in available }.distinct()
        if (options.isEmpty()) return
        val size = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
        AlertDialog.Builder(this)
            .setTitle(R.string.price_currency)
            .setSingleChoiceItems(
                options.map { Currencies.labelWithIcon(this, it, size) }.toTypedArray(),
                options.indexOf(prefs.priceCurrency)
            ) { d, i ->
                prefs.priceCurrency = options[i]
                showPrice()
                d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val target = when (item.itemId) {
            R.id.menu_mostrak -> MostrakActivity::class.java
            R.id.menu_alarms -> AlarmsActivity::class.java
            R.id.menu_relays -> RelaysActivity::class.java
            R.id.menu_frequency -> FrequencyActivity::class.java
            R.id.menu_mode -> ModeActivity::class.java
            R.id.menu_language -> LanguageActivity::class.java
            else -> return super.onOptionsItemSelected(item)
        }
        startActivity(Intent(this, target))
        return true
    }

    private fun search() {
        val spec = form.read()
        prefs.searchSpec = spec
        val summary = findViewById<TextView>(R.id.summary)
        val list = findViewById<LinearLayout>(R.id.results)
        summary.visibility = View.VISIBLE
        summary.text = str(R.string.querying)
        list.removeAllViews()
        scope.launch {
            val res = withContext(Dispatchers.IO) { NostrClient.fetchPending(prefs.relays) }
            prefs.remember(res.orders)
            val f = spec.toFilters(prefs.trustedPubkeys)
            val matching = res.orders.filter { f.matches(it) }
            summary.text = str(R.string.search_result, matching.size, res.orders.size, res.okRelays, prefs.relays.size)
            withContext(Dispatchers.IO) { prefs.refreshFees(matching.map { it.pubkey }) }
            OrderViews.fill(this@MainActivity, list, matching, prefs.relays)
        }
    }
}

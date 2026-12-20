package com.pabz.mostroalert

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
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
        findViewById<View>(R.id.search).setOnClickListener { search() }
        setupPullUp()
        setupPriceBox()
        loadCachedRates()
        // Actualizar la lista de nodos de confianza de mostro.community al abrir la app.
        scope.launch(Dispatchers.IO) { TrustedNodes.refreshAll(applicationContext) }
        findViewById<View>(R.id.searchToAlarm).setOnClickListener {
            prefs.searchSpec = form.read()
            startActivity(Intent(this, AlarmEditActivity::class.java).putExtra(AlarmEditActivity.EXTRA_FROM_SEARCH, true))
        }
        openSpecial(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openSpecial(intent)
    }

    /** Llegada desde la notificación de una orden: se destaca y se busca de nuevo. */
    private fun openSpecial(i: Intent?) {
        val key = i?.getStringExtra(EXTRA_SPECIAL) ?: return
        i.removeExtra(EXTRA_SPECIAL)
        specials.add(key)
        search()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Al cerrar la app las órdenes especiales vuelven a ser normales.
        if (isFinishing && !isChangingConfigurations) specials.clear()
    }

    companion object {
        const val EXTRA_SPECIAL = "special_order"
        /** Órdenes abiertas desde una notificación (pubkey:id): van primero y con borde naranja. */
        val specials = LinkedHashSet<String>()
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
        v.findViewById<View>(R.id.abMenu).setOnClickListener { SideMenu.show(this) }
    }

    private var searching = false

    /**
     * Caja del precio: deslizar a la derecha lo actualiza (caja naranja con flechas), deslizar a la
     * izquierda abre la gráfica (caja con borde naranja y el logo de bitcoin). Mantener pulsado cada
     * precio cambia su moneda.
     */
    private fun setupPriceBox() {
        val box = findViewById<View>(R.id.priceBox)
        val parent = box.parent as android.view.ViewGroup
        val index = parent.indexOfChild(box)
        parent.removeViewAt(index)
        val wrapped = Swipe.wrap(box,
            onHoldAt = { x -> pickPriceCurrency(second = x > box.width / 2f) },
            onRight = { reset ->
                reset()
                findViewById<TextView>(R.id.priceInfo).text = str(R.string.price_updating)
                scope.launch { updateRates() }
            },
            rightIcon = R.drawable.ic_refresh_white, rightColor = Swipe.ORANGE,
            onLeft = { reset ->
                reset()
                BtcChart.show(this, scope, prefs.priceCurrency)
            },
            leftIcon = R.drawable.ic_bitcoin_white, leftTinted = false, leftColor = Swipe.ORANGE,
        )
        parent.addView(wrapped, index)
    }

    /** Tirar hacia arriba al llegar al final de la página: repite la búsqueda. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupPullUp() {
        val scroll = findViewById<android.widget.ScrollView>(R.id.scroll)
        val threshold = 90 * resources.displayMetrics.density
        var startY = -1f
        scroll.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> startY = -1f
                android.view.MotionEvent.ACTION_MOVE -> {
                    // Empieza a contar cuando ya no se puede bajar más.
                    if (scroll.canScrollVertically(1)) startY = -1f
                    else if (startY < 0) startY = e.rawY
                    else if (startY - e.rawY > threshold && !searching) {
                        startY = Float.MAX_VALUE / 2
                        scroll.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        search()
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> startY = -1f
            }
            false
        }
    }

    override fun onResume() {
        super.onResume()
        Scheduler.sync(this)
        invalidateOptionsMenu()
        startPriceUpdates()
        BatteryPrompt.maybeAsk(this)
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
                updateRates()
                delay(60_000)
            }
        }
    }

    private suspend fun updateRates() {
        val r = withContext(Dispatchers.IO) { NostrClient.fetchRates(prefs.relays) }
        if (r != null) {
            rates = r
            prefs.ratesCache = JSONObject().put("prices", JSONObject(r.prices as Map<*, *>))
                .put("at", r.updatedAt).toString()
        }
        showPrice(failed = r == null && rates == null)
    }

    override fun onPause() {
        priceJob?.cancel()
        prefs.searchSpec = form.read()
        super.onPause()
    }

    private fun showPrice(failed: Boolean = false) {
        val info = findViewById<TextView>(R.id.priceInfo)
        fun put(view: TextView, code: String): Boolean {
            val price = rates?.prices?.get(code)
            if (price == null) {
                view.text = if (failed) "—" else "…"
                return false
            }
            val nf = NumberFormat.getNumberInstance()
            nf.maximumFractionDigits = if (price >= 1000) 0 else 2
            nf.minimumFractionDigits = if (price >= 1000) 0 else 2
            view.text = Currencies.format(nf.format(price), code)
            return true
        }
        val ok1 = put(findViewById(R.id.price), prefs.priceCurrency)
        val ok2 = put(findViewById(R.id.price2), prefs.priceCurrency2)
        if (!ok1 && !ok2) {
            info.text = if (failed) str(R.string.price_error) else ""
            return
        }
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(rates!!.updatedAt * 1000))
        info.text = str(R.string.price_info, time)
    }

    private fun pickPriceCurrency(second: Boolean) {
        val available = rates?.prices?.keys ?: emptySet()
        val options = Currencies.ordered(available)
        if (options.isEmpty()) return
        val size = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
        AlertDialog.Builder(this)
            .setTitle(R.string.price_currency)
            .setSingleChoiceItems(
                options.map { Currencies.labelWithIcon(this, it, size) }.toTypedArray(),
                options.indexOf(if (second) prefs.priceCurrency2 else prefs.priceCurrency)
            ) { d, i ->
                if (second) prefs.priceCurrency2 = options[i] else prefs.priceCurrency = options[i]
                showPrice()
                d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun search(): Job {
        val spec = form.read()
        prefs.searchSpec = spec
        val summary = findViewById<TextView>(R.id.summary)
        val list = findViewById<LinearLayout>(R.id.results)
        summary.visibility = View.VISIBLE
        summary.text = str(R.string.querying)
        list.removeAllViews()
        searching = true
        findViewById<View>(R.id.pullHint).visibility = View.GONE
        return scope.launch {
            val res = withContext(Dispatchers.IO) { NostrClient.fetchPending(prefs.relays) }
            prefs.remember(res.orders)
            val f = spec.toFilters(prefs.effectiveTrusted)
            val matching = res.orders.filter { f.matches(it) { o -> OrderViews.score(this@MainActivity, o) } }
            // Las órdenes especiales se muestran siempre, con cualquier filtro. Si ya no está pendiente, se avisa.
            val gone = specials.filter { k -> res.orders.none { it.key == k } }
            if (gone.isNotEmpty() && res.okRelays > 0) {
                specials.removeAll(gone.toSet())
                android.widget.Toast.makeText(this@MainActivity, R.string.special_gone, android.widget.Toast.LENGTH_LONG).show()
            }
            val special = res.orders.filter { it.key in specials }
            summary.text = str(R.string.search_result, matching.size, res.orders.size, res.okRelays, prefs.relays.size)
            withContext(Dispatchers.IO) { prefs.refreshFees((matching + special).map { it.pubkey }) }
            OrderViews.fill(this@MainActivity, list, matching, prefs.relays, special)
            searching = false
            findViewById<View>(R.id.pullHint).visibility = View.VISIBLE
        }
    }
}

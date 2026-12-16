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
import kotlinx.coroutines.Dispatchers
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

        form = FilterForm(this, findViewById(R.id.searchForm), scope)
        form.load(prefs.searchSpec)
        findViewById<Button>(R.id.search).setOnClickListener { search() }
        findViewById<Button>(R.id.searchToAlarm).setOnClickListener {
            prefs.searchSpec = form.read()
            startActivity(Intent(this, AlarmEditActivity::class.java).putExtra(AlarmEditActivity.EXTRA_FROM_SEARCH, true))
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
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val target = when (item.itemId) {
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

    override fun onPause() {
        prefs.searchSpec = form.read()
        super.onPause()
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
            val f = spec.toFilters()
            val matching = res.orders.filter { f.matches(it) }
            summary.text = str(R.string.search_result, matching.size, res.orders.size, res.okRelays, prefs.relays.size)
            OrderViews.fill(this@MainActivity, list, matching, prefs.relays)
        }
    }
}

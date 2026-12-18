package com.pabz.mostroalert

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Mis operaciones: tus órdenes publicadas en Mostro que siguen activas y nadie ha tomado. */
class MyOrdersActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_my_orders)
        prefs = Prefs(this)
        findViewById<Button>(R.id.addSeed).setOnClickListener { startActivity(Intent(this, SeedActivity::class.java)) }
        val pull = findViewById<SwipeRefreshLayout>(R.id.refresh)
        pull.setColorSchemeColors(0xFFF7931A.toInt())
        pull.setOnRefreshListener { load(scan = true) }
    }

    override fun onResume() {
        super.onResume()
        load(scan = true)
    }

    /** Muestra enseguida las órdenes ya conocidas y luego busca órdenes nuevas con tus palabras. */
    private fun load(scan: Boolean) {
        val pull = findViewById<SwipeRefreshLayout>(R.id.refresh)
        val status = findViewById<TextView>(R.id.status)
        val hasSeed = SeedStore.has(this)
        findViewById<View>(R.id.addSeed).visibility = if (hasSeed) View.GONE else View.VISIBLE
        if (!hasSeed) {
            status.text = str(R.string.my_need_seed)
            findViewById<LinearLayout>(R.id.list).removeAllViews()
            pull.isRefreshing = false
            return
        }
        if (busy) return
        busy = true
        status.text = str(R.string.my_scanning)
        scope.launch {
            show(withContext(Dispatchers.IO) { Mostrak.myPending(applicationContext) }, final = false)
            if (scan) {
                try {
                    val phrase = SeedStore.load(this@MyOrdersActivity)
                    if (phrase != null) withContext(Dispatchers.Default) { Mostrak.scan(applicationContext, phrase) }
                } catch (_: Exception) { }
                show(withContext(Dispatchers.IO) { Mostrak.myPending(applicationContext) }, final = true)
            }
            busy = false
            pull.isRefreshing = false
        }
    }

    private fun show(res: Pair<List<Order>, Int>, final: Boolean) {
        val (orders, ok) = res
        val list = findViewById<LinearLayout>(R.id.list)
        list.removeAllViews()
        for (o in orders) list.addView(OrderViews.card(this, list, o, prefs.relays))
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        findViewById<TextView>(R.id.status).text = when {
            !final -> str(R.string.my_scanning)
            ok == 0 -> str(R.string.mk_scan_no_relay)
            orders.isEmpty() -> str(R.string.my_none, time)
            else -> str(R.string.my_result, orders.size, time)
        }
    }
}

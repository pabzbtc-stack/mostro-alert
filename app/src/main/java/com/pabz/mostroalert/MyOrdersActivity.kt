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

    private fun confirmCancel(o: Order) {
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.my_cancel_title)
            .setMessage(str(R.string.my_cancel_q, o.actionText(this), o.amountWithCurrency))
            .setPositiveButton(R.string.my_cancel_ok) { _, _ -> cancel(o) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun cancel(o: Order) {
        val index = prefs.myOrderIndex[o.id]
        val phrase = SeedStore.load(this)
        if (index == null || phrase == null) {
            android.widget.Toast.makeText(this, R.string.my_cancel_noindex, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val status = findViewById<TextView>(R.id.status)
        status.text = str(R.string.my_canceling)
        scope.launch {
            val err = try {
                withContext(Dispatchers.Default) {
                    val keys = MostroApi.Keys(phrase)
                    val node = MostroApi.node(prefs.relays, o.pubkey)
                    MostroApi.cancel(prefs.relays, node, keys, index, o.id)
                }
                null
            } catch (e: MostroApi.MostroException) {
                MostroApi.reasonText(this@MyOrdersActivity, e.reason)
            } catch (e: Exception) {
                str(R.string.po_err_other, e.message ?: "?")
            }
            if (err == null) {
                android.widget.Toast.makeText(this@MyOrdersActivity, R.string.my_canceled, android.widget.Toast.LENGTH_LONG).show()
                load(scan = false)
            } else {
                status.text = err
            }
        }
    }

    private fun show(res: Pair<List<Order>, Int>, final: Boolean) {
        val (orders, ok) = res
        val list = findViewById<LinearLayout>(R.id.list)
        list.removeAllViews()
        for (o in orders) {
            list.addView(OrderViews.card(this, list, o, prefs.relays))
            list.addView(TextView(this).apply {
                text = str(R.string.my_cancel)
                setTextColor(getColor(R.color.red))
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                val pad = (8 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { gravity = android.view.Gravity.END }
                setOnClickListener { confirmCancel(o) }
            })
        }
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        findViewById<TextView>(R.id.status).text = when {
            !final -> str(R.string.my_scanning)
            ok == 0 -> str(R.string.mk_scan_no_relay)
            orders.isEmpty() -> str(R.string.my_none, time)
            else -> str(R.string.my_result, orders.size, time)
        }
    }
}

package com.pabz.mostroalert

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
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
    }

    private var pullStartY = -1f

    /**
     * Tirar hacia arriba al llegar al final de la lista vuelve a buscar (como en la búsqueda).
     * Se mira aquí y no en el ScrollView porque, si la lista es corta, las tarjetas se quedan el gesto.
     */
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        val scroll = findViewById<android.widget.ScrollView>(R.id.scroll)
        val threshold = 90 * resources.displayMetrics.density
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> pullStartY = -1f
            android.view.MotionEvent.ACTION_MOVE -> when {
                scroll.canScrollVertically(1) -> pullStartY = -1f
                pullStartY < 0 -> pullStartY = e.rawY
                pullStartY - e.rawY > threshold && !busy -> {
                    pullStartY = Float.MAX_VALUE / 2
                    scroll.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    load(scan = true)
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> pullStartY = -1f
        }
        return super.dispatchTouchEvent(e)
    }

    override fun onResume() {
        super.onResume()
        load(scan = true)
    }

    /** Muestra enseguida las órdenes ya conocidas y luego busca órdenes nuevas con tus palabras. */
    private fun load(scan: Boolean) {
        val status = findViewById<TextView>(R.id.status)
        val hasSeed = SeedStore.has(this)
        findViewById<View>(R.id.addSeed).visibility = if (hasSeed) View.GONE else View.VISIBLE
        if (!hasSeed) {
            status.text = str(R.string.my_need_seed)
            findViewById<LinearLayout>(R.id.list).removeAllViews()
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
        }
    }

    private fun confirmCancel(o: Order, reset: () -> Unit) {
        android.app.AlertDialog.Builder(this)
            .setIcon(R.drawable.ic_trash_big)
            .setTitle(R.string.my_cancel_title)
            .setMessage(str(R.string.my_cancel_q, o.actionText(this), o.amountWithCurrency))
            .setPositiveButton(R.string.my_cancel_ok) { _, _ -> cancel(o); reset() }
            .setNegativeButton(R.string.cancel) { _, _ -> reset() }
            .setOnCancelListener { reset() }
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
                CancelPlans.remove(this@MyOrdersActivity, o.id)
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
        for (raw in orders) {
            // Las tarjetas se muestran desde el punto de vista de quien toma la orden; aquí tú eres
            // quien la creó, así que se invierte el tipo: tu orden de compra se ve como «Comprar BTC».
            // (Solo para mostrarla: el id, el nodo y la cancelación son los mismos.)
            val o = raw.copy(type = if (raw.type == "buy") "sell" else "buy")
            // Deslizar a la izquierda para cancelar la orden en Mostro (con confirmación);
            // a la derecha, para programar su cancelación (por tiempo y/o precio).
            val card = OrderViews.card(this, list, o, prefs.relays)
            CancelPlans.get(this, o.id)?.let { plan ->
                (card as? LinearLayout)?.addView(TextView(this).apply {
                    text = CancelPlans.cardText(this@MyOrdersActivity, plan)
                    textSize = 13f; setTextColor(Swipe.ORANGE)
                    setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
                })
            }
            list.addView(Swipe.wrap(card, onHold = { OrderViews.showDetails(this, o, prefs.relays) },
                onLeft = { reset -> confirmCancel(o, reset) },
                onRight = { reset -> CancelDialog.show(this, o) { reset(); show(res, final) } },
                rightIcon = R.drawable.ic_clock_white, rightColor = Swipe.ORANGE))
        }
        // Las cancelaciones programadas de órdenes que ya no están pendientes se olvidan.
        if (final && ok > 0) CancelPlans.keepOnly(this, orders.map { it.id }.toSet())
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        findViewById<TextView>(R.id.status).text = when {
            !final -> str(R.string.my_scanning)
            ok == 0 -> str(R.string.mk_scan_no_relay)
            orders.isEmpty() -> str(R.string.my_none, time)
            else -> str(R.string.my_result, orders.size, time) + "\n" + str(R.string.my_swipe_hint)
        }
    }
}

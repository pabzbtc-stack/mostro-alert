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

/**
 * Órdenes: tus órdenes publicadas en Mostro que siguen activas y nadie ha tomado, y debajo
 * las programadas (se publican al cumplirse una condición de precio) y las guardadas.
 * El botón «+» de abajo a la derecha crea una orden nueva.
 */
class MyOrdersActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_my_orders)
        prefs = Prefs(this)
        findViewById<Button>(R.id.addSeed).setOnClickListener { startActivity(Intent(this, SeedActivity::class.java)) }
        findViewById<View>(R.id.newOrder).setOnClickListener { startActivity(Intent(this, PublishActivity::class.java)) }
        findViewById<Button>(R.id.publishAll).setOnClickListener {
            val saved = Publisher.draft(this)
            if (saved.isEmpty() || publishing) return@setOnClickListener
            android.app.AlertDialog.Builder(this)
                .setTitle(R.string.po_publish)
                .setMessage(str(R.string.up_publish_q, saved.size))
                .setPositiveButton(R.string.po_publish) { _, _ -> publish(saved) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        if (intent.getBooleanExtra(EXTRA_DUE, false)) {
            // Abierto desde el aviso: publica las programadas cuya condición ya se cumple.
            scope.launch {
                val prices = try { NostrClient.fetchRates(prefs.relays)?.prices } catch (_: Exception) { null }
                val due = Publisher.scheduled(this@MyOrdersActivity).filter { it.conditionMet(prices) == true }
                if (due.isNotEmpty()) publish(due)
            }
        }
    }

    // ---------- Órdenes programadas y guardadas ----------

    private var publishing = false

    private fun refreshPlanned() {
        val sched = Publisher.scheduled(this)
        val sl = findViewById<LinearLayout>(R.id.schedList)
        sl.removeAllViews()
        sched.forEach { plannedRow(sl, it, scheduled = true) }
        findViewById<TextView>(R.id.schedTitle).text = str(R.string.ord_sched, sched.size)
        findViewById<TextView>(R.id.schedInfo).text =
            if (sched.isEmpty()) str(R.string.ord_sched_empty) else str(R.string.po_sched_help)

        val saved = Publisher.draft(this)
        val list = findViewById<LinearLayout>(R.id.savedList)
        list.removeAllViews()
        saved.forEach { plannedRow(list, it, scheduled = false) }
        findViewById<TextView>(R.id.savedTitle).text = str(R.string.ord_saved, saved.size)
        findViewById<TextView>(R.id.savedInfo).text =
            if (saved.isEmpty()) str(R.string.up_empty) else str(R.string.ord_saved_hint)
        findViewById<View>(R.id.publishAll).visibility = if (saved.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun plannedRow(parent: LinearLayout, o: PlannedOrder, scheduled: Boolean) {
        val v = layoutInflater.inflate(R.layout.item_setting, parent, false)
        v.setBackgroundResource(R.drawable.card_bg)
        (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.topMargin = (10 * resources.displayMetrics.density).toInt()
        val (a, b) = PublishFlow.describe(this, o)
        v.findViewById<TextView>(R.id.title).apply {
            text = a
            setTextColor(if (o.kind == "sell") 0xFFE53935.toInt() else 0xFF43A047.toInt())
        }
        v.findViewById<TextView>(R.id.subtitle).text = b
        parent.addView(Swipe.wrap(v,
            onTap = { plannedOptions(o, scheduled) },
            onLeft = { reset -> confirmDeletePlanned(o, scheduled, reset) },
            onRight = { reset -> confirmPublish(o, reset) }))
    }

    private fun removePlanned(o: PlannedOrder, scheduled: Boolean) {
        if (scheduled) Publisher.setScheduled(this, Publisher.scheduled(this).filter { it.id != o.id })
        else Publisher.setDraft(this, Publisher.draft(this).filter { it.id != o.id })
        refreshPlanned()
    }

    private fun confirmDeletePlanned(o: PlannedOrder, scheduled: Boolean, reset: () -> Unit) {
        android.app.AlertDialog.Builder(this)
            .setIcon(R.drawable.ic_trash_big)
            .setTitle(R.string.up_delete_title)
            .setMessage(PublishFlow.describe(this, o).let { "${it.first}\n${it.second}" })
            .setPositiveButton(R.string.delete) { _, _ -> removePlanned(o, scheduled) }
            .setNegativeButton(R.string.cancel) { _, _ -> reset() }
            .setOnCancelListener { reset() }
            .show()
    }

    private fun confirmPublish(o: PlannedOrder, reset: () -> Unit) {
        android.app.AlertDialog.Builder(this)
            .setIcon(R.drawable.ic_send_big)
            .setTitle(R.string.up_publish_title)
            .setMessage(PublishFlow.describe(this, o).let { "${it.first}\n${it.second}" })
            .setPositiveButton(R.string.up_publish_one) { _, _ -> reset(); publish(listOf(o)) }
            .setNegativeButton(R.string.cancel) { _, _ -> reset() }
            .setOnCancelListener { reset() }
            .show()
    }

    private fun plannedOptions(o: PlannedOrder, scheduled: Boolean) {
        val items = arrayOf(str(R.string.up_publish_one), str(R.string.delete))
        android.app.AlertDialog.Builder(this)
            .setTitle(PublishFlow.describe(this, o).first)
            .setItems(items) { _, i ->
                if (i == 0) confirmPublish(o) {} else confirmDeletePlanned(o, scheduled) {}
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun publish(orders: List<PlannedOrder>) {
        if (publishing) return
        if (!SeedStore.has(this)) {
            android.widget.Toast.makeText(this, R.string.po_need_seed, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        publishing = true
        val status = findViewById<TextView>(R.id.publishStatus)
        // Al publicar «ya», la condición de precio deja de aplicarse.
        PublishFlow.run(this, orders.map { it.copy(condOp = "") }, onStatus = { status.text = it }, onSent = { o ->
            Publisher.setDraft(this, Publisher.draft(this).filter { it.id != o.id })
            Publisher.setScheduled(this, Publisher.scheduled(this).filter { it.id != o.id })
            refreshPlanned()
        }) {
            publishing = false
            refreshPlanned()
            load(scan = true)
        }
    }

    companion object {
        const val EXTRA_DUE = "due"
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
        refreshPlanned()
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

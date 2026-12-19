package com.pabz.mostroalert

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.launch

/** Órdenes sin publicar: las guardadas para más tarde y las programadas con condición de precio. */
class UnpublishedActivity : BaseActivity() {
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_unpublished)
        findViewById<Button>(R.id.newOrder).setOnClickListener { startActivity(Intent(this, PublishActivity::class.java)) }
        findViewById<Button>(R.id.publishAll).setOnClickListener {
            val saved = Publisher.draft(this)
            if (saved.isEmpty() || busy) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle(R.string.po_publish)
                .setMessage(str(R.string.up_publish_q, saved.size))
                .setPositiveButton(R.string.po_publish) { _, _ -> publish(saved) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        if (intent.getBooleanExtra(EXTRA_DUE, false)) {
            // Abierto desde el aviso: publica las programadas cuya condición ya se cumple.
            scope.launch {
                val prices = NostrClient.fetchRates(Prefs(this@UnpublishedActivity).relays)?.prices ?: return@launch
                val due = Publisher.scheduled(this@UnpublishedActivity).filter { it.conditionMet(prices) == true }
                if (due.isNotEmpty()) publish(due)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val saved = Publisher.draft(this)
        val list = findViewById<LinearLayout>(R.id.savedList)
        list.removeAllViews()
        saved.forEach { row(list, it, scheduled = false) }
        findViewById<TextView>(R.id.savedTitle).text = str(R.string.up_saved, saved.size)
        findViewById<View>(R.id.savedEmpty).visibility = if (saved.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.publishAll).visibility = if (saved.isEmpty()) View.GONE else View.VISIBLE

        val sched = Publisher.scheduled(this)
        val sl = findViewById<LinearLayout>(R.id.schedList)
        sl.removeAllViews()
        sched.forEach { row(sl, it, scheduled = true) }
        findViewById<TextView>(R.id.schedTitle).text = str(R.string.po_sec_sched, sched.size)
        findViewById<View>(R.id.schedCard).visibility = if (sched.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun row(parent: LinearLayout, o: PlannedOrder, scheduled: Boolean) {
        val v = layoutInflater.inflate(R.layout.item_setting, parent, false)
        val (a, b) = PublishFlow.describe(this, o)
        v.findViewById<TextView>(R.id.title).apply {
            text = a
            setTextColor(if (o.kind == "sell") 0xFFE53935.toInt() else 0xFF43A047.toInt())
        }
        v.findViewById<TextView>(R.id.subtitle).text = b
        parent.addView(Swipe.wrap(v,
            onTap = { options(o, scheduled) },
            onLeft = { reset -> confirmDelete(o, scheduled, reset) },
            onRight = { reset -> confirmPublish(o, reset) }))
    }

    private fun remove(o: PlannedOrder, scheduled: Boolean) {
        if (scheduled) Publisher.setScheduled(this, Publisher.scheduled(this).filter { it.id != o.id })
        else Publisher.setDraft(this, Publisher.draft(this).filter { it.id != o.id })
        refresh()
    }

    private fun confirmDelete(o: PlannedOrder, scheduled: Boolean, reset: () -> Unit) {
        AlertDialog.Builder(this)
            .setIcon(R.drawable.ic_trash_big)
            .setTitle(R.string.up_delete_title)
            .setMessage(PublishFlow.describe(this, o).let { "${it.first}\n${it.second}" })
            .setPositiveButton(R.string.delete) { _, _ -> remove(o, scheduled) }
            .setNegativeButton(R.string.cancel) { _, _ -> reset() }
            .setOnCancelListener { reset() }
            .show()
    }

    private fun confirmPublish(o: PlannedOrder, reset: () -> Unit) {
        AlertDialog.Builder(this)
            .setIcon(R.drawable.ic_send_big)
            .setTitle(R.string.up_publish_title)
            .setMessage(PublishFlow.describe(this, o).let { "${it.first}\n${it.second}" })
            .setPositiveButton(R.string.up_publish_one) { _, _ -> reset(); publish(listOf(o)) }
            .setNegativeButton(R.string.cancel) { _, _ -> reset() }
            .setOnCancelListener { reset() }
            .show()
    }

    private fun options(o: PlannedOrder, scheduled: Boolean) {
        val items = arrayOf(str(R.string.up_publish_one), str(R.string.delete))
        AlertDialog.Builder(this)
            .setTitle(PublishFlow.describe(this, o).first)
            .setItems(items) { _, i ->
                if (i == 0) confirmPublish(o) {} else confirmDelete(o, scheduled) {}
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun publish(orders: List<PlannedOrder>) {
        if (busy) return
        if (!SeedStore.has(this)) {
            Toast.makeText(this, R.string.po_need_seed, Toast.LENGTH_LONG).show()
            return
        }
        busy = true
        val status = findViewById<TextView>(R.id.status)
        // Al publicar «ya», la condición de precio deja de aplicarse.
        PublishFlow.run(this, orders.map { it.copy(condOp = "") }, onStatus = { status.text = it }, onSent = { o ->
            Publisher.setDraft(this, Publisher.draft(this).filter { it.id != o.id })
            Publisher.setScheduled(this, Publisher.scheduled(this).filter { it.id != o.id })
            refresh()
        }) {
            busy = false
            refresh()
        }
    }

    companion object {
        const val EXTRA_DUE = "due"
    }
}

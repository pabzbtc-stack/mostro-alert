package com.pabz.mostroalert

import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RelaysActivity : BaseActivity() {
    private lateinit var prefs: Prefs

    /** Resultado de la última comprobación: true conectado, false sin conexión, null comprobando. */
    private val states = HashMap<String, Boolean?>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_relays)
        prefs = Prefs(this)

        findViewById<Button>(R.id.add).setOnClickListener { askNewRelay() }
        findViewById<Button>(R.id.reset).setOnClickListener {
            prefs.resetRelays()
            states.clear()
            check(prefs.relayList)
        }
        findViewById<Button>(R.id.check).setOnClickListener { check(prefs.relays) }
        check(prefs.relays)
    }

    private fun askNewRelay() {
        val input = EditText(this)
        input.hint = str(R.string.relay_hint)
        input.inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT
        input.isSingleLine = true
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this)
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle(R.string.add_relay_title)
            .setView(box)
            .setPositiveButton(R.string.add) { _, _ -> addRelay(input.text.toString()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun addRelay(raw: String) {
        var url = raw.trim().removeSuffix("/")
        if (url.isEmpty()) return
        if (!url.startsWith("wss://") && !url.startsWith("ws://")) url = "wss://$url"
        if (url in prefs.relayList) {
            Toast.makeText(this, R.string.relay_exists, Toast.LENGTH_SHORT).show()
            return
        }
        prefs.relayList = prefs.relayList + url
        check(listOf(url))
    }

    private fun show() {
        val list = findViewById<LinearLayout>(R.id.relayList)
        list.removeAllViews()
        val all = prefs.relayList
        val off = prefs.disabledRelays
        all.forEachIndexed { i, url ->
            val v = LayoutInflater.from(this).inflate(R.layout.item_relay, list, false)
            val enabled = url !in off
            val state = states[url]

            v.findViewById<TextView>(R.id.url).text = url.removePrefix("wss://").removePrefix("ws://")
            v.findViewById<TextView>(R.id.state).text = when {
                !enabled -> str(R.string.disabled)
                state == null && url in states -> str(R.string.checking)
                state == true -> str(R.string.connected)
                state == false -> str(R.string.disconnected)
                else -> ""
            }
            val color = when {
                enabled && state == true -> 0xFF7CB342.toInt()
                enabled && state == false -> 0xFFE57373.toInt()
                else -> 0xFF9AA3B2.toInt()
            }
            (v.findViewById<View>(R.id.dot).background.mutate() as GradientDrawable).setColor(color)
            v.alpha = if (enabled && state != false) 1f else 0.6f

            val toggle = v.findViewById<Switch>(R.id.toggle)
            toggle.isChecked = enabled
            toggle.setOnCheckedChangeListener { btn, on ->
                if (!on && prefs.relays.size <= 1) {
                    Toast.makeText(this, R.string.relay_min_on, Toast.LENGTH_SHORT).show()
                    btn.isChecked = true
                    return@setOnCheckedChangeListener
                }
                prefs.disabledRelays = if (on) prefs.disabledRelays - url else prefs.disabledRelays + url
                if (on) check(listOf(url)) else show()
            }

            val remove = v.findViewById<ImageButton>(R.id.remove)
            if (url in Prefs.LOCKED_RELAYS) {
                remove.visibility = View.GONE
                v.findViewById<View>(R.id.removeSpace).visibility = View.VISIBLE
            } else {
                remove.setOnClickListener {
                    if (prefs.relays.size <= 1 && enabled) {
                        Toast.makeText(this, R.string.relay_min_on, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    AlertDialog.Builder(this)
                        .setMessage(str(R.string.remove_q, url))
                        .setPositiveButton(R.string.remove) { _, _ ->
                            prefs.relayList = prefs.relayList - url
                            prefs.disabledRelays = prefs.disabledRelays - url
                            states.remove(url)
                            show()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
            }
            list.addView(v)
            if (i < all.lastIndex) {
                val sep = View(this)
                sep.setBackgroundColor(getColor(R.color.line))
                list.addView(sep, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
            }
        }
        showSummary()
    }

    private fun showSummary() {
        val active = prefs.relays
        val checked = active.filter { states[it] != null }
        val up = active.count { states[it] == true }
        val title = findViewById<TextView>(R.id.summaryTitle)
        val text = findViewById<TextView>(R.id.summaryText)
        if (checked.isEmpty()) {
            title.text = str(R.string.relays_summary_n, active.size)
            text.text = if (active.any { it in states }) str(R.string.checking) else str(R.string.relays_unknown)
        } else {
            title.text = str(R.string.relays_summary, up, active.size)
            text.text = str(if (up >= 2) R.string.relays_ok else R.string.relays_low)
        }
    }

    private fun check(urls: List<String>) {
        for (url in urls) {
            states[url] = null
            scope.launch {
                val n = withContext(Dispatchers.IO) { NostrClient.ping(url) }
                states[url] = n != null
                show()
            }
        }
        show()
    }
}

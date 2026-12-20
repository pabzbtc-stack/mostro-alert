package com.pabz.mostroalert

import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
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
    /** Tiempo de respuesta de la última comprobación (ms). */
    private val latency = HashMap<String, Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_relays)
        prefs = Prefs(this)

        findViewById<View>(R.id.add).setOnClickListener { askNewRelay() }
        // Deslizar a la derecha la casilla de arriba abre las opciones (comprobar / restaurar).
        val card = findViewById<View>(R.id.summaryCard)
        val parent = card.parent as android.view.ViewGroup
        val index = parent.indexOfChild(card)
        parent.removeViewAt(index)
        parent.addView(Swipe.wrap(card,
            onRight = { reset -> reset(); showOptions() },
            rightIcon = R.drawable.ic_settings, rightColor = Swipe.ORANGE), index)
        check(prefs.relays)
    }

    /** Pop up con las opciones de la lista: comprobar la conexión y restaurar los relays de fábrica. */
    private fun showOptions() {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        lateinit var dlg: AlertDialog
        fun option(bg: Int, icon: Int, label: Int, action: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
            addView(ImageButton(this@RelaysActivity).apply {
                background = getDrawable(bg); setImageResource(icon); contentDescription = str(label)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setPadding(dp(16), dp(16), dp(16), dp(16))
                setOnClickListener { dlg.dismiss(); action() }
            }, LinearLayout.LayoutParams(dp(64), dp(64)))
            addView(TextView(this@RelaysActivity).apply {
                text = str(label); textSize = 12f; setTextColor(getColor(R.color.muted))
                gravity = android.view.Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(4))
            addView(option(R.drawable.btn_primary, R.drawable.ic_refresh_white, R.string.check_connection) {
                states.clear(); check(prefs.relays)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(option(R.drawable.btn_sell, R.drawable.ic_restore_white, R.string.reset_relays) {
                AlertDialog.Builder(this@RelaysActivity)
                    .setTitle(R.string.reset_relays)
                    .setMessage(R.string.reset_relays_q)
                    .setPositiveButton(R.string.reset_relays_ok) { _, _ ->
                        prefs.resetRelays()
                        states.clear()
                        check(prefs.relayList)
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        dlg = AlertDialog.Builder(this)
            .setTitle(R.string.relays_options)
            .setView(row)
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Pop up con la información pública del relay (NIP-11) y el estado de la conexión. */
    private fun showInfo(url: String) {
        val d = resources.displayMetrics.density
        val text = TextView(this).apply {
            textSize = 14f; setTextColor(getColor(R.color.text)); setTextIsSelectable(true)
            setLineSpacing(0f, 1.15f)
            setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
            text = str(R.string.checking)
        }
        AlertDialog.Builder(this)
            .setTitle(url.removePrefix("wss://").removePrefix("ws://"))
            .setView(android.widget.ScrollView(this).apply { addView(text) })
            .setPositiveButton(R.string.close, null)
            .show()
        scope.launch {
            val info = withContext(Dispatchers.IO) { NostrClient.relayInfo(url) }
            val sb = android.text.SpannableStringBuilder()
            fun line(label: Int, value: String?) {
                if (value.isNullOrBlank() || value == "null") return
                if (sb.isNotEmpty()) sb.append("\n")
                val start = sb.length
                sb.append(str(label)).append(": ")
                sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, sb.length, 0)
                sb.append(value)
            }
            val enabled = url !in prefs.disabledRelays
            line(R.string.ri_state, when {
                !enabled -> str(R.string.disabled)
                states[url] == true -> str(R.string.connected) + (latency[url]?.let { " · $it ms" } ?: "")
                states[url] == false -> str(R.string.disconnected)
                else -> str(R.string.checking)
            })
            line(R.string.ri_url, url)
            if (url in Prefs.LOCKED_RELAYS) line(R.string.ri_default, str(R.string.ri_default_yes))
            if (info == null) {
                line(R.string.ri_info, str(R.string.ri_no_info))
            } else {
                line(R.string.ri_name, info.optString("name"))
                line(R.string.ri_desc, info.optString("description"))
                line(R.string.ri_software, listOf(info.optString("software").substringAfterLast("/"), info.optString("version"))
                    .filter { it.isNotBlank() }.joinToString(" "))
                info.optJSONArray("supported_nips")?.let { a ->
                    line(R.string.ri_nips, (0 until a.length()).map { a.opt(it).toString() }.joinToString(", "))
                }
                line(R.string.ri_contact, info.optString("contact"))
                line(R.string.ri_pubkey, info.optString("pubkey").let { if (it.length > 20) it.take(10) + "…" + it.takeLast(8) else it })
                info.optJSONObject("limitation")?.let { l ->
                    val bits = buildList {
                        if (l.optBoolean("payment_required")) add(str(R.string.ri_paid))
                        if (l.optBoolean("auth_required")) add(str(R.string.ri_auth))
                        if (l.has("max_message_length")) add(str(R.string.ri_max_msg, l.optInt("max_message_length") / 1024))
                        if (l.has("max_subscriptions")) add(str(R.string.ri_max_subs, l.optInt("max_subscriptions")))
                    }
                    line(R.string.ri_limits, bits.joinToString(" · ").ifEmpty { str(R.string.ri_free) })
                } ?: line(R.string.ri_limits, str(R.string.ri_free))
                info.optJSONArray("relay_countries")?.let { a ->
                    line(R.string.ri_countries, (0 until a.length()).map { a.optString(it) }.joinToString(", "))
                }
                line(R.string.ri_web, info.optString("posting_policy").ifBlank { null })
            }
            text.text = sb
        }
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

            // Pulsación larga: información del relay.
            v.setOnLongClickListener { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); showInfo(url); true }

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
                val t0 = System.currentTimeMillis()
                val n = withContext(Dispatchers.IO) { NostrClient.ping(url) }
                states[url] = n != null
                if (n != null) latency[url] = System.currentTimeMillis() - t0
                show()
            }
        }
        show()
    }
}

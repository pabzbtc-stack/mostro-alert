package com.pabz.mostroalert

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RelaysActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private val states = HashMap<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_relays)
        prefs = Prefs(this)

        val input = findViewById<EditText>(R.id.newRelay)
        findViewById<Button>(R.id.add).setOnClickListener {
            var url = input.text.toString().trim().removeSuffix("/")
            if (url.isEmpty()) return@setOnClickListener
            if (!url.startsWith("wss://") && !url.startsWith("ws://")) url = "wss://$url"
            if (url in prefs.relayList) {
                Toast.makeText(this, R.string.relay_exists, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.relayList = prefs.relayList + url
            input.setText("")
            show()
            check(listOf(url))
        }
        findViewById<Button>(R.id.reset).setOnClickListener {
            prefs.relaysText = Prefs.DEFAULT_RELAYS
            states.clear()
            show()
        }
        findViewById<Button>(R.id.check).setOnClickListener { check(prefs.relayList) }
        show()
    }

    private fun show() {
        val list = findViewById<LinearLayout>(R.id.relayList)
        list.removeAllViews()
        for (url in prefs.relayList) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_relay, list, false)
            v.findViewById<TextView>(R.id.url).text = url
            states[url]?.let {
                val st = v.findViewById<TextView>(R.id.state)
                st.text = it
                st.visibility = View.VISIBLE
            }
            v.findViewById<ImageButton>(R.id.remove).setOnClickListener {
                if (prefs.relayList.size <= 1) {
                    Toast.makeText(this, R.string.relay_min, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                AlertDialog.Builder(this)
                    .setMessage(str(R.string.remove_q, url))
                    .setPositiveButton(R.string.remove) { _, _ ->
                        prefs.relayList = prefs.relayList - url
                        show()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            list.addView(v)
        }
    }

    private fun check(urls: List<String>) {
        for (url in urls) {
            states[url] = str(R.string.checking)
            scope.launch {
                val n = withContext(Dispatchers.IO) { NostrClient.ping(url) }
                states[url] = if (n == null) str(R.string.relay_down) else str(R.string.relay_up, n)
                show()
            }
        }
        show()
    }
}

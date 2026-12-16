package com.pabz.mostroalert

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Crear o editar una alarma con sus propios parámetros. */
class AlarmEditActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: Prefs
    private lateinit var form: FilterForm
    private lateinit var alarm: Alarm
    private var isNew = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alarm)
        prefs = Prefs(this)

        val existing = intent.getStringExtra(EXTRA_ID)?.let { id -> prefs.alarms.firstOrNull { it.id == id } }
        isNew = existing == null
        alarm = existing ?: Alarm(
            name = "Alarma ${prefs.alarms.size + 1}",
            spec = if (intent.getBooleanExtra(EXTRA_FROM_SEARCH, false)) prefs.searchSpec else FilterSpec(),
        )
        title = if (isNew) "Nueva alarma" else alarm.name

        findViewById<EditText>(R.id.name).setText(alarm.name)
        findViewById<Switch>(R.id.enabled).isChecked = alarm.enabled
        form = FilterForm(this, findViewById(R.id.form), scope)
        form.load(alarm.spec)

        findViewById<Button>(R.id.save).setOnClickListener { save() }
        findViewById<Button>(R.id.preview).setOnClickListener { preview() }
        val delete = findViewById<Button>(R.id.delete)
        delete.visibility = if (isNew) View.GONE else View.VISIBLE
        delete.setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("¿Borrar la alarma \"${alarm.name}\"?")
                .setPositiveButton("Borrar") { _, _ -> prefs.deleteAlarm(alarm.id); finish() }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun current() = alarm.copy(
        name = findViewById<EditText>(R.id.name).text.toString().trim().ifEmpty { "Alarma" },
        enabled = findViewById<Switch>(R.id.enabled).isChecked,
        spec = form.read(),
    )

    private fun save() {
        prefs.saveAlarm(current())
        if (prefs.alarms.any { it.enabled } && !prefs.enabled) {
            Toast.makeText(this, "Alarma guardada. Activa \"Vigilar órdenes nuevas\" para recibir avisos.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Alarma guardada", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    private fun preview() {
        val summary = findViewById<TextView>(R.id.previewSummary)
        val list = findViewById<LinearLayout>(R.id.previewList)
        summary.visibility = View.VISIBLE
        summary.text = "Consultando relays…"
        list.removeAllViews()
        val f = form.read().toFilters()
        scope.launch {
            val res = withContext(Dispatchers.IO) { NostrClient.fetchPending(prefs.relays) }
            val matching = res.orders.filter { f.matches(it) }
            summary.text = "${matching.size} órdenes actuales cumplen esta alarma. Solo avisará de las nuevas."
            OrderViews.fill(this@AlarmEditActivity, list, matching, prefs.relays)
        }
    }

    companion object {
        const val EXTRA_ID = "alarm_id"
        const val EXTRA_FROM_SEARCH = "from_search"
    }
}

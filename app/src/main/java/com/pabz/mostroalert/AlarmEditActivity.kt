package com.pabz.mostroalert

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Crear o editar una alarma con sus propios parámetros. */
class AlarmEditActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private lateinit var form: FilterForm
    private lateinit var alarm: Alarm
    private var isNew = true
    private var notifyOn = true
    private var soundOn = true
    private var vibrateOn = true

    /** En una alerta ya guardada, cada cambio de los iconos se guarda al momento (solo los iconos). */
    private fun saveToggles() {
        if (isNew) return
        val stored = prefs.alarms.firstOrNull { it.id == alarm.id } ?: return
        val any = notifyOn || soundOn || vibrateOn
        val updated = stored.copy(
            enabled = any,
            notify = if (any) notifyOn else stored.notify,
            sound = if (any) soundOn else stored.sound,
            vibrate = if (any) vibrateOn else stored.vibrate,
        )
        prefs.saveAlarm(updated)
        alarm = alarm.copy(notify = updated.notify, sound = updated.sound, vibrate = updated.vibrate)
        Scheduler.sync(this)
    }

    /** Icono que se enciende (naranja) o apaga (gris) al pulsarlo. */
    private fun setupToggle(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
        val b = findViewById<android.widget.ImageButton>(id)
        fun paint() {
            b.imageTintList = android.content.res.ColorStateList.valueOf(
                if (get()) getColor(R.color.orange) else 0xFF9E9E9E.toInt()
            )
            b.alpha = if (get()) 1f else 0.7f
        }
        paint()
        b.setOnClickListener {
            set(!get())
            paint()
            saveToggles()
            val name = b.contentDescription
            Toast.makeText(this, str(if (get()) R.string.toggle_on else R.string.toggle_off, name) +
                if (isNew) "" else " · " + str(R.string.saved_short), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alarm)
        prefs = Prefs(this)

        val existing = intent.getStringExtra(EXTRA_ID)?.let { id -> prefs.alarms.firstOrNull { it.id == id } }
        isNew = existing == null
        alarm = existing ?: Alarm(
            name = str(R.string.alarm_n, prefs.alarms.size + 1),
            spec = if (intent.getBooleanExtra(EXTRA_FROM_SEARCH, false)) prefs.searchSpec else FilterSpec(),
        )
        title = if (isNew) str(R.string.new_alarm) else alarm.name

        findViewById<EditText>(R.id.name).setText(alarm.name)
        // Una alerta desactivada desde la lista se muestra con los tres iconos apagados.
        notifyOn = alarm.enabled && alarm.notify
        soundOn = alarm.enabled && alarm.sound
        vibrateOn = alarm.enabled && alarm.vibrate
        setupToggle(R.id.notify, { notifyOn }) { notifyOn = it }
        setupToggle(R.id.sound, { soundOn }) { soundOn = it }
        setupToggle(R.id.vibrate, { vibrateOn }) { vibrateOn = it }
        form = FilterForm(this, findViewById(R.id.form), scope)
        form.load(alarm.spec)

        findViewById<Button>(R.id.save).setOnClickListener { save() }
        val delete = findViewById<Button>(R.id.delete)
        delete.visibility = if (isNew) View.GONE else View.VISIBLE
        delete.setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage(str(R.string.delete_alarm_q, alarm.name))
                .setPositiveButton(R.string.delete) { _, _ -> prefs.deleteAlarm(alarm.id); Scheduler.sync(this); finish() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun current() = alarm.copy(
        name = findViewById<EditText>(R.id.name).text.toString().trim().ifEmpty { str(R.string.alarm) },
        // Con los tres apagados la alerta queda desactivada; se guardan tal cual.
        enabled = notifyOn || soundOn || vibrateOn,
        notify = if (notifyOn || soundOn || vibrateOn) notifyOn else alarm.notify,
        sound = if (notifyOn || soundOn || vibrateOn) soundOn else alarm.sound,
        vibrate = if (notifyOn || soundOn || vibrateOn) vibrateOn else alarm.vibrate,
        spec = form.read(),
    )

    private fun save() {
        prefs.saveAlarm(current())
        Scheduler.sync(this, startSoon = true)
        if (prefs.alarms.any { it.enabled } && !prefs.enabled) {
            Toast.makeText(this, R.string.alarm_saved_enable, Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, R.string.alarm_saved, Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    companion object {
        const val EXTRA_ID = "alarm_id"
        const val EXTRA_FROM_SEARCH = "from_search"
    }
}

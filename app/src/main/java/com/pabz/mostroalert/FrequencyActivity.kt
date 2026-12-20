package com.pabz.mostroalert

import android.os.Bundle
import android.widget.FrameLayout

class FrequencyActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_frequency)
        val prefs = Prefs(this)
        val current = if (prefs.intervalMinutes == 0) 0 else INTERVALS.firstOrNull { it >= prefs.intervalMinutes } ?: INTERVALS.last()
        // Rueda para elegir cada cuánto se revisan los relays.
        val wheel = WheelPicker(this, 0, INTERVALS.lastIndex, INTERVALS.indexOf(current),
            { i -> label(this, INTERVALS[i]) },
            { i -> getColor(if (INTERVALS[i] == 0) R.color.muted else R.color.text) })
        findViewById<FrameLayout>(R.id.wheel).addView(wheel)
        // Sin alertas activas no hay nada que revisar: la frecuencia queda desactivada.
        val active = prefs.hasActiveAlarms
        wheel.isEnabled = active
        wheel.alpha = if (active) 1f else 0.4f
        findViewById<android.widget.TextView>(R.id.inactive).visibility =
            if (active) android.view.View.GONE else android.view.View.VISIBLE
        val save = Runnable { Scheduler.sync(this) }
        wheel.onChange = { i ->
            prefs.intervalMinutes = INTERVALS[i]
            // Se reprograma cuando la rueda se para, no en cada número que pasa.
            wheel.removeCallbacks(save)
            wheel.postDelayed(save, 400)
        }
    }

    companion object {
        /** 0 = no buscar en segundo plano. */
        val INTERVALS = listOf(0, 1, 2, 3, 5, 10, 15, 30, 60, 120, 360)
        fun label(c: android.content.Context, m: Int): String = when {
            m == 0 -> c.str(R.string.freq_never)
            m == 1 -> c.str(R.string.min_1)
            m < 60 -> c.str(R.string.min_n, m)
            m == 60 -> c.str(R.string.hour_1)
            else -> c.str(R.string.hour_n, m / 60)
        }
    }
}

package com.pabz.mostroalert

import android.os.Bundle
import android.widget.RadioButton
import android.widget.RadioGroup

class FrequencyActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_frequency)
        val prefs = Prefs(this)
        val group = findViewById<RadioGroup>(R.id.options)
        val current = if (prefs.intervalMinutes == 0) 0 else INTERVALS.firstOrNull { it >= prefs.intervalMinutes } ?: INTERVALS.last()
        INTERVALS.forEachIndexed { i, minutes ->
            val rb = RadioButton(this)
            rb.id = 1000 + i
            rb.text = label(this, minutes)
            rb.textSize = 16f
            rb.setTextColor(getColor(R.color.text))
            rb.minHeight = (44 * resources.displayMetrics.density).toInt()
            group.addView(rb)
            if (minutes == current) rb.isChecked = true
        }
        // Sin alertas activas no hay nada que revisar: la frecuencia queda desactivada.
        val active = prefs.hasActiveAlarms
        for (k in 0 until group.childCount) group.getChildAt(k).isEnabled = active
        findViewById<android.widget.TextView>(R.id.inactive).visibility =
            if (active) android.view.View.GONE else android.view.View.VISIBLE
        group.setOnCheckedChangeListener { _, id ->
            prefs.intervalMinutes = INTERVALS[id - 1000]
            Scheduler.sync(this)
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

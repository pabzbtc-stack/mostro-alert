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
        val current = INTERVALS.firstOrNull { it >= prefs.intervalMinutes } ?: INTERVALS.last()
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
        group.setOnCheckedChangeListener { _, id ->
            prefs.intervalMinutes = INTERVALS[id - 1000]
            if (prefs.enabled) Scheduler.scheduleNext(this)
        }
    }

    companion object {
        val INTERVALS = listOf(1, 2, 3, 5, 10, 15, 30, 60, 120, 360)
        fun label(c: android.content.Context, m: Int): String = when {
            m == 1 -> c.str(R.string.min_1)
            m < 60 -> c.str(R.string.min_n, m)
            m == 60 -> c.str(R.string.hour_1)
            else -> c.str(R.string.hour_n, m / 60)
        }
    }
}

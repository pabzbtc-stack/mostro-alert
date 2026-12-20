package com.pabz.mostroalert

import android.app.Activity
import android.app.AlertDialog
import android.widget.FrameLayout

/** Pop up para elegir una moneda con una rueda (en toda la app, en lugar de una lista). */
object CurrencyWheel {
    fun pick(
        a: Activity, title: Int, options: List<String>, current: String?,
        neutral: Pair<Int, () -> Unit>? = null,
        onPick: (String) -> Unit,
    ) {
        if (options.isEmpty()) return
        val d = a.resources.displayMetrics.density
        val start = options.indexOf(current).coerceAtLeast(0)
        val wheel = WheelPicker(a, 0, options.lastIndex, start, { i -> Currencies.label(options[i]) },
            { a.getColor(R.color.text) }, rowDp = 44, visible = 5)
        val box = FrameLayout(a).apply {
            setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), 0)
            addView(wheel)
        }
        val b = AlertDialog.Builder(a)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ -> onPick(options[wheel.value]) }
            .setNegativeButton(R.string.cancel, null)
        neutral?.let { (label, action) -> b.setNeutralButton(label) { _, _ -> action() } }
        b.show()
    }
}

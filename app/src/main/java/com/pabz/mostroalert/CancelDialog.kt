package com.pabz.mostroalert

import android.app.AlertDialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * Pop up para programar la cancelación de una orden publicada.
 * Izquierda: CUENTA ATRÁS (horas y minutos). Derecha: LÍMITE DE PRECIO (% de subida y de bajada).
 * Se puede usar uno, otro o los dos; la orden se cancela con lo que ocurra primero.
 */
object CancelDialog {
    private const val GREEN = 0xFF43A047.toInt()
    private const val RED = 0xFFE53935.toInt()

    /** Para una orden ya publicada: guarda o quita su plan de cancelación. */
    fun show(a: BaseActivity, o: Order, onDone: () -> Unit) {
        val old = CancelPlans.get(a, o.id)
        show(a, o.currency, o.amountWithCurrency, old,
            onSave = { dl, up, down, ref ->
                CancelPlans.put(a, CancelPlan(o.id, o.pubkey, o.currency, dl, up, down, ref, System.currentTimeMillis()))
            },
            onRemove = { CancelPlans.remove(a, o.id) },
            onDone = onDone)
    }

    /**
     * El pop up en sí, para cualquier orden (también una que aún no se ha publicado).
     * [onSave] recibe el plazo (ms o null), los % de subida y bajada (0 = sin límite) y el precio de referencia.
     */
    fun show(
        a: BaseActivity, currency: String, amountText: String, old: CancelPlan?,
        onSave: (deadline: Long?, upPct: Int, downPct: Int, refPrice: Double) -> Unit,
        onRemove: () -> Unit,
        onDone: () -> Unit,
        /** Al crear una orden: la programación decide cuándo se PUBLICA (textos de publicar). */
        forPublish: Boolean = false,
    ) {
        val title = if (forPublish) R.string.ps_title else R.string.cp_title
        val tTime = if (forPublish) R.string.ps_time_text else R.string.cp_time_text
        val tBoth = if (forPublish) R.string.ps_price_both else R.string.cp_price_both
        val tUp = if (forPublish) R.string.ps_price_up else R.string.cp_price_up
        val tDown = if (forPublish) R.string.ps_price_down else R.string.cp_price_down
        val tSum = if (forPublish) R.string.ps_sum else R.string.cp_sum
        val tNone = if (forPublish) R.string.ps_sum_none else R.string.cp_sum_none
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val prefs = Prefs(a)
        var price: Double? = prefs.cachedPrices[currency]
        val muted = a.getColor(R.color.muted)

        // Valores de partida: el plan que ya había (tiempo que le queda) o nada.
        val leftMin = old?.deadline?.let { ((it - System.currentTimeMillis() + 59_999) / 60_000).toInt().coerceAtLeast(0) } ?: 0
        val hours = WheelPicker(a, 0, 72, leftMin / 60, { it.toString() }, { a.getColor(R.color.text) }, rowDp = 32, visible = 5)
        val mins = WheelPicker(a, 0, 59, leftMin % 60, { it.toString().padStart(2, '0') }, { a.getColor(R.color.text) }, rowDp = 32, visible = 5)
        val up = WheelPicker(a, 0, 50, old?.upPct ?: 0,
            { if (it == 0) "▲ —" else "▲ +$it %" }, { if (it == 0) muted else GREEN }, rowDp = 30, visible = 3)
        val down = WheelPicker(a, 0, 50, old?.downPct ?: 0,
            { if (it == 0) "▼ —" else "▼ −$it %" }, { if (it == 0) muted else RED }, rowDp = 30, visible = 3)

        fun small(t: String = "", size: Float = 12f, color: Int = muted) = TextView(a).apply {
            text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        }
        fun header(res: Int) = small(a.str(res), 13f, Swipe.ORANGE).apply {
            typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.05f
        }
        fun box() = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = a.getDrawable(R.drawable.picker_bg)
            setPadding(dp(6), dp(10), dp(6), dp(10))
        }
        fun column(label: Int, wheel: View) = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(small(a.str(label)))
            addView(wheel)
        }

        val timeText = small()
        val left = box().apply {
            addView(header(R.string.cp_time_title))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(column(R.string.cp_hours, hours), LinearLayout.LayoutParams(0, -2, 1f))
                addView(column(R.string.cp_minutes, mins), LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            // El texto va al final de la casilla, alineado con el de la derecha.
            addView(View(a), LinearLayout.LayoutParams(-1, 0, 1f))
            addView(timeText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        val priceText = small()
        val right = box().apply {
            addView(header(R.string.cp_price_title))
            addView(column(R.string.cp_if_up, up), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            addView(column(R.string.cp_if_down, down), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            addView(View(a), LinearLayout.LayoutParams(-1, 0, 1f))
            addView(priceText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        val summary = small(size = 14f, color = a.getColor(R.color.text)).apply {
            background = a.getDrawable(R.drawable.picker_bg)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        fun deadline(): Long? {
            val m = hours.value * 60 + mins.value
            return if (m == 0) null else System.currentTimeMillis() + m * 60_000L
        }
        fun whenText(t: Long): String {
            val cal = Calendar.getInstance()
            val today = cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)
            cal.timeInMillis = t
            val day = if ((cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)) == today) a.str(R.string.cp_today)
                else a.str(R.string.cp_on_date, DateFormat.getDateInstance(DateFormat.SHORT).format(Date(t)))
            return a.str(R.string.cp_when, day, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t)))
        }
        fun refresh() {
            val dl = deadline()
            timeText.text = if (dl == null) a.str(R.string.cp_time_off) else a.str(tTime, whenText(dl))
            val p = price
            val upP = if (up.value > 0 && p != null) CancelPlans.money(p * (1 + up.value / 100.0), currency) else null
            val downP = if (down.value > 0 && p != null) CancelPlans.money(p * (1 - down.value / 100.0), currency) else null
            priceText.text = when {
                up.value == 0 && down.value == 0 -> a.str(R.string.cp_price_off)
                p == null -> a.str(R.string.cp_price_unknown)
                upP != null && downP != null -> a.str(tBoth, upP, downP)
                upP != null -> a.str(tUp, upP)
                else -> a.str(tDown, downP ?: "")
            }
            val parts = buildList {
                if (dl != null) add(a.str(R.string.cp_sum_time, hours.value, mins.value, whenText(dl)))
                if (upP != null) add(a.str(R.string.cp_sum_up, upP))
                if (downP != null) add(a.str(R.string.cp_sum_down, downP))
            }
            summary.text = if (parts.isEmpty()) a.str(if (old != null) R.string.cp_sum_remove else tNone)
                else a.str(tSum, amountText, parts.joinToString(", " + a.str(R.string.cp_or) + " "))
        }
        listOf(hours, mins, up, down).forEach { it.onChange = { refresh() } }
        refresh()

        fun square(bg: Int, icon: Int, desc: Int) = ImageButton(a).apply {
            background = a.getDrawable(bg); setImageResource(icon); contentDescription = a.str(desc)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val ok = square(R.drawable.btn_buy, R.drawable.ic_check_white, R.string.cp_accept)
        val no = square(R.drawable.btn_sell, R.drawable.ic_close_white, R.string.cancel)
        val buttons = LinearLayout(a).apply {
            // A la derecha: cancelar y, en la esquina, aceptar.
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(no, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(14) })
            addView(ok, LinearLayout.LayoutParams(dp(64), dp(64)))
        }

        val content = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(16))
            addView(TextView(a).apply {
                text = a.str(title); textSize = 18f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(a.getColor(R.color.text)); gravity = Gravity.CENTER
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_clock_orange, 0, 0, 0)
                compoundDrawablePadding = dp(8)
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(left, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(5) })
                addView(right, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(5) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(summary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }
        val dlg = AlertDialog.Builder(a)
            .setView(ScrollView(a).apply { addView(content) })
            .setOnCancelListener { onDone() }
            .create()

        no.setOnClickListener { dlg.cancel() }
        ok.setOnClickListener {
            val dl = deadline()
            if (dl == null && up.value == 0 && down.value == 0) {
                if (forPublish) { Toast.makeText(a, R.string.ps_sum_none, Toast.LENGTH_LONG).show(); return@setOnClickListener }
                if (old != null) {
                    onRemove()
                    Toast.makeText(a, R.string.cp_removed, Toast.LENGTH_SHORT).show()
                }
                dlg.cancel(); return@setOnClickListener
            }
            val p = price
            if ((up.value > 0 || down.value > 0) && p == null) {
                Toast.makeText(a, R.string.cp_price_unknown, Toast.LENGTH_LONG).show(); return@setOnClickListener
            }
            // Los % se cuentan desde el precio de ahora (el que se ve en el pop up).
            val ref = p ?: 0.0
            onSave(dl, up.value, down.value, ref)
            if (!forPublish) Toast.makeText(a, R.string.cp_saved, Toast.LENGTH_LONG).show()
            BatteryPrompt.maybeAsk(a)
            if (forPublish) dlg.dismiss() else dlg.cancel()
        }
        dlg.show()
        dlg.window?.setLayout((a.resources.displayMetrics.widthPixels * 0.94).toInt(), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)

        // Precio de BTC al día para calcular los límites.
        a.scope.launch {
            val r = withContext(Dispatchers.IO) { try { NostrClient.fetchRates(prefs.relays, 4000) } catch (_: Exception) { null } }
            r?.prices?.get(currency)?.let {
                prefs.ratesCache = org.json.JSONObject().put("prices", org.json.JSONObject(r.prices as Map<*, *>))
                    .put("at", r.updatedAt).toString()
                price = it; refresh()
            }
        }
    }
}

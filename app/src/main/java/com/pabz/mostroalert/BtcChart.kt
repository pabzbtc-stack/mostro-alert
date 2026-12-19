package com.pabz.mostroalert

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Pop up con la gráfica del precio de bitcoin (24 h, 7 días, 30 días o 1 año) y algunos datos:
 * cambio, máximo y mínimo del periodo, volumen de las últimas 24 h y volumen medio diario (30 días).
 * Los datos vienen de la API pública de CoinGecko.
 */
object BtcChart {
    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

    class Series(val prices: List<Pair<Long, Double>>, val volumes: List<Pair<Long, Double>>)

    private fun fetch(currency: String, days: String): Series {
        val url = "https://api.coingecko.com/api/v3/coins/bitcoin/market_chart?vs_currency=${currency.lowercase()}&days=$days"
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            val o = JSONObject(r.body!!.string())
            fun list(key: String) = o.getJSONArray(key).let { a ->
                (0 until a.length()).map { i -> a.getJSONArray(i).let { it.getLong(0) to it.getDouble(1) } }
            }
            return Series(list("prices"), list("total_volumes"))
        }
    }

    fun show(a: Activity, scope: CoroutineScope, preferred: String) {
        val d = a.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(8), px(20), 0)
        }
        val ranges = listOf("1" to R.string.chart_24h, "7" to R.string.chart_7d, "30" to R.string.chart_30d, "365" to R.string.chart_1y)
        val group = RadioGroup(a).apply { orientation = RadioGroup.HORIZONTAL }
        ranges.forEachIndexed { i, (_, label) ->
            group.addView(RadioButton(a).apply {
                id = 7100 + i
                text = a.str(label)
                buttonDrawable = null
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.segment_bg)
                setTextColor(a.getColorStateList(R.color.segment_text))
                textSize = 13f
                layoutParams = RadioGroup.LayoutParams(0, px(36), 1f).apply { if (i > 0) marginStart = px(6) }
            })
        }
        root.addView(group)
        val chart = ChartView(a).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(200)).apply { topMargin = px(12) }
        }
        root.addView(chart)
        val info = TextView(a).apply {
            setTextColor(a.getColor(R.color.text))
            textSize = 14f
            setLineSpacing(px(3).toFloat(), 1f)
            setPadding(0, px(12), 0, px(4))
            text = a.str(R.string.chart_loading)
        }
        root.addView(info)

        val dlg = AlertDialog.Builder(a)
            .setTitle(R.string.chart_title)
            .setView(root)
            .setPositiveButton(R.string.close, null)
            .show()

        var currency = preferred
        var avgVolume: Double? = null
        fun money(v: Double): String {
            val nf = NumberFormat.getNumberInstance().apply { maximumFractionDigits = if (v >= 1000) 0 else 2 }
            return Currencies.format(nf.format(v), currency)
        }
        fun compact(v: Double): String =
            Currencies.format(android.icu.text.CompactDecimalFormat.getInstance(
                a.resources.configuration.locales[0], android.icu.text.CompactDecimalFormat.CompactStyle.SHORT
            ).apply { maximumFractionDigits = 1 }.format(v), currency)

        fun load(days: String) {
            info.text = a.str(R.string.chart_loading)
            chart.points = emptyList()
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    // Si CoinGecko no tiene la moneda elegida, se usa el dólar.
                    val month = async { runCatching { fetch(currency, "30") }.getOrNull() }
                    val main = runCatching { fetch(currency, days) }.getOrNull()
                        ?: runCatching { fetch("USD", days) }.getOrNull()?.also { currency = "USD" }
                    main to month.await()
                }
                if (!dlg.isShowing) return@launch
                val (s, month) = result
                if (s == null || s.prices.size < 2) {
                    info.text = a.str(R.string.chart_error)
                    return@launch
                }
                month?.volumes?.map { it.second }?.takeIf { it.isNotEmpty() }?.let { avgVolume = it.average() }
                chart.points = s.prices.map { it.second }
                val first = s.prices.first().second
                val last = s.prices.last().second
                val change = (last / first - 1) * 100
                val hi = s.prices.maxOf { it.second }
                val lo = s.prices.minOf { it.second }
                val vol24 = s.volumes.lastOrNull()?.second
                val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.prices.last().first))
                info.text = buildString {
                    append(a.str(R.string.chart_now, money(last), (if (change >= 0) "+" else "") + String.format("%.2f", change) + "%"))
                    append("\n").append(a.str(R.string.chart_hilo, money(hi), money(lo)))
                    if (vol24 != null) append("\n").append(a.str(R.string.chart_vol24, compact(vol24)))
                    avgVolume?.let { append("\n").append(a.str(R.string.chart_volavg, compact(it))) }
                    append("\n").append(a.str(R.string.chart_source, time))
                }
                chart.up = change >= 0
            }
        }
        group.setOnCheckedChangeListener { _, id -> load(ranges[id - 7100].first) }
        group.check(7100)
    }

    /** Línea del precio con un degradado debajo; marca el máximo y el mínimo. */
    private class ChartView(c: Context) : View(c) {
        var points: List<Double> = emptyList()
            set(v) { field = v; invalidate() }
        var up = true
            set(v) { field = v; invalidate() }
        private val d = c.resources.displayMetrics.density
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; strokeJoin = Paint.Join.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.getColor(R.color.line); strokeWidth = d }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            for (i in 0..3) canvas.drawLine(0f, h * i / 3, w, h * i / 3, grid)
            if (points.size < 2) return
            val min = points.min(); val max = points.max()
            val span = (max - min).takeIf { it > 0 } ?: 1.0
            val pad = 6 * d
            fun x(i: Int) = i * w / (points.size - 1)
            fun y(v: Double) = (pad + (1 - (v - min) / span) * (h - 2 * pad)).toFloat()
            val path = Path().apply {
                moveTo(0f, y(points[0]))
                for (i in 1 until points.size) lineTo(x(i), y(points[i]))
            }
            val color = if (up) 0xFF43A047.toInt() else 0xFFE53935.toInt()
            val area = Path(path).apply { lineTo(w, h); lineTo(0f, h); close() }
            fill.shader = LinearGradient(0f, 0f, 0f, h, (color and 0x00FFFFFF) or 0x55000000, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            canvas.drawPath(area, fill)
            line.color = color
            canvas.drawPath(path, line)
        }
    }
}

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
 * Los datos vienen de Kraken, Binance o CoinGecko (APIs públicas, sin cuenta): si una falla, se prueba la siguiente.
 */
object BtcChart {
    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

    /** Precios del periodo, volumen de 24 h y volumen medio diario (30 días), ya en la moneda [currency]. */
    class Series(
        val prices: List<Pair<Long, Double>>, val vol24: Double?, val avgVol: Double?,
        val currency: String, val source: String,
    )

    private fun get(url: String): String {
        val req = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "Mostrack/1.0 (Android)").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            return r.body!!.string()
        }
    }

    /** Velas: tiempo (ms), cierre y volumen en la moneda. */
    private class Candle(val t: Long, val close: Double, val quoteVol: Double)

    /** Intervalo de vela (minutos) y desde cuándo, para cada periodo. */
    private fun plan(days: Int): Pair<Int, Long> {
        val now = System.currentTimeMillis() / 1000
        val interval = when (days) { 1 -> 15; 7 -> 60; 30 -> 240; else -> 1440 }
        return interval to (now - days * 86400L)
    }

    private fun summarize(c: List<Candle>, daily: List<Candle>, hourlyLast24: List<Candle>, cur: String, src: String): Series {
        val vol24 = hourlyLast24.sumOf { it.quoteVol }.takeIf { it > 0 }
        val avg = daily.map { it.quoteVol }.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()
        return Series(c.map { it.t to it.close }, vol24, avg, cur, src)
    }

    // ---------- Kraken (USD, EUR, GBP, CAD, JPY, CHF, AUD) ----------
    private fun krakenCandles(cur: String, interval: Int, since: Long): List<Candle> {
        val o = JSONObject(get("https://api.kraken.com/0/public/OHLC?pair=XBT$cur&interval=$interval&since=$since"))
        val errs = o.optJSONArray("error")
        if (errs != null && errs.length() > 0) throw IllegalStateException(errs.toString())
        val res = o.getJSONObject("result")
        val key = res.keys().asSequence().first { it != "last" }
        val a = res.getJSONArray(key)
        // [time, open, high, low, close, vwap, volume, count]; el volumen viene en BTC.
        return (0 until a.length()).map { i ->
            val k = a.getJSONArray(i)
            Candle(k.getLong(0) * 1000, k.getString(4).toDouble(), k.getString(6).toDouble() * k.getString(5).toDouble())
        }
    }

    private fun kraken(cur: String, days: Int): Series {
        val now = System.currentTimeMillis() / 1000
        val (interval, since) = plan(days)
        val c = krakenCandles(cur, interval, since)
        val daily = runCatching { krakenCandles(cur, 1440, now - 30 * 86400L) }.getOrDefault(emptyList())
        val last24 = runCatching { krakenCandles(cur, 60, now - 86400L) }.getOrDefault(emptyList())
        return summarize(c, daily, last24, cur, "Kraken")
    }

    // ---------- Binance (muchas monedas; el dólar como USDT) ----------
    private fun binanceCandles(cur: String, interval: String, limit: Int): List<Candle> {
        val sym = "BTC" + if (cur == "USD") "USDT" else cur
        val a = org.json.JSONArray(get("https://api.binance.com/api/v3/klines?symbol=$sym&interval=$interval&limit=$limit"))
        // [openTime, open, high, low, close, volume, closeTime, quoteVolume, ...]
        return (0 until a.length()).map { i ->
            val k = a.getJSONArray(i)
            Candle(k.getLong(0), k.getString(4).toDouble(), k.getString(7).toDouble())
        }
    }

    private fun binance(cur: String, days: Int): Series {
        val c = when (days) {
            1 -> binanceCandles(cur, "15m", 96)
            7 -> binanceCandles(cur, "1h", 168)
            30 -> binanceCandles(cur, "4h", 180)
            else -> binanceCandles(cur, "1d", 365)
        }
        val daily = runCatching { binanceCandles(cur, "1d", 30) }.getOrDefault(emptyList())
        val last24 = runCatching { binanceCandles(cur, "1h", 24) }.getOrDefault(emptyList())
        return summarize(c, daily, last24, cur, "Binance")
    }

    // ---------- CoinGecko (casi todas las monedas) ----------
    private fun coingecko(cur: String, days: Int): Series {
        fun fetch(d: Int): JSONObject = JSONObject(get(
            "https://api.coingecko.com/api/v3/coins/bitcoin/market_chart?vs_currency=${cur.lowercase()}&days=$d"))
        fun list(o: JSONObject, key: String) = o.getJSONArray(key).let { a ->
            (0 until a.length()).map { i -> a.getJSONArray(i).let { it.getLong(0) to it.getDouble(1) } }
        }
        val o = fetch(days)
        val vols = list(o, "total_volumes")
        val month = if (days == 30) vols else runCatching { list(fetch(30), "total_volumes") }.getOrDefault(emptyList())
        return Series(list(o, "prices"), vols.lastOrNull()?.second, month.map { it.second }.takeIf { it.isNotEmpty() }?.average(), cur, "CoinGecko")
    }

    /** Prueba Kraken, Binance y CoinGecko con la moneda elegida y, si ninguno la tiene, en dólares. */
    fun fetchSeries(currency: String, days: Int): Series? {
        val sources = listOf(::kraken, ::binance, ::coingecko)
        for (cur in listOf(currency, "USD").distinct()) {
            for (src in sources) {
                val s = runCatching { src(cur, days) }.getOrNull()
                if (s != null && s.prices.size >= 2) return s
            }
        }
        return null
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

        fun money(v: Double, cur: String): String {
            val nf = NumberFormat.getNumberInstance().apply { maximumFractionDigits = if (v >= 1000) 0 else 2 }
            return Currencies.format(nf.format(v), cur)
        }
        fun compact(v: Double, cur: String): String =
            Currencies.format(android.icu.text.CompactDecimalFormat.getInstance(
                a.resources.configuration.locales[0], android.icu.text.CompactDecimalFormat.CompactStyle.SHORT
            ).apply { maximumFractionDigits = 1 }.format(v), cur)

        fun load(days: Int) {
            info.text = a.str(R.string.chart_loading)
            chart.points = emptyList()
            scope.launch {
                val s = withContext(Dispatchers.IO) { fetchSeries(preferred, days) }
                if (!dlg.isShowing) return@launch
                if (s == null) {
                    info.text = a.str(R.string.chart_error)
                    return@launch
                }
                val cur = s.currency
                chart.points = s.prices.map { it.second }
                val first = s.prices.first().second
                val last = s.prices.last().second
                val change = (last / first - 1) * 100
                val hi = s.prices.maxOf { it.second }
                val lo = s.prices.minOf { it.second }
                val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.prices.last().first))
                info.text = buildString {
                    append(a.str(R.string.chart_now, money(last, cur), (if (change >= 0) "+" else "") + String.format("%.2f", change) + "%"))
                    append("\n").append(a.str(R.string.chart_hilo, money(hi, cur), money(lo, cur)))
                    s.vol24?.let { append("\n").append(a.str(R.string.chart_vol24, compact(it, cur))) }
                    s.avgVol?.let { append("\n").append(a.str(R.string.chart_volavg, compact(it, cur))) }
                    append("\n").append(a.str(R.string.chart_source, s.source, time))
                }
                chart.up = change >= 0
            }
        }
        group.setOnCheckedChangeListener { _, id -> load(ranges[id - 7100].first.toInt()) }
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

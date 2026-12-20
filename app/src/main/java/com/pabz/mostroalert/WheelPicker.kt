package com.pabz.mostroalert

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Rueda de números enteros para elegir deslizando. Cada número se pinta con su propio color
 * ([colorOf]); el del centro es el elegido, más grande y entre dos líneas.
 */
class WheelPicker(
    c: Context,
    private val min: Int,
    private val max: Int,
    start: Int,
    private val label: (Int) -> String,
    private val colorOf: (Int) -> Int,
    /** Alto de cada fila (dp) y filas visibles: más pequeños para ruedas compactas. */
    rowDp: Int = 44,
    private val visible: Int = 5,
) : View(c) {
    private val d = c.resources.displayMetrics.density
    private val rowH = rowDp * d
    private val scale = rowDp / 44f
    /** Desplazamiento en píxeles: 0 = el valor [min] en el centro. */
    private var offset = (start.coerceIn(min, max) - min) * rowH
    private val scroller = OverScroller(c)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.getColor(R.color.line); strokeWidth = 1.5f * d }
    var onChange: ((Int) -> Unit)? = null

    val value: Int get() = (min + (offset / rowH).roundToInt()).coerceIn(min, max)

    private val maxOffset get() = (max - min) * rowH

    private val gestures = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            setOffset(offset + dy); return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            scroller.fling(0, offset.toInt(), 0, -vy.toInt(), 0, 0, 0, maxOffset.toInt())
            postInvalidateOnAnimation(); return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            // Tocar un número de arriba o abajo lo lleva al centro.
            val rows = ((e.y - height / 2f) / rowH).roundToInt()
            snapTo(value + rows); return true
        }
    })

    private fun setOffset(v: Float) {
        val before = value
        offset = v.coerceIn(0f, maxOffset)
        if (value != before) onChange?.invoke(value)
        invalidate()
    }

    private fun snapTo(v: Int) {
        val target = ((v.coerceIn(min, max) - min) * rowH).toInt()
        scroller.startScroll(0, offset.toInt(), 0, target - offset.toInt(), 220)
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        val handled = gestures.onTouchEvent(e)
        if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) && scroller.isFinished) {
            snapTo(value)
        }
        return handled || true
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            setOffset(scroller.currY.toFloat())
            if (scroller.isFinished && abs(offset - (value - min) * rowH) > 1) snapTo(value)
            else postInvalidateOnAnimation()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), (rowH * visible).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        canvas.drawLine(width * 0.2f, cy - rowH / 2, width * 0.8f, cy - rowH / 2, line)
        canvas.drawLine(width * 0.2f, cy + rowH / 2, width * 0.8f, cy + rowH / 2, line)
        val center = offset / rowH
        val first = (center - visible / 2 - 1).toInt().coerceAtLeast(0)
        val last = (center + visible / 2 + 1).toInt().coerceAtMost(max - min)
        for (i in first..last) {
            val dist = i - center
            val y = cy + dist * rowH
            val k = (1 - abs(dist) / (visible / 2f + 0.5f)).coerceIn(0f, 1f)
            text.textSize = (16 + 8 * k) * d * scale
            text.color = colorOf(min + i)
            text.alpha = (60 + 195 * k).toInt()
            val s = label(min + i)
            // Si el texto no cabe, se reduce para que entre entero.
            val w = text.measureText(s)
            if (w > width * 0.94f) text.textSize = text.textSize * width * 0.94f / w
            canvas.drawText(s, width / 2f, y - (text.descent() + text.ascent()) / 2, text)
        }
    }
}

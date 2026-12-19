package com.pabz.mostroalert

import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Fila deslizable: a la izquierda descubre una casilla roja con una papelera; a la derecha, una verde con un sobre.
 * La casilla es cuadrada, con bordes redondeados: solo confirma visualmente la acción. Pasado un tercio del ancho se llama a la acción con una función
 * para devolver la fila a su sitio. También gestiona el toque corto y la pulsación larga ([HOLD_MS]).
 */
object Swipe {
    private const val RED = 0xFFE53935.toInt()
    private const val GREEN = 0xFF43A047.toInt()
    const val ORANGE = 0xFFF7931A.toInt()

    fun wrap(
        row: View,
        onTap: (() -> Unit)? = null,
        onHold: (() -> Unit)? = null,
        onLeft: ((reset: () -> Unit) -> Unit)? = null,
        onRight: ((reset: () -> Unit) -> Unit)? = null,
        rightIcon: Int = R.drawable.ic_send_white,
        rightTinted: Boolean = true,
        rightOutlined: Boolean = false,
        rightColor: Int = GREEN,
        leftIcon: Int = R.drawable.ic_trash_white,
        leftTinted: Boolean = true,
        leftOutlined: Boolean = false,
        leftColor: Int = RED,
        /** Pulsación larga con la posición x (dentro de la fila) donde empezó. */
        onHoldAt: ((x: Float) -> Unit)? = null,
    ): View {
        val c = row.context
        val d = c.resources.displayMetrics.density
        val box = FrameLayout(c)
        // El margen de la fila pasa al contenedor, para que la casilla quede a su altura.
        val lp = row.layoutParams as? ViewGroup.MarginLayoutParams
        val outer = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (lp != null) {
            outer.setMargins(lp.leftMargin, lp.topMargin, lp.rightMargin, lp.bottomMargin)
            lp.setMargins(0, 0, 0, 0)
        }
        box.layoutParams = outer

        fun side(color: Int, icon: Int, gravity: Int, tinted: Boolean = true, outlined: Boolean = false) = FrameLayout(c).apply {
            // Rellena, o solo con borde (fondo transparente) para que el logo luzca.
            background = GradientDrawable().apply {
                if (outlined) { setColor(0); setStroke((9 * d).toInt(), color) } else setColor(color)
                cornerRadius = 14 * d
            }
            visibility = View.GONE
            // Los iconos de línea van en blanco; un logo (como el de Mostro) se deja con sus colores y algo más grande.
            val iconSize = ((if (tinted) 26 else 44) * d).toInt()
            addView(ImageView(c).apply {
                setImageResource(icon)
                if (tinted) setColorFilter(0xFFFFFFFF.toInt())
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
            })
            layoutParams = FrameLayout.LayoutParams(0, 0, gravity or Gravity.CENTER_VERTICAL)
        }
        val trash = side(leftColor, leftIcon, Gravity.END, leftTinted, leftOutlined)
        val send = side(rightColor, rightIcon, Gravity.START, rightTinted, rightOutlined)
        box.addView(trash)
        box.addView(send)
        box.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val gap = (6 * d).toInt()
        // Casilla cuadrada (tan alta como ancha, del alto de la fila) que aparece en el lado que queda libre.
        fun place(tx: Float) {
            row.translationX = tx
            val size = row.height
            trash.visibility = if (tx < -gap) View.VISIBLE else View.GONE
            send.visibility = if (tx > gap) View.VISIBLE else View.GONE
            for (b in listOf(trash, send)) {
                val p = b.layoutParams as FrameLayout.LayoutParams
                if (p.width != size || p.height != size) {
                    p.width = size; p.height = size
                    b.layoutParams = p
                    // Con borde, el logo ocupa casi toda la caja.
                    // Los logos (sin teñir) ocupan casi toda la caja.
                    val outlined = if (b === send) rightOutlined else leftOutlined
                    val logo = !(if (b === send) rightTinted else leftTinted)
                    if (outlined || logo) {
                        val icon = b.getChildAt(0)
                        val ip = icon.layoutParams as FrameLayout.LayoutParams
                        ip.width = (size * (if (outlined) 0.86f else 0.76f)).toInt(); ip.height = ip.width
                        icon.layoutParams = ip
                    }
                }
            }
        }
        val reset: () -> Unit = {
            row.animate().translationX(0f).setDuration(180)
                .setUpdateListener { place(row.translationX) }
                .withEndAction { place(0f) }.start()
        }

        val handler = Handler(Looper.getMainLooper())
        val slop = ViewConfiguration.get(c).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var downLocalX = 0f
        var fired = false
        var moved = false
        var swiping = false
        val pending = Runnable {
            fired = true
            row.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onHold?.invoke()
            onHoldAt?.invoke(downLocalX)
        }
        row.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; downLocalX = e.x
                    fired = false; moved = false; swiping = false
                    v.isPressed = true
                    if (onHold != null || onHoldAt != null) handler.postDelayed(pending, HOLD_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                        moved = true
                        v.isPressed = false
                        handler.removeCallbacks(pending)
                        val allowed = (dx < 0 && onLeft != null) || (dx > 0 && onRight != null)
                        if (!fired && allowed && Math.abs(dx) > Math.abs(dy)) {
                            swiping = true
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    if (swiping) {
                        val tx = when {
                            dx < 0 && onLeft != null -> dx
                            dx > 0 && onRight != null -> dx
                            else -> 0f
                        }
                        place(tx)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(pending)
                    v.isPressed = false
                    if (swiping) {
                        val tx = v.translationX
                        val limit = v.width * 0.33f
                        when {
                            tx < -limit -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLeft?.invoke(reset) }
                            tx > limit -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onRight?.invoke(reset) }
                            else -> reset()
                        }
                    } else if (!fired && !moved) onTap?.invoke()
                }
                else -> {
                    handler.removeCallbacks(pending)
                    v.isPressed = false
                    if (swiping) reset()
                }
            }
            true
        }
        return box
    }
}

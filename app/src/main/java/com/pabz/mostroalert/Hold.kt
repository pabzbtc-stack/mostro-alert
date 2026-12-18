package com.pabz.mostroalert

import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/** Tiempo de pulsación que abre las ventanas emergentes. */
const val HOLD_MS = 500L

/**
 * Ejecuta [action] al mantener pulsada la vista [HOLD_MS] sin moverse.
 * Un toque corto ejecuta [onTap], si se indica.
 */
fun View.onHold(onTap: (() -> Unit)? = null, onSwipeLeft: ((reset: () -> Unit) -> Unit)? = null, action: () -> Unit) {
    val handler = Handler(Looper.getMainLooper())
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var downX = 0f
    var downY = 0f
    var fired = false
    var moved = false
    var swiping = false
    var downRawX = 0f
    val back: () -> Unit = { animate().translationX(0f).setDuration(180).start() }
    val pending = Runnable {
        fired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        action()
    }
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downRawX = e.rawX
                fired = false; moved = false; swiping = false
                v.isPressed = true
                handler.postDelayed(pending, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downRawX
                if (!moved && (Math.abs(dx) > slop || Math.abs(e.y - downY) > slop)) {
                    moved = true
                    v.isPressed = false
                    handler.removeCallbacks(pending)
                    // Deslizar hacia la izquierda: la tarjeta sigue al dedo.
                    if (onSwipeLeft != null && !fired && dx < 0 && Math.abs(dx) > Math.abs(e.y - downY)) {
                        swiping = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                if (swiping) v.translationX = minOf(0f, dx)
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(pending)
                v.isPressed = false
                if (swiping) {
                    if (v.translationX < -v.width * 0.35f) {
                        v.animate().translationX(-v.width * 0.4f).setDuration(120).start()
                        onSwipeLeft?.invoke(back)
                    } else back()
                } else if (!fired && !moved) onTap?.invoke()
            }
            else -> {
                handler.removeCallbacks(pending)
                v.isPressed = false
                if (swiping) back()
            }
        }
        true
    }
}

package com.pabz.mostroalert

import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/** Tiempo de pulsación que abre las ventanas emergentes. */
const val HOLD_MS = 700L

/**
 * Ejecuta [action] al mantener pulsada la vista [HOLD_MS] sin moverse.
 * Un toque corto ejecuta [onTap], si se indica.
 */
fun View.onHold(onTap: (() -> Unit)? = null, action: () -> Unit) {
    val handler = Handler(Looper.getMainLooper())
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var downX = 0f
    var downY = 0f
    var fired = false
    var moved = false
    val pending = Runnable {
        fired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        action()
    }
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y
                fired = false; moved = false
                v.isPressed = true
                handler.postDelayed(pending, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE ->
                if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) {
                    moved = true
                    v.isPressed = false
                    handler.removeCallbacks(pending)
                }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(pending)
                v.isPressed = false
                if (!fired && !moved) onTap?.invoke()
            }
            else -> {
                handler.removeCallbacks(pending)
                v.isPressed = false
            }
        }
        true
    }
}

package com.pabz.mostroalert

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/** Marco tan alto como ancho: para las casillas cuadradas del formulario de búsqueda y alertas. */
class SquareFrame(c: Context, attrs: AttributeSet? = null) : FrameLayout(c, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }
}

package com.pabz.mostroalert

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Menú lateral a toda la altura que entra desde la derecha (como el de la app de Mostro, pero al otro lado). */
object SideMenu {
    fun show(activity: Activity) {
        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = activity.layoutInflater.inflate(R.layout.drawer, null)
        dlg.setContentView(root)

        val items = root.findViewById<LinearLayout>(R.id.drawerItems)
        fun item(icon: Int, label: Int, target: Class<*>) {
            val v = activity.layoutInflater.inflate(R.layout.drawer_item, items, false)
            v.findViewById<ImageView>(R.id.icon).setImageResource(icon)
            v.findViewById<TextView>(R.id.label).text = activity.str(label)
            v.setOnClickListener {
                dlg.dismiss()
                activity.startActivity(Intent(activity, target))
            }
            if (items.childCount > 0) {
                // Separador fino entre opciones, dentro de la caja
                items.addView(View(activity).apply {
                    setBackgroundColor(0x14FFFFFF)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        val m = (16 * activity.resources.displayMetrics.density).toInt()
                        marginStart = m; marginEnd = m
                    }
                })
            }
            items.addView(v)
        }
        item(R.drawable.ic_bell, R.string.alarms, AlarmsActivity::class.java)
        item(R.drawable.ic_chart, R.string.mostrak, MostrakActivity::class.java)
        item(R.drawable.ic_my_orders, R.string.my_orders, MyOrdersActivity::class.java)
        item(R.drawable.ic_publish, R.string.po_title, PublishActivity::class.java)
        item(R.drawable.ic_unpublished, R.string.up_title, UnpublishedActivity::class.java)
        item(R.drawable.ic_settings, R.string.settings, SettingsActivity::class.java)

        // Deslizar hacia la derecha lo cierra
        val detector = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (vx > 600 && Math.abs(vx) > Math.abs(vy)) { dlg.dismiss(); return true }
                return false
            }
        })
        root.setOnTouchListener { _, e -> detector.onTouchEvent(e) }

        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.END or Gravity.TOP)
            val w = (activity.resources.displayMetrics.widthPixels * 0.7).toInt()
            setLayout(w, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.3f)
            attributes = attributes.apply { windowAnimations = R.style.DrawerAnim }
        }
        dlg.setCanceledOnTouchOutside(true)
        dlg.show()
    }

}

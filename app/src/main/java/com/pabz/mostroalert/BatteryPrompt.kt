package com.pabz.mostroalert

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Si hay alertas que revisar y Android puede frenar la app en segundo plano, pregunta con un pop up
 * si se le deja funcionar. Solo una vez por cada vez que se abre la app, para no insistir.
 */
object BatteryPrompt {
    private var askedThisRun = false

    @SuppressLint("BatteryLife")
    fun maybeAsk(a: Activity) {
        if (askedThisRun || !Prefs(a).shouldRun) return
        val pm = a.getSystemService(PowerManager::class.java) ?: return
        if (pm.isIgnoringBatteryOptimizations(a.packageName)) return
        askedThisRun = true
        AlertDialog.Builder(a)
            .setTitle(R.string.battery_title)
            .setMessage(R.string.battery_text)
            .setPositiveButton(R.string.battery_allow) { _, _ ->
                try {
                    a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}")))
                } catch (_: Exception) {
                    a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
            .setNegativeButton(R.string.not_now, null)
            .show()
    }
}

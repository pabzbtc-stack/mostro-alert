package com.pabz.mostroalert

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (!Prefs(app).shouldRun) { Scheduler.sync(app); return }
        Scheduler.scheduleNext(app)
        val result = goAsync()
        val wl = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mostroalert:check")
        // Cancelar una orden en Mostro tarda más que una búsqueda: se da más margen si hay alguna programada.
        val budget = if (Prefs(app).hasCancelPlans) 40_000L else 9_500L
        wl.acquire(budget + 20_000)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(budget) { Checker.run(app) }
            } catch (_: Exception) {
            } finally {
                if (wl.isHeld) wl.release()
                result.finish()
            }
        }
    }
}

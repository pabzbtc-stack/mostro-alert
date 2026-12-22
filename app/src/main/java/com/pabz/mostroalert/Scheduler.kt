package com.pabz.mostroalert

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Build
import android.os.SystemClock

/** Programa la siguiente revisión con AlarmManager (funciona también con intervalos de 1 minuto). */
object Scheduler {
    private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 1, Intent(context, AlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun scheduleNext(context: Context, delayMs: Long? = null) {
        val prefs = Prefs(context)
        if (!prefs.shouldRun) { cancel(context); return }
        val am = context.getSystemService(AlarmManager::class.java)
        var wait = delayMs ?: (prefs.effectiveInterval * 60_000L)
        // Si una cancelación programada vence antes de la próxima revisión, se revisa justo entonces.
        listOfNotNull(CancelPlans.nextDeadline(context), Publisher.nextPubAt(context)).minOrNull()?.let { dl ->
            wait = minOf(wait, (dl - System.currentTimeMillis() + 3_000L).coerceAtLeast(5_000L))
        }
        val at = SystemClock.elapsedRealtime() + wait
        val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(context))
        } else {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(context))
        }
    }

    /**
     * Pone la app en marcha o la para del todo según haya alarmas activas.
     * Sin alarmas: se cancela la revisión programada y se desactiva el arranque con el móvil,
     * así la app no hace nada en segundo plano.
     */
    fun sync(context: Context, startSoon: Boolean = false) {
        val app = context.applicationContext
        val run = Prefs(app).shouldRun
        app.packageManager.setComponentEnabledSetting(
            ComponentName(app, BootReceiver::class.java),
            if (run) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
        if (run) scheduleNext(app, if (startSoon) 2_000L else null) else cancel(app)
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(pending(context))
    }
}

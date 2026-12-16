package com.pabz.mostroalert

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Prefs(context).shouldRun) Scheduler.scheduleNext(context.applicationContext, 60_000L)
        else Scheduler.sync(context)
    }
}

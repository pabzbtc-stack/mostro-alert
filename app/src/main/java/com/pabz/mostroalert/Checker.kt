package com.pabz.mostroalert

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.text.DateFormat
import java.util.Date

object Checker {
    private const val CHANNEL = "orders"
    private const val KEEP_SEEN_SECONDS = 3 * 24 * 3600L

    class Outcome(val all: List<Order>, val matching: List<Order>, val fresh: List<Order>, val okRelays: Int)

    /**
     * Descarga las órdenes, aplica filtros y notifica las nuevas.
     * La primera vez solo memoriza las órdenes existentes, para no lanzar un aluvión de avisos.
     */
    suspend fun run(context: Context, notify: Boolean = true): Outcome {
        val prefs = Prefs(context)
        val res = NostrClient.fetchPending(prefs.relays)
        val filters = prefs.filters
        val matching = res.orders.filter { filters.matches(it) }.sortedBy { it.createdAt }
        val now = System.currentTimeMillis() / 1000
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())

        if (res.okRelays == 0) {
            prefs.lastCheck = "$time · ningún relay respondió"
            return Outcome(emptyList(), emptyList(), emptyList(), 0)
        }

        prefs.remember(res.orders)
        val seen = prefs.seen
        val fresh = if (prefs.initialized) matching.filter { it.key !in seen } else emptyList()
        for (o in res.orders) seen[o.key] = now
        seen.entries.removeAll { now - it.value > KEEP_SEEN_SECONDS }
        prefs.seen = seen
        prefs.initialized = true

        if (notify) fresh.take(15).forEach { notifyOrder(context, it) }
        prefs.lastCheck = "$time · ${res.orders.size} órdenes, ${matching.size} cumplen filtros, " +
            "${fresh.size} nuevas · ${res.okRelays}/${prefs.relays.size} relays"
        return Outcome(res.orders, matching, fresh, res.okRelays)
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Órdenes nuevas", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    /** Intent para abrir la orden en la app de Mostro, si hay alguna app que lo admita. */
    fun mostroIntent(context: Context, o: Order): Intent? =
        o.source?.takeIf { it.startsWith("mostro:") }?.let {
            Intent(Intent.ACTION_VIEW, Uri.parse(it)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }?.takeIf { it.resolveActivity(context.packageManager) != null }

    private fun notifyOrder(context: Context, o: Order) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(context)

        val tap = mostroIntent(context, o) ?: Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(
            context, o.key.hashCode(), tap,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = "${o.actionText}: ${o.amountText} ${o.currency} (${o.premiumText})"
        val text = o.methods.joinToString(", ").ifEmpty { "Sin método indicado" } + " · " + o.node
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup("orders")
            .build()
        try {
            NotificationManagerCompat.from(context).notify(o.key.hashCode(), n)
        } catch (_: SecurityException) { }
    }
}

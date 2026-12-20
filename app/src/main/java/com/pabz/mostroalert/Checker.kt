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
    private const val MOSTRAK_EVERY_MS = 12 * 60 * 60 * 1000L
    const val CHANNEL = "orders_silent"
    private const val OLD_CHANNEL = "orders"
    private const val KEEP_SEEN_SECONDS = 3 * 24 * 3600L

    /**
     * Descarga las órdenes y avisa de cada orden nueva que cumpla alguna alarma activa.
     * La primera vez solo memoriza las órdenes existentes, para no lanzar un aluvión de avisos.
     */
    suspend fun run(appContext: Context) {
        val context = Localizer.wrap(appContext, withTheme = false)
        val prefs = Prefs(context)
        prefs.migrate()
        val res = NostrClient.fetchPending(prefs.relays)
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        if (res.okRelays == 0) {
            prefs.lastCheck = context.str(R.string.check_no_relay, time)
            return
        }
        prefs.remember(res.orders)

        // Cancelaciones programadas de tus órdenes publicadas (tiempo y/o precio).
        try { CancelPlans.process(context, res.orders) } catch (_: Exception) { }

        // Con «No buscar» solo se revisan las cancelaciones programadas, no las alertas.
        val alarms = prefs.alarms.filter { it.enabled && prefs.intervalMinutes > 0 }.map { it to it.spec.toFilters(prefs.effectiveTrusted) }
        var wantSound = false
        var wantVibrate = false
        val now = System.currentTimeMillis() / 1000
        val seen = prefs.seen
        val fresh = if (prefs.initialized) res.orders.filter { it.key !in seen } else emptyList()
        for (o in res.orders) seen[o.key] = now
        seen.entries.removeAll { now - it.value > KEEP_SEEN_SECONDS }
        prefs.seen = seen
        prefs.initialized = true

        // Si alguna alarma filtra por % de beneficio, se actualiza antes el precio de BTC.
        if (fresh.isNotEmpty() && alarms.any { it.second.usesGain }) {
            try {
                NostrClient.fetchRates(prefs.relays, 4000)?.let { r ->
                    prefs.ratesCache = org.json.JSONObject().put("prices", org.json.JSONObject(r.prices as Map<*, *>))
                        .put("at", r.updatedAt).toString()
                }
            } catch (_: Exception) { }
        }
        var sent = 0
        for (o in fresh.sortedBy { it.createdAt }) {
            val matched = alarms.filter { (_, f) -> f.matches(o) { x -> OrderViews.score(context, x) } }.map { it.first }
            if (matched.isEmpty()) continue
            val notifying = matched.filter { it.notify }
            if (notifying.isNotEmpty() && sent < 15) notifyOrder(context, o, notifying.map { it.name }, prefs.relays)
            sent++
            wantSound = wantSound || matched.any { it.sound }
            wantVibrate = wantVibrate || matched.any { it.vibrate }
        }
        prefs.lastCheck = context.str(
            R.string.check_result, time, res.orders.size, sent, res.okRelays, prefs.relays.size
        )

        // Un solo tono y una sola vibración por revisión, aunque haya varias órdenes.
        if (sent > 0 && (wantSound || wantVibrate)) {
            AlertSound.alert(context, wantSound, wantVibrate)
        }

        // Órdenes programadas: si ya se cumple su condición de precio, avisa para publicarlas.
        val sched = Publisher.scheduled(context)
        if (sched.isNotEmpty()) {
            try {
                NostrClient.fetchRates(prefs.relays, 4000)?.let { r ->
                    val due = sched.filter { it.conditionMet(r.prices) == true }.map { it.id }.toSet()
                    val told = prefs.raw("po_told")?.split(",")?.toSet() ?: emptySet()
                    if ((due - told).isNotEmpty()) notifyDue(context, due.size)
                    prefs.setRaw("po_told", due.joinToString(","))
                }
            } catch (_: Exception) { }
        }

        // MOSTRAK: registra las operaciones nuevas antes de que los relays borren sus mensajes.
        if (SeedStore.has(context) && System.currentTimeMillis() - prefs.mostrakLastScan > MOSTRAK_EVERY_MS) {
            try {
                SeedStore.load(context)?.let { Mostrak.scan(context, it) }
            } catch (_: Exception) { }
        }
    }

    private fun notificationsAllowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Canal sin sonido ni vibración: la app los pone ella misma según cada alerta y los ajustes. */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.deleteNotificationChannel(OLD_CHANNEL)
            val ch = NotificationChannel(CHANNEL, context.str(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            nm.createNotificationChannel(ch)
        }
    }

    private fun notifyDue(context: Context, n: Int) {
        if (!notificationsAllowed(context)) return
        ensureChannel(context)
        val pi = PendingIntent.getActivity(
            context, 7701,
            Intent(context, UnpublishedActivity::class.java).putExtra(UnpublishedActivity.EXTRA_DUE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n2 = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFF7931A.toInt())
            .setContentTitle(context.str(R.string.po_due_title))
            .setContentText(context.str(R.string.po_due_text, n))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try { NotificationManagerCompat.from(context).notify(7701, n2) } catch (_: SecurityException) { }
        AlertSound.vibrate(context, Prefs(context).vibrationStrength)
    }

    fun mostroIntent(o: Order, relays: List<String>): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(o.mostroLink(relays))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun canOpenInMostro(context: Context, o: Order, relays: List<String>): Boolean =
        mostroIntent(o, relays).resolveActivity(context.packageManager) != null

    private fun notifyOrder(context: Context, o: Order, alarmNames: List<String>, relays: List<String>) {
        if (!notificationsAllowed(context)) return
        ensureChannel(context)

        val id = o.key.hashCode()
        val openMostro = PendingIntent.getActivity(
            context, id, mostroIntent(o, relays),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openApp = PendingIntent.getActivity(
            context, id + 1,
            // Abre Mostrack con esta orden destacada la primera de la lista.
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SPECIAL, o.key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hasMostro = canOpenInMostro(context, o, relays)

        val title = context.str(R.string.notif_title, o.actionText(context), o.amountWithCurrency, o.premiumText)
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val details = buildList {
            add(context.str(R.string.d_alarm, alarmNames.joinToString(", ")))
            add("💳 " + o.methods.joinToString(", ").ifEmpty { context.str(R.string.no_method) })
            add(context.str(R.string.d_node, o.node))
            add("⭐ " + o.ratingText(context))
            add("⚡ " + if (o.sats > 0) context.str(R.string.sats, o.sats) else context.str(R.string.sats_market))
            o.expiresAt?.let { add(context.str(R.string.d_expires, df.format(Date(it * 1000)))) }
            if (!hasMostro) add("🔗 ${o.mostroLink(relays)}")
        }.joinToString("\n")

        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFF7931A.toInt())
            .setContentTitle(title)
            .setContentText("${o.methods.joinToString(", ")} · ${o.node}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(details))
            .setContentIntent(openApp)
            .addAction(0, context.str(R.string.open_in_mostro), openMostro)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (_: SecurityException) { }
    }
}

package com.pabz.mostroalert

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Billeteras Lightning instaladas (las que abren enlaces lightning:) y envío de facturas a ellas. */
object Wallets {
    class Wallet(val label: String, val pkg: String, val icon: android.graphics.drawable.Drawable)

    fun installed(a: Activity): List<Wallet> {
        val pm = a.packageManager
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("lightning:lnbc1"))
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(probe, 0)
            .distinctBy { it.activityInfo.packageName }
            .map { Wallet(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .sortedBy { it.label.lowercase() }
    }

    /** Ventana con la factura y las billeteras detectadas; al pulsar una se abre con la factura. */
    fun pay(a: Activity, invoice: String, amountSats: Long, title: String, onClose: () -> Unit = {}) {
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        }
        box.addView(TextView(a).apply {
            text = if (amountSats > 0) a.str(R.string.wallet_amount, amountSats) else a.str(R.string.wallet_pay_help)
            setTextColor(a.getColor(R.color.text)); textSize = 14f
        })
        box.addView(TextView(a).apply {
            text = invoice.take(24) + "…" + invoice.takeLast(8)
            setTextColor(a.getColor(R.color.muted)); textSize = 12f
            setPadding(0, (6 * d).toInt(), 0, (10 * d).toInt())
        })
        val wallets = installed(a)
        var dialog: AlertDialog? = null
        if (wallets.isEmpty()) {
            box.addView(TextView(a).apply {
                text = a.str(R.string.wallet_none)
                setTextColor(a.getColor(R.color.orange)); textSize = 13f
            })
        }
        for (w in wallets) {
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = (52 * d).toInt()
                val tv = android.util.TypedValue()
                a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                setBackgroundResource(tv.resourceId)
                setOnClickListener {
                    try {
                        a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("lightning:$invoice")).setPackage(w.pkg))
                    } catch (e: Exception) {
                        Toast.makeText(a, R.string.wallet_open_error, Toast.LENGTH_LONG).show()
                    }
                }
            }
            row.addView(ImageView(a).apply {
                setImageDrawable(w.icon)
                layoutParams = LinearLayout.LayoutParams((36 * d).toInt(), (36 * d).toInt())
            })
            row.addView(TextView(a).apply {
                text = w.label
                setTextColor(a.getColor(R.color.text)); textSize = 16f
                setPadding((14 * d).toInt(), 0, 0, 0)
            })
            box.addView(row)
        }
        dialog = AlertDialog.Builder(a)
            .setTitle(title)
            .setView(android.widget.ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.close) { _, _ -> onClose() }
            .setNeutralButton(R.string.wallet_copy) { _, _ ->
                a.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("invoice", invoice))
                Toast.makeText(a, R.string.wallet_copied, Toast.LENGTH_SHORT).show()
                onClose()
            }
            .setCancelable(false)
            .show()
    }
}

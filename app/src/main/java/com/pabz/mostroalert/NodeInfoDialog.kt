package com.pabz.mostroalert

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/** Ventana con toda la información pública de un nodo Mostro. */
object NodeInfoDialog {
    private const val GREEN = 0xFF43A047.toInt()
    private const val RED = 0xFFE53935.toInt()

    fun show(activity: Activity, scope: CoroutineScope, pubkey: String) {
        val prefs = Prefs(activity)
        val trusted = prefs.isTrustedNode(pubkey)
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val text = TextView(activity)
        text.setPadding(pad, pad / 2, pad, pad / 2)
        text.textSize = 14f
        text.setTextColor(activity.getColor(R.color.text))
        text.setTextIsSelectable(true)
        text.setLineSpacing(0f, 1.15f)
        text.text = activity.str(R.string.loading_options)
        val scroll = ScrollView(activity)
        scroll.addView(text)

        AlertDialog.Builder(activity)
            .setTitle(prefs.nodeName(pubkey))
            .setView(scroll)
            .setPositiveButton(R.string.ok, null)
            .show()

        scope.launch {
            val info = withContext(Dispatchers.IO) { NostrClient.fetchNodeInfo(prefs.relays, pubkey) }
            text.text = render(activity, pubkey, trusted, info)
        }
    }

    private fun render(a: Activity, pubkey: String, trusted: Boolean, info: NostrClient.NodeInfo?): CharSequence {
        val sb = SpannableStringBuilder()
        fun styled(t: String, vararg spans: Any) {
            val s = sb.length
            sb.append(t)
            spans.forEach { sb.setSpan(it, s, sb.length, 0) }
        }
        fun section(title: String) {
            sb.append("\n")
            styled(title.uppercase() + "\n", StyleSpan(Typeface.BOLD), ForegroundColorSpan(a.getColor(R.color.orange)), RelativeSizeSpan(0.85f))
        }
        fun row(label: String, value: String?) {
            if (value.isNullOrBlank()) return
            styled("$label: ", StyleSpan(Typeface.BOLD))
            sb.append(value).append("\n")
        }
        val nf = NumberFormat.getNumberInstance()
        fun sats(v: String?) = v?.toLongOrNull()?.let { nf.format(it) + " sats" }
        fun pct(v: String?) = v?.toDoubleOrNull()?.let { (if (it * 100 % 1.0 == 0.0) "%.0f" else "%.2f").format(it * 100) + "%" }
        fun yesNo(v: String?) = when (v) { "true" -> a.str(R.string.yes); "false" -> a.str(R.string.no); else -> v }

        if (trusted) styled("✓ " + a.str(R.string.trusted) + "\n", StyleSpan(Typeface.BOLD), ForegroundColorSpan(GREEN))
        else styled("⚠️ " + a.str(R.string.not_trusted) + "\n", StyleSpan(Typeface.BOLD), ForegroundColorSpan(RED))

        val p = info?.profile
        p?.optString("about")?.takeIf { it.isNotBlank() }?.let { sb.append("\n").append(it).append("\n") }
        p?.optString("website")?.takeIf { it.isNotBlank() }?.let { row(a.str(R.string.ni_website), it) }

        if (info == null) {
            sb.append("\n").append(a.str(R.string.ni_unavailable)).append("\n")
        } else {
            val t = info.tags.mapValues { it.value.firstOrNull() }
            section(a.str(R.string.ni_trading))
            row(a.str(R.string.ni_fee), pct(t["fee"]))
            row(a.str(R.string.ni_min), sats(t["min_order_amount"]))
            row(a.str(R.string.ni_max), sats(t["max_order_amount"]))
            row(a.str(R.string.ni_currencies), info.tags["fiat_currencies_accepted"]?.joinToString(",")?.replace(",", ", ")
                ?.ifBlank { a.str(R.string.all_f) })
            row(a.str(R.string.ni_expiration), t["expiration_hours"]?.let { "$it h" })
            row(a.str(R.string.ni_escrow), t["escrow_mode"])
            row(a.str(R.string.ni_maintenance), yesNo(t["maintenance_mode"]))

            if (t["bond_enabled"] != null) {
                section(a.str(R.string.ni_bond))
                row(a.str(R.string.ni_bond_enabled), yesNo(t["bond_enabled"]))
                row(a.str(R.string.ni_bond_pct), pct(t["bond_amount_pct"]))
                row(a.str(R.string.ni_bond_base), sats(t["bond_base_amount_sats"]))
            }

            section(a.str(R.string.ni_tech))
            row(a.str(R.string.ni_version), t["mostro_version"])
            row(a.str(R.string.ni_protocol), t["protocol_version"])
            row(a.str(R.string.ni_ln_alias), t["lnd_node_alias"])
            row(a.str(R.string.ni_ln_version), t["lnd_version"])
            row(a.str(R.string.ni_ln_pubkey), t["lnd_node_pubkey"])
            row(a.str(R.string.ni_network), t["lnd_networks"])
        }
        section(a.str(R.string.ni_identity))
        row("Pubkey", pubkey)
        return sb
    }
}

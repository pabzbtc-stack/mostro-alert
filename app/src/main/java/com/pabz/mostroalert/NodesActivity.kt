package com.pabz.mostroalert

import android.app.AlertDialog
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Ajustes → Nodos: todos los nodos conocidos, cada uno en su caja. Los de la lista oficial en verde;
 * el resto en rojo, con un ✓ verde si has decidido confiar en él. Deslizar a la derecha abre un pop up
 * para confiar o dejar de confiar; mantenerlo pulsado muestra sus detalles.
 */
class NodesActivity : BaseActivity() {
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_nodes)
        prefs = Prefs(this)
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    private fun show() {
        val list = findViewById<LinearLayout>(R.id.list)
        list.removeAllViews()
        val nodes = (prefs.knownNodes + NostrClient.MOSTRO_OFFICIAL).sortedWith(
            compareBy({ !prefs.isOfficiallyTrusted(it) }, { it !in prefs.userTrustedNodes }, { prefs.nodeName(it).lowercase() })
        )
        val d = resources.displayMetrics.density
        for (pk in nodes) {
            val official = prefs.isOfficiallyTrusted(pk)
            val mine = pk in prefs.userTrustedNodes
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.card_bg)
                elevation = d
                val p = (16 * d).toInt()
                setPadding(p, (12 * d).toInt(), p, (12 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = (10 * d).toInt() }
            }
            val title = SpannableStringBuilder(prefs.nodeName(pk))
            title.setSpan(ForegroundColorSpan(if (official) GREEN else RED), 0, title.length, 0)
            if (mine) {
                val s = title.length
                title.append("  ✓")
                title.setSpan(ForegroundColorSpan(GREEN), s, title.length, 0)
                title.setSpan(RelativeSizeSpan(1.2f), s, title.length, 0)
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = str(
                    when {
                        official -> R.string.nodes_official
                        mine -> R.string.nodes_mine
                        else -> R.string.nodes_untrusted
                    }
                ) + " · " + pk.take(10) + "…"
                textSize = 12f
                setTextColor(getColor(R.color.muted))
            })
            list.addView(Swipe.wrap(card,
                onHold = { NodeInfoDialog.show(this, scope, pk) },
                onRight = { reset -> configure(pk, reset) },
                // Si ya confías en él, la caja es roja con un escudo tachado (dejar de confiar).
                rightIcon = if (mine) R.drawable.ic_untrust_white else R.drawable.ic_check_white,
                rightColor = if (mine) RED else GREEN))
        }
    }

    /** Pop up para confiar o no en un nodo que no está en la lista oficial. */
    private fun configure(pk: String, reset: () -> Unit) {
        val name = prefs.nodeName(pk)
        val b = AlertDialog.Builder(this).setTitle(name).setOnCancelListener { reset() }
        if (prefs.isOfficiallyTrusted(pk)) {
            b.setMessage(R.string.nodes_is_official).setPositiveButton(R.string.ok) { _, _ -> reset() }
        } else {
            val mine = pk in prefs.userTrustedNodes
            b.setMessage(if (mine) R.string.nodes_q_untrust else R.string.nodes_q_trust)
                .setPositiveButton(if (mine) R.string.nodes_untrust else R.string.nodes_trust) { _, _ ->
                    prefs.userTrustedNodes = if (mine) prefs.userTrustedNodes - pk else prefs.userTrustedNodes + pk
                    reset()
                    show()
                }
                .setNegativeButton(R.string.cancel) { _, _ -> reset() }
        }
        b.show()
    }

    companion object {
        private const val GREEN = 0xFF43A047.toInt()
        private const val RED = 0xFFE53935.toInt()
    }
}

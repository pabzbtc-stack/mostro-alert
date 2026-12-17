package com.pabz.mostroalert

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Palabras secretas de Mostro: añadirlas, borrarlas y cómo exportarlas desde la app de Mostro. */
class SeedActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Que no se vean las palabras en capturas ni en la lista de apps recientes.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(R.layout.activity_seed)
        findViewById<Button>(R.id.addSeed).setOnClickListener { askSeed() }
        findViewById<Button>(R.id.removeSeed).setOnClickListener { removeSeed() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val has = SeedStore.has(this)
        findViewById<TextView>(R.id.seedStatus).text = str(if (has) R.string.seed_saved else R.string.seed_none)
        findViewById<Button>(R.id.addSeed).text = str(if (has) R.string.seed_change else R.string.mk_add_seed)
        findViewById<View>(R.id.removeSeed).visibility = if (has) View.VISIBLE else View.GONE
    }

    private fun askSeed() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val input = EditText(this).apply {
            hint = str(R.string.mk_seed_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            minLines = 3
            gravity = Gravity.TOP
            setTextColor(getColor(R.color.text))
        }
        val box = LinearLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.mk_add_seed)
            .setMessage(R.string.mk_seed_msg)
            .setView(box)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val phrase = input.text.toString()
                when (val p = Bip39.problem(phrase)) {
                    null -> {
                        val changed = SeedStore.has(this)
                        SeedStore.save(this, phrase)
                        // Con otras palabras, la búsqueda tiene que empezar de cero.
                        if (changed) Prefs(this).mostrakLastScan = 0L
                        input.setText("")
                        dlg.dismiss()
                        Toast.makeText(this, R.string.seed_saved_toast, Toast.LENGTH_LONG).show()
                        refresh()
                    }
                    "count" -> input.error = str(R.string.mk_err_count)
                    "checksum" -> input.error = str(R.string.mk_err_checksum)
                    else -> input.error = str(R.string.mk_err_word, p)
                }
            }
        }
        dlg.show()
    }

    private fun removeSeed() {
        AlertDialog.Builder(this)
            .setTitle(R.string.mk_remove_seed)
            .setMessage(R.string.mk_remove_q)
            .setPositiveButton(R.string.mk_remove_keep) { _, _ -> SeedStore.clear(this); refresh() }
            .setNeutralButton(R.string.mk_remove_all) { _, _ -> SeedStore.clear(this); Prefs(this).clearMostrak(); refresh() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}

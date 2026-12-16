package com.pabz.mostroalert

import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Añade separadores de miles mientras se escribe un importe, según el idioma:
 * español 1.000.000,5 · inglés 1,000,000.5. Internamente el valor se guarda sin separadores
 * y con punto decimal ("1000000.5").
 */
class AmountFormatter(private val field: EditText, locale: Locale) : TextWatcher {
    private val symbols = DecimalFormatSymbols.getInstance(locale)
    private val group = symbols.groupingSeparator
    private val decimal = symbols.decimalSeparator
    private var busy = false

    init {
        field.addTextChangedListener(this)
    }

    /** Muestra un valor guardado ("1000000.5") con el formato del idioma. */
    fun setValue(raw: String) {
        busy = true
        field.setText(format(raw.replace('.', decimal)))
        busy = false
    }

    /** Valor sin separadores y con punto decimal, para guardar. */
    fun value(): String {
        val t = field.text.toString().replace(group.toString(), "")
        return t.replace(decimal, '.').trim()
    }

    private fun format(text: String): String {
        val clean = text.filter { it.isDigit() || it == decimal }
        val i = clean.indexOf(decimal)
        val intPart = (if (i >= 0) clean.substring(0, i) else clean).trimStart('0').ifEmpty { if (clean.isEmpty()) "" else "0" }
        val fracPart = if (i >= 0) decimal + clean.substring(i + 1).filter { it.isDigit() } else ""
        val grouped = intPart.reversed().chunked(3).joinToString(group.toString()).reversed()
        return grouped + fracPart
    }

    override fun afterTextChanged(s: Editable) {
        if (busy) return
        val before = s.toString()
        // Si se escribe el separador decimal del otro idioma, lo tratamos como decimal solo si no es el de miles.
        val formatted = format(before)
        if (formatted == before) return
        busy = true
        val fromEnd = before.length - field.selectionEnd.coerceAtLeast(0)
        field.setText(formatted)
        field.setSelection((formatted.length - fromEnd).coerceIn(0, formatted.length))
        busy = false
    }

    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
}

package com.pabz.mostroalert

import java.util.Currency
import java.util.Locale

/** Banderas, símbolos y nombres de monedas. */
object Currencies {
    /** Orden de las listas de monedas: USD, EUR y GBP primero, luego el resto por orden alfabético. */
    fun ordered(codes: Collection<String>): List<String> {
        val top = listOf("USD", "EUR", "GBP")
        val set = codes.filter { it.isNotBlank() }.toSet()
        return top.filter { it in set } + (set - top.toSet()).sorted()
    }

    private val SYMBOLS = mapOf(
        "EUR" to "€", "USD" to "$", "GBP" to "£", "CHF" to "CHF", "ARS" to "$", "BRL" to "R$",
        "BOB" to "Bs", "CLP" to "$", "COP" to "$", "CRC" to "₡", "CUP" to "$", "DOP" to "RD$",
        "GTQ" to "Q", "MXN" to "$", "NIO" to "C$", "PEN" to "S/", "PYG" to "₲", "UYU" to "\$U",
        "VES" to "Bs.", "USDT" to "₮", "BTC" to "sats", "JPY" to "¥", "CNY" to "¥", "INR" to "₹",
        "KRW" to "₩", "RUB" to "₽", "TRY" to "₺", "NGN" to "₦", "KES" to "KSh", "ZAR" to "R",
        "CAD" to "$", "AUD" to "$", "NZD" to "$", "PHP" to "₱", "UAH" to "₴", "PLN" to "zł",
        "CZK" to "Kč", "SEK" to "kr", "NOK" to "kr", "DKK" to "kr", "HUF" to "Ft", "ILS" to "₪",
        "THB" to "฿", "VND" to "₫", "GHS" to "₵", "HNL" to "L", "PAB" to "B/.", "SVC" to "$",
    )

    /** Bandera del país de la moneda. Euro: bandera de la UE. BTC: ₿. USDT: ₮. */
    fun flag(code: String): String = when (code) {
        "EUR" -> regional("EU")
        "BTC" -> "₿"
        "USDT", "USDC" -> "₮"
        else -> if (code.length >= 2 && code.take(2).all { it in 'A'..'Z' }) regional(code.take(2)) else "💱"
    }

    private fun regional(cc: String): String =
        String(Character.toChars(0x1F1E6 + (cc[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (cc[1] - 'A')))

    fun symbol(code: String): String = SYMBOLS[code]
        ?: try { Currency.getInstance(code).getSymbol(Locale.getDefault()) } catch (_: Exception) { code }

    /** El euro y los sats (BTC) se escriben detrás del importe; el resto, delante. */
    fun symbolAfter(code: String) = code == "EUR" || code == "BTC"

    fun name(code: String): String = when (code) {
        "BTC" -> "Bitcoin on-chain"
        "USDT" -> "Tether"
        else -> try { Currency.getInstance(code).getDisplayName(Locale.getDefault()) } catch (_: Exception) { "" }
    }

    /** Texto para la lista: bandera, código y nombre. */
    fun label(code: String): String {
        val n = name(code).takeIf { it.isNotBlank() && !it.equals(code, true) }
        return "${flag(code)}  $code" + (n?.let { " · ${it.replaceFirstChar { c -> c.uppercase() }}" } ?: "")
    }

    /**
     * Etiqueta con imagen: para BTC se usa el logo de Bitcoin en vez de una bandera.
     */
    fun labelWithIcon(context: android.content.Context, code: String, textSizePx: Float): CharSequence {
        val text = label(code)
        if (code != "BTC") return text
        val icon = context.getDrawable(R.drawable.ic_bitcoin) ?: return text
        val size = (textSizePx * 1.25f).toInt()
        icon.setBounds(0, 0, size, size)
        val sb = android.text.SpannableString(text)
        // label() empieza por el símbolo ₿: lo sustituimos por el logo.
        sb.setSpan(
            android.text.style.ImageSpan(icon, android.text.style.DynamicDrawableSpan.ALIGN_BOTTOM),
            0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return sb
    }

    fun format(amount: String, code: String): String =
        if (symbolAfter(code)) "$amount ${symbol(code)}" else "${symbol(code)}$amount"
}

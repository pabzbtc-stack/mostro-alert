package com.pabz.mostroalert

import java.security.MessageDigest
import java.text.Normalizer
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Frases de recuperación BIP-39 (lista de palabras en inglés). */
object Bip39 {
    val words: List<String> by lazy {
        Bip39::class.java.classLoader!!.getResourceAsStream("bip39_english.txt")!!
            .bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun normalize(phrase: String): List<String> =
        phrase.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Devuelve null si la frase es válida, o la primera palabra desconocida / "checksum". */
    fun problem(phrase: String): String? {
        val w = normalize(phrase)
        if (w.size !in listOf(12, 15, 18, 21, 24)) return "count"
        val idx = w.map { word -> words.indexOf(word).also { if (it < 0) return word } }
        val bits = StringBuilder()
        idx.forEach { bits.append(Integer.toBinaryString(it).padStart(11, '0')) }
        val csLen = bits.length / 33
        val entLen = bits.length - csLen
        val ent = ByteArray(entLen / 8) { Integer.parseInt(bits.substring(it * 8, it * 8 + 8), 2).toByte() }
        val hash = MessageDigest.getInstance("SHA-256").digest(ent)
        val hb = StringBuilder()
        hash.forEach { hb.append(Integer.toBinaryString(it.toInt() and 0xff).padStart(8, '0')) }
        return if (hb.substring(0, csLen) == bits.substring(entLen)) null else "checksum"
    }

    fun seed(phrase: String, passphrase: String = ""): ByteArray {
        val m = Normalizer.normalize(normalize(phrase).joinToString(" "), Normalizer.Form.NFKD)
        val salt = Normalizer.normalize("mnemonic$passphrase", Normalizer.Form.NFKD).toByteArray()
        val spec = PBEKeySpec(m.toCharArray(), salt, 2048, 512)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(spec).encoded
    }
}

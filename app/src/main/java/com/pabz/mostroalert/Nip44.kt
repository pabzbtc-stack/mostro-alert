package com.pabz.mostroalert

import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Descifrado NIP-44 v2 (ChaCha20 + HMAC-SHA256). */
object Nip44 {
    private fun hmac256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** Clave de conversación entre mi clave privada y la pública (x-only) del otro. */
    fun conversationKey(priv: ByteArray, pubX: ByteArray): ByteArray =
        hmac256("nip44-v2".toByteArray(), Secp256k1.ecdhX(priv, pubX))

    private fun expand(prk: ByteArray, info: ByteArray, len: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < len) {
            t = hmac256(prk, t + info + byteArrayOf(i.toByte()))
            out.write(t)
            i++
        }
        return out.toByteArray().copyOf(len)
    }

    private fun paddedLen(len: Int): Int {
        if (len <= 32) return 32
        val next = Integer.highestOneBit(len - 1) shl 1
        val chunk = if (next <= 256) 32 else next / 8
        return chunk * ((len - 1) / chunk + 1)
    }

    /** Cifra con NIP-44 v2. El nonce es aleatorio salvo en las pruebas. */
    fun encrypt(plain: String, convKey: ByteArray, nonce: ByteArray = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }): String {
        val pt = plain.toByteArray(Charsets.UTF_8)
        require(pt.size in 1..65535)
        val padded = ByteArray(2 + paddedLen(pt.size))
        padded[0] = (pt.size shr 8).toByte(); padded[1] = pt.size.toByte()
        System.arraycopy(pt, 0, padded, 2, pt.size)
        val keys = expand(convKey, nonce, 76)
        val ct = chacha20(keys.copyOfRange(0, 32), keys.copyOfRange(32, 44), padded)
        val mac = hmac256(keys.copyOfRange(44, 76), nonce + ct)
        return Base64.getEncoder().encodeToString(byteArrayOf(2) + nonce + ct + mac)
    }

    /** Devuelve el texto en claro, o lanza una excepción si el MAC o el formato no cuadran. */
    fun decrypt(payload: String, convKey: ByteArray): String {
        require(payload.isNotEmpty() && payload[0] != '#') { "versión no soportada" }
        val data = Base64.getDecoder().decode(payload)
        require(data.size >= 99 && data[0].toInt() == 2) { "formato NIP-44 inválido" }
        val nonce = data.copyOfRange(1, 33)
        val ct = data.copyOfRange(33, data.size - 32)
        val mac = data.copyOfRange(data.size - 32, data.size)
        val keys = expand(convKey, nonce, 76)
        val expected = hmac256(keys.copyOfRange(44, 76), nonce + ct)
        require(java.security.MessageDigest.isEqual(expected, mac)) { "MAC inválido" }
        val padded = chacha20(keys.copyOfRange(0, 32), keys.copyOfRange(32, 44), ct)
        val len = ((padded[0].toInt() and 0xff) shl 8) or (padded[1].toInt() and 0xff)
        require(len in 1..(padded.size - 2)) { "relleno inválido" }
        return String(padded, 2, len, Charsets.UTF_8)
    }

    /** ChaCha20 (RFC 8439) con contador inicial 0. */
    fun chacha20(key: ByteArray, nonce: ByteArray, input: ByteArray): ByteArray {
        fun le(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
            ((b[o + 2].toInt() and 0xff) shl 16) or ((b[o + 3].toInt() and 0xff) shl 24)
        val st = IntArray(16)
        st[0] = 0x61707865; st[1] = 0x3320646e; st[2] = 0x79622d32; st[3] = 0x6b206574
        for (i in 0 until 8) st[4 + i] = le(key, i * 4)
        for (i in 0 until 3) st[13 + i] = le(nonce, i * 4)
        val out = ByteArray(input.size)
        val x = IntArray(16)
        var counter = 0
        var pos = 0
        while (pos < input.size) {
            st[12] = counter
            st.copyInto(x)
            fun qr(a: Int, b: Int, c: Int, d: Int) {
                x[a] += x[b]; x[d] = Integer.rotateLeft(x[d] xor x[a], 16)
                x[c] += x[d]; x[b] = Integer.rotateLeft(x[b] xor x[c], 12)
                x[a] += x[b]; x[d] = Integer.rotateLeft(x[d] xor x[a], 8)
                x[c] += x[d]; x[b] = Integer.rotateLeft(x[b] xor x[c], 7)
            }
            repeat(10) {
                qr(0, 4, 8, 12); qr(1, 5, 9, 13); qr(2, 6, 10, 14); qr(3, 7, 11, 15)
                qr(0, 5, 10, 15); qr(1, 6, 11, 12); qr(2, 7, 8, 13); qr(3, 4, 9, 14)
            }
            for (i in 0 until 16) {
                val v = x[i] + st[i]
                for (j in 0 until 4) {
                    val p = pos + i * 4 + j
                    if (p < input.size) out[p] = (input[p].toInt() xor (v ushr (8 * j))).toByte()
                }
            }
            pos += 64
            counter++
        }
        return out
    }
}

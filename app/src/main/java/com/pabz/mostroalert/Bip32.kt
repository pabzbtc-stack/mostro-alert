package com.pabz.mostroalert

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Derivación jerárquica de claves BIP-32 sobre secp256k1. */
class Bip32 private constructor(val key: ByteArray, val chain: ByteArray) {
    /** Clave pública comprimida, calculada una sola vez (la usan todos los hijos no reforzados). */
    private val pub: ByteArray by lazy { Secp256k1.pubCompressed(key) }

    fun child(index: Long): Bip32 {
        val hardened = index >= 0x80000000L
        val data = if (hardened) byteArrayOf(0) + key else pub
        val i = byteArrayOf((index ushr 24).toByte(), (index ushr 16).toByte(), (index ushr 8).toByte(), index.toByte())
        val h = hmac(chain, data + i)
        val il = Secp256k1.int(h.copyOfRange(0, 32))
        require(il < Secp256k1.N) { "clave inválida" }
        val k = il.add(Secp256k1.int(key)).mod(Secp256k1.N)
        require(k.signum() != 0) { "clave inválida" }
        return Bip32(Secp256k1.bytes32(k), h.copyOfRange(32, 64))
    }

    /** Ruta tipo "m/44'/1237'/38383'/0/1". */
    fun derive(path: String): Bip32 {
        var node = this
        path.split("/").drop(1).forEach { part ->
            val hard = part.endsWith("'") || part.endsWith("h")
            val n = part.trimEnd('\'', 'h').toLong()
            node = node.child(if (hard) n + 0x80000000L else n)
        }
        return node
    }

    companion object {
        fun master(seed: ByteArray): Bip32 {
            val h = hmac("Bitcoin seed".toByteArray(), seed)
            return Bip32(h.copyOfRange(0, 32), h.copyOfRange(32, 64))
        }

        internal fun hmac(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA512")
            mac.init(SecretKeySpec(key, "HmacSHA512"))
            return mac.doFinal(data)
        }
    }
}


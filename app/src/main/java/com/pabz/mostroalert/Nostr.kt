package com.pabz.mostroalert

import java.security.MessageDigest

/** Eventos Nostr firmados (NIP-01), con prueba de trabajo opcional (NIP-13). */
object Nostr {
    class Event(
        val id: String, val pubkey: String, val createdAt: Long, val kind: Int,
        val tags: List<List<String>>, val content: String, val sig: String,
    ) {
        fun json(): String = Json.str(
            linkedMapOf(
                "id" to id, "pubkey" to pubkey, "created_at" to createdAt, "kind" to kind,
                "tags" to tags, "content" to content, "sig" to sig,
            )
        )
    }

    private fun idOf(pub: String, at: Long, kind: Int, tags: List<List<String>>, content: String): ByteArray =
        MessageDigest.getInstance("SHA-256")
            .digest(Json.str(listOf(0, pub, at, kind, tags, content)).toByteArray(Charsets.UTF_8))

    private fun leadingZeroBits(b: ByteArray): Int {
        var n = 0
        for (x in b) {
            val v = x.toInt() and 0xff
            if (v == 0) { n += 8; continue }
            n += Integer.numberOfLeadingZeros(v) - 24
            break
        }
        return n
    }

    fun sign(
        priv: ByteArray, kind: Int, tags: List<List<String>>, content: String,
        createdAt: Long = System.currentTimeMillis() / 1000, difficulty: Int = 0,
    ): Event {
        val pub = Secp256k1.xOnly(priv).hex()
        var t = tags
        var id = idOf(pub, createdAt, kind, t, content)
        if (difficulty > 0) {
            var nonce = 0L
            while (leadingZeroBits(id) < difficulty) {
                nonce++
                t = tags + listOf(listOf("nonce", nonce.toString(), difficulty.toString()))
                id = idOf(pub, createdAt, kind, t, content)
            }
        }
        val sig = Secp256k1.schnorrSign(id, priv)
        return Event(id.hex(), pub, createdAt, kind, t, content, sig.hex())
    }
}

package com.pabz.mostroalert

import java.math.BigInteger

/** Aritmética mínima de la curva secp256k1 (solo lo necesario para derivar claves y ECDH). */
object Secp256k1 {
    val P = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16)
    val N = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16)
    private val GX = BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16)
    private val GY = BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16)
    private val TWO = BigInteger.valueOf(2)
    private val THREE = BigInteger.valueOf(3)
    private val SEVEN = BigInteger.valueOf(7)
    private val EIGHT = BigInteger.valueOf(8)

    /** Punto en coordenadas jacobianas; z = 0 es el punto en el infinito. */
    private class J(val x: BigInteger, val y: BigInteger, val z: BigInteger) {
        val inf get() = z.signum() == 0
    }

    private val INF = J(BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

    private fun dbl(a: J): J {
        if (a.inf || a.y.signum() == 0) return INF
        val y2 = a.y.multiply(a.y).mod(P)
        val s = BigInteger.valueOf(4).multiply(a.x).multiply(y2).mod(P)
        val m = THREE.multiply(a.x).multiply(a.x).mod(P)
        val x3 = m.multiply(m).subtract(TWO.multiply(s)).mod(P)
        val y3 = m.multiply(s.subtract(x3)).subtract(EIGHT.multiply(y2).multiply(y2)).mod(P)
        val z3 = TWO.multiply(a.y).multiply(a.z).mod(P)
        return J(x3, y3, z3)
    }

    private fun add(a: J, b: J): J {
        if (a.inf) return b
        if (b.inf) return a
        val z1z1 = a.z.multiply(a.z).mod(P)
        val z2z2 = b.z.multiply(b.z).mod(P)
        val u1 = a.x.multiply(z2z2).mod(P)
        val u2 = b.x.multiply(z1z1).mod(P)
        val s1 = a.y.multiply(b.z).multiply(z2z2).mod(P)
        val s2 = b.y.multiply(a.z).multiply(z1z1).mod(P)
        if (u1 == u2) return if (s1 == s2) dbl(a) else INF
        val h = u2.subtract(u1).mod(P)
        val r = s2.subtract(s1).mod(P)
        val h2 = h.multiply(h).mod(P)
        val h3 = h2.multiply(h).mod(P)
        val u1h2 = u1.multiply(h2).mod(P)
        val x3 = r.multiply(r).subtract(h3).subtract(TWO.multiply(u1h2)).mod(P)
        val y3 = r.multiply(u1h2.subtract(x3)).subtract(s1.multiply(h3)).mod(P)
        val z3 = h.multiply(a.z).multiply(b.z).mod(P)
        return J(x3, y3, z3)
    }

    private fun mul(pt: J, k: BigInteger): J {
        var r = INF
        for (i in k.bitLength() - 1 downTo 0) {
            r = dbl(r)
            if (k.testBit(i)) r = add(r, pt)
        }
        return r
    }

    private fun affine(a: J): Pair<BigInteger, BigInteger> {
        require(!a.inf) { "punto en el infinito" }
        val zi = a.z.modInverse(P)
        val zi2 = zi.multiply(zi).mod(P)
        return a.x.multiply(zi2).mod(P) to a.y.multiply(zi2).multiply(zi).mod(P)
    }

    private fun lift(x: BigInteger, odd: Boolean): J {
        require(x.signum() >= 0 && x < P) { "x fuera de rango" }
        val y2 = x.modPow(THREE, P).add(SEVEN).mod(P)
        var y = y2.modPow(P.add(BigInteger.ONE).shiftRight(2), P)
        require(y.multiply(y).mod(P) == y2) { "x no está en la curva" }
        if (y.testBit(0) != odd) y = P.subtract(y)
        return J(x, y, BigInteger.ONE)
    }

    fun int(b: ByteArray) = BigInteger(1, b)

    fun bytes32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(32)
        val n = minOf(32, raw.size)
        System.arraycopy(raw, raw.size - n, out, 32 - n, n)
        return out
    }

    /** Clave pública comprimida (33 bytes) de una clave privada. */
    fun pubCompressed(priv: ByteArray): ByteArray {
        val (x, y) = affine(mul(J(GX, GY, BigInteger.ONE), int(priv)))
        return byteArrayOf(if (y.testBit(0)) 3 else 2) + bytes32(x)
    }

    /** Clave pública x-only de Nostr (32 bytes). */
    fun xOnly(priv: ByteArray): ByteArray = pubCompressed(priv).copyOfRange(1, 33)

    private val G get() = J(GX, GY, BigInteger.ONE)

    private fun sha256(vararg parts: ByteArray): ByteArray {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        parts.forEach { md.update(it) }
        return md.digest()
    }

    private fun tagged(tag: String, vararg parts: ByteArray): ByteArray {
        val t = sha256(tag.toByteArray())
        return sha256(t, t, *parts)
    }

    /** Firma Schnorr BIP-340 de un mensaje de 32 bytes. */
    fun schnorrSign(msg: ByteArray, priv: ByteArray, aux: ByteArray = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }): ByteArray {
        require(msg.size == 32 && aux.size == 32)
        val d0 = int(priv)
        require(d0.signum() > 0 && d0 < N)
        val (px, py) = affine(mul(G, d0))
        val d = if (py.testBit(0)) N.subtract(d0) else d0
        val t = bytes32(d).zip(tagged("BIP0340/aux", aux)) { a, b -> (a.toInt() xor b.toInt()).toByte() }.toByteArray()
        val pxb = bytes32(px)
        val k0 = int(tagged("BIP0340/nonce", t, pxb, msg)).mod(N)
        require(k0.signum() != 0)
        val (rx, ry) = affine(mul(G, k0))
        val k = if (ry.testBit(0)) N.subtract(k0) else k0
        val rxb = bytes32(rx)
        val e = int(tagged("BIP0340/challenge", rxb, pxb, msg)).mod(N)
        return rxb + bytes32(k.add(e.multiply(d)).mod(N))
    }

    /** Verificación BIP-340 (para las pruebas). */
    fun schnorrVerify(msg: ByteArray, pubX: ByteArray, sig: ByteArray): Boolean = try {
        val p = lift(int(pubX), false)
        val r = int(sig.copyOfRange(0, 32))
        val s = int(sig.copyOfRange(32, 64))
        if (r >= P || s >= N) false else {
            val e = int(tagged("BIP0340/challenge", sig.copyOfRange(0, 32), pubX, msg)).mod(N)
            val rr = add(mul(G, s), mul(p, N.subtract(e)))
            if (rr.inf) false else {
                val (x, y) = affine(rr)
                !y.testBit(0) && x == r
            }
        }
    } catch (e: Exception) { false }

    /** Coordenada x de priv · P, con P dado como x-only (y par), como pide NIP-44. */
    fun ecdhX(priv: ByteArray, pubX: ByteArray): ByteArray {
        val (x, _) = affine(mul(lift(int(pubX), false), int(priv)))
        return bytes32(x)
    }
}

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

fun String.unhex(): ByteArray {
    require(length % 2 == 0)
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

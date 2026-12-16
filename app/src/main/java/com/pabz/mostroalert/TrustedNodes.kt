package com.pabz.mostroalert

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Nodos de confianza: los que publica https://mostro.community.
 * La web se genera a partir de src/config/communities.ts del repositorio MostroP2P/community,
 * así que la app lee ese archivo cada vez que se abre y guarda la lista.
 */
object TrustedNodes {
    private const val SOURCE =
        "https://raw.githubusercontent.com/MostroP2P/community/main/src/config/communities.ts"

    /** Nodo oficial de Mostro: siempre de confianza, aunque no aparezca en mostro.community. */
    const val OFFICIAL = "82fa8cb978b43c79b2156585bac2c011176a21d2aead6d9f7c575c005be88390"

    /** Lista de respaldo (mostro.community a 16/12/2026), por si aún no se ha podido descargar. */
    val FALLBACK = setOf(
        "00000235a3e904cfe1213a8a54d6f1ec1bef7cc6bfaabd6193e82931ccf1366a", // Cuba
        "0000cc02101ec29eea9ce623258752b9d7da66c27845ed26846dd0b0fc736b40", // España
        "00000978acc594c506976c655b6decbf2d4af25ffdaa6680f2a9568b0a88441b", // Colombia
        "00007cb3305fb972f5cc83f83a8fbca1e64e93c9d1369880a9fd62ef95d23f91", // Bolivia
        "000009ee1e4b1dc7add19ab30e4ef854d7b562e208b62686fd9002b50b24dabb", // Venezuela
        "00037abd44e7a846689e230d5446abcd0d56a344fa81fff85c09d1929feda486", // Brasil
        "b3626fe91b602bdbca3673bec0855221f41dc8f6d0e4027e51eaa525d68d87f2", // Argentina
        "da23a31d75572138ab8149911a04224812a34bda679caba7cb1824fdf7c592ec", // Europa
        "001bd4747d7d265edfe3bd3b7299886146ad850d51095fe77b763c32015685b9", // Ecuador
        "00003f6be51b51a1a0cf9c94232ab1bba1f5c1bfd5a0e8687e9647558536b791", // México
        "5ec475cf67a53e2f4fb67731777ef99e69ee891b3a970dab2171d7a0903420b2", // Paraguay
    )

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

    /** Descarga la lista de mostro.community y la guarda. Llamar fuera del hilo principal. */
    fun refresh(context: Context): Boolean = try {
        http.newCall(Request.Builder().url(SOURCE).build()).execute().use { resp ->
            if (!resp.isSuccessful) return false
            val text = resp.body?.string() ?: return false
            val keys = Regex("""pubkey:\s*['"]([^'"]+)['"]""").findAll(text)
                .mapNotNull { toHex(it.groupValues[1].trim()) }.toSet()
            if (keys.isEmpty()) return false
            Prefs(context).trustedPubkeys = keys
            true
        }
    } catch (e: Exception) {
        false
    }

    /**
     * Descarga la lista y aprende el nombre de cada nodo de confianza, aunque ahora
     * no tenga órdenes pendientes. Llamar fuera del hilo principal.
     */
    suspend fun refreshAll(context: Context) {
        refresh(context)
        val prefs = Prefs(context)
        val names = NostrClient.fetchNodeNames(prefs.relays, prefs.trustedPubkeys)
        if (names.isNotEmpty()) prefs.rememberNodes(names)
    }

    /** Acepta hex de 64 caracteres o npub (bech32). */
    fun toHex(key: String): String? {
        if (key.length == 64 && key.all { it in '0'..'9' || it in 'a'..'f' }) return key
        if (!key.startsWith("npub1")) return null
        val charset = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
        val data = key.substringAfterLast('1').dropLast(6)
        var acc = 0
        var bits = 0
        val out = StringBuilder()
        for (c in data) {
            val v = charset.indexOf(c)
            if (v < 0) return null
            acc = (acc shl 5) or v
            bits += 5
            while (bits >= 8) {
                bits -= 8
                out.append("%02x".format((acc shr bits) and 0xff))
            }
            acc = acc and ((1 shl bits) - 1)
        }
        return out.toString().takeIf { it.length == 64 }
    }
}

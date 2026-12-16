package com.pabz.mostroalert

/**
 * Nodos que la app Mostro marca como "de confianza" (lista de mostro.community,
 * copiada de MostroP2P/mobile lib/core/config/communities.dart) más el nodo oficial.
 */
object TrustedNodes {
    val PUBKEYS = setOf(
        "82fa8cb978b43c79b2156585bac2c011176a21d2aead6d9f7c575c005be88390", // Mostro (oficial)
        "00000235a3e904cfe1213a8a54d6f1ec1bef7cc6bfaabd6193e82931ccf1366a", // Cuba
        "0000cc02101ec29eea9ce623258752b9d7da66c27845ed26846dd0b0fc736b40", // España
        "00000978acc594c506976c655b6decbf2d4af25ffdaa6680f2a9568b0a88441b", // Colombia
        "00007cb3305fb972f5cc83f83a8fbca1e64e93c9d1369880a9fd62ef95d23f91", // Bolivia
        "000009ee1e4b1dc7add19ab30e4ef854d7b562e208b62686fd9002b50b24dabb",
        "b3626fe91b602bdbca3673bec0855221f41dc8f6d0e4027e51eaa525d68d87f2",
        "00037abd44e7a846689e230d5446abcd0d56a344fa81fff85c09d1929feda486",
    )

    fun isTrusted(pubkey: String?) = pubkey != null && pubkey in PUBKEYS
}

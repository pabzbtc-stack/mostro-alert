package com.pabz.mostroalert

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Guarda las palabras de recuperación cifradas con AES-256-GCM. La clave vive en el
 * Android Keystore (hardware cuando el móvil lo tiene) y no se puede extraer del dispositivo.
 */
object SeedStore {
    private const val ALIAS = "mostrak_seed_key"
    private const val PREFS = "mostrak_secure"
    private const val KEY = "seed"

    private fun sp(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey = keyFor(ALIAS)

    private const val DATA_ALIAS = "mostrak_data_key"
    private const val DATA_KEY = "data"

    private fun keyFor(alias: String): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    /** Datos de MOSTRAK (compras, etc.) cifrados con su propia clave del Keystore. */
    fun saveData(c: Context, plain: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyFor(DATA_ALIAS))
        val ct = cipher.doFinal(plain.toByteArray())
        val enc = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
        sp(c).edit().putString(DATA_KEY, enc).commit()
    }

    fun loadData(c: Context): String? = try {
        val (iv, ct) = sp(c).getString(DATA_KEY, null)!!.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keyFor(DATA_ALIAS), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct))
    } catch (e: Exception) { null }

    fun clearData(c: Context) {
        sp(c).edit().remove(DATA_KEY).commit()
    }

    fun has(c: Context) = sp(c).contains(KEY)

    fun save(c: Context, phrase: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(Bip39.normalize(phrase).joinToString(" ").toByteArray())
        val enc = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
        sp(c).edit().putString(KEY, enc).commit()
    }

    /** Las palabras en claro, solo en memoria; null si no hay o no se pueden descifrar. */
    fun load(c: Context): String? = try {
        val (iv, ct) = sp(c).getString(KEY, null)!!.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct))
    } catch (e: Exception) { null }

    fun clear(c: Context) {
        sp(c).edit().remove(KEY).commit()
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
        } catch (_: Exception) { }
    }
}

package com.pabz.mostroalert

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** Aplica el idioma y el modo claro/oscuro elegidos por el usuario a un Context. */
object Localizer {
    fun wrap(base: Context, withTheme: Boolean = true): Context {
        val prefs = Prefs(base)
        val config = Configuration(base.resources.configuration)
        var changed = false
        when (prefs.language) {
            "es", "en" -> {
                val locale = Locale(prefs.language)
                Locale.setDefault(locale)
                config.setLocale(locale)
                changed = true
            }
        }
        if (withTheme) {
            val night = when (prefs.themeMode) {
                "light" -> Configuration.UI_MODE_NIGHT_NO
                "dark" -> Configuration.UI_MODE_NIGHT_YES
                else -> null
            }
            if (night != null) {
                config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                changed = true
            }
        }
        return if (changed) base.createConfigurationContext(config) else base
    }

    /** Firma que cambia cuando el usuario cambia idioma o modo: sirve para redibujar pantallas. */
    fun signature(context: Context): String = Prefs(context).let { "${it.language}/${it.themeMode}" }
}

/**
 * Texto traducido. Sin argumentos no se formatea: un "%" suelto (p. ej. "el % de la esquina")
 * haría fallar a String.format y cerraría la app.
 */
fun Context.str(id: Int, vararg args: Any): String = if (args.isEmpty()) getString(id) else getString(id, *args)

package com.pabz.mostroalert

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Tonos y vibración propios de las alertas (las notificaciones van en un canal silencioso). */
object AlertSound {
    const val DEFAULT_TONE = "tone_campanita"

    /** Recurso de res/raw → nombre visible. Los cuatro primeros son discretos. */
    val TONES: List<Pair<String, Int>> = listOf(
        "tone_campanita" to R.string.tone_campanita,
        "tone_gota" to R.string.tone_gota,
        "tone_susurro" to R.string.tone_susurro,
        "tone_pulso_suave" to R.string.tone_pulso_suave,
        "tone_moneda" to R.string.tone_moneda,
        "tone_rayo" to R.string.tone_rayo,
        "tone_fanfarria" to R.string.tone_fanfarria,
        "tone_sirena" to R.string.tone_sirena,
        "tone_rugido_monstruo" to R.string.tone_rugido_monstruo,
        "tone_monstruo_hambriento" to R.string.tone_monstruo_hambriento,
    )

    fun label(c: Context, tone: String): String =
        c.str(TONES.firstOrNull { it.first == tone }?.second ?: R.string.tone_campanita)

    private val RAW = mapOf(
        "tone_campanita" to R.raw.tone_campanita,
        "tone_gota" to R.raw.tone_gota,
        "tone_susurro" to R.raw.tone_susurro,
        "tone_pulso_suave" to R.raw.tone_pulso_suave,
        "tone_moneda" to R.raw.tone_moneda,
        "tone_rayo" to R.raw.tone_rayo,
        "tone_fanfarria" to R.raw.tone_fanfarria,
        "tone_sirena" to R.raw.tone_sirena,
        "tone_rugido_monstruo" to R.raw.tone_rugido_monstruo,
        "tone_monstruo_hambriento" to R.raw.tone_monstruo_hambriento,
    )

    @Suppress("UNUSED_PARAMETER")
    private fun rawId(c: Context, tone: String): Int = RAW[tone] ?: R.raw.tone_campanita

    private var preview: MediaPlayer? = null

    /** Curva cuadrática: el deslizador se percibe más lineal que con volumen lineal. */
    private fun gain(volume: Int): Float {
        val f = volume.coerceIn(0, 100) / 100f
        return f * f
    }

    /** Reproduce el tono. Devuelve el reproductor, o null si no se pudo. */
    private fun start(c: Context, tone: String, volume: Int, onDone: () -> Unit): MediaPlayer? {
        if (volume <= 0) return null
        return try {
            val afd = c.resources.openRawResourceFd(rawId(c, tone)) ?: return null
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            val v = gain(volume)
            mp.setVolume(v, v)
            mp.setOnCompletionListener { it.release(); onDone() }
            mp.setOnErrorListener { p, _, _ -> p.release(); onDone(); true }
            mp.prepare()
            mp.start()
            mp
        } catch (_: Exception) {
            null
        }
    }

    private fun vibrator(c: Context): Vibrator? {
        val vib: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
            c.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            c.getSystemService(Vibrator::class.java)
        }
        return vib?.takeIf { it.hasVibrator() }
    }

    /** Pulso corto con la intensidad indicada, para notarla mientras se mueve la barra. */
    fun pulse(c: Context, strength: Int) {
        val vib = vibrator(c) ?: return
        val s = strength.coerceIn(1, 100)
        val effect = if (vib.hasAmplitudeControl()) {
            VibrationEffect.createOneShot(180, (s * 255 / 100).coerceIn(1, 255))
        } else {
            VibrationEffect.createOneShot(40L + s * 2L, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        try { vib.vibrate(effect) } catch (_: Exception) { }
    }

    /** Vibración en tres pulsos; la intensidad cambia la amplitud (o la duración si el móvil no la admite). */
    fun vibrate(c: Context, strength: Int) {
        val vib = vibrator(c) ?: return
        val s = strength.coerceIn(1, 100)
        val effect = if (vib.hasAmplitudeControl()) {
            val amp = (s * 255 / 100).coerceIn(1, 255)
            VibrationEffect.createWaveform(longArrayOf(0, 250, 120, 250, 120, 400), intArrayOf(0, amp, 0, amp, 0, amp), -1)
        } else {
            val on = 80L + s * 3L
            VibrationEffect.createWaveform(longArrayOf(0, on, 120, on, 120, on + 100), -1)
        }
        try {
            vib.vibrate(effect)
        } catch (_: Exception) { }
    }

    /**
     * Avisa de una alerta respetando el modo del móvil: en silencio no hace nada,
     * en modo vibración solo vibra. Espera a que acabe el tono (máx. 4 s).
     */
    suspend fun alert(c: Context, sound: Boolean, vibrate: Boolean) {
        val prefs = Prefs(c)
        val ringer = c.getSystemService(AudioManager::class.java)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        if (ringer == AudioManager.RINGER_MODE_SILENT) return
        if (vibrate) vibrate(c, prefs.vibrationStrength)
        if (!sound || ringer != AudioManager.RINGER_MODE_NORMAL) return
        val done = CompletableDeferred<Unit>()
        val mp = start(c, prefs.alertTone, prefs.alertVolume) { done.complete(Unit) } ?: return
        if (withTimeoutOrNull(4000) { done.await() } == null) {
            try { mp.release() } catch (_: Exception) { }
        }
    }

    /** Prueba desde ajustes: corta la prueba anterior. */
    fun preview(c: Context, tone: String, volume: Int) {
        stopPreview()
        preview = start(c.applicationContext, tone, volume) { preview = null }
    }

    /** Mientras se arrastra el volumen: ajusta la prueba que suena, o empieza otra si ya acabó. */
    fun previewVolume(c: Context, tone: String, volume: Int) {
        val mp = preview
        val playing = try { mp?.isPlaying == true } catch (_: Exception) { false }
        if (playing) {
            val v = gain(volume)
            try { mp!!.setVolume(v, v) } catch (_: Exception) { }
        } else {
            preview(c, tone, volume)
        }
    }

    fun stopPreview() {
        try { preview?.release() } catch (_: Exception) { }
        preview = null
    }
}

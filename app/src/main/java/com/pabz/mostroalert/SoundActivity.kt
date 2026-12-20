package com.pabz.mostroalert

import android.os.Bundle
import android.widget.SeekBar
import android.widget.TextView

/** Ajustes de sonido y vibración de las alertas: volumen, intensidad y tono. */
class SoundActivity : BaseActivity() {
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sound)
        prefs = Prefs(this)

        val volLabel = findViewById<TextView>(R.id.volumeLabel)
        val volume = findViewById<SeekBar>(R.id.volume)
        volume.progress = prefs.alertVolume
        volLabel.text = str(R.string.volume_n, prefs.alertVolume)
        volume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                volLabel.text = str(R.string.volume_n, p)
                if (!fromUser) return
                prefs.alertVolume = p
                // Suena mientras se arrastra: ajusta el tono en curso o lo vuelve a lanzar.
                AlertSound.previewVolume(this@SoundActivity, prefs.alertTone, p)
            }
            override fun onStartTrackingTouch(s: SeekBar) {
                AlertSound.preview(this@SoundActivity, prefs.alertTone, s.progress)
            }
            override fun onStopTrackingTouch(s: SeekBar) {
                prefs.alertVolume = s.progress
            }
        })

        // El deslizador va de 0 a 99 y la intensidad de 1 a 100.
        val vibLabel = findViewById<TextView>(R.id.vibrationLabel)
        val vibration = findViewById<SeekBar>(R.id.vibration)
        vibration.progress = prefs.vibrationStrength - 1
        vibLabel.text = str(R.string.vibration_n, prefs.vibrationStrength)
        vibration.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var lastPulse = 0L
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                vibLabel.text = str(R.string.vibration_n, p + 1)
                if (!fromUser) return
                prefs.vibrationStrength = p + 1
                // Vibra mientras se arrastra, con un pulso corto cada 250 ms como mucho.
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastPulse >= 250) {
                    lastPulse = now
                    AlertSound.pulse(this@SoundActivity, p + 1)
                }
            }
            override fun onStartTrackingTouch(s: SeekBar) {
                lastPulse = android.os.SystemClock.uptimeMillis()
                AlertSound.pulse(this@SoundActivity, s.progress + 1)
            }
            override fun onStopTrackingTouch(s: SeekBar) {
                prefs.vibrationStrength = s.progress + 1
                AlertSound.pulse(this@SoundActivity, s.progress + 1)
            }
        })

        // Rueda con los tonos: el que queda en el centro es el elegido y suena al pararse.
        val tones = AlertSound.TONES
        val start = tones.indexOfFirst { it.first == prefs.alertTone }.coerceAtLeast(0)
        val wheel = WheelPicker(this, 0, tones.lastIndex, start, { i -> str(tones[i].second) },
            { getColor(R.color.text) }, rowDp = 40)
        findViewById<android.widget.FrameLayout>(R.id.tones).addView(wheel)
        val play = Runnable { AlertSound.preview(this, prefs.alertTone, prefs.alertVolume) }
        wheel.onChange = { i ->
            prefs.alertTone = tones[i].first
            wheel.removeCallbacks(play)
            wheel.postDelayed(play, 450)
        }

        findViewById<android.view.View>(R.id.test).setOnClickListener {
            AlertSound.preview(this, prefs.alertTone, prefs.alertVolume)
            AlertSound.vibrate(this, prefs.vibrationStrength)
        }
    }

    override fun onPause() {
        super.onPause()
        AlertSound.stopPreview()
    }
}

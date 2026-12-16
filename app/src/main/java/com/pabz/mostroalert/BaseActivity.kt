package com.pabz.mostroalert

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.MenuItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Base de todas las pantallas: aplica el modo claro/oscuro elegido y gestiona la flecha de volver. */
open class BaseActivity : Activity() {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var appliedMode = ""

    override fun attachBaseContext(newBase: Context) {
        appliedMode = Localizer.signature(newBase)
        super.attachBaseContext(Localizer.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (this !is MainActivity) actionBar?.setDisplayHomeAsUpEnabled(true)
        // El título del manifiesto no sigue el idioma elegido en la app: lo ponemos a mano.
        try {
            val res = packageManager.getActivityInfo(componentName, 0).labelRes
            if (res != 0) setTitle(res)
        } catch (_: Exception) { }
    }

    override fun onResume() {
        super.onResume()
        // Si se cambió el modo en otra pantalla, redibujar esta.
        if (Localizer.signature(this) != appliedMode) recreate()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

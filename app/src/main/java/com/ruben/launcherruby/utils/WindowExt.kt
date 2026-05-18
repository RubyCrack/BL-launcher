package com.ruben.launcherruby.utils

import android.os.Build
import android.view.View
import android.view.Window

/**
 * Oculta barras de sistema de forma compatible con API 21+.
 * Usa WindowInsetsController en API 30+ aislado en una clase separada
 * para evitar VerifyError en Android 9 (el Class Verifier no carga la clase
 * si el SDK del dispositivo es inferior al targetApi declarado).
 */
fun Window.ocultarBarrasSistema() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        WindowInsetsApi30.ocultar(this)
    } else {
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                )
    }
}

@android.annotation.TargetApi(Build.VERSION_CODES.R)
private object WindowInsetsApi30 {
    fun ocultar(window: Window) {
        window.insetsController?.apply {
            hide(android.view.WindowInsets.Type.systemBars())
            systemBarsBehavior =
                android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
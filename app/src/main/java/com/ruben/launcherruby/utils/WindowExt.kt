package com.ruben.launcherruby.utils

import android.os.Build
import android.view.View
import android.view.Window
import androidx.annotation.RequiresApi

/**
 * Oculta barras de sistema de forma compatible con API 21+.
 *
 * Usa WindowInsetsController en API 30+ aislado en una clase separada
 * para evitar VerifyError en Android 9: el Class Verifier de Dalvik
 * carga y verifica clases de forma eager, por lo que cualquier referencia
 * a una API superior al SDK del dispositivo en la misma clase provoca
 * VerifyError en runtime aunque el código no se ejecute.
 * Al aislar la llamada en WindowInsetsApi30, esa clase solo se carga
 * si Build.VERSION.SDK_INT >= R, eliminando el problema.
 *
 * FIX v2.1 — @android.annotation.TargetApi sustituido por
 * @RequiresApi de AndroidX: mismo efecto en runtime, pero además
 * activa el lint check en tiempo de compilación si alguien llama
 * al objeto sin guardia de versión.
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

@RequiresApi(Build.VERSION_CODES.R)
private object WindowInsetsApi30 {
    fun ocultar(window: Window) {
        window.insetsController?.apply {
            hide(android.view.WindowInsets.Type.systemBars())
            systemBarsBehavior =
                android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
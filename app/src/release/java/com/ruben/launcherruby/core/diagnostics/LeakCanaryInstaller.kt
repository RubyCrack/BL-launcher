package com.ruben.launcherruby.core.diagnostics

import android.content.Context

/**
 * Variante RELEASE: stub no-op. LeakCanary es debugImplementation, así que en
 * release no existe la librería y no hay nada que instalar. La variante real
 * vive en src/debug.
 */
object LeakCanaryInstaller {

    @Suppress("UNUSED_PARAMETER")
    fun install(context: Context) {
        // No-op: sin LeakCanary en release.
    }
}

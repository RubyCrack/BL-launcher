package com.ruben.launcherruby.core.diagnostics

import android.content.Context
import android.os.Build
import com.ruben.launcherruby.core.diagnostics.crash.LeakTraceStore
import leakcanary.EventListener
import leakcanary.LeakCanary

/**
 * Variante DEBUG: engancha LeakCanary para persistir cada análisis de heap en
 * [LeakTraceStore], de modo que "Exportar diagnóstico" incluya los leaks sin
 * depender de fotos de la pantalla de LeakCanary.
 *
 * Existe un stub no-op gemelo en src/release: LeakCanary es debugImplementation
 * y no está en el APK de release, así que ese variante no puede (ni debe)
 * referenciar sus clases.
 */
object LeakCanaryInstaller {

    fun install(context: Context) {
        val appContext = context.applicationContext
        LeakCanary.config = LeakCanary.config.run {
            copy(
                referenceMatchers = referenceMatchers +
                    NotificationListenerLeakMatcher.forSdk(Build.VERSION.SDK_INT),
                eventListeners = eventListeners + EventListener { event ->
                    // HeapAnalysisDone llega en el hilo de análisis de LeakCanary (no Main).
                    if (event is EventListener.Event.HeapAnalysisDone<*>) {
                        LeakTraceStore.record(appContext, event.heapAnalysis.toString())
                    }
                }
            )
        }
    }
}

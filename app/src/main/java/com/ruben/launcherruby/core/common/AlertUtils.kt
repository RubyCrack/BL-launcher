package com.ruben.launcherruby.core.common

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

object AlertUtils {

    // Handler singleton: una sola instancia por vida del proceso.
    // Evita alocar Handler en cada llamada — barato pero no gratuito en Android 9.
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Muestra un Toast de forma segura desde cualquier hilo.
     *
     * v3.0 — eliminado el custom Toast con LayoutInflater:
     *   - inflate() sobre eMMC lento puede costar 8–20 ms → jank garantizado
     *     si coincide con un frame en el AC8257.
     *   - Toast.view está deprecado desde API 30 y roto en varias ROMs chinas.
     *   - El custom layout no justifica el coste en un entorno automotriz donde
     *     la prioridad es frametime estable, no estética del Toast.
     *
     * Si se necesita un aviso visual más elaborado, usar una View overlay ligera
     * gestionada por la Activity (sin inflation por evento).
     *
     * WeakReference eliminada: mainHandler.post() se despacha en el siguiente
     * ciclo del Main Looper (~1 frame). El riesgo de leak por retener el context
     * esos microsegundos es teórico. La complejidad añadida no compensa.
     */
    fun show(context: Context?, message: String, iconRes: Int = 0) {
        if (context == null) return

        // Captura directa: el post se ejecuta casi inmediatamente.
        val appCtx = context.applicationContext

        mainHandler.post {
            // Guardia para Activities destruidas — comprobamos en el momento
            // de ejecución, no en el de encolado, para mayor precisión.
            if (context is Activity && (context.isFinishing || context.isDestroyed)) return@post

            try {
                Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                // Silencioso: en algunas ROMs de head unit el WindowManager
                // puede estar en estado inconsistente durante arranque/apagado.
            }
        }
    }
}
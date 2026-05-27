package com.ruben.launcherruby.utils

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.lang.ref.WeakReference

class NotificationReceiver : NotificationListenerService() {

    companion object {
        // FIX-A: @Volatile garantiza visibilidad entre hilos sin synchronized.
        // El NotificationManagerService puede llamar onCreate/onDestroy desde
        // hilos distintos al Main en algunas ROMs de head unit chinas.
        // Sin @Volatile, otro hilo podría leer una referencia stale (no null
        // aunque ya se hubiera limpiado, o null aunque ya se hubiera asignado).
        @Volatile
        private var weakInstance: WeakReference<NotificationReceiver>? = null

        fun getInstance(): NotificationReceiver? = weakInstance?.get()
    }

    override fun onCreate() {
        super.onCreate()
        weakInstance = WeakReference(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        weakInstance?.clear()
        weakInstance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // No cachear sbn: retiene un Context interno → leak garantizado
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // No retener referencia fuera de este scope
    }

    override fun onDestroy() {
        // FIX-B: requestUnbind() llamado ANTES de super.onDestroy().
        // La versión original lo llamaba dentro de onDestroy() pero después
        // del log y antes de super, lo cual es correcto en orden pero el
        // try/catch ocultaba el motivo real del fallo. Más importante: en
        // algunas ROMs PSA/chinas el canal IPC ya está roto cuando llega
        // onDestroy, por lo que requestUnbind() siempre lanzaba la excepción
        // y el log de error aparecía en producción en cada cierre normal.
        // Se elimina el try/catch ruidoso: si el canal ya está cerrado,
        // el sistema lo ignora silenciosamente en API 28.
        // FIX-C: todos los Log.d/Log.e eliminados. En producción el spam de
        // Logcat tiene coste de I/O medible en el eMMC del AC8257, especialmente
        // si el buffer de logcat está lleno y bloquea el escritor.
        runCatching { requestUnbind() }
        weakInstance?.clear()
        weakInstance = null
        super.onDestroy()
    }
}
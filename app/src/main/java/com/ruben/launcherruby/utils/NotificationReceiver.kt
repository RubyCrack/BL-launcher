package com.ruben.launcherruby.utils

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.lang.ref.WeakReference

class NotificationReceiver : NotificationListenerService() {

    companion object {
        private const val TAG = "BBird_Notif"

        private var weakInstance: WeakReference<NotificationReceiver>? = null

        fun getInstance(): NotificationReceiver? = weakInstance?.get()
    }

    // -------------------------------------------------------------------------
    // Ciclo de vida del Listener
    // -------------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        weakInstance = WeakReference(this)
        Log.d(TAG, "Servicio creado.")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.d(TAG, "Canal IPC vinculado al NotificationManagerService ✓")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        // En este punto el Wrapper ha liberado su referencia. Limpieza segura.
        weakInstance?.clear()
        weakInstance = null
        Log.d(TAG, "Canal IPC cerrado. Wrapper desvinculado ✓")
    }

    // -------------------------------------------------------------------------
    // Callbacks de notificaciones
    // -------------------------------------------------------------------------

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Procesamiento mínimo: no cachear 'sbn' en campos de instancia.
        // StatusBarNotification retiene un Context interno; guardarlo = leak garantizado.
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // No retener referencia a 'sbn' fuera de este scope.
    }

    // -------------------------------------------------------------------------
    // Destrucción
    // -------------------------------------------------------------------------

    override fun onDestroy() {
        Log.d(TAG, "onDestroy iniciado — solicitando cierre de canal IPC...")

        try {
            requestUnbind()
            Log.d(TAG, "requestUnbind() enviado al NotificationManagerService.")
        } catch (e: Exception) {
            // IllegalStateException posible si el canal ya fue cerrado por el sistema.
            Log.e(TAG, "requestUnbind() falló (canal ya cerrado o HW lento): ${e.message}")
        }

        weakInstance?.clear()

        super.onDestroy()
        Log.d(TAG, "onDestroy completado.")
    }
}
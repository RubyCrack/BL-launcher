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
        // FIX-B: requestUnbind() con reintento y limpieza total de instancia.
        // En algunas radios Android 9, el sistema retiene el wrapper nativo.
        // Llamar a requestUnbind() es la única forma oficial de soltar esa referencia.
        try {
            requestUnbind()
        } catch (_: Exception) {
            // Silencioso: el canal ya puede estar cerrado
        }

        weakInstance?.clear()
        weakInstance = null
        super.onDestroy()
    }
}
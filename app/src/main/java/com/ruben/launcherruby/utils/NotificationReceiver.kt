package com.ruben.launcherruby.utils

import android.service.notification.NotificationListenerService

/**
 * NotificationReceiver — servicio de escucha de notificaciones.
 *
 * Necesario para que MusicManager pueda registrar un ComponentName válido
 * con MediaSessionManager.getActiveSessions() y
 * MediaSessionManager.addOnActiveSessionsChangedListener().
 *
 * Declarar en AndroidManifest.xml:
 *
 *   <service
 *       android:name=".utils.NotificationReceiver"
 *       android:label="BlackBird Launcher"
 *       android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"
 *       android:exported="true">
 *       <intent-filter>
 *           <action android:name="android.service.notification.NotificationListenerService" />
 *       </intent-filter>
 *   </service>
 *
 * Y en el manifest añadir el permiso:
 *   <uses-permission android:name="android.permission.MEDIA_CONTENT_CONTROL" />
 */
class NotificationReceiver : NotificationListenerService()
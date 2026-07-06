package com.ruben.launcherruby

import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import android.app.Application
import android.content.Context
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarExternCanClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.hardware.jancar.system.JancarSystemClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.core.diagnostics.crash.OfflineCrashReporter
import com.ruben.launcherruby.core.diagnostics.performance.MainThreadWatchdog

class BlackBirdApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Lo PRIMERO: fijar la zona horaria del proceso antes de cualquier formateo de fecha o log,
        // que ya usan LocalDateTime.now()/Date() (zona por defecto del proceso).
        aplicarZonaHorariaForzada()
        OfflineCrashReporter.install(this)
        // Captura congelados del Main Thread que el crash reporter no ve por no ser excepciones.
        // Umbral bajado a 1800ms (antes 5000ms = paridad ANR): el congelado real visto en los logs
        // de campo fue de 2261ms y se colaba por debajo del umbral ANR sin dejar traza. 1800ms captura
        // esos parones sub-ANR (p.ej. el pico de carga del mapa) sin dispararse en jank normal.
        MainThreadWatchdog.install(this, stallThresholdMs = 1800L)
        // Persiste los análisis de LeakCanary en filesDir/LeakTraces para que "Exportar
        // diagnóstico" los incluya. Real solo en debug; en release es un stub no-op.
        com.ruben.launcherruby.core.diagnostics.LeakCanaryInstaller.install(this)
        // Recupera y exporta en segundo plano sesiones CAN interrumpidas aunque el
        // autoarranque esté desactivado. startSession comparte el mismo executor y
        // queda ordenado después de esta recuperación.
        CanBusDiagnosticLogger.initialize(this)
        AppRegistryManager.prewarm(this)
        JancarCanBusClient.start(this)
        JancarCarServiceClient.start(this)
        JancarExternCanClient.start(this)
        JancarMediaSourceClient.start(this)
        JancarRadioClient.start(this)
        JancarBluetoothClient.start(this)
        JancarSystemClient.start(this)
        JancarMcuEventMonitor.start(this)

        val prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        if (prefs.getBoolean(Prefs.Key.AUTO_START_CAN_LOG, Prefs.Default.AUTO_START_CAN_LOG)) {
            com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger.startSession(this, silent = true)
            // Retrasar el Toast 5 segundos para asegurar que el WindowManager de la radio ha cargado y no crashee
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                com.ruben.launcherruby.ui.common.AlertUtils.show(this, "Registro CAN Auto-Iniciado")
            }, 5000)
        }
    }

    /**
     * Fuerza la zona horaria del PROCESO del launcher (Prefs.Key.TIMEZONE, por defecto
     * "Europe/Madrid"). El firmware de estas HU suele quedarse en CET sin horario de verano, así
     * que muestra 1h menos en verano. No tocamos la hora del sistema (es UTC y suele estar bien
     * tras sincronizar por red); solo cambiamos cómo ESTE proceso interpreta esa UTC, de modo que
     * el reloj de Home, el modo noche solar y los logs salgan en hora local correcta con DST.
     *
     * Valor "system" => no forzar (usar la zona del firmware). Un id inválido se ignora.
     */
    private fun aplicarZonaHorariaForzada() {
        runCatching {
            val prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            val tzId = prefs.getString(Prefs.Key.TIMEZONE, Prefs.Default.TIMEZONE) ?: Prefs.Default.TIMEZONE
            if (tzId != "system" && tzId in java.util.TimeZone.getAvailableIDs()) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(tzId))
            }
        }
    }
}

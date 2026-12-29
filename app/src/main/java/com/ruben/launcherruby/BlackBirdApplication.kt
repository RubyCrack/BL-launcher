package com.ruben.launcherruby

import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.InAppAlertManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.ruben.launcherruby.hardware.apps.AppIconCache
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
import com.ruben.launcherruby.core.notifications.NotificationReceiver
import com.ruben.launcherruby.core.diagnostics.performance.MainThreadWatchdog
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.CombinedRecordingCoordinator
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSource
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.core.startup.DeferredClientStartupController
import com.ruben.launcherruby.core.startup.DeferredClientStep
import com.ruben.launcherruby.core.startup.awaitDeferredClients
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BlackBirdApplication : Application() {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var deferredClientsRequested = false
    private val startupUpdates by lazy {
        com.ruben.launcherruby.core.updater.OtaStartupUpdates(
            CoroutineScope(SupervisorJob() + DispatcherProvider.main))
    }

    fun prepareUpdatesAfterHomeFrame() = startupUpdates.start(this)

    private val deferredClients by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DeferredClientStartupController(
            schedule = { task, delayMs -> mainHandler.postDelayed(task, delayMs) },
            execute = { step ->
                when (step) {
                    DeferredClientStep.APP_REGISTRY -> AppRegistryManager.prewarm(this)
                    DeferredClientStep.MEDIA_SOURCE -> JancarMediaSourceClient.start(this)
                    DeferredClientStep.RADIO -> JancarRadioClient.start(this)
                    DeferredClientStep.BLUETOOTH -> JancarBluetoothClient.start(this)
                    DeferredClientStep.SYSTEM -> JancarSystemClient.start(this)
                    DeferredClientStep.EXTERN_CAN -> JancarExternCanClient.start(this)
                }
            },
            onMark = { step, event ->
                PerfProbe.mark("App.deferredClient.${step.reportName}.$event")
            },
            onCompleted = {
                PerfProbe.startupMilestone(StartupMilestone.DEFERRED_CLIENT_REQUESTS_SUBMITTED)
                PerfProbe.mark("App.deferredClients.requests_submitted")
                CoroutineScope(SupervisorJob() + DispatcherProvider.computation).launch {
                    val missing = awaitDeferredClients(isReady = { step ->
                        when (step) {
                            DeferredClientStep.APP_REGISTRY -> AppRegistryManager.state.value != null
                            DeferredClientStep.MEDIA_SOURCE -> JancarMediaSourceClient.isStartupReady
                            DeferredClientStep.RADIO -> JancarRadioClient.isStartupReady
                            DeferredClientStep.BLUETOOTH -> JancarBluetoothClient.isStartupReady
                            DeferredClientStep.SYSTEM -> JancarSystemClient.isStartupReady
                            DeferredClientStep.EXTERN_CAN -> JancarExternCanClient.state.value.connected
                        }
                    })
                    PerfProbe.mark("App.deferredClients.settled missing=${missing.joinToString { it.reportName }}")
                    PerfProbe.startupMilestone(if (missing.isEmpty()) StartupMilestone.DEFERRED_CLIENTS_READY
                        else StartupMilestone.DEFERRED_CLIENTS_DEGRADED)
                }
            },
            isPowerAwake = { JancarMcuEventMonitor.state.value.powerAwake }
        )
    }

    override fun onCreate() {
        super.onCreate()
        PerfProbe.startupMilestone(StartupMilestone.PROCESS_STARTED)
        PerfProbe.mark("App.onCreate.start")
        if (!ProfilePrefsManager(this).resumePendingReset()) {
            android.util.Log.w("BlackBirdApplication", "No se pudo completar el restablecimiento pendiente")
        }
        InAppAlertManager.install(this)
        // Lo PRIMERO: fijar la zona horaria del proceso antes de cualquier formateo de fecha o log,
        // que ya usan LocalDateTime.now()/Date() (zona por defecto del proceso).
        aplicarZonaHorariaForzada()
        OfflineCrashReporter.install(this)
        // Captura congelados del Main Thread que el crash reporter no ve por no ser excepciones.
        // Umbral bajado a 1800ms (antes 5000ms = paridad ANR): el congelado real visto en los logs
        // de campo fue de 2261ms y se colaba por debajo del umbral ANR sin dejar traza. 1800ms captura
        // esos parones sub-ANR (p.ej. el pico de carga del mapa) sin dispararse en jank normal.
        MainThreadWatchdog.install(
            this,
            stallThresholdMs = 1800L,
            power = JancarMcuEventMonitor.state
        )
        // Persiste los análisis de LeakCanary en filesDir/LeakTraces para que "Exportar
        // diagnóstico" los incluya. Real solo en debug; en release es un stub no-op.
        com.ruben.launcherruby.core.diagnostics.LeakCanaryInstaller.install(this)
        // Recupera y exporta en segundo plano sesiones CAN interrumpidas aunque el
        // autoarranque esté desactivado. startSession comparte el mismo executor y
        // queda ordenado después de esta recuperación.
        CanBusDiagnosticLogger.initialize(this)
        // Estos clientes alimentan seguridad y telemetría visible del dashboard; deben estar
        // listos incluso antes de que Home llegue a dibujarse.
        JancarCanBusClient.start(this)
        JancarCarServiceClient.start(this)
        JancarMcuEventMonitor.start(this) { awake ->
            if (!awake) {
                com.ruben.launcherruby.core.updater.OtaUpdater.pauseActiveDownload()
                CanBusDiagnosticLogger.flushNow()
                com.ruben.launcherruby.hardware.obd.ObdDiagnosticRecording.checkpointOnSleep()
            }
            JancarCanBusClient.setPowerAwake(this, awake)
            JancarCarServiceClient.setPowerAwake(this, awake)
            JancarSystemClient.setPowerAwake(this, awake)
            JancarExternCanClient.setPowerAwake(awake)
            JancarBluetoothClient.setPowerAwake(this, awake)
            JancarRadioClient.setPowerAwake(this, awake)
            JancarMediaSourceClient.setPowerAwake(this, awake)
            NotificationReceiver.onPowerChanged(awake)
            if (awake) {
                retryDeferredClientsAfterOutage()
            } else if (deferredClientsRequested) {
                deferredClients.pause()
            }
        }
        val prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        if (ObdDashboardTelemetry.hasConfiguredAdapter(prefs)) ObdDashboardTelemetry.live(this)
        PerfProbe.mark("App.criticalClients.ready")

        // Catálogo y fuentes multimedia no cambian el primer frame del launcher. Se inician
        // cuando Home ya ha enviado su primer dibujo para no competir con la pantalla inicial.
        PerfProbe.mark("App.deferredClients.pending")

        if (prefs.getBoolean(Prefs.Key.AUTO_START_CAN_LOG, Prefs.Default.AUTO_START_CAN_LOG) &&
            CombinedDiagnosticRecording.obdAvailable(this)
        ) {
            val started = CombinedDiagnosticRecording.start(this, setOf(DiagnosticSource.OBD))
            val sessionId = CombinedDiagnosticRecording.state.value.session?.id
            if (started && sessionId != null) {
                // Retrasar el Toast 5 segundos para asegurar que el WindowManager de la radio ha cargado y no crashee
                mainHandler.postDelayed({
                    val current = CombinedDiagnosticRecording.state.value
                    if (current.phase == CombinedRecordingCoordinator.Phase.RECORDING &&
                        current.session?.id == sessionId
                    ) {
                        AlertUtils.show(this, "Registro OBD Auto-Iniciado")
                    }
                }, 5000)
            }
        }
        PerfProbe.mark("App.onCreate.end")
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (com.ruben.launcherruby.ui.home.HomeMemoryPressurePolicy.shouldTrimMapMemory(level)) {
            AppIconCache.trim()
            LauncherBackgrounds.trimCache()
            com.ruben.launcherruby.features.spotify.SpotifyServices.trimArtworkMemoryIfInitialized()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        AppIconCache.trim()
        LauncherBackgrounds.trimCache()
        com.ruben.launcherruby.features.spotify.SpotifyServices.trimArtworkMemoryIfInitialized()
    }

    /** Called from Home only after its initial frame has been submitted to the renderer. */
    fun startDeferredClientsAfterHomeFrame() {
        if (deferredClients.start()) {
            deferredClientsRequested = true
            PerfProbe.mark("App.deferredClients.start")
            deferredClients.resumeIfPending()
        }
    }

    fun retryDeferredClientsAfterOutage() {
        if (!deferredClientsRequested || !JancarMcuEventMonitor.state.value.powerAwake) return
        deferredClients.resumeIfPending()
        JancarMediaSourceClient.retryIfExhausted()
        JancarRadioClient.retryIfExhausted()
        JancarBluetoothClient.retryIfExhausted()
        JancarSystemClient.retryIfExhausted()
        JancarExternCanClient.retryIfExhausted()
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

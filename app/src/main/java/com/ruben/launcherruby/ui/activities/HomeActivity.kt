package com.ruben.launcherruby.ui.activities

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.location.Location
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.animation.ValueAnimator
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModelProvider
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.MusicUiState
import com.google.android.gms.maps.CameraUpdateFactory
import com.ruben.launcherruby.BlackBirdApplication
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.common.FrameIntervalGate
import com.ruben.launcherruby.ui.home.startup.HomeAutoLaunchController
import com.ruben.launcherruby.ui.home.HomeAppFallbackController
import com.ruben.launcherruby.ui.home.HomeClockFormatter
import com.ruben.launcherruby.ui.home.telemetry.HomeHmiSafetyController
import com.ruben.launcherruby.ui.home.telemetry.HomeNeedleSweepController
import com.ruben.launcherruby.ui.home.telemetry.NeedleSweepReading
import com.ruben.launcherruby.ui.home.map.HomeLocationStatusController
import com.ruben.launcherruby.ui.home.map.HomeMapStartupGate
import com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicy
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import com.ruben.launcherruby.ui.home.music.HomeMusicAppSelectorController
import com.ruben.launcherruby.ui.home.music.HomeMusicProgressController
import com.ruben.launcherruby.ui.home.HomePhoneCardController
import com.ruben.launcherruby.ui.home.music.HomeRadioWaveController
import com.ruben.launcherruby.ui.home.music.HomeMusicUiController
import com.ruben.launcherruby.ui.home.music.HomeAlbumArtController
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.dashboard.HomePerformanceDashboardController
import com.ruben.launcherruby.ui.home.dashboard.HomeCardDashboardController
import com.ruben.launcherruby.ui.home.music.HomeVinylController
import com.ruben.launcherruby.ui.home.startup.HomeEntryPresentationPolicy
import com.ruben.launcherruby.ui.home.startup.HomeSecondaryReleaseReason
import com.ruben.launcherruby.ui.home.startup.HomeStagedStartupController
import com.ruben.launcherruby.ui.home.startup.HomeStartupPhasePolicy
import com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationOwner
import com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationPolicy
import com.ruben.launcherruby.ui.home.startup.HomeShellPresentationController
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.home.startup.HomeStartupResumeMode
import com.ruben.launcherruby.ui.home.startup.HomeStartupResumePolicy
import com.ruben.launcherruby.ui.home.startup.HomeStartupScheduler
import com.ruben.launcherruby.ui.home.startup.StartupOperation
import com.ruben.launcherruby.ui.home.startup.StartupOperationRunner
import com.ruben.launcherruby.ui.home.startup.StartupPermissionFollowUpGate
import com.ruben.launcherruby.ui.home.startup.HomeStartupPermissionsController
import com.ruben.launcherruby.ui.home.startup.StartupPermissionResultPolicy
import com.ruben.launcherruby.ui.home.startup.HomeStartupHealthController
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchPolicy
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchTarget
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.features.maps.location.SolarDaylightCalculator
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.home.telemetry.HomeThermalBudgetController
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingPolicy
import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.core.startup.SharedPreferencesProfileSessionStore
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.MapStartupUiPolicy
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.MusicAccessPolicy
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.views.RadioWaveView
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import com.ruben.launcherruby.ui.views.AutoResizeTextView
import com.ruben.launcherruby.ui.home.map.HomeMapPresentationController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.util.Calendar

/**
 * HomeActivity v5.1 — AC8257 Hardened Edition
 *
 * FIXES v5.1 sobre v5.0:
 *
 *  FIX-STUB-MAP  stubMapView = b.stubMapView estaba comentado (línea 396 original).
 *         Consecuencia: stubMapView era siempre null en modo "card", lo que hacía
 *         que la condición `tipo == "card" && stubMapView != null` fuera siempre
 *         false. El else-branch llamaba inicializarMapaPostLaunch() directamente
 *         con mapInflated = false, devolviendo null como MapView → el MapManager
 *         nunca se creaba → el mapa no cargaba. Esta es la causa principal del
 *         fallo intermitente observado en la pantalla izquierda (negra).
 *         Solución: descomentar la asignación.
 *
 *  FIX-SAVESTATE  MapView requiere 5 callbacks de ciclo de vida:
 *         onCreate, onResume, onPause, onSaveInstanceState, onDestroy.
 *         Faltaba onSaveInstanceState. En el AC8257 con LMK agresivo, si el
 *         proceso muere mientras la Activity está en background y el sistema
 *         intenta restaurarlo, el MapView puede quedar en estado inconsistente
 *         al recrearse (tiles corruptos, cámara reseteada a 0,0).
 *         Solución: añadir override onSaveInstanceState que delega en
 *         mapManager.guardarEstado(outState).
 */
class HomeActivity : AppCompatActivity() {

    // ── Layouts ───────────────────────────────────────────────────────────
    private sealed class Binding {
        class Classic(val b: ActivityHomeBinding) : Binding()
        class Card(val b: ActivityHomeCardBinding) : Binding()
        class Performance(val b: ActivityHomePerformanceBinding) : Binding()
    }
    private lateinit var ui: Binding
    private val classicUi     get() = (ui as? Binding.Classic)?.b
    private val cardUi        get() = (ui as? Binding.Card)?.b
    private val performanceUi get() = (ui as? Binding.Performance)?.b

    // ── ViewStubs para Instant Launch (v5.0) ──────────────────────────────
    private var mapInflated = false


    // ── Vistas resueltas (paso 1 del troceado: migrándose a HomeViews por grupos) ──
    // Grupos ya migrados: Performance gauges.
    private val views = HomeViews()

    // ── Variables Globales ──────────────────────────────────────────────────
    private val prefs: SharedPreferences by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private val profileSessionCoordinator by lazy {
        ProfileSessionCoordinator(SharedPreferencesProfileSessionStore(prefs))
    }
    private val clockFormatter by lazy { HomeClockFormatter() }
    private val autoLaunchController by lazy {
        HomeAutoLaunchController(
            applicationContext,
            profilePrefs,
            lifecycleScope,
            isActivityUnavailable = { isDestroyed || isFinishing },
            isAlreadyPlaying = { pkg ->
                val s = musicManager.state.value
                s.reproduciendo && s.paqueteApp == pkg
            },
            onPackageLaunched = { pkg -> musicManager.markStartupAutoLaunch(pkg) },
            // No lanzar apps de arranque encima de otra app (p.ej. Ajustes): solo con Home visible.
            isLauncherForeground = {
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            },
            // No devolver al dashboard mientras el usuario está en los Ajustes del launcher.
            isUserBusyInSettings = { SettingsActivity.enPrimerPlano }
        )
    }
    private val musicManager: MusicManager get() = viewModel.musicManager
    private val viewModel: HomeViewModel by lazy {
        ViewModelProvider(this)[HomeViewModel::class.java]
    }
    private var mapManager: MapManager? = null
    private val mapPresentationController = HomeMapPresentationController()
    private var mapFirstFrameReached = false
    private var mapInitializationPending = false
    private var startupPresentationOwner = HomeStartupPresentationOwner.SHELL
    private var pendingMapSavedState: Bundle? = null
    private val startupPermissionFollowUpGate = StartupPermissionFollowUpGate()
    private val stagedStartupController by lazy(LazyThreadSafetyMode.NONE) {
        HomeStagedStartupController(
            scheduler = object : HomeStartupScheduler {
                override fun postOnAnimation(runnable: Runnable, delayMs: Long) {
                    window.decorView.postOnAnimationDelayed(runnable, delayMs)
                }

                override fun remove(runnable: Runnable) {
                    window.decorView.removeCallbacks(runnable)
                }

                override fun nowMs(): Long = SystemClock.elapsedRealtime()
            },
            canRun = {
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    !isFinishing && !isDestroyed
            },
            runEssentials = ::runStartupEssentials,
            runSecondary = ::runStartupSecondary,
            runPermissions = ::runStartupPermissions,
            runDecorative = ::runStartupDecorative,
            onStageFailed = { stage, error ->
                PerfProbe.mark(
                    "Home.startup.${stage.name.lowercase()}.failed:" +
                        error.javaClass.simpleName
                )
                Log.e("HomeActivity", "Startup stage $stage failed", error)
            },
            onCompleted = {
                PerfProbe.startupMilestone(StartupMilestone.POST_FRAME_WORK_READY)
                PerfProbe.mark("Home.startup.complete")
            }
        )
    }
    private val startupOperationRunner = StartupOperationRunner { name, error ->
        PerfProbe.mark(
            "Home.startup.operation.failed:$name:${error.javaClass.simpleName}"
        )
        Log.e("HomeActivity", "Startup operation $name failed", error)
    }
    private val shellPresentationController by lazy(LazyThreadSafetyMode.NONE) {
        HomeShellPresentationController(
            refreshPreferences = prefsCache::refresh,
            rebuildAccentViews = { accentViews = buildAccentViews() },
            applyStaticTheme = {
                aplicarTemaSeleccionadoManual(
                    prefsCache.uiTheme,
                    applyMotion = false,
                    reason = HomeThemeApplyReason.COLD_SHELL
                )
            },
            applyStaticProfile = ::applyStaticProfileState
        )
    }
    private val mapInitializationRunnable = Runnable { initializePendingMapIfSafe() }
    private val postMapStartupRunnable = Runnable {
        stagedStartupController.onMapSubmitted()
        mapInitializationRunnable.run()
    }

    // ── Estado interno y Caché de UI (v4.4 Efficiency) ─────────────────────
    private var cacheUltimasRpm:      String? = null
    private var cacheUltimoColorBordeRpm: Int? = null
    // Dirty-check del TextView CAN dedicado de Classic (txtMapTempCanbus) para no forzar
    // relayout en cada tick (~40 ms). Ya NO arbitra quién posee el dock de Card: ese widget
    // sigue exclusivamente al estado de WeatherManager (fuenteCanbus) en onWeatherUiStateChanged.
    private var cacheClassicCanTemp:  String? = null
    private var cacheUltimoReloj:     String? = null
    private var cacheUltimoTitulo:    String? = null
    private var cacheUltimoPaquete:   String? = null
    private var radioWaveDefaultHeight = 0
    private var songTextNormalSizePx = 0f
    private var artistTextNormalSizePx = 0f
    private var songTextNormalTypeface: Typeface? = null
    private var fmTunerModeActive = false
    private var performanceSafetyWidgetActive = false
    // Rendering del dashboard "performance" (gauges + textos de estado). Null salvo
    // cuando el binding activo es Performance. Ver HomePerformanceDashboardController.
    private var perfDashboard: HomePerformanceDashboardController? = null
    private var cardDashboard: HomeCardDashboardController? = null
    private val tripComputer = com.ruben.launcherruby.ui.home.telemetry.TripComputer()
    // Cruise panel (mini-player de música del modo safety en Performance). Null salvo
    // cuando el binding activo es Performance. Ver HomeCruisePanelController.
    private var cruisePanel: com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController? = null
    private var canLogActiveForSafety = false
    private var pendingCanToPerfAfterPermission = false
    private var logHandoffInProgress = false
    private val musicControlsLogGate = ChangedOrHeartbeatGate(MUSIC_DIAGNOSTIC_HEARTBEAT_MS)
    private val musicLayoutLogGate = ChangedOrHeartbeatGate(MUSIC_DIAGNOSTIC_HEARTBEAT_MS)
    private var latestRangeKmForSafety = CarTelemetryManager.UNKNOWN_INT
    private var latestMapSafetyState = MapSafetyState.State()
    private var ultimaUbicacionModoNoche: Location? = null

    private val musicAppSelectorController by lazy {
        // FIX BUG 4: profilePrefs compartido — evita 3 instancias de ProfilePrefsManager
        HomeMusicAppSelectorController(this, lifecycleScope, musicManager, profilePrefs)
    }
    private val appFallbackController by lazy {
        // FIX BUG 4: profilePrefs compartido
        HomeAppFallbackController(this, lifecycleScope, profilePrefs)
    }
    private val hmiSafetyController by lazy {
        HomeHmiSafetyController(
            this,
            lifecycleScope,
            updateThermalPerformance = ::actualizarEstadoTermicoPerformance
        )
    }
    // Presupuesto térmico/movimiento extraído de esta Activity (refactor 2026-07-06).
    // Las lambdas conservan EXACTAMENTE los efectos previos sobre views/controllers.
    private val thermalBudgetController by lazy {
        HomeThermalBudgetController(
            renderStatus = { texto, hot, tempC ->
                performanceUi?.txtThermalStatusPerf?.text = texto
                performanceUi?.txtThermalStatusPerf?.setTextColor(
                    if (hot) COLOR_TEXT_WARNING else COLOR_TEXT_MUTED
                )
                // Espejo en la tarjeta de estado del cruise panel (misma info, sin cambiar de dashboard).
                performanceUi?.txtThermalStatusCruise?.text = texto
                performanceUi?.txtThermalStatusCruise?.setTextColor(
                    if (hot) COLOR_TEXT_WARNING else COLOR_TEXT_MUTED
                )
                views.txtThermalWarningGlobal?.visibility = if (hot) View.VISIBLE else View.GONE
                views.txtThermalWarningGlobal?.text =
                    if (hot) tempC?.let { "$it°C" } ?: "THERMAL" else "THERMAL"
            },
            aplicarNivelesTermicos = { level ->
                ThermalRenderBudget.intervalMs(level)?.let(albumGlowFrameGate::updateInterval)
                vinylController.setThermalLevel(level)
                radioWaveController.setThermalLevel(level)
                // THERMAL-CAM: cámara del mapa calmada (~5 Hz, umbral mayor) desde WARM.
                mapManager?.setCamaraCalmada(level != ThermalLevel.NORMAL)
            },
            calmarDecoraciones = {
                views.animatedBackground?.pausarAnimador()
                radioWaveController.ocultar()
                albumGlowAnimator?.cancel()
                views.albumGlowView?.alpha = 0f
                views.albumGlowView?.visibility = View.GONE
                // FIX-RIPPLE-HMI: el ripple INFINITE de radares también es motion decorativo.
                mapManager?.setAnimacionesDecorativas(false)
            },
            restaurarPreferenciaMovimiento = ::aplicarPreferenciaMovimiento,
            refrescarDecoracionesMusica = {
                actualizarGlowAnimador(ultimoEstado ?: musicManager.state.value)
                vinylController.onPreferenceChanged()
            },
            isReverseActive = { ultimoReverseActive == true },
            reduceMotionWhileDriving = { prefsCache.reduceMotionWhileDriving }
        )
    }
    // Fusión GPS+velocidad del mapa (P1 fix-time + P2 ticker de dead-reckoning).
    // El flag se relee en caliente vía prefsCache (refresh en onResume) → el toggle de
    // Settings aplica sin reiniciar. OFF (default) ⇒ passthrough exacto. Ver
    // HomeMapFusionController y docs/reverse_engineering/gps_findings.md.
    private val mapFusionController by lazy {
        HomeMapFusionController(
            isFusionEnabled = { prefsCache.mapFusionOn },
            vehicleSpeedKmh = {
                val s = viewModel.carManager.state.value
                // velocidad = CAN/OBD ya resuelta (km/h); inválida si ambas en timeout.
                if (s.canTimedOut && s.obdTimedOut) null else s.velocidad
            },
            isReverse = { ultimoReverseActive == true },
            applyRealLocation = { loc ->
                actualizarUbicacionModoNoche(loc)
                mapManager?.actualizarPosicion(loc)
            },
            applyPredictedLocation = { loc -> mapManager?.actualizarPosicion(loc) }
        )
    }
    private val locationStatusController by lazy {
        HomeLocationStatusController(
            this,
            prefs,
            lifecycleScope,
            isActivityDestroyed = { isDestroyed || isFinishing },
            updateSpeedText = { views.txtVelocidad?.text = it },
            updateMapPosition = { loc -> mapFusionController.onGpsLocation(loc) },
            updateWeatherPosition = { viewModel.weatherManager.actualizarPosicionGps(it) }
        )
    }
    private val musicUiController by lazy { HomeMusicUiController() }
    private val musicProgressController by lazy {
        HomeMusicProgressController(
            views = views,
            scope = lifecycleScope,
            musicManager = musicManager,
            progressStyle = { prefsCache.musicProgressStyle },
            currentState = { ultimoEstado },
            lastTimestamp = { ultimoTimestamp },
            isActivityGone = { isDestroyed || isFinishing }
        )
    }
    private val radioWaveController by lazy {
        HomeRadioWaveController(
            views = views,
            scope = lifecycleScope,
            musicManager = musicManager,
            waveMode = { prefsCache.waveMode },
            hasAudioPermission = {
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            },
            audioSessionId = { musicManager.getAudioSessionId() },
            requestAudioPermissionOnce = {
                if (
                    startupPermissionFollowUpGate.canRequestAudioPermission() &&
                    !prefs.getBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, false)
                ) {
                    prefs.edit { putBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, true) }
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
                }
            }
        )
    }
    private val phoneCardController by lazy {
        HomePhoneCardController(
            phoneWidgetProvider = { views.phoneWidget },
            musicWidgetProvider = { views.musicWidget },
            animatedBgProvider = { views.phoneAnimatedBackground },
            statusProvider = { views.txtPhoneStatus },
            primaryProvider = { views.txtPhonePrimary },
            secondaryProvider = { views.txtPhoneSecondary },
            themeNameProvider = { prefsCache.uiTheme },
            motionAmbientProvider = {
                isStartupMotionAllowed() && prefsCache.motion.ambient
            },
            onVisibilityChanged = { publishFrameMetricsSection() }
        )
    }
    private val startupPermissionsController by lazy {
        HomeStartupPermissionsController(this, prefs) { result ->
            iniciarGPS()
            actualizarIconosEstado()
            startupPermissionFollowUpGate.onPermissionResult(result)
            val allowsFollowUp = StartupPermissionResultPolicy.allowsFollowUpPrompt(result)
            if (isStartupMotionAllowed()) {
                radioWaveController.gestionar(musicManager.state.value)
            } else {
                radioWaveController.ocultar()
            }
            if (allowsFollowUp) {
                solicitarPermisoSiNecesario()
            }
        }
    }
    private val startupHealthController by lazy {
        HomeStartupHealthController(this, lifecycleScope, musicManager, viewModel.carManager)
    }

    private var dashboardActual:   String? = null
    private var ultimoEstadoNoche: Boolean? = null
    // FIX-MCU-TRANSITION: solo reaccionar a transiciones de marcha atrás,
    // no a cada emisión de McuState (freno/ACC/keys).
    private var ultimoReverseActive: Boolean? = null
    private var cacheRealTelemetryState: TelemetryUiState? = null
    private var ultimoEstadoLuces: Boolean? = null
    private var ultimoEstado:      MusicManager.MusicState? = null
    private var albumGlowAnimator: ValueAnimator? = null
    private val albumGlowFrameGate = FrameIntervalGate(ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS)
    private val needleSweepController by lazy {
        HomeNeedleSweepController(
            applyValues = ::aplicarValoresSweep,
            currentReading = { cacheRealTelemetryState?.let { NeedleSweepReading(it.rpm, it.speed) } },
            isHostDestroyed = { isDestroyed || isFinishing },
            onCompleted = {
                perfDashboard?.invalidateSpeedCache()
                cacheUltimasRpm = null
                cardDashboard?.invalidateTelemetryCache()
                cacheRealTelemetryState?.let {
                    actualizarRpmVisual(it)
                    perfDashboard?.onTelemetry(it)
                } ?: aplicarValoresSweep(0, 0)
            }
        )
    }
    // FIX-PREFSCACHE: los ~11 campos cached* (tema, motion, wave, vinyl, formato hora,
    // dynamic background y unidades...) se centralizan en HomePrefsCache.
    // Se rellena en el constructor y se re-lee con refresh() en onResume(); los hot-paths
    // leen prefsCache.* sin tocar disco ni necesitar el fallback `?:` defensivo.
    private val prefsCache by lazy { HomePrefsCache(profilePrefs, prefs) }
    private val vinylController: HomeVinylController by lazy {
        HomeVinylController(
            lifecycleScope   = lifecycleScope,
            prefsCache       = prefsCache,
            cardProvider     = { views.albumCard as? com.google.android.material.card.MaterialCardView },
            stateProvider    = { ultimoEstado },
            timestampProvider = { ultimoTimestamp },
            isActivityDestroyed = { isDestroyed || isFinishing },
            motionAllowed = ::isStartupMotionAllowed
        )
    }
    private val albumArtController: HomeAlbumArtController by lazy {
        HomeAlbumArtController(
            context          = this,
            lifecycleScope   = lifecycleScope,
            prefsCache       = prefsCache,
            profilePrefs     = profilePrefs,
            views            = views,
            musicManager     = musicManager,
            stateProvider    = { ultimoEstado },
            vinylController  = vinylController,
            fmTunerActive    = { fmTunerModeActive },
            isActivityDestroyed = { isDestroyed || isFinishing },
            onApplyTheme        = ::aplicarTemaSeleccionado,
            onApplyCanvasMode   = ::aplicarModoCanvasMusical,
            onApplyProgressColor = ::aplicarColorProgreso,
            onSyncLeds          = ::sincronizarLedsFisicos,
            onShowRadioIcon     = ::mostrarIconoRadioEnCaratula,
            accentColor         = ::colorAcentoActual,
            decorativeEffectsAllowed = ::isStartupMotionAllowed
        )
    }
    private var ultimoTimestamp    = 0L

    private var accentViews: List<View> = emptyList()

    // FIX #8: lifecycleScope con mainImmediate.
    // FIX-ICON-JOB: la carga de icono hacía PackageManager.getApplicationIcon (decode en
    // eMMC lento del AC8257) en un launch fire-and-forget no cancelable. Con una fuente de
    // radio que cambia de paquete en ráfaga se acumulaban varios decodes simultáneos aunque
    // solo el último se usara. Job único: se cancela el anterior antes de lanzar el nuevo.
    private var iconJob: Job? = null
    private var radioArtJob: Job? = null

    // FIX v3.4.5: Gating de Telemetría.
    private var ultimoUpdateVisualTacho = 0L

    // FIX #7: modoNocheForzado cacheado en memoria.
    private var _modoNocheForzado: String = ""

    private var modoNocheForzado: String
        get() = _modoNocheForzado
        set(value) {
            if (_modoNocheForzado == value) return
            _modoNocheForzado = value
            profilePrefs.putString(Prefs.Key.MODO_NOCHE, value)
        }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PerfProbe.startupMilestone(StartupMilestone.HOME_STARTED)
        if (routeSystemEntry(initialCreate = true)) return
        PerfProbe.attachFrames(this, "Home") // PerfProbe (temporary diagnostic)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.binding.start")
        val tipo = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        dashboardActual = tipo

        _modoNocheForzado = profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)

        ui = when (tipo) {
            "card" -> Binding.Card(ActivityHomeCardBinding.inflate(layoutInflater).also { setContentView(it.root) })
            "performance" -> Binding.Performance(ActivityHomePerformanceBinding.inflate(layoutInflater).also { setContentView(it.root) })
            else -> Binding.Classic(ActivityHomeBinding.inflate(layoutInflater).also { setContentView(it.root) })
        }
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.contentView.ready:$tipo")

        // PERF: el windowBackground (@color/home_launch_bg) solo sirve para evitar
        // el flash blanco durante el arranque en frío. Una vez inflado el contenido
        // (raíz opaca a pantalla completa) queda tapado al 100%, así que dibujarlo
        // por frame es overdraw puro. Lo limpiamos para quitar una capa global.
        window.setBackgroundDrawable(null)

        initViews()
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.views.ready")
        applyShellPresentation()

        scheduleMapInitializationAfterFirstFrame(savedInstanceState)

        limpiarFondoArranqueTrasPrimerFrame()
        PerfProbe.startupMilestone(StartupMilestone.DASHBOARD_READY)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.shell.ready")
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeSystemEntry(initialCreate = false)
    }

    /** Routes only public HOME/LAUNCHER intents; internal Home intents keep their state. */
    private fun routeSystemEntry(initialCreate: Boolean): Boolean {
        val launchIntent = intent ?: return false
        if (launchIntent.action != Intent.ACTION_MAIN) return false

        val hasHomeCategory = launchIntent.hasCategory(Intent.CATEGORY_HOME)
        val openedFromDrawer = launchIntent.hasCategory(Intent.CATEGORY_LAUNCHER) && !hasHomeCategory
        if (!hasHomeCategory && !openedFromDrawer) return false

        when (
            val action = profileSessionCoordinator.resolveStartup(
                openedFromDrawer = openedFromDrawer,
                hasHomeCategory = hasHomeCategory,
                defaultProfile = prefs.getString(
                    Prefs.Key.PERFIL_POR_DEFECTO,
                    Prefs.Default.PERFIL_POR_DEFECTO
                ).orEmpty()
            )
        ) {
            ProfileSessionCoordinator.StartupAction.ShowSelector -> {
                startActivity(MainActivity.profileSelectorIntent(this))
                finish()
                return true
            }
            is ProfileSessionCoordinator.StartupAction.LaunchProfile -> {
                profilePrefs.setActiveProfile(action.profile)
                val configuredPackage = prefs.getString(
                    MainProfileLaunchPolicy.packagePreferenceKey(action.profile),
                    null
                )
                if (
                    MainProfileLaunchPolicy.resolveTarget(configuredPackage, packageName) is
                    MainProfileLaunchTarget.ExternalApp
                ) {
                    startActivity(MainActivity.launchProfileIntent(this, action.profile))
                    finish()
                    return true
                }
                // MainActivity aplicaba este fondo antes de que Home fuese la entrada pública.
                // Solo es necesario para el destino interno y debe usar el perfil ya resuelto.
                if (HomeEntryPresentationPolicy.shouldApplySplash(initialCreate)) {
                    LauncherBackgrounds.applyCustomSplash(this, window, profilePrefs)
                }
            }
        }
        return false
    }

    private fun scheduleMapInitializationAfterFirstFrame(savedInstanceState: Bundle?) {
        mapInitializationPending = true
        pendingMapSavedState = savedInstanceState
        publishStartupMapPhase(StartupMapPhase.DEFERRED)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.deferred")
        window.decorView.doOnPreDraw {
            mapFirstFrameReached = true
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.shell.preDraw")
            window.decorView.post(postMapStartupRunnable)
        }
    }

    private fun publishStartupMapPhase(
        phase: StartupMapPhase,
        failureClass: String? = null
    ) {
        PerfProbe.mapPhase(applicationContext, phase, failureClass)
        HomeStartupPhasePolicy.releaseReason(phase)
            ?.let(stagedStartupController::onMapSignal)
    }

    private fun runStartupEssentials() {
        startupOperationRunner.run(
            listOf(
                startupOperation("essentials.start_mark") {
                    PerfProbe.mark("Home.startup.essentials.start")
                },
                startupOperation("essentials.presentation_owner") {
                    startupPresentationOwner = HomeStartupPresentationOwner.ESSENTIALS
                },
                startupOperation("essentials.deferred_bindings") {
                    finishDeferredViewBindings()
                },
                startupOperation("essentials.buttons") { configurarBotones() },
                startupOperation("essentials.clock") { iniciarRelojCoroutine() },
                startupOperation("essentials.observers") { observarFlujosDeDatos() },
                startupOperation("essentials.telemetry") {
                    viewModel.registrarTelemetria()
                }
            ) + essentialRuntimeOperations("essentials") + listOf(
                startupOperation("essentials.auto_resume_callback") {
                    musicManager.onAutoResumeReady = { pkg ->
                        autoLaunchController.scheduleReturnAfterAutoResume(pkg)
                    }
                },
                startupOperation("essentials.auto_launch") {
                    autoLaunchController.schedulePostStartup()
                },
                startupOperation("essentials.health") {
                    startupHealthController.scheduleCheck()
                },
                startupOperation("essentials.milestone") {
                    PerfProbe.startupMilestone(StartupMilestone.HOME_ESSENTIALS_READY)
                },
                startupOperation("essentials.end_mark") {
                    PerfProbe.mark("Home.startup.essentials.end")
                }
            )
        )
    }

    private fun runStartupSecondary(reason: HomeSecondaryReleaseReason) {
        startupOperationRunner.run(
            listOf(
                startupOperation("secondary.start_mark") {
                    PerfProbe.mark("Home.startup.secondary.start:${reason.reportName}")
                },
                startupOperation("secondary.weather_preferences") {
                    viewModel.weatherManager.refrescarPreferencias()
                },
                startupOperation("secondary.weather_request") {
                    viewModel.weatherManager.pedirConPrefs()
                },
                startupOperation("secondary.map_fusion") {
                    mapFusionController.start()
                },
                startupOperation("secondary.phone_card") {
                    phoneCardController.start(lifecycleScope)
                },
                startupOperation("secondary.deferred_clients") {
                    (application as BlackBirdApplication)
                        .startDeferredClientsAfterHomeFrame()
                },
                startupOperation("secondary.milestone") {
                    PerfProbe.startupMilestone(StartupMilestone.SECONDARY_STARTUP_RELEASED)
                },
                startupOperation("secondary.end_mark") {
                    PerfProbe.mark("Home.startup.secondary.end:${reason.reportName}")
                }
            )
        )
    }

    private fun runStartupPermissions() {
        startupOperationRunner.run(
            listOf(
                startupOperation("permissions.flow") {
                    if (!startupPermissionsController.requestIfNeeded()) {
                        val followUpAllowed =
                            startupPermissionsController.canContinueWithFollowUpPrompts()
                        startupPermissionFollowUpGate.restoreFollowUpAllowed(followUpAllowed)
                        if (followUpAllowed) solicitarPermisoSiNecesario()
                    }
                },
                startupOperation("permissions.milestone") {
                    PerfProbe.startupMilestone(StartupMilestone.PERMISSION_FLOW_READY)
                }
            )
        )
    }

    private fun runStartupDecorative() {
        startupOperationRunner.run(
            listOf(
                startupOperation("decorative.presentation_owner") {
                    startupPresentationOwner = HomeStartupPresentationOwner.DECORATIVE
                },
                startupOperation("decorative.thermal_motion") {
                    thermalBudgetController.reaplicar()
                },
                startupOperation("decorative.theme_motion") {
                    aplicarTemaSeleccionado(HomeThemeApplyReason.COLD_DECORATIVE)
                },
                startupOperation("decorative.album_art") {
                    albumArtController.reaplicarFondoMusicalActual()
                },
                startupOperation("decorative.effects") { aplicarWowModeEfectos() },
                startupOperation("decorative.needle_sweep") {
                    if (!performanceSafetyWidgetActive) needleSweepController.start()
                },
                startupOperation("decorative.leds") { sincronizarLedsFisicos(null) },
                startupOperation("decorative.milestone") {
                    PerfProbe.startupMilestone(StartupMilestone.DECORATIVE_STARTUP_READY)
                }
            )
        )
    }

    private fun startupOperation(
        name: String,
        action: () -> Unit
    ) = StartupOperation(name, action)

    private fun isStartupMotionAllowed(): Boolean =
        HomeStartupPresentationPolicy.allowsMotion(startupPresentationOwner)

    private fun essentialRuntimeOperations(prefix: String): List<StartupOperation> = listOf(
        startupOperation("$prefix.functional_state") { refreshFunctionalHomeState() },
        startupOperation("$prefix.thermal_budget") {
            thermalBudgetController.reaplicarSinMovimiento()
        },
        startupOperation("$prefix.music_start") { musicManager.iniciar() },
        startupOperation("$prefix.music_presentation") {
            viewModel.refreshMusicPresentation()
        },
        startupOperation("$prefix.music_foreground") {
            musicManager.onHomeForegroundChanged(true)
        },
        startupOperation("$prefix.gps") { iniciarGPS() },
        startupOperation("$prefix.status_icons") { actualizarIconosEstado() }
    )

    private fun initializePendingMapIfSafe(): Boolean {
        val canInitialize = HomeMapStartupGate.canInitialize(
            firstFrameReached = mapFirstFrameReached,
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
            finishing = isFinishing,
            destroyed = isDestroyed,
            alreadyInitialized = mapManager != null || !mapInitializationPending
        )
        if (!canInitialize) return false

        mapInitializationPending = false
        if (HomeMapSurfacePolicy.requiresMap(dashboardActual)) {
            publishStartupMapPhase(StartupMapPhase.INFLATE_START)
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.inflate.start")
            val inflationSucceeded = try {
                if (dashboardActual == "card") {
                    inflarComponentesPesados()
                } else {
                    val stub = views.stubMapView
                    if (stub != null) {
                        stub.inflate()
                        mapInflated = true
                    }
                }
                true
            } catch (error: Exception) {
                val failureClass = error.javaClass.simpleName
                MapDiagnostics.markFatalError("Home map inflate: $failureClass")
                publishStartupMapPhase(StartupMapPhase.FAILED, failureClass)
                android.util.Log.e("HomeActivity", "No se pudo inflar la superficie del mapa", error)
                actualizarFallbackMapa()
                false
            }
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.inflate.end")
            val mapInitialized = inflationSucceeded && inicializarMapaPostLaunch(pendingMapSavedState)
            pendingMapSavedState = null
            // DESPUÉS de crear mapManager: así aplicarModoNoche() ejecuta setModoNoche() sobre el mapa
            // VIVO. Si se llamara antes (mapManager == null) sería no-op y, con la guarda de
            // ultimoEstadoNoche, el mapa nunca recibiría el estado real de noche al arrancar (en estilo
            // "auto" se quedaba con el default esModoNocheActivo=true). reaplicar resetea esa guarda.
            if (mapInitialized) reaplicarModoNochePostInflate()
        } else {
            pendingMapSavedState = null
            publishStartupMapPhase(StartupMapPhase.UNAVAILABLE)
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark(
                "Home.map.skipped:$dashboardActual"
            )
        }
        PerfProbe.startupMilestone(StartupMilestone.MAP_INITIALIZED)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.init.end")
        publishFrameMetricsSection()
        return true
    }

    /**
     * El tema Theme.LauncherRuby.Home pinta un fondo opaco durante el arranque para evitar la
     * ventana en blanco mientras onCreate infla el mapa GMS (síntoma "no aparece, de repente salta").
     * Una vez dibujado el primer frame —el dashboard/mapa ya cubre la ventana— soltamos ese fondo
     * para no pagar fill-rate de más, conservando la optimización windowBackground=@null del base.
     */
    private fun limpiarFondoArranqueTrasPrimerFrame() {
        val decor = window.decorView
        lateinit var preDrawListener: ViewTreeObserver.OnPreDrawListener
        preDrawListener = ViewTreeObserver.OnPreDrawListener {
            decor.viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            window.setBackgroundDrawable(null)
            true
        }
        decor.viewTreeObserver.addOnPreDrawListener(preDrawListener)
    }

    /**
     * MapView necesita onSaveInstanceState para preservar su
     * estado (tiles, posición, zoom) ante kills del LMK del AC8257.
     * Sin este guardado, al restaurar el proceso el mapa recarga la escena desde cero y
     * puede arrancar en lat 0/0 o con tiles corruptos.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapManager?.guardarEstado(outState)
    }

    private fun inflarComponentesPesados() {
        val inflated = cardDashboard?.inflateMapContent() ?: return
        if (!inflated) return
        mapInflated = true
        locationStatusController.bindIcons(views.iconGps, views.iconBluetooth)
        accentViews = buildAccentViews()
    }

    private fun inicializarMapaPostLaunch(savedInstanceState: Bundle?): Boolean {
        // FIX-FINDVIEWBYID-ROOT: NO usar window.decorView.rootView.
        // En ROMs de head unit Android 9 el DecorView añade capas intermedias
        // (status bar, navigation bar stubs) que en algunos casos no propagan
        // correctamente el árbol de vistas de la Activity hacia el Content Frame.
        // Buscar desde la raíz del binding garantiza el árbol correcto.
        // El ViewStub ya fue inflado antes de llegar aquí (en onCreate o en
        // inflarComponentesPesados), así que R.id.mapView ya existe en el árbol.
        val bindingRoot: android.view.View = when (val u = ui) {
            is Binding.Classic    -> u.b.root
            is Binding.Card       -> u.b.root
            is Binding.Performance -> u.b.root
        }

        val mv: com.google.android.gms.maps.MapView? = bindingRoot.findViewById(R.id.mapView)
        mapPresentationController.bind(bindingRoot)
        actualizarFallbackMapa()

        if (mv == null) {
            publishStartupMapPhase(StartupMapPhase.UNAVAILABLE)
            MapDiagnostics.markFatalError("Home mapView null; mapInflated=$mapInflated")
            actualizarFallbackMapa()
            android.util.Log.e("HomeActivity", "inicializarMapaPostLaunch: mapView es null — " +
                    "stub no inflado o id incorrecto. mapInflated=$mapInflated")
            return false
        }
        publishStartupMapPhase(StartupMapPhase.INFLATE_END)

        mapManager = MapManager(
            context = this,
            mapView = mv,
            onMapLoaded = {
                com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Home.map.loaded")
                val shield = bindingRoot.findViewById<View>(R.id.mapFlashbangShield)
                val allowsMotion =
                    isStartupMotionAllowed() && prefsCache.motion.transitions
                if (allowsMotion) {
                    shield?.animate()?.alpha(0f)?.setDuration(500)?.withEndAction { shield.visibility = View.GONE }
                } else {
                    shield?.visibility = View.GONE
                }
            },
            onNavegacion = { d, c -> activarNavegacionUI(d, c) },
            onStartupPhase = { phase, failureClass ->
                publishStartupMapPhase(phase, failureClass)
                if (MapStartupUiPolicy.shouldRefreshFallback(phase)) {
                    bindingRoot.findViewById<View>(R.id.mapFlashbangShield)?.visibility = View.GONE
                    actualizarFallbackMapa()
                }
            }
        ).also {
            it.inicializar(savedInstanceState)
            it.setPreferenciaEstilo(
                profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE)
            )
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                it.iniciar()
            }
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                it.reanudar()
            }
        }
        actualizarFallbackMapa()
        return true
    }

    private fun actualizarFallbackMapa() {
        if (!mapPresentationController.isBound) return
        mapPresentationController.render(MapDiagnostics.inspect(this))
    }

    override fun onStart() {
        super.onStart()
        stagedStartupController.onStarted()
        val mapInitializedNow = initializePendingMapIfSafe()
        if (!mapInitializedNow) mapManager?.iniciar()
        if (stagedStartupController.hasCompletedEssentials) {
            viewModel.registrarTelemetria()
        }
    }

    override fun onStop() {
        stagedStartupController.onStopped()
        // FIX-PROGRESS-BG: el loop de progreso (1 Hz) vivía en lifecycleScope y
        // seguía despertando el Main Thread con la Activity invisible (música en
        // otra app encima). Se cancela aquí; al volver, repeatOnLifecycle re-colecta
        // musicManager.state → onMusicStateChanged → actualizarProgreso lo relanza.
        musicProgressController.detener()
        viewModel.desregistrarTelemetria()
        mapManager?.detener()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        stagedStartupController.onResumed()
        autoLaunchController.cancelPendingReturn()
        if (profilePrefs.getString(
                Prefs.Key.DASHBOARD_TIPO,
                Prefs.Default.DASHBOARD_TIPO
            ) != dashboardActual
        ) {
            recreate()
            return
        }
        mapManager?.reanudar()
        when (
            HomeStartupResumePolicy.resolve(
                isSettled = stagedStartupController.isSettled,
                essentialsCompleted = stagedStartupController.hasCompletedEssentials,
                secondaryCompleted = stagedStartupController.hasCompletedSecondary
            )
        ) {
            HomeStartupResumeMode.INITIAL -> Unit
            HomeStartupResumeMode.RESTORE_ESSENTIALS -> restoreStartupEssentialsState()
            HomeStartupResumeMode.RESTORE_SECONDARY -> {
                restoreStartupEssentialsState()
                restoreStartupSecondaryState()
            }
            HomeStartupResumeMode.WARM -> applyWarmResumeState()
        }
    }

    private fun applyShellPresentation() {
        shellPresentationController.apply()
    }

    private fun refreshFunctionalHomeState() {
        // Cachear preferencias para evitar lectura en Main Thread en paths calientes
        // FIX-PREFSCACHE: snapshot único de las prefs de hot-path (antes ~11 asignaciones cached*).
        prefsCache.refresh()
        applyStaticProfileState()
    }

    private fun applyStaticProfileState() {
        aplicarPerformanceTachoWidget()
        val showSpeed = prefsCache.velocimetroVisible &&
            !(performanceUi != null && performanceSafetyWidgetActive)
        views.txtVelocidad?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        views.txtKmh?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        _modoNocheForzado = profilePrefs.getString(
            Prefs.Key.MODO_NOCHE,
            Prefs.Default.MODO_NOCHE
        )
        window.ocultarBarrasSistema()
        // Re-evaluar día/noche al volver a Home o completar Essentials. Es no-op
        // cuando el estado no cambió y actualiza Maps si ya terminó su inflate.
        aplicarModoNoche()
    }

    private fun restoreStartupEssentialsState() {
        startupOperationRunner.run(
            listOf(
                startupOperation("resume.essentials.auto_launch") {
                    autoLaunchController.schedulePostStartup()
                }
            ) + essentialRuntimeOperations("resume.essentials")
        )
    }

    private fun restoreStartupSecondaryState() {
        startupOperationRunner.run(
            listOf(
                startupOperation("resume.secondary.weather_preferences") {
                    viewModel.weatherManager.refrescarPreferencias()
                },
                startupOperation("resume.secondary.map_fusion") {
                    mapFusionController.start()
                },
                startupOperation("resume.secondary.phone_card") {
                    phoneCardController.start(lifecycleScope)
                }
            )
        )
    }

    private fun applyWarmResumeState() {
        restoreStartupEssentialsState()
        restoreStartupSecondaryState()
        publishFrameMetricsSection()
        actualizarFallbackMapa()
        thermalBudgetController.reaplicar()
        aplicarTemaSeleccionado()
        albumArtController.reaplicarFondoMusicalActual()
        aplicarWowModeEfectos()
        val musicState = ultimoEstado ?: musicManager.state.value
        // INSTRUMENTACIÓN BUG #2/#3: marca el momento del refresco SÍNCRONO de controles en onResume,
        // que corre ANTES de que iniciar() resincronice la sesión activa. Si aquí la fuente sigue
        // siendo la radio/proxy (esRadio=true) tras abrir Spotify, confirma la condición de carrera.
        CanBusDiagnosticLogger.log("MUSIC_RESUME statePkg=${musicState.paqueteApp} [${musicManager.diagnosticoFuente()}]")
        actualizarVisibilidadControles(musicState)
        musicProgressController.actualizarSeekProgreso(musicState)
        vinylController.onPreferenceChanged()

        // Si volvemos a Home con la marcha atrás aún puesta, re-aplicar la pausa: el collector de
        // McuState la trata como TRANSICIÓN y no re-dispara para un estado repetido, así que sin
        // esto el mapa y las animaciones reanudadas arriba se quedarían corriendo en marcha atrás.
        if (ultimoReverseActive == true) aplicarEstadoMarchaAtras(true)

        views.navInfoCard?.visibility = View.GONE
        views.navProgressBar?.visibility = View.GONE

        sincronizarLedsFisicos(null)
    }

    override fun onPause() {
        stagedStartupController.onPaused()
        musicManager.onHomeForegroundChanged(false)
        super.onPause()
        views.animatedBackground?.pausarAnimador()
        FrameMetricsLogger.setSection(FrameMetricsLogger.SECTION_DASHBOARD)
        // FIX-A4: Pausar/cancelar animators INFINITE para que no mantengan
        // referencias fuertes a views de la Activity mientras está en background.
        // Sin esto, el LMK del AC8257 no puede reclamar la Activity.
        albumGlowAnimator?.cancel()
        views.albumGlowView?.alpha = 0f
        views.albumGlowView?.visibility = View.GONE
        vinylController.onPause()
        albumArtController.onPause()
        mapFusionController.stop()
        phoneCardController.stop()
        detenerGPS()
        radioWaveController.detener()
        mapManager?.pausar()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        mapManager?.bajaMemoria()
        // FIX-TRIM-CACHES: con UI oculta y el LMK del AC8257 presionando, soltar recursos
        // regenerables: el contexto RenderScript del aura (memoria nativa + worker thread),
        // iconos (hasta 512 KB de Drawables) y el último resultado de Palette. Se regeneran
        // solos al volver. La presión severa en primer plano la cubre onLowMemory().
        // TRIM_MEMORY_UI_HIDDEN es el único nivel no obsoleto en API 34 (los RUNNING_* lo están).
        // No se toca cacheUltimoPaquete: la view sigue reteniendo el icono visible.
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            com.ruben.launcherruby.ui.views.BlurUtils.release()
            AppIconCache.trim()
            albumArtController.onTrimMemory()
        }
    }

    override fun onDestroy() {
        stagedStartupController.onDestroyed()
        window.decorView.removeCallbacks(mapInitializationRunnable)
        window.decorView.removeCallbacks(postMapStartupRunnable)
        mapInitializationPending = false
        pendingMapSavedState = null
        PerfProbe.cancelStartupMapTrace()
        needleSweepController.cancel()
        super.onDestroy()
        // FIX-A4+M1: Cancelar animators INFINITE para liberar referencias a views.
        albumGlowAnimator?.cancel()
        albumGlowAnimator = null
        vinylController.onDestroy()
        albumArtController.onDestroy()
        musicProgressController.detener()
        radioWaveController.detener()
        phoneCardController.stop() // Limpieza defensiva explícita (también está en onPause)
        iconJob?.cancel()
        radioArtJob?.cancel()
        mapFusionController.stop()
        detenerGPS()
        mapManager?.liberar()
        mapPresentationController.clear()
        // FIX: cerrar selector de música para que coroutines pendientes no
        // accedan a un PopupWindow ya dismissed.
        musicAppSelectorController.dismiss()
        // FIX-AUDIT-4: cerrar diálogos modales de los controllers para no filtrar
        // ventanas si la Activity se destruye/recrea con uno abierto.
        appFallbackController.dismissDialogs()
        startupPermissionsController.dismissDialogs()
        musicManager.onAutoResumeReady = null
        com.ruben.launcherruby.ui.views.BlurUtils.release() // Limpiar caché RenderScript
        // Solo limpiar el guard de auto-launch en un cierre REAL (isFinishing). En un recreate
        // (p.ej. cambio de dashboard) isFinishing es false: mantener el guard evita re-lanzar
        // Spotify/Deezer y re-armar el auto-resume de una música que el usuario pudo pausar.
        // autoLaunchExecutedProfiles vive en companion (ámbito de proceso), así que un arranque
        // nuevo del proceso ya empieza vacío y vuelve a lanzar cuando corresponde.
        if (isFinishing) autoLaunchController.clearProfile(profilePrefs.activeProfile)
        autoLaunchController.destroy()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapManager?.bajaMemoria()
        com.ruben.launcherruby.ui.views.BlurUtils.release()
        // En presión severa también soltamos cachés regenerables aunque Home siga visible.
        // No reciclamos drawables ni bitmaps asignados a las Views actuales.
        AppIconCache.trim()
        albumArtController.onTrimMemory()
    }

    private fun initViews() {
        cruisePanel = null   // solo se construye en el binding Performance (abajo)
        when (val u = ui) {
            is Binding.Classic -> {
                cardDashboard = null
                val b = u.b
                views.txtClock = b.txtClockMap; views.txtVelocidad = b.txtVelocidad; views.txtTiempoDock = b.txtMapTempValor
                views.txtSongName = b.txtSongName; views.txtArtistAndAlbum = b.txtArtistAndAlbum; views.imgAppActual = b.imgAppActual
                views.btnPlayPause = b.btnPlayPause; views.imgAlbum = b.imgAlbum; views.albumCard = b.cardAlbum; views.musicWidget = b.musicWidget
                views.albumGlowView = b.albumGlowView
                views.musicProgress = b.musicProgress; views.btnSelectorMusica = b.btnSelectorMusica
                views.musicProgressBlock = b.musicProgressBlock
                views.musicProgressRing = b.musicProgressRing
                views.musicProgressTouch = b.musicProgressTouch

                // FIX-CLASSIC-STUB-ASSIGN: stubMapView debe asignarse aquí.
                // En classic, iconGps e iconBluetooth viven en stub_map_content.xml →
                // solo estarán disponibles DESPUÉS de inflate(),
                // que ocurre en onCreate() justo tras initViews(). Las referencias
                // se resolverán en inicializarMapaPostLaunch via root.findViewById().
                views.stubMapView = b.stubMapView

                views.iconGps = b.root.findViewById(R.id.iconGps)
                views.iconBluetooth = b.root.findViewById(R.id.iconBluetooth)
                views.txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                views.btnHome = b.bottomDock.btnHome; views.btnPhone = b.bottomDock.btnPhone; views.btnApps = b.bottomDock.btnApps; views.btnMusic = b.bottomDock.btnMusic
                views.btnNav = b.bottomDock.btnNav; views.btnWeb = b.bottomDock.btnWeb; views.btnSettings = b.bottomDock.btnSettings
                views.animatedBackground = b.animatedBackground; views.backgroundGradient = b.backgroundGradient
                views.radioWaveView = b.radioWaveView; views.controlsLayout = b.controlsLayout; views.btnModoNoche = null
                views.btnNext = b.btnNext; views.btnPrev = b.btnPrev
                views.txtKmh = b.root.findViewById(R.id.txtKmh)
            }
            is Binding.Card -> {
                val b = u.b
                cardDashboard = HomeCardDashboardController(
                    binding = b,
                    views = views,
                    onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) },
                    onMapZoomIn = { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) },
                    onMapZoomOut = { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) },
                    onMapVolume = {
                        (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).adjustStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            android.media.AudioManager.ADJUST_SAME,
                            android.media.AudioManager.FLAG_SHOW_UI
                        )
                    },
                    onMapCenter = { mapManager?.centrarEnMiUbicacion() }
                ).also { it.bindShell() }
            }
            is Binding.Performance -> {
                cardDashboard = null
                val b = u.b
                views.txtClock = b.txtWeatherTimeCruise; views.txtVelocidad = b.txtVelocidadPerf; views.txtTiempoDock = null
                views.txtSongName = null; views.txtArtistAndAlbum = null; views.imgAppActual = null
                views.btnPlayPause = null; views.imgAlbum = b.albumArtCruise; views.albumCard = b.cardAlbumCruise; views.musicWidget = null
                views.albumGlowView = null
                views.musicProgress = null; views.musicProgressBlock = null; views.musicProgressRing = null; views.btnSelectorMusica = null
                views.musicProgressTouch = null

                views.iconGps = b.root.findViewById(R.id.iconGps)
                views.iconBluetooth = b.root.findViewById(R.id.iconBluetooth)
                views.txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                views.btnHome = b.bottomDock.btnHome; views.btnPhone = b.bottomDock.btnPhone; views.btnApps = b.bottomDock.btnApps; views.btnMusic = b.bottomDock.btnMusic
                views.btnNav = b.bottomDock.btnNav; views.btnWeb = b.bottomDock.btnWeb; views.btnSettings = b.bottomDock.btnSettings
                views.animatedBackground = b.animatedBackground; views.radioWaveView = null

                perfDashboard = HomePerformanceDashboardController(b, views, tripComputer).also {
                    it.bindGauges()
                    it.bindTripReset()
                }
                views.safeRouteViewPerformance = b.safeRouteViewPerformance
                cruisePanel = com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController(b, musicManager, applicationContext).also { it.bind() }

                views.txtKmh = b.root.findViewById(R.id.txtKmh)
            }
        }
    }

    /** Presentation-only bindings intentionally wait until the dashboard is visible. */
    private fun finishDeferredViewBindings() {
        cacheMusicUiDefaults()
        locationStatusController.bindIcons(views.iconGps, views.iconBluetooth)
        musicUiController.bindViews(
            HomeMusicUiController.MusicViews(
                views.musicProgress,
                views.musicProgressBlock,
                views.musicProgressRing,
                views.albumCard,
                views.txtTimeCurrent,
                views.txtTimeTotal,
                views.btnPlayPause,
                views.controlsLayout,
                views.btnPrev,
                views.btnNext
            ),
            ui is Binding.Card
        )
        if (ui is Binding.Card) inflarSlots()
        accentViews = buildAccentViews()
    }

    private fun buildAccentViews(): List<View> = buildList {
        add(views.btnHome)
        classicUi?.let { b -> add(b.txtVelocidad); add(b.txtClockMap); add(b.txtMapEmoji) }
        views.navProgressBar?.let { add(it) }
        views.musicProgress?.let { add(it) }
        views.musicProgressBlock?.let { add(it) }
        views.musicProgressRing?.let { add(it) }
        views.txtVelocidad?.let { add(it) }
        views.txtTiempoDock?.let { add(it) }
        views.txtKmh?.let { add(it) }
    }

    private fun aplicarWowModeEfectos() {
        // AUDIT Codex #5: glow ahora perfilado (PROFILE_KEYS). Debe leerse por
        // profilePrefs, no por el store global, o reaparece el split-store de MAP_FUSION.
        val neon = prefsCache.neonGlowOn
        val thermal = prefsCache.thermalGlowOn
        val metal = prefsCache.metalGlowOn

        views.tachoViewCard?.isNeonGlowEnabled = neon
        views.radioWaveView?.setThermalGlow(thermal)

        perfDashboard?.setMetalGlow(metal)
    }

    private fun cacheMusicUiDefaults() {
        val waveHeight = views.radioWaveView?.layoutParams?.height ?: 0
        if (radioWaveDefaultHeight <= 0 && waveHeight > 0) radioWaveDefaultHeight = waveHeight
        if (songTextNormalSizePx <= 0f) {
            views.txtSongName?.let { view ->
                songTextNormalSizePx = view.textSize
                songTextNormalTypeface = view.typeface
            }
        }
        if (artistTextNormalSizePx <= 0f) {
            views.txtArtistAndAlbum?.let { artistTextNormalSizePx = it.textSize }
        }
    }

    private fun actualizarModoRadioFmNativa(state: MusicManager.MusicState) {
        val activar = state.esRadioNativaSinCaratula
        if (activar == fmTunerModeActive) return
        fmTunerModeActive = activar

        // La radio nativa sin carátula se muestra como una pista normal: el icono de la app
        // de radio ocupa el hueco de la carátula (lo carga mostrarIconoRadioEnCaratula /
        // manejarSinCaratula), con el nombre RDS como título, la frecuencia como subtítulo,
        // su onda y los controles de emisora. (Antes este modo ocultaba la carátula y mostraba
        // texto gigante de sintonizador.)
        views.albumCard?.apply { animate().cancel(); visibility = View.VISIBLE; alpha = 1f }
        views.imgAlbum?.apply { animate().cancel(); visibility = View.VISIBLE; alpha = 1f }
        views.txtArtistAndAlbum?.apply {
            animate().cancel()
            visibility = if (activar && text.isNullOrBlank()) View.GONE else View.VISIBLE
            alpha = 1f
        }
        views.albumGlowView?.apply {
            animate().cancel()
            visibility = if (activar) View.GONE else View.VISIBLE
            alpha = 0f
        }

        restablecerTextoCancion()
        configurarRadioWaveSintonizador(activar)
        if (activar) mostrarIconoRadioEnCaratula(state.paqueteApp)
    }

    /** Restaura tipografía/tamaño normales del título y artista (sin modo tuner gigante). */
    private fun restablecerTextoCancion() {
        val song = views.txtSongName ?: return
        (song as? AutoResizeTextView)?.autoResizeEnabled = true
        song.setTypeface(songTextNormalTypeface, Typeface.BOLD)
        if (songTextNormalSizePx > 0f) {
            song.setTextSize(TypedValue.COMPLEX_UNIT_PX, songTextNormalSizePx)
        }
        if (artistTextNormalSizePx > 0f) {
            views.txtArtistAndAlbum?.setTextSize(TypedValue.COMPLEX_UNIT_PX, artistTextNormalSizePx)
        }
    }

    /** Carga el icono de la app de radio en el hueco de la carátula (radio sin artwork real). */
    private fun mostrarIconoRadioEnCaratula(paquete: String) {
        val img = views.imgAlbum ?: return
        AppIconCache[paquete]?.let { img.setImageDrawable(it); return }
        if (paquete.isEmpty()) {
            img.setImageResource(R.drawable.ic_music_note)
            return
        }
        radioArtJob?.cancel()
        radioArtJob = lifecycleScope.launch {
            val icon = withContext(DispatcherProvider.io) {
                AppIconCache.load(applicationContext, paquete)
            }
            if (isDestroyed || !musicManager.esRadioActiva()) return@launch
            if (icon != null) {
                img.setImageDrawable(icon)
            } else {
                img.setImageResource(R.drawable.ic_music_note)
            }
        }
    }

    private fun configurarRadioWaveSintonizador(activar: Boolean) {
        val wave = views.radioWaveView ?: return
        val params = wave.layoutParams ?: return
        val targetHeight = if (activar) {
            val heightDp = if (cardUi != null) FM_WAVE_CARD_HEIGHT_DP else FM_WAVE_HEIGHT_DP
            (resources.displayMetrics.density * heightDp).toInt()
        } else {
            radioWaveDefaultHeight.takeIf { it > 0 } ?: params.height
        }
        if (params.height != targetHeight) {
            params.height = targetHeight
            wave.layoutParams = params
        }
    }

    private fun iniciarRelojCoroutine() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    actualizarRelojYCalendario()
                    comprobarModoNocheAutomatico()
                    actualizarFallbackMapa()
                    if (prefsCache.thermalWatchdogOn) comprobarSaludTermica()
                    delay(30_000L)
                }
            }
        }
    }

    private fun inflarSlots() {
        // En v4.0 los slots se manejan via layout resources existentes.
    }

    private fun observarFlujosDeDatos() {
        lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.musicUiState.collectLatest { onMusicUiStateChanged(it) } }
                launch { musicManager.state.collectLatest { onMusicStateChanged(it) } }
                launch { viewModel.weatherUiState.collectLatest { onWeatherUiStateChanged(it) } }
                launch { viewModel.telemetryUiState.collectLatest { onTelemetryUiStateChanged(it) } }
                launch { musicManager.caratulaFlow.collectLatest { bitmap ->
                    albumArtController.onAlbumArtReceived(bitmap)
                    cruisePanel?.onAlbumArt(bitmap)
                    if (ui is Binding.Card) (views.btnPlayPause as? android.widget.ImageView)?.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.BLACK)
                }}
                launch { com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.collectLatest { onMcuStateChanged(it) } }
                launch { MapSafetyState.state.collectLatest { onMapSafetyStateChanged(it) } }
                launch { NavigationState.state.collectLatest { onNavigationStateChanged(it) } }
                launch { CanBusDiagnosticLogger.state.collectLatest { onCanBusLoggerStateChanged(it) } }
            }
        }
    }

    private fun onMapSafetyStateChanged(state: MapSafetyState.State) {
        latestMapSafetyState = state
        actualizarPerformanceSafetyWidget()
    }

    private fun onCanBusLoggerStateChanged(state: CanBusDiagnosticLogger.SessionState) {
        canLogActiveForSafety = state.active
        actualizarPerformanceSafetyWidget()
    }

    private fun onMcuStateChanged(state: McuState) {
        // El flush del log en ACC OFF se dispara desde JancarMcuEventMonitor (monitor de proceso),
        // no aquí: este collector usa repeatOnLifecycle(STARTED) y no corre con Home en background.

        // FIX-MCU-TRANSITION: McuState también emite por freno, ACC y key events —
        // sin esta guardia, cada pisada de freno re-ejecutaba mapView.onResume(),
        // radioWaveController.gestionar() y aplicarPreferenciaMovimiento() en Main Thread.
        // Solo nos interesa la TRANSICIÓN de marcha atrás.
        if (state.reverseActive == ultimoReverseActive) return
        ultimoReverseActive = state.reverseActive
        aplicarEstadoMarchaAtras(state.reverseActive)
    }

    /**
     * Aplica (idempotente) el efecto de marcha atrás. Se invoca tanto en la TRANSICIÓN
     * (onMcuStateChanged) como al volver a Home con la marcha atrás aún activa (onResume),
     * donde el collector descarta el estado por repetido: sin re-aplicarlo, el mapa y las
     * animaciones que onResume reanudó quedarían vivos con la marcha atrás puesta.
     */
    private fun aplicarEstadoMarchaAtras(reverseActive: Boolean) {
        if (reverseActive) {
            views.animatedBackground?.pausarAnimador()
            albumGlowAnimator?.cancel()
            views.albumGlowView?.alpha = 0f
            views.albumGlowView?.visibility = View.GONE
            radioWaveController.ocultar()
            mapManager?.pausar()
        } else {
            aplicarPreferenciaMovimiento()
            if (isStartupMotionAllowed()) {
                radioWaveController.gestionar(musicManager.state.value)
            }
            // FIX-MCU-LIFECYCLE: el collector sigue vivo entre onPause y onStop
            // (repeatOnLifecycle STARTED). Sin esta guardia podíamos hacer
            // mapView.onResume() con la Activity pausada — violación de ciclo de
            // vida del MapView (contexto GL) en el GE8300. onResume() de la
            // Activity ya llama a mapManager.reanudar() cuando toca.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                mapManager?.reanudar()
            }
        }
    }

    private fun onTelemetryUiStateChanged(state: TelemetryUiState) {
        LauncherEventBus.updateTelemetry(state.status, state.statusDetail)
        perfDashboard?.onStatus(state.status)
        if (state.rangeKm != latestRangeKmForSafety) {
            latestRangeKmForSafety = state.rangeKm
            actualizarPerformanceSafetyWidget()
        }

        if (state.requiresWeatherFallback) {
            viewModel.weatherManager.actualizarTemperaturaCanbus(null)
        } else {
            actualizarTemperaturaVisual(state.rawState)
        }

        if (needleSweepController.isActive) {
            cacheRealTelemetryState = state
        } else {
            actualizarRpmVisual(state)
            perfDashboard?.onTelemetry(state)
        }

        actualizarLucesModoNoche(state.rawState)
        actualizarIconosEstadoSiProcede()
        thermalBudgetController.onSpeedChanged(state.speed)
    }

    private fun actualizarRpmVisual(state: TelemetryUiState) {
        val ahora = android.os.SystemClock.uptimeMillis()

        if (state.rpmText != cacheUltimasRpm) {
            classicUi?.txtRpm?.text = state.rpmText
            cacheUltimasRpm = state.rpmText
        }

        if (state.rpmBorderColor != cacheUltimoColorBordeRpm) {
            classicUi?.cardRpmMap?.strokeColor = state.rpmBorderColor
            cacheUltimoColorBordeRpm = state.rpmBorderColor
        }

        cardDashboard?.renderTelemetry(state, ahora)

        if (ahora - ultimoUpdateVisualTacho >= GATING_TACHO_MS) {
            performanceUi?.tachoViewPerformance?.setRpm(state.rpm)
            ultimoUpdateVisualTacho = ahora
        }
    }

    private fun aplicarPerformanceTachoWidget() {
        val safety = prefsCache.performanceTachoWidget == "safety"
        performanceSafetyWidgetActive = safety
        cardDashboard?.setSafetyMode(safety)

        performanceUi?.let { b ->
            b.tachoViewPerformance.visibility = if (safety) View.GONE else View.VISIBLE
            views.safeRouteViewPerformance?.visibility = if (safety) View.VISIBLE else View.GONE
            cruisePanel?.setSafetyMode(safety)   // el strip de música comparte el gating

            val telemetriaVisibility = if (safety) View.GONE else View.VISIBLE
            b.txtRpmPerf.visibility = telemetriaVisibility
            b.txtRpmLabel.visibility = telemetriaVisibility
            b.txtBoostPerf.visibility = telemetriaVisibility
            b.txtBoostLabel.visibility = telemetriaVisibility
            b.txtTelemetryStatusPerf.visibility = telemetriaVisibility
            b.txtThermalStatusPerf.visibility = telemetriaVisibility
            b.txtVelocidadPerf.visibility = telemetriaVisibility
            views.txtKmh?.visibility = if (!safety && prefsCache.velocimetroVisible) View.VISIBLE else View.GONE
        }

        actualizarPerformanceSafetyWidget()
    }

    private fun actualizarPerformanceSafetyWidget() {
        if (!performanceSafetyWidgetActive) return
        val radar = latestMapSafetyState.radar
        fun apply(view: com.ruben.launcherruby.ui.views.SafeRouteView) {
            view.setData(
                radarTitle = radar?.title,
                radarDistance = radar?.distanceText,
                radarAhead = radar?.ahead == true,
                canLogActive = canLogActiveForSafety,
                // PerfProbe (temporary diagnostic): distingue PERF activo de solo-CAN en el badge.
                perfLogActive = com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.isActive,
                rangeKm = latestRangeKmForSafety,
                // Sesión FPS por apartado (arrancada desde Settings); confirma en Home que graba.
                fpsLogActive = com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger.isActive
            )
        }
        views.safeRouteViewCard?.let(::apply)
        views.safeRouteViewPerformance?.let(::apply)
    }

    private fun aplicarValoresSweep(rpm: Int, speed: Int) {
        val rpmText = rpm.toString()
        val speedText = speed.toString()

        classicUi?.txtRpm?.text = rpmText
        if (cardDashboard != null) cardDashboard?.renderSweep(rpm, speed)
        else views.txtVelocidad?.text = speedText
        performanceUi?.tachoViewPerformance?.setRpm(rpm)

        if (ui is Binding.Performance) {
            val b = (ui as Binding.Performance).b
            b.txtRpmPerf.text = rpmText
            b.txtVelocidadPerf.text = speedText
        }
    }

    private fun actualizarEstadoTermicoPerformance(level: ThermalLevel, tempC: Int?) {
        thermalBudgetController.onThermalUpdate(level, tempC)
    }

    private fun comprobarSaludTermica() {
        hmiSafetyController.checkThermalHealth()
    }

    private fun actualizarTemperaturaVisual(state: CarTelemetryManager.CarState) {
        val tempCan = state.temperaturaExterior.takeIf { HomeTelemetryFormatter.isKnownTelemetry(it) }
        // Fuente única de verdad del dock de Card: alimentamos SIEMPRE a WeatherManager.
        // Con dato CAN válido emite un estado fuenteCanbus (temperatura ya convertida a la
        // unidad del usuario, °C/°F); con null revierte a la última lectura de API. El dock
        // (txtTiempoDock) se pinta SOLO en onWeatherUiStateChanged, que ya distingue CAN vs
        // API por state.fuenteCanbus. Así se elimina el doble dueño del mismo widget (y el
        // bug de que el path CAN directo escribía "$temp°" en Celsius ignorando °F).
        // actualizarTemperaturaCanbus() ya hace dirty-check, así que llamarlo por tick es barato.
        viewModel.weatherManager.actualizarTemperaturaCanbus(tempCan)

        // Classic tiene un TextView CAN dedicado, independiente del weather. Solo se actualiza
        // con dato CAN real (igual que antes) y con dirty-check para no forzar relayout cada tick.
        if (tempCan == null) return
        val canTexto = "$tempCan°"
        if (canTexto == cacheClassicCanTemp) return
        cacheClassicCanTemp = canTexto
        classicUi?.txtMapTempCanbus?.text = canTexto
    }

    private fun actualizarLucesModoNoche(state: CarTelemetryManager.CarState) {
        // Los faros solo pueden conmutar el tema en modos automáticos. Si el usuario forzó la
        // noche a "on"/"off", su elección manda y NO se sobreescribe con la telemetría de luces.
        if (_modoNocheForzado == "on" || _modoNocheForzado == "off") return
        val lucesActuales: Boolean? = HomeTelemetryFormatter.telemetryBooleanOrNull(state.lucesEncendidas)
        if (lucesActuales != ultimoEstadoLuces) { ultimoEstadoLuces = lucesActuales; aplicarModoNocheAutomatico(lucesActuales) }
    }

    private fun actualizarVisibilidadControles(state: MusicManager.MusicState) {
        val esRadio = musicManager.esRadioActiva()
        val esRadioNativa = state.esRadioNativaSinCaratula
        val usaSkip = musicManager.radioUsaSkip()
        val style = prefsCache.musicProgressStyle
        // INSTRUMENTACIÓN BUG #3 (controles play/prev/next desaparecen al volver de Spotify) y BUG #2:
        // registra la decisión de visibilidad de controles + la fuente que la dicta. Si tras volver
        // de Spotify los controles quedan GONE, esperamos ver aquí esRadio=true (fuente proxy obsoleta)
        // mientras statePkg ya es Spotify. No-op sin sesión de log activa.
        val diagnostic = "esRadio=$esRadio esRadioNativa=$esRadioNativa usaSkip=$usaSkip " +
            "playing=${state.reproduciendo} statePkg=${state.paqueteApp} " +
            "[${musicManager.diagnosticoFuente()}]"
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val signature = "${CanBusDiagnosticLogger.activeSessionToken}|$diagnostic"
            val decision = musicControlsLogGate.evaluate(signature, SystemClock.elapsedRealtime())
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "MUSIC_CONTROLS $diagnostic suppressed=${decision.suppressed}"
                )
            }
        }
        musicUiController.updateControls(
            esRadio,
            esRadioNativa,
            usaSkip,
            style,
            state.reproduciendo,
            state.radioSeeking
        )
    }
    private fun onWeatherUiStateChanged(state: WeatherUiState) {
        cruisePanel?.onWeatherUi(state)   // strip de tiempo del cruise panel (Performance)
        classicUi?.let {
            it.txtMapTempValor.text = state.tempStr
            it.txtMapEmoji.text = state.emoji
            it.txtMapTempValor.alpha = state.staleAlpha
            it.txtMapEmoji.alpha = state.staleAlpha
        }
        cardUi?.let {
            // El dock sigue exclusivamente al estado de WeatherManager: state.textoCorto ya
            // contiene la temperatura CAN (convertida) cuando fuenteCanbus, o la de API si no.
            // Sin el viejo guard cacheUltimaTempCan, no hay dos escritores compitiendo por él.
            views.txtTiempoDock?.text = state.textoCorto
            it.txtTiempoDock.alpha = state.staleAlpha
            it.txtWeatherDesc.text = state.weatherDesc
            it.txtWeatherDesc.alpha = state.staleAlpha
            it.txtTempSourceLabel.text = state.sourceLabel
            it.txtTempSourceLabel.setTextColor(state.sourceColor)
            it.txtWeatherCity.text = state.cityName
        }

        views.cardWeather?.setCardBackgroundColor(state.backgroundColor)
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        ultimoEstado = state; ultimoTimestamp = SystemClock.elapsedRealtime()
        actualizarVisibilidadControles(state)
        actualizarModoRadioFmNativa(state)
        if (
            isStartupMotionAllowed() &&
            thermalBudgetController.level != ThermalLevel.HOT &&
            !thermalBudgetController.motionSuppressedBySpeed
        ) {
            radioWaveController.gestionar(state)
        } else {
            radioWaveController.ocultar()
        }
        actualizarIconoApp(state)
        musicProgressController.actualizarProgreso(state)
        actualizarAnimadorFondoMusical()
        actualizarShuffleRepeat(state)
        actualizarGlowAnimador(state)
        vinylController.onMusicStateChanged(state)
        cruisePanel?.onMusicState(state)   // shuffle/repeat del cruise panel (Performance)
        registrarPosicionControles(state)
    }

    /**
     * INSTRUMENTACIÓN BUG #1 (al cambiar de canción la fila de controles "se va para abajo" y deja
     * de responder). Tras el layout pass posterior al cambio de estado, registra la Y en pantalla,
     * la altura y la visibilidad de la fila de controles y de las vistas de la cadena vertical que
     * podrían empujarla. Si la Y crece canción a canción, confirma un push-down acumulativo.
     * Guardado por isAcceptingEvents: sin sesión de log no se postea runnable ni se leen vistas.
     */
    private fun registrarPosicionControles(state: MusicManager.MusicState) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val controles = views.controlsLayout ?: return
        controles.post {
            if (isDestroyed) return@post
            val loc = IntArray(2)
            controles.getLocationOnScreen(loc)
            val song = views.txtSongName
            val wave = views.radioWaveView
            val diagnostic = "controlsY=${loc[1]} controlsH=${controles.height} " +
                "controlsVis=${controles.visibility} btnPlayVis=${views.btnPlayPause?.visibility ?: -1} " +
                "songH=${song?.height ?: -1} songLines=${song?.lineCount ?: -1} " +
                "waveVis=${wave?.visibility ?: -1} waveH=${wave?.height ?: -1} " +
                "rootH=${(controles.parent as? View)?.height ?: -1} pkg=${state.paqueteApp}"
            val signature = "${CanBusDiagnosticLogger.activeSessionToken}|$diagnostic"
            val decision = musicLayoutLogGate.evaluate(signature, SystemClock.elapsedRealtime())
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "MUSIC_LAYOUT $diagnostic suppressed=${decision.suppressed}"
                )
            }
        }
    }

    /**
     * Fija el apartado del FrameMetricsLogger = estado de pantalla completa actual (modo de Home +
     * overlay de phone card). NO se atribuye por sub-elemento (mapa/música/fondo co-renderizan en el
     * mismo frame); ver FrameSectionPolicy. Se llama al inflar, al volver a Home y al cambiar la card.
     */
    private fun publishFrameMetricsSection() {
        if (!::ui.isInitialized) return
        val homeSection = when (ui) {
            is Binding.Performance -> FrameSectionPolicy.SECTION_PERFORMANCE
            is Binding.Classic -> FrameSectionPolicy.SECTION_CLASSIC
            else -> FrameSectionPolicy.SECTION_DASHBOARD
        }
        FrameMetricsLogger.setSection(
            FrameSectionPolicy.resolve(
                phoneCardVisible = views.phoneWidget?.visibility == View.VISIBLE,
                homeSection = homeSection
            )
        )
    }

    // WOW Factor: Animaciones Reactivas (Glow)
    // Canvas controla el fondo animado especial; el aura de carátula conserva
    // el comportamiento previo para no apagar efectos en perfiles existentes.
    private fun actualizarGlowAnimador(state: MusicManager.MusicState) {
        if (isStartupMotionAllowed() &&
            state.reproduciendo && !fmTunerModeActive && prefsCache.motion.glow &&
            thermalBudgetController.level != ThermalLevel.HOT && !thermalBudgetController.motionSuppressedBySpeed
        ) {
            if (albumGlowAnimator == null && views.albumGlowView != null) {
                albumGlowAnimator = ValueAnimator.ofFloat(0.4f, 0.9f).apply {
                    duration = 3000
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    addUpdateListener { animator ->
                        if (albumGlowFrameGate.shouldRun(SystemClock.uptimeMillis())) {
                            views.albumGlowView?.alpha = animator.animatedValue as Float
                        }
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationStart(animation: android.animation.Animator) {
                            albumGlowFrameGate.reset()
                            views.albumGlowView?.alpha = 0.4f
                            views.albumGlowView?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        }
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            views.albumGlowView?.setLayerType(View.LAYER_TYPE_NONE, null)
                        }
                        override fun onAnimationCancel(animation: android.animation.Animator) {
                            albumGlowFrameGate.reset()
                            views.albumGlowView?.setLayerType(View.LAYER_TYPE_NONE, null)
                        }
                    })
                }
            }
            if (views.albumGlowView?.visibility != View.VISIBLE) {
                views.albumGlowView?.visibility = View.VISIBLE
                albumGlowAnimator?.start()
            }
        } else {
            albumGlowAnimator?.cancel()
            views.albumGlowView?.alpha = 0f
            views.albumGlowView?.visibility = View.GONE
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (startupPermissionsController.onRequestPermissionsResult(requestCode, grantResults)) return
        when (requestCode) {
            REQ_RECORD_AUDIO -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (granted && isStartupMotionAllowed()) {
                    radioWaveController.gestionar(musicManager.state.value)
                }
            }
            REQ_CAN_LOG_WRITE_STORAGE -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (granted && pendingCanToPerfAfterPermission) {
                    pendingCanToPerfAfterPermission = false
                    stopCanThenStartPerformance()
                } else {
                    pendingCanToPerfAfterPermission = false
                    logHandoffInProgress = false
                    AlertUtils.show(this, "No se pudo guardar el registro. Usa Elegir carpeta para guardar.")
                }
            }
        }
    }

    private fun onMusicUiStateChanged(uiState: MusicUiState) {
        cruisePanel?.onMusicUi(uiState)   // mini-player del cruise panel (Performance)
        val titulo = uiState.tituloMostrable
        val subtitulo = uiState.subtituloMostrable
        val textKey = "$titulo|$subtitulo"
        if (textKey == cacheUltimoTitulo) return

        val isPlaying = ultimoEstado?.reproduciendo == true
        val doSlide =
            isStartupMotionAllowed() && isPlaying && !cacheUltimoTitulo.isNullOrEmpty()

        if (doSlide) {
            animarCambioTexto(views.txtSongName) { views.txtSongName?.text = titulo }
            animarCambioTexto(views.txtArtistAndAlbum) {
                views.txtArtistAndAlbum?.text = subtitulo
                views.txtArtistAndAlbum?.visibility = if (subtitulo.isBlank()) View.GONE else View.VISIBLE
            }
        } else {
            listOfNotNull(views.txtSongName, views.txtArtistAndAlbum).forEach { v ->
                v.animate().cancel()
                v.alpha = 1f
                v.translationX = 0f
            }
            aplicarTextoMusica(titulo, subtitulo)
        }
        cacheUltimoTitulo = textKey
    }

    private fun aplicarTextoMusica(titulo: String, subtitulo: String) {
        views.txtSongName?.text = titulo
        views.txtArtistAndAlbum?.text = subtitulo
        views.txtArtistAndAlbum?.visibility = if (subtitulo.isBlank()) View.GONE else View.VISIBLE
    }

    private fun animarCambioTexto(v: View?, onMiddle: () -> Unit) {
        v ?: return
        v.animate().cancel()
        v.animate().translationX(-50f).alpha(0f).setDuration(150).withLayer().withEndAction {
            onMiddle()
            v.translationX = 50f
            v.animate().translationX(0f).alpha(1f).setDuration(200).withLayer().start()
        }.start()
    }


    private fun actualizarIconoApp(state: MusicManager.MusicState) {
        if (state.paqueteApp == cacheUltimoPaquete) return
        cacheUltimoPaquete = state.paqueteApp

        if (state.paqueteApp.isEmpty()) {
            views.btnMusic.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
            return
        }

        // Dos ImageView (widget + dock): cada una recibe su PROPIA copia del icono.
        // AppIconCache entrega copias independientes (newDrawable().mutate()), así que pedir
        // por vista evita compartir una instancia mutable entre imgAppActual y btnMusic.
        if (AppIconCache[state.paqueteApp] != null) {
            views.imgAppActual?.setImageDrawable(AppIconCache[state.paqueteApp])
            views.btnMusic.setImageDrawable(AppIconCache[state.paqueteApp])
            views.btnMusic.imageTintList = null
            return
        }

        iconJob?.cancel()
        iconJob = lifecycleScope.launch {
            val cargado = withContext(DispatcherProvider.io) {
                AppIconCache.load(applicationContext, state.paqueteApp) != null
            }
            if (!isDestroyed && state.paqueteApp == cacheUltimoPaquete && cargado) {
                views.imgAppActual?.setImageDrawable(AppIconCache[state.paqueteApp])
                views.btnMusic.setImageDrawable(AppIconCache[state.paqueteApp])
                views.btnMusic.imageTintList = null
            } else if (!isDestroyed && state.paqueteApp == cacheUltimoPaquete) {
                // FIX-ICON-CACHE: la app no está instalada → limpiar cacheUltimoPaquete
                // para que la próxima actualización de estado (con otra app) no quede
                // bloqueada por la guardia `if (state.paqueteApp == cacheUltimoPaquete)`.
                cacheUltimoPaquete = null
                views.btnMusic.setImageResource(R.drawable.ic_music_note)
                aplicarTemaSeleccionado()
            }
        }
    }

    private fun aplicarTemaSeleccionado(
        reason: HomeThemeApplyReason = HomeThemeApplyReason.REGULAR
    ) {
        aplicarTemaSeleccionadoManual(prefsCache.uiTheme, reason = reason)
    }

    private fun aplicarTemaSeleccionadoManual(
        tema: String,
        applyMotion: Boolean = true,
        reason: HomeThemeApplyReason = HomeThemeApplyReason.REGULAR
    ) {
        val accent = accentViews
        // Wallpaper personalizado: si está activo, lo pintamos sobre backgroundGradient (con scrim)
        // y NO dejamos que el tema lo tinte (filterImg=null). render() va ANTES de applyTheme para
        // que el caso "sin wallpaper" restaure el degradado + limpie el scrim previo, y el tema
        // reaplique su tint. Ver core/common/LauncherBackgrounds.
        val coldShell = reason == HomeThemeApplyReason.COLD_SHELL
        val wallpaperActivo = !coldShell &&
            LauncherBackgrounds.isWallpaperActive(profilePrefs)
        val wallpaperVisible = if (coldShell) {
            LauncherBackgrounds.renderCachedWallpaper(
                views.backgroundGradient,
                profilePrefs
            )
        } else {
            wallpaperActivo
        }
        if (HomeStartupPresentationPolicy.shouldRenderWallpaper(reason)) {
            LauncherBackgrounds.renderWallpaper(
                lifecycleScope,
                views.backgroundGradient,
                profilePrefs,
                R.drawable.bg_map_gradient
            ) { !isFinishing && !isDestroyed }
        }
        ThemeManager.applyTheme(
            tema,
            views.animatedBackground,
            if (wallpaperVisible) null else views.backgroundGradient,
            accent
        )
        views.animatedBackground?.visibility = if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        mapManager?.notificarCambioTemaLauncher()
        if (!applyMotion) {
            views.animatedBackground?.pausarAnimador()
            return
        }
        albumArtController.clearDynamicPalette()
        aplicarModoCanvasMusical()
        aplicarPreferenciaMovimiento()
    }

    private fun aplicarPreferenciaMovimiento() {
        if (!isStartupMotionAllowed()) {
            views.animatedBackground?.pausarAnimador()
            albumGlowAnimator?.cancel()
            views.albumGlowView?.alpha = 0f
            views.albumGlowView?.visibility = View.GONE
            radioWaveController.ocultar()
            mapManager?.setAnimacionesDecorativas(false)
            return
        }
        val m = prefsCache.motion
        val decorativeMotionAllowed = thermalBudgetController.level != ThermalLevel.HOT &&
            !thermalBudgetController.motionSuppressedBySpeed && ultimoReverseActive != true
        aplicarModoCanvasMusical()
        actualizarAnimadorFondoMusical()
        if (!m.glow || !decorativeMotionAllowed) {
            albumGlowAnimator?.cancel()
            views.albumGlowView?.alpha = 0f
            views.albumGlowView?.visibility = View.GONE
        }
        // La onda es exclusiva de radio y se rige por waveMode (no por motion.fft):
        // dejamos que radioWaveController.gestionar decida en cada caso.
        if (decorativeMotionAllowed) {
            radioWaveController.gestionar(musicManager.state.value)
        } else {
            radioWaveController.ocultar()
        }
        mapManager?.setAnimacionesDecorativas(m.map && decorativeMotionAllowed)
    }

    private fun aplicarModoCanvasMusical() {
        views.animatedBackground?.let { background ->
            background.setCanvasIntensity(prefsCache.musicCanvasIntensity)
            background.setCanvasMode(isMusicCanvasActivo())
        }
    }

    /**
     * Gobierna el animador del fondo de la card de música.
     *
     * Solo se mueve si el movimiento ambiental está permitido (motion.ambient) Y hay
     * música sonando. Con la música parada el gradiente queda estático: nada que
     * acompañar, y se evita despertar la CPU cada ~100ms en idle (GE8300).
     * La propia view ya se pausa también al ocultarse la ventana.
     */
    private fun actualizarAnimadorFondoMusical() {
        val debeAnimar = isStartupMotionAllowed() &&
            prefsCache.motion.ambient && musicManager.estaReproduciendo() &&
            thermalBudgetController.level != ThermalLevel.HOT && !thermalBudgetController.motionSuppressedBySpeed &&
            ultimoReverseActive != true
        if (debeAnimar) {
            views.animatedBackground?.reanudarAnimador()
        } else {
            views.animatedBackground?.pausarAnimador()
        }
    }

    private fun isMusicCanvasActivo(): Boolean = albumArtController.isMusicCanvasActivo()

    /**
     * Refleja shuffle/repeat en sus botones: tinta acento cuando están activos, blanco tenue
     * cuando no, y alterna el icono de repeat (todas las pistas ↔ una pista). Solo visibles para música
     * que soporta esos modos (Spotify sí); ocultos en radio o si la sesión no los expone.
     */
    private fun actualizarShuffleRepeat(state: MusicManager.MusicState) {
        val esRadio = musicManager.esRadioActiva()
        val accent = colorAcentoActual()
        val tenue = 0x80FFFFFF.toInt()
        views.btnShuffle?.let { b ->
            b.visibility = if (!esRadio && state.soportaShuffle) View.VISIBLE else View.GONE
            b.imageTintList = android.content.res.ColorStateList.valueOf(if (state.shuffleOn) accent else tenue)
        }
        views.btnRepeat?.let { b ->
            b.visibility = if (!esRadio && state.soportaRepeat) View.VISIBLE else View.GONE
            when (state.repeatMode) {
                android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ONE -> {
                    b.setImageResource(R.drawable.ic_repeat_one)
                    b.imageTintList = android.content.res.ColorStateList.valueOf(accent)
                }
                android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ALL,
                android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_GROUP -> {
                    b.setImageResource(R.drawable.ic_repeat)
                    b.imageTintList = android.content.res.ColorStateList.valueOf(accent)
                }
                else -> {
                    b.setImageResource(R.drawable.ic_repeat)
                    b.imageTintList = android.content.res.ColorStateList.valueOf(tenue)
                }
            }
        }
    }

    private fun colorAcentoActual(): Int {
        val themeName = prefsCache.uiTheme
        return ThemeManager.getThemeColors(themeName).accent
    }

    private fun aplicarColorProgreso(color: Int) {
        val tint = android.content.res.ColorStateList.valueOf(color)
        views.musicProgress?.progressTintList = tint

        // WOW Factor: Sincronizar el "track" vacío con el mismo color al 20% de opacidad
        // para que contraste siempre correctamente con fondos oscuros.
        val trackColor = androidx.core.graphics.ColorUtils.setAlphaComponent(color, 51)
        val trackTint = android.content.res.ColorStateList.valueOf(trackColor)
        views.musicProgress?.progressBackgroundTintList = trackTint

        views.musicProgressBlock?.setProgressColor(color)
        views.musicProgressBlock?.setTrackColor(trackColor)

        views.musicProgressRing?.setProgressColor(color)
        views.musicProgressRing?.setTrackColor(trackColor)
    }

    private fun aplicarModoNocheAutomatico(luces: Boolean?) { aplicarTemaSeleccionadoManual(if (luces == true) "Dark" else prefsCache.uiTheme) }
    private fun aplicarModoNoche() {
        val n = when (_modoNocheForzado) {
            "on" -> true
            "off" -> false
            "gps" -> esNocheSolar()   // amanecer/anochecer reales (cae a horas sin fix)
            else -> esHoraNocturna()  // "auto": horas configuradas
        }
        // El alpha del botón refleja el MODO (no el estado noche), así que se actualiza antes del
        // guard: cambiar de modo sin cambiar el estado noche (p.ej. "on"→"auto" de noche) debe
        // refrescar el indicador aunque el resto sea no-op.
        views.btnModoNoche?.alpha = if (_modoNocheForzado == "on") 1f else if (_modoNocheForzado == "off") 0.4f else 0.75f
        if (n == ultimoEstadoNoche) return
        ultimoEstadoNoche = n
        mapManager?.setModoNoche(n)
    }

    /**
     * Tras inflate() del stub, MapManager ya puede recibir el modo actual.
     * Reseteamos la guarda para reejecutar aplicarModoNoche() una vez que el
     * mapa está vivo.
     */
    private fun reaplicarModoNochePostInflate() {
        ultimoEstadoNoche = null
        aplicarModoNoche()
    }

    private fun actualizarUbicacionModoNoche(location: Location) {
        val anterior = ultimaUbicacionModoNoche
        if (anterior != null && location.distanceTo(anterior) < SOLAR_LOCATION_REFRESH_DISTANCE_M) return
        ultimaUbicacionModoNoche = Location(location)
        if (_modoNocheForzado == "auto" || _modoNocheForzado == "gps") aplicarModoNoche()
    }

    /** Modo "gps": noche según amanecer/anochecer reales de la ubicación; sin fix válido cae a las
     *  horas configuradas, de modo que nunca se queda sin criterio. */
    private fun esNocheSolar(): Boolean {
        ultimaUbicacionModoNoche?.let { loc ->
            SolarDaylightCalculator.isNight(loc.latitude, loc.longitude)?.let { return it }
        }
        return esHoraNocturna()
    }

    private fun esHoraNocturna(): Boolean {
        // En modo "auto" las horas configuradas mandan: el usuario fija inicio/fin y el mapa+tema
        // las siguen exactamente. El cálculo solar solo se usa en el modo "gps" (esNocheSolar).
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val inicio = profilePrefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21).coerceIn(0, 23)
        val fin = profilePrefs.getInt(Prefs.Key.NOCHE_HORA_FIN, 7).coerceIn(0, 23)
        if (inicio == fin) return true
        return if (inicio < fin) {
            h in inicio until fin
        } else {
            h >= inicio || h < fin
        }
    }
    private fun comprobarModoNocheAutomatico() { if (_modoNocheForzado == "auto" || _modoNocheForzado == "gps") aplicarModoNoche() }

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        locationStatusController.startGps(prefsCache.velocidadEsKm, prefsCache.velocimetroVisible)
    }

    private fun detenerGPS() {
        locationStatusController.stopGps()
    }

    @SuppressLint("MissingPermission")
    private fun actualizarIconosEstado() {
        locationStatusController.updateStatusIcons()
    }

    private fun actualizarIconosEstadoSiProcede() {
        locationStatusController.updateStatusIconsIfNeeded()
    }

    private fun actualizarRelojYCalendario() {
        // FIX HOT-PATH: antes leía profilePrefs.getString() en Main Thread cada 30 s
        // dentro de repeatOnLifecycle. Ahora usa caché de onResume().
        val clock = clockFormatter.snapshot(prefsCache.formatoHora)

        if (clock.time != cacheUltimoReloj) {
            views.txtClock?.text = clock.time
            cacheUltimoReloj = clock.time
            classicUi?.let {
                it.txtMapDiaSemana.text = clock.shortDay
                it.txtMapDia.text = clock.dayNumber
            }
            cardUi?.let {
                it.txtCalMonth.text = clock.month
                it.txtCalDayName.text = clock.dayName
                it.txtCalDayNum.text = clock.dayNumber
            }
            // Cruise panel (Performance): fecha bajo la hora del strip de tiempo.
            performanceUi?.txtWeatherDateCruise?.text =
                "${clock.dayName}, ${clock.dayNumber} ${clock.month}"
        }
    }

    fun activarNavegacionUI(d: String, c: String) {
        views.navInfoCard?.visibility = View.VISIBLE
        views.navProgressBar?.visibility = View.VISIBLE
        views.txtNavDist?.text = d
        views.txtNavStreet?.text = c
    }

    /**
     * Banner de navegación tipo Google Maps, alimentado por la notificación en vivo de Maps
     * (NavigationState ← NotificationReceiver). Solo visible mientras hay navegación activa.
     */
    private fun onNavigationStateChanged(s: NavigationState.State) {
        val card = views.navInfoCard ?: return
        if (!s.active) {
            card.visibility = View.GONE
            views.navProgressBar?.visibility = View.GONE
            return
        }
        views.imgNavTurn?.setImageResource(iconoManiobra(s.maneuver))
        views.txtNavDist?.text = s.distance.ifBlank { "—" }
        views.txtNavStreet?.text = s.instruction
        views.txtNavEta?.let { eta ->
            if (s.eta.isBlank()) {
                eta.visibility = View.GONE
            } else {
                eta.text = s.eta
                eta.visibility = View.VISIBLE
            }
        }
        views.navProgressBar?.visibility = View.GONE
        card.visibility = View.VISIBLE
    }

    private fun iconoManiobra(m: NavigationState.Maneuver): Int = when (m) {
        NavigationState.Maneuver.TURN_LEFT   -> R.drawable.ic_nav_turn_left
        NavigationState.Maneuver.TURN_RIGHT  -> R.drawable.ic_nav_turn_right
        NavigationState.Maneuver.UTURN       -> R.drawable.ic_nav_uturn
        NavigationState.Maneuver.ROUNDABOUT  -> R.drawable.ic_nav_roundabout
        NavigationState.Maneuver.DESTINATION -> R.drawable.ic_nav_destination
        else                                 -> R.drawable.ic_nav_straight
    }

    // FIX-AUDIT-8: antes lanzaba los ajustes del sistema en CADA arranque sin el
    // permiso de notification listener — invasivo. Ahora se auto-abre una sola vez;
    // después el usuario lo concede desde Settings → General → Permisos (que abre
    // el mismo ACTION_NOTIFICATION_LISTENER_SETTINGS). No bloquea Home.
    private fun solicitarPermisoSiNecesario() {
        if (musicManager.tienePermisoNotificaciones()) return
        if (prefs.getBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, false)) return
        prefs.edit { putBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, true) }
        runCatching { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
    }

    private fun View.setBounceClickListener(action: (View) -> Unit) {
        setOnClickListener { v ->
            if (!prefsCache.motion.touch) {
                action(v)
                return@setOnClickListener
            }
            // WOW Factor: Bounce animation on click
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withLayer().withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).withLayer().start()
            }.start()
            action(v)
        }
    }

    private fun configurarBotones() {
        views.btnHome.setBounceClickListener { mapManager?.limpiarBusqueda(); views.navInfoCard?.visibility = View.GONE; views.navProgressBar?.visibility = View.GONE }
        views.btnPhone.setBounceClickListener {
            appFallbackController.launchOrSelect(
                title = "Seleccionar teléfono",
                currentPackage = prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
                saveSelection = { prefs.edit { putString(Prefs.Key.PKG_PHONE, it) } }
            )
        }
        views.btnApps.setBounceClickListener { startActivity(Intent(this, AppsActivity::class.java)) }
        views.btnMusic.setBounceClickListener { musicAppSelectorController.openActiveOrSelector(it) }
        views.btnNav.setBounceClickListener {
            val p = profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
            appFallbackController.launchOrSelect(
                title = "Seleccionar navegación",
                currentPackage = p,
                saveSelection = { profilePrefs.putString(Prefs.Key.PKG_NAV, it) }
            )
        }
        views.btnWeb.setBounceClickListener {
            val p = prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH)
            appFallbackController.launchOrSelect("Seleccionar buscador", p, {
                prefs.edit { putString(Prefs.Key.PKG_SEARCH, it) }
            }, fallbackUrl = "https://www.google.com")
        }
        views.btnSettings.setBounceClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        views.btnSelectorMusica?.setOnClickListener { musicAppSelectorController.showSelector(it) }
        views.btnPlayPause?.setOnClickListener { musicManager.togglePlayPause() }
        views.btnNext?.setOnClickListener { musicManager.siguiente() }; views.btnPrev?.setOnClickListener { musicManager.anterior() }
        views.btnShuffle?.setOnClickListener { musicManager.toggleShuffle() }
        views.btnRepeat?.setOnClickListener { musicManager.cicloRepeat() }
        musicProgressController.configurarSeekProgreso()
        configurarCanBusLogToggle()
        // Tocar la tarjeta de radio nativa solo REANUDA si está pausada; nunca pausa una emisora en
        // marcha. El botón Play se oculta en radio nativa sin carátula, así que un toque en cualquier
        // parte de la tarjeta no debe enviar pause() a la sesión activa.
        views.musicWidget?.setOnClickListener {
            val musicState = musicManager.state.value
            val showAccessGuidance = MusicAccessPolicy.shouldShowGuidance(
                notificationAccessEnabled = musicManager.tienePermisoNotificaciones(),
                hasActiveMedia = musicState.paqueteApp.isNotBlank() ||
                    musicState.playbackStatus != PlaybackStatus.IDLE
            )
            if (showAccessGuidance) {
                runCatching {
                    startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                }
            } else if (musicManager.esRadioActiva() && !musicManager.estaReproduciendo()) {
                musicManager.togglePlayPause()
            }
        }
        classicUi?.let { b ->
            views.btnModoNoche?.setOnClickListener { modoNocheForzado = if (_modoNocheForzado == "auto") "on" else if (_modoNocheForzado == "on") "off" else "auto"; aplicarModoNoche() }
            b.btnMiUbicacion.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
            b.btnZoomIn.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) }
            b.btnZoomOut.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) }
            b.btnBuscar.setOnClickListener { val q = b.editBusqueda.text.toString(); if (q.isNotBlank()) mapManager?.buscar(q) }
        }
    }

    private fun configurarCanBusLogToggle() {
        views.safeRouteViewCard?.setOnClickListener { alternarRegistroCanBusDesdeHome() }
        // Cruise panel: el toque de toda la vista se reserva para el play/pause de la música;
        // el registro CAN solo se alterna tocando el badge LOG (badge-scoped).
        views.safeRouteViewPerformance?.apply {
            badgeScopedLogToggle = true
            onLogBadgeClick = { alternarRegistroCanBusDesdeHome() }
        }
    }

    private fun alternarRegistroCanBusDesdeHome() {
        // FrameMetricsLogger (claude_proposal 2026-06-26): si hay una sesión FPS en curso, NO
        // arranques CAN aquí — su I/O de disco contaminaría la medición de frames (son excluyentes).
        if (com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger.isActive) {
            AlertUtils.show(applicationContext, "Registro FPS en curso — páralo en Ajustes antes de grabar CAN")
            return
        }
        when (DiagnosticRecordingPolicy.next(
            canActive = CanBusDiagnosticLogger.isAcceptingEvents,
            perfActive = com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.isActive,
            handoffInProgress = logHandoffInProgress
        )) {
            DiagnosticRecordingPolicy.Action.START_CAN -> {
                CanBusDiagnosticLogger.startSession(this)
                actualizarPerformanceSafetyWidget()
            }
            DiagnosticRecordingPolicy.Action.STOP_CAN_THEN_START_PERF -> requestCanToPerformanceHandoff()
            DiagnosticRecordingPolicy.Action.STOP_PERF -> stopPerformanceFromHome()
            DiagnosticRecordingPolicy.Action.IGNORE -> Unit
        }
    }

    private fun requestCanToPerformanceHandoff() {
        logHandoffInProgress = true
        if (CanBusDiagnosticLogger.requiresLegacyWritePermission(applicationContext)) {
            pendingCanToPerfAfterPermission = true
            requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQ_CAN_LOG_WRITE_STORAGE
            )
            return
        }
        stopCanThenStartPerformance()
    }

    private fun stopCanThenStartPerformance() {
        val appCtx = applicationContext
        CanBusDiagnosticLogger.stopSession(silent = true) { canSaved ->
            com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.start(appCtx)
            logHandoffInProgress = false
            if (!isDestroyed) actualizarPerformanceSafetyWidget()
            AlertUtils.show(
                appCtx,
                if (canSaved) "CAN guardado — registro Performance iniciado"
                else "CAN con error al guardar — registro Performance iniciado"
            )
        }
    }

    private fun stopPerformanceFromHome() {
        val appCtx = applicationContext
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.stop(this) { saved ->
            AlertUtils.show(appCtx, if (saved) "Performance guardado" else "No se pudo guardar Performance")
        }
        actualizarPerformanceSafetyWidget()
    }

    private fun sincronizarLedsFisicos(c: Int?) {
        val f = if (prefsCache.ledMode == "static") prefsCache.ledStaticColor else (c ?: Color.RED)
        ThemeManager.updatePhysicalButtonsColor(applicationContext, f)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    companion object {

        private val COLOR_TEXT_WARNING  = "#FFFF7043".toColorInt()
        private val COLOR_TEXT_MUTED    = "#66FFFFFF".toColorInt()

        private const val REQ_RECORD_AUDIO = 1001
        private const val REQ_CAN_LOG_WRITE_STORAGE = 1002
        private const val GATING_TACHO_MS = 25L
        private const val FM_WAVE_HEIGHT_DP = 72f
        private const val FM_WAVE_CARD_HEIGHT_DP = 52f
        private const val MUSIC_DIAGNOSTIC_HEARTBEAT_MS = 60_000L
        private const val SOLAR_LOCATION_REFRESH_DISTANCE_M = 10_000f
        // Pasado este margen sin fix GPS nuevo, no se reduce el movimiento decorativo con una
        // velocidad antigua.


        // Movido a funciones de instancia
    }
}

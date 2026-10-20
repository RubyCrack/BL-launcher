package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import android.content.Context
import android.graphics.Color
import android.media.AudioManager
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.HomeClockFormatter
import com.ruben.launcherruby.ui.home.telemetry.HomeNeedleSweepController
import com.ruben.launcherruby.ui.home.telemetry.NeedleSweepReading
import com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicy
import com.ruben.launcherruby.ui.home.HomePhoneCardController
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.theme.HomeNightModeController
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import com.ruben.launcherruby.ui.home.theme.HomeArtworkAccentPolicy
import com.ruben.launcherruby.ui.home.theme.AndroidHomeThemeMotionPort
import com.ruben.launcherruby.ui.home.theme.HomeThemeMotionController
import com.ruben.launcherruby.ui.home.theme.HomeTransitionMotionPolicy
import com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationOwner
import com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationPolicy
import com.ruben.launcherruby.ui.home.startup.HomeShellPresentationController
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.*

import com.ruben.launcherruby.ui.activities.HomeActivity

/** Owns Classic, Card and Performance presentation and their visual lifecycle. */
internal class HomeDashboardCoordinator {
    class Output(
        val onDetach: () -> Unit = {},
        val applyProgressColor: (Int) -> Unit = {},
        val refreshMusicIconTheme: (String) -> Unit = {},
        val clearDynamicPalette: () -> Unit = {},
        val reapplyMusicPalette: () -> Unit = {},
        val reevaluateBackdrop: () -> Unit = {},
        val updateMiniEqualizer: () -> Unit = {},
        val updateVinylMotion: () -> Unit = {},
        val manageWave: () -> Unit = {},
        val hideWave: () -> Unit = {},
        val clearArtworkTheme: () -> Unit = {},
        val renderMusicModes: () -> Unit = {},
        val suppressArtworkTheme: () -> Unit = {},
        val onBackdropVisibilityChanged: () -> Unit = {},
        val onDrivingStateChanged: () -> Unit = {},
        val stopMusicText: () -> Unit = {},
        val onDrivingSpeedChanged: () -> Unit = {},
        val onTelemetryPreferencesChanged: () -> Unit = {},
        val updateStatusIcons: () -> Unit = {},
        val bindDeferredMedia: () -> Unit = {},
        val hostResumed: () -> Boolean = { false },
        val musicCanvasActive: () -> Boolean = { false },
        val motionSuppressedBySpeed: () -> Boolean = { false },
        val thermalLevel: () -> ThermalLevel = { ThermalLevel.NORMAL }
    )
    private var output: Output? = null

    internal var activity: HomeActivity? = null

    internal var detached = false

    internal var viewRefs: HomeViews? = null

    internal val host get() = checkNotNull(activity)

    internal val views get() = checkNotNull(viewRefs)

    internal val prefs get() = host.prefs

    internal val profilePrefs get() = host.profilePrefs

    internal val prefsCache get() = host.prefsCache

    internal val profileSessionCoordinator get() = host.profileSessionCoordinator

    internal val viewModel get() = host.viewModel

    internal val autoLaunchController get() = host.autoLaunchController

    internal val startupPermissionFollowUpGate get() = host.startupPermissionFollowUpGate

    val isAttached: Boolean get() = activity != null

    fun attach(activity: HomeActivity, output: Output = Output()) {
        check(!detached && (this.activity == null || this.activity === activity))
        this.activity = activity
        this.output = output
        viewRefs = activity.views
    }

    internal fun inflate() {
        val tipo = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        dashboardActual = tipo
        cardMapEnabledActual = profilePrefs.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED)

        nightModeController.setMode(
            profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        )

        ui = when (tipo) {
            "card" -> Binding.Card(ActivityHomeCardBinding.inflate(host.layoutInflater).also { host.setContentView(it.root) })
            "performance" -> Binding.Performance(ActivityHomePerformanceBinding.inflate(host.layoutInflater).also { host.setContentView(it.root) })
            else -> Binding.Classic(ActivityHomeBinding.inflate(host.layoutInflater).also { host.setContentView(it.root) })
        }
    }

    internal val root: View get() = requireNotNull(activeRoot())
    internal val cardDashboardForMap get() = cardDashboard

    internal fun activeRoot(): View? = when (val binding = ui) {
        is Binding.Classic -> binding.b.root
        is Binding.Card -> binding.b.root
        is Binding.Performance -> binding.b.root
        null -> null
    }

    internal fun clearPresentationTree(view: View) {
        view.setOnClickListener(null)
        view.setOnLongClickListener(null)
        view.setOnTouchListener(null)
        view.animate().withEndAction(null).setListener(null).cancel()
        view.clearAnimation()
        view.isSelected = false
        when (view) {
            is com.ruben.launcherruby.ui.views.CircularGaugeView -> view.stopMotion()
            is com.ruben.launcherruby.ui.views.AngularTachoView -> view.setMotionActive(false)
            is com.ruben.launcherruby.ui.views.AnimatedGradientView -> view.pausarAnimador()
            is android.view.ViewStub -> view.setOnInflateListener(null)
        }
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) clearPresentationTree(view.getChildAt(index))
        }
    }

    private sealed class Binding {
        class Classic(val b: ActivityHomeBinding) : Binding()
        class Card(val b: ActivityHomeCardBinding) : Binding()
        class Performance(val b: ActivityHomePerformanceBinding) : Binding()
    }

    private var ui: Binding? = null

    internal val classicUi     get() = (ui as? Binding.Classic)?.b

    internal val performanceUi get() = (ui as? Binding.Performance)?.b

    internal var destructionPrepared = false

    internal var graphicsQualityAtLastResume: String? = null

    internal var hasResumedGraphicsPresentation = false

    internal var artworkDominantColor: Int? = null

    internal var artworkVibrantColor: Int? = null

    internal var artworkMusicModeAccentColor: Int? = null

    internal var lastArtworkAccentTheme: String? = null

    internal var lastArtworkAccentProfile: String? = null

    internal var resumeCoordinatorInProgress = false

    internal var prefsRefreshedDuringResume = false

    internal var graphicsPresentationInProgress = false

    internal val classicDashboard get() = activeDashboard as? HomeClassicDashboardController

    internal var activeDashboard: HomeDashboardPresentation? = null

    internal var clockFormatterRef: HomeClockFormatter? = null

    internal val clockFormatter: HomeClockFormatter
        get() = clockFormatterRef ?: run { HomeClockFormatter()
        }.also { clockFormatterRef = it }

    internal val musicManager: MusicManager get() = viewModel.musicManager

    internal var startupPresentationOwner = HomeStartupPresentationOwner.SHELL

    internal var shellPresentationControllerRef: HomeShellPresentationController? = null

    internal val shellPresentationController: HomeShellPresentationController
        get() = shellPresentationControllerRef ?: run {
            HomeShellPresentationController(
                refreshPreferences = prefsCache::refresh,
                rebuildAccentViews = { accentViews = buildAccentViews() },
                applyStaticTheme = {
                    themeMotionController.applyTheme(
                        theme = prefsCache.uiTheme,
                        applyMotion = false,
                        reason = HomeThemeApplyReason.COLD_SHELL
                    )
                },
                applyStaticProfile = ::applyStaticProfileState
            )

        }.also { shellPresentationControllerRef = it }

    internal var cacheUltimoReloj:     String? = null

    internal val perfDashboard get() = activeDashboard as? HomePerformanceDashboardController

    internal val cardDashboard get() = activeDashboard as? HomeCardDashboardController

    internal val tripComputer = com.ruben.launcherruby.ui.home.telemetry.TripComputer()

    internal var cruisePanel: com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController? = null

    internal var performanceSafetyControllerRef: HomePerformanceSafetyController? = null

    internal val performanceSafetyController: HomePerformanceSafetyController
        get() = performanceSafetyControllerRef ?: run {
            HomePerformanceSafetyController(
                renderer = AndroidHomePerformanceSafetyRenderer(
                    performanceBinding = { performanceUi },
                    views = views,
                    cardDashboard = { cardDashboard },
                    cruisePanel = { cruisePanel }
                ),
                isPerformanceActive = { PerfProbe.isActive },
                isFpsActive = { FrameMetricsLogger.isActive },
                combinedPhase = { CombinedDiagnosticRecording.state.value.phase.name.takeUnless { it == "IDLE" } }
            )

        }.also { performanceSafetyControllerRef = it }

    internal var nightModeControllerRef: HomeNightModeController? = null

    internal val nightModeController: HomeNightModeController
        get() = nightModeControllerRef ?: run {
            HomeNightModeController(
                currentHour = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
                nightStartHour = {
                    profilePrefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21).coerceIn(0, 23)
                },
                nightEndHour = {
                    profilePrefs.getInt(Prefs.Key.NOCHE_HORA_FIN, 7).coerceIn(0, 23)
                },
                applyHeadlightTheme = { /* Desacoplado: las luces automáticas/DRL no deben forzar tema Dark */ },
                applyMapNight = { night -> host.mapManager?.setModoNoche(night) },
                applyModeAlpha = { alpha -> views.btnModoNoche?.alpha = alpha }
            )

        }.also { nightModeControllerRef = it }

    internal var phoneCardControllerRef: HomePhoneCardController? = null

    internal val phoneCardController: HomePhoneCardController
        get() = phoneCardControllerRef ?: run {
            HomePhoneCardController(
                phoneWidgetProvider = { views.phoneWidget },
                musicWidgetProvider = { views.musicWidget },
                animatedBgProvider = { views.phoneAnimatedBackground },
                statusProvider = { views.txtPhoneStatus },
                primaryProvider = { views.txtPhonePrimary },
                secondaryProvider = { views.txtPhoneSecondary },
                themeNameProvider = { prefsCache.uiTheme },
                motionAmbientProvider = {
                    isStartupMotionAllowed() &&
                        prefsCache.motion.ambient &&
                        !JancarMcuEventMonitor.state.value.reverseActive
                },
                thermalLevelProvider = { LauncherEventBus.health.value.thermalLevel },
                motionSuppressedBySpeedProvider = {
                    (output?.motionSuppressedBySpeed?.invoke() == true)
                },
                onVisibilityChanged = { publishFrameMetricsSection() },
                isHostAlive = { !detached && activity != null && !host.isFinishing && !host.isDestroyed }
            )

        }.also { phoneCardControllerRef = it }

    internal var dashboardActual:   String? = null

    internal var cardMapEnabledActual = Prefs.Default.CARD_MAP_ENABLED

    internal var cacheRealTelemetryState: TelemetryUiState? = null

    internal var needleSweepControllerRef: HomeNeedleSweepController? = null

    internal val needleSweepController: HomeNeedleSweepController
        get() = needleSweepControllerRef ?: run {
            HomeNeedleSweepController(
                applyValues = ::aplicarValoresSweep,
                currentReading = { cacheRealTelemetryState?.let { NeedleSweepReading(it.rpm, it.speed ?: 0) } },
                isHostDestroyed = { host.isDestroyed || host.isFinishing },
                onCompleted = {
                    activeDashboard?.invalidateTelemetryCache()
                    cacheRealTelemetryState?.let {
                        actualizarRpmVisual(it)
                    } ?: aplicarValoresSweep(0, null)
                }
            )

        }.also { needleSweepControllerRef = it }

    internal var themeMotionControllerRef: HomeThemeMotionController? = null

    internal val themeMotionController: HomeThemeMotionController
        get() = themeMotionControllerRef ?: run {
            HomeThemeMotionController(
                port = AndroidHomeThemeMotionPort(
                    scope = host.homeScope,
                    views = views,
                    profilePrefs = profilePrefs,
                    accentViews = { accentViews },
                    classicDashboard = { classicDashboard },
                    applyProgressColor = { color -> output?.applyProgressColor?.invoke(color) },
                    notifyMapThemeChanged = { host.mapManager?.notificarCambioTemaLauncher() },
                    isHostAlive = { !detached && activity != null && !host.isFinishing && !host.isDestroyed },
                    clearDynamicPaletteAction = { output?.clearDynamicPalette?.invoke() },
                    reapplyMusicPaletteAction = { output?.reapplyMusicPalette?.invoke() },
                    reevaluateBackdropAction = {
                        output?.reevaluateBackdrop?.invoke()
                    },
                    phoneMotionAction = {
                        output?.updateMiniEqualizer?.invoke()
                        phoneCardController.onMotionPolicyChanged()
                        output?.updateVinylMotion?.invoke()
                    },
                    manageRadioWaveAction = {
                        output?.manageWave?.invoke()
                    },
                    hideRadioWaveAction = { output?.hideWave?.invoke() },
                    mapDecorativeMotionAction = { host.mapManager?.setAnimacionesDecorativas(it) }
                ),
                environment = ::themeMotionEnvironment,
                animatedBackgroundEnabled = {
                    prefsCache.animatedBgMode != Prefs.BG_MODE_OFF
                },
                isHostAlive = { !detached && activity != null && !host.isFinishing && !host.isDestroyed }
            )

        }.also { themeMotionControllerRef = it }

    internal var accentViews: List<View> = emptyList()

    internal var modoNocheForzado: String
        get() = nightModeController.mode
        set(value) {
            if (nightModeController.mode == value) return
            nightModeController.setMode(value)
            profilePrefs.putString(Prefs.Key.MODO_NOCHE, value)
        }

    internal fun isStartupMotionAllowed(): Boolean =
        !detached && !destructionPrepared && HomeStartupPresentationPolicy.allowsMotion(startupPresentationOwner)

    internal fun applyShellPresentation() {
        shellPresentationController.apply()
    }

    internal fun applyGraphicsQualityPresentation(allowEntryFeedback: Boolean) {
        if ((ui == null) || graphicsPresentationInProgress) return
        graphicsPresentationInProgress = true
        try {
            applyGraphicsQualityPresentationNow(allowEntryFeedback)
        } finally {
            graphicsPresentationInProgress = false
        }
    }

    internal fun applyGraphicsQualityPresentationNow(allowEntryFeedback: Boolean) {
        if (ui == null) return
        val dynamicMapZoom = profilePrefs.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, Prefs.Default.MAP_DYNAMIC_ZOOM)
        host.mapManager?.setZoomDinamico(dynamicMapZoom)
        val root = activeDashboard?.root ?: return
        val quality = profilePrefs.getString(
            Prefs.Key.GRAPHICS_QUALITY,
            Prefs.Default.GRAPHICS_QUALITY
        )
        val normalizedQuality = if (quality == "enhanced") "enhanced" else "standard"
        val artworkAccentAllowed = normalizedQuality == "enhanced" &&
            prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC
        if (!artworkAccentAllowed &&
            (artworkDominantColor != null || artworkVibrantColor != null)
        ) {
            artworkDominantColor = null
            artworkVibrantColor = null
            output?.clearArtworkTheme?.invoke()
        }
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        synchronizeArtworkAccentSelection(theme)
        val themeColors = ThemeManager.getThemeColors(theme)
        val artworkColor = artworkDominantColor.takeIf { artworkAccentAllowed }
        val artworkVibrant = artworkVibrantColor.takeIf { artworkAccentAllowed }
        val surfaceAccent = artworkColor?.let {
            HomeArtworkAccentPolicy.resolve(it, themeColors.accent, artworkVibrant)
        } ?: themeColors.accent
        val weatherSurfaceAccent = surfaceAccent.takeIf { artworkColor != null }
        artworkMusicModeAccentColor = if (artworkColor != null) {
            HomeArtworkAccentPolicy.decorativeTextColor(surfaceAccent)
        } else {
            null
        }
        val transitionsAllowed = MotionSettingsManager.config(profilePrefs).transitions
        val reduceMotionWhileDriving = profilePrefs.getBoolean(
            Prefs.Key.REDUCE_MOTION_WHILE_DRIVING,
            Prefs.Default.REDUCE_MOTION_WHILE_DRIVING
        )
        HomeGraphicsQualityStyler.apply(
            root = root,
            dashboardType = dashboardActual ?: Prefs.Default.DASHBOARD_TIPO,
            quality = normalizedQuality,
            accentColor = themeColors.accent,
            artworkAccentColor = artworkColor,
            artworkVibrantColor = artworkVibrant,
            artworkAccentViews = artworkAccentViews(),
            allowEntryFeedback = allowEntryFeedback &&
                normalizedQuality == "enhanced" &&
                (!hasResumedGraphicsPresentation || graphicsQualityAtLastResume != normalizedQuality) &&
                isTransitionMotionAllowed()
        )
        cardDashboard?.updateWeatherSurfaceAccent(weatherSurfaceAccent)
        val isDynamicArtworkAccent = artworkColor != null
        classicDashboard?.applyThemeColors(
            primary = if (isDynamicArtworkAccent) {
                androidx.core.graphics.ColorUtils.blendARGB(android.graphics.Color.BLACK, surfaceAccent, 0.24f)
            } else {
                themeColors.primary
            },
            secondary = if (isDynamicArtworkAccent) {
                androidx.core.graphics.ColorUtils.blendARGB(android.graphics.Color.BLACK, surfaceAccent, 0.12f)
            } else {
                themeColors.secondary
            },
            accent = surfaceAccent
        )
        output?.renderMusicModes?.invoke()
        DiagnosticGraphicsContext.home.apply(host.diagnosticHomeToken, linkedMapOf(
            "profile" to profilePrefs.activeProfile,
            "dashboard" to DiagnosticGraphicsContext.home.current.dashboard,
            "mapSurfaceEnabled" to HomeMapSurfacePolicy.requiresMap(dashboardActual, cardMapEnabledActual).toString(),
            "mapDynamicZoom" to dynamicMapZoom.toString(),
            "quality" to normalizedQuality, "theme" to theme,
            "motion" to prefsCache.motionMode,
            "touch" to prefsCache.motion.touch.toString(), "transitions" to transitionsAllowed.toString(),
            "ambient" to prefsCache.motion.ambient.toString(), "canvas" to prefsCache.motion.canvas.toString(),
            "mapMotion" to prefsCache.motion.map.toString(), "reduceDriving" to reduceMotionWhileDriving.toString(),
            "vinyl" to prefsCache.vinylEffect.toString(), "waveMode" to prefsCache.waveMode,
            "animatedBg" to prefsCache.animatedBgMode.toString(), "dynamicBg" to prefsCache.globalDynamicBackground.toString(),
            "musicCanvas" to prefsCache.musicCanvasBackground.toString(), "canvasIntensity" to prefsCache.musicCanvasIntensity,
            "musicBackground" to prefsCache.musicBackgroundStyle, "progress" to prefsCache.musicProgressStyle,
            "neonGlow" to prefsCache.neonGlowOn.toString(), "thermalGlow" to prefsCache.thermalGlowOn.toString(),
            "metalGlow" to prefsCache.metalGlowOn.toString(), "fusion" to prefsCache.mapFusionOn.toString()
        ))
        if (allowEntryFeedback) {
            graphicsQualityAtLastResume = normalizedQuality
            hasResumedGraphicsPresentation = true
        }
    }

    internal fun onArtworkThemeColorsChanged(dominantColor: Int?, vibrantColor: Int?) {
        if (activity == null || detached || destructionPrepared) return
        if (artworkDominantColor == dominantColor && artworkVibrantColor == vibrantColor) return
        artworkDominantColor = dominantColor
        artworkVibrantColor = vibrantColor
        if (ui != null) applyGraphicsQualityPresentation(allowEntryFeedback = false)
    }

    internal fun artworkAccentViews(): List<View> = accentViews.filter { view ->
        view !== views.btnHome &&
            view !== views.navProgressBar &&
            view !== views.musicProgress &&
            view !== views.musicProgressBlock &&
            view !== views.musicProgressRing &&
            (ui !is Binding.Performance ||
                (view !== views.txtVelocidad && view !== views.txtKmh))
    }

    internal fun synchronizeArtworkAccentSelection(
        theme: String = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
    ) {
        val profile = profilePrefs.activeProfile
        val selectionChanged = (lastArtworkAccentTheme != null && lastArtworkAccentTheme != theme) ||
            (lastArtworkAccentProfile != null && lastArtworkAccentProfile != profile)
        lastArtworkAccentTheme = theme
        lastArtworkAccentProfile = profile
        if (selectionChanged) output?.suppressArtworkTheme?.invoke()
    }

    internal fun refreshFunctionalHomeState() {
        if (!resumeCoordinatorInProgress || !prefsRefreshedDuringResume) {
            prefsCache.refresh()
            if (resumeCoordinatorInProgress) prefsRefreshedDuringResume = true
        }
        output?.onTelemetryPreferencesChanged?.invoke()
        applyStaticProfileState()
        refreshDrivingMotion()
    }

    internal fun applyStaticProfileState() {
        val isClassic = classicDashboard != null
        val safetyActive = (prefsCache.performanceTachoWidget == "safety") || isClassic
        performanceSafetyController.applyMode(
            safety = safetyActive,
            showSpeed = prefsCache.velocimetroVisible
        )
        val showSpeed = prefsCache.velocimetroVisible &&
            !(performanceUi != null && performanceSafetyController.isActive)
        activeDashboard?.setSpeedUnit(prefsCache.velocidadEsKm)
        classicDashboard?.setSpeedVisible(showSpeed)
        views.txtVelocidad?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        views.txtKmh?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        nightModeController.setMode(
            profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        )
        host.window.ocultarBarrasSistema()
        nightModeController.apply()
    }

    internal fun initViews() {
        cruisePanel = null   // solo se construye en el binding Performance (abajo)
        activeDashboard = when (val u = requireNotNull(ui)) {
            is Binding.Classic -> {
                val b = u.b
                HomeClassicDashboardController(
                    context = host,
                    lifecycleScope = host.homeScope,
                    binding = b,
                    views = views,
                    onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) }
                ).also {
                    it.bindShell()
                    views.txtVelocidad = null
                    views.txtTiempoDock = null
                    views.stubMapView = null
                    views.btnModoNoche = null
                }
            }
            is Binding.Card -> {
                val b = u.b
                HomeCardDashboardController(
                    binding = b,
                    views = views,
                    onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) },
                    onMapZoomIn = { host.mapManager?.zoomIn() },
                    onMapZoomOut = { host.mapManager?.zoomOut() },
                    onMapVolume = {
                        (host.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).adjustStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            android.media.AudioManager.ADJUST_SAME,
                            android.media.AudioManager.FLAG_SHOW_UI
                        )
                    },
                    onMapCenter = { host.mapManager?.centrarEnMiUbicacion() }
                ).also {
                    it.bindShell()
                    it.setMapSurfaceEnabled(cardMapEnabledActual)
                }
            }
            is Binding.Performance -> {
                val b = u.b
                HomePerformanceDashboardController(b, views, tripComputer,
                    renderCruiseWeather = { cruisePanel?.onWeatherUi(it) },
                    resolveConsumption = { viewModel.carManager.resolvedInstantConsumption(it).reading }).also {
                    it.bindShell()
                    it.bindTripReset()
                    cruisePanel = com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController(
                        b,
                        musicManager,
                        host.applicationContext
                    ).also { panel ->
                        panel.bind()
                        panel.setMusicStripVisibilityListener {
                            output?.onBackdropVisibilityChanged?.invoke()
                        }
                    }
                }
            }
        }
    }

    /** Presentation-only bindings intentionally wait until the dashboard is visible. */

    internal fun finishDeferredViewBindings() {
        output?.bindDeferredMedia?.invoke()
        accentViews = buildAccentViews()
        applyThemeAccents()
    }

    internal fun applyThemeAccents() {
        accentViews = buildAccentViews()
        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val colors = ThemeManager.getThemeColors(theme)
        val accentTextColor = ThemeManager.getSafeAccentTextColor(theme, colors.accent)
        ThemeManager.applyAccentColor(accentViews, colors.accent, accentTextColor, colors.accentStateList)
        output?.applyProgressColor?.invoke(colors.accent)
        output?.refreshMusicIconTheme?.invoke(theme)
    }

    internal fun buildAccentViews(): List<View> = buildList {
        add(views.btnHome)
        classicUi?.let { b -> add(b.txtClockMap); add(b.imgWeatherIcon) }
        views.navProgressBar?.let { add(it) }
        views.musicProgress?.let { add(it) }
        views.musicProgressBlock?.let { add(it) }
        views.musicProgressRing?.let { add(it) }
        views.txtTiempoDock?.let { add(it) }

        val theme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (theme != "Sport Red") {
            views.txtVelocidad?.let { add(it) }
            views.txtKmh?.let { add(it) }
        } else {
            views.txtVelocidad?.setTextColor(android.graphics.Color.WHITE)
            views.txtKmh?.setTextColor(android.graphics.Color.WHITE)
        }
    }

    internal fun aplicarWowModeEfectos() {
        val neon = prefsCache.neonGlowOn
        val thermal = prefsCache.thermalGlowOn
        val metal = prefsCache.metalGlowOn

        views.tachoViewCard?.isNeonGlowEnabled = neon
        views.radioWaveView?.setThermalGlow(thermal)

        perfDashboard?.setMetalGlow(metal)
    }

    internal fun aplicarEstadoMarchaAtras(reverseActive: Boolean) {
        if (activity == null || detached || destructionPrepared) return
        output?.updateMiniEqualizer?.invoke()
        output?.updateVinylMotion?.invoke()
        output?.reevaluateBackdrop?.invoke()
        if (reverseActive) {
            cancelDecorativeTransitions()
            phoneCardController.onMotionPolicyChanged()
            views.animatedBackground?.pausarAnimador()
            views.musicAnimatedBackground
                ?.takeIf { it !== views.animatedBackground }
                ?.pausarAnimador()
            output?.hideWave?.invoke()
            host.mapManager?.pausar()
        } else {
            themeMotionController.applyMotionPreference()
            if (isStartupMotionAllowed()) {
                output?.manageWave?.invoke()
            }
            if (host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                host.mapManager?.reanudar()
            }
        }
    }

    internal fun renderTelemetryState(state: TelemetryUiState) {
        if (activity == null || detached || destructionPrepared) return
        output?.onDrivingStateChanged?.invoke()
        perfDashboard?.onStatus(state.status)
        performanceSafetyController.onRange(state.rangeKm)

        if (state.requiresWeatherFallback) {
            viewModel.weatherManager.actualizarTemperaturaCanbus(null)
        } else {
            viewModel.weatherManager.actualizarTemperaturaCanbus(
                state.ambientTemp.takeIf(HomeTelemetryFormatter::isKnownTelemetry)
            )
        }

        if (needleSweepController.isActive) {
            cacheRealTelemetryState = state
        } else {
            actualizarRpmVisual(state)
        }

        nightModeController.onLightsChanged(
            HomeTelemetryFormatter.telemetryBooleanOrNull(state.lightsMask)
        )
        actualizarIconosEstadoSiProcede()
        refreshDrivingMotion()
    }

    internal fun actualizarRpmVisual(state: TelemetryUiState) {
        activeDashboard?.renderTelemetry(state, SystemClock.uptimeMillis())
    }

    internal fun aplicarValoresSweep(rpm: Int, speed: Int?) {
        activeDashboard?.renderSweep(rpm, speed)
    }

    internal fun onWeatherUiStateChanged(state: WeatherUiState) {
        activeDashboard?.renderWeather(state)
    }

    internal fun publishFrameMetricsSection() {
        if (ui == null) return
        val homeSection = when (requireNotNull(ui)) {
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

    internal val decorativeMotionGate = com.ruben.launcherruby.ui.home.telemetry.HomeDrivingMotionGate()

    internal fun refreshDrivingMotion() {
        output?.onDrivingSpeedChanged?.invoke()
        val allowed = isTransitionMotionAllowed()
        if (decorativeMotionGate.shouldCancel(allowed)) cancelDecorativeTransitions()
    }

    internal fun isTransitionMotionAllowed(): Boolean = !detached && activity != null && (output?.hostResumed?.invoke() == true) &&
        HomeTransitionMotionPolicy.allowsTransition(
            startupMotionAllowed = isStartupMotionAllowed(),
            transitionsEnabled = prefsCache.motion.transitions,
            thermalHot = (output?.thermalLevel?.invoke() ?: ThermalLevel.NORMAL) == ThermalLevel.HOT,
            suppressedBySpeed = (output?.motionSuppressedBySpeed?.invoke() == true),
            reverseActive = com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
        )

    internal fun cancelDecorativeTransitions() {
        decorativeMotionGate.forceCancel()
        output?.stopMusicText?.invoke()
        activeDashboard?.root?.let {
            HomeGraphicsQualityStyler.cancelEntryFeedback(it, dashboardActual ?: Prefs.Default.DASHBOARD_TIPO)
        }
    }

    internal fun themeMotionEnvironment() = HomeThemeMotionController.Environment(
        animatedBackgroundEnabled = prefsCache.animatedBgMode != Prefs.BG_MODE_OFF,
        canvasIntensity = prefsCache.musicCanvasIntensity,
        musicCanvasActive = (output?.musicCanvasActive?.invoke() == true),
        startupMotionAllowed = isStartupMotionAllowed(),
        ambientMotionEnabled = prefsCache.motion.ambient,
        musicPlaying = musicManager.estaReproduciendo(),
        mapMotionEnabled = prefsCache.motion.map,
        thermalHot = (output?.thermalLevel?.invoke() ?: ThermalLevel.NORMAL) == ThermalLevel.HOT,
        suppressedBySpeed = (output?.motionSuppressedBySpeed?.invoke() == true),
        reverseActive = JancarMcuEventMonitor.state.value.reverseActive
    ).also {
        DiagnosticGraphicsContext.home.motion(host.diagnosticHomeToken, it.musicCanvasActive,
            it.musicPlaying, it.startupMotionAllowed, it.suppressedBySpeed)
    }

    internal fun colorAcentoActual(): Int {
        val themeName = prefsCache.uiTheme
        return ThemeManager.getThemeColors(themeName).accent
    }

    internal fun onGpsSpeedChanged(speedKmh: Int?) {
        if (activity == null || detached || destructionPrepared) return
        activeDashboard?.onGpsSpeed(speedKmh)
        refreshDrivingMotion()
    }

    internal fun onGpsLocationChanged(location: android.location.Location) {
        if (activity == null || detached || destructionPrepared) return
        output?.onDrivingStateChanged?.invoke()
        if (location.hasBearing()) classicDashboard?.renderBearing(location.bearing)
    }

    internal fun onGnssSignalChanged(signal: com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot) {
        if (activity == null || detached || destructionPrepared) return
        classicDashboard?.onGnssSignal(signal)
    }

    internal fun actualizarIconosEstadoSiProcede() {
        output?.updateStatusIcons?.invoke()
    }

    internal fun actualizarRelojYCalendario() {
        val clock = clockFormatter.snapshot(prefsCache.formatoHora)

        if (clock.time != cacheUltimoReloj) {
            views.txtClock?.text = clock.time
            cacheUltimoReloj = clock.time
            perfDashboard?.renderDate("${clock.dayName}, ${clock.dayNumber} ${clock.month}")
        }
    }

    internal fun View.setBounceClickListener(action: (View) -> Unit) {
        setOnClickListener { v ->
            if (!prefsCache.motion.touch) {
                action(v)
                return@setOnClickListener
            }
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withLayer().withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).withLayer().start()
            }.start()
            action(v)
        }
    }

    internal fun sincronizarLedsFisicos(c: Int?) {
        val f = if (prefsCache.ledMode == "static") prefsCache.ledStaticColor else (c ?: Color.RED)
        ThemeManager.updatePhysicalButtonsColor(host.applicationContext, f)
    }

    fun detach() {
        if (detached) return
        detached = true
        try {
            output?.onDetach?.invoke()
        } finally {
            try {
                com.ruben.launcherruby.features.maps.BestEffortCleanupRunner.run(
                    { needleSweepControllerRef?.cancel() },
                    { phoneCardControllerRef?.onDestroy() },
                    { themeMotionControllerRef?.onDestroy() },
                    { activeDashboard?.destroy() },
                    { performanceSafetyControllerRef?.clear() },
                    { nightModeControllerRef?.clear() },
                    { cruisePanel?.setMusicStripVisibilityListener(null) },
                    { activeRoot()?.let(::clearPresentationTree) },
                    { viewRefs?.clearDashboardViews() }
                )?.let { throw it }
            } finally {
                activeDashboard = null
                cruisePanel = null
                accentViews = emptyList()
                ui = null
                clockFormatterRef = null
                performanceSafetyControllerRef = null
                nightModeControllerRef = null
                phoneCardControllerRef = null
                needleSweepControllerRef = null
                themeMotionControllerRef = null
                shellPresentationControllerRef = null
                viewRefs = null
                activity = null
                output = null
            }
        }
    }

}

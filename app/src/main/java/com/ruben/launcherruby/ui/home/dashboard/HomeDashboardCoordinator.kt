package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import com.ruben.launcherruby.core.prefs.dashboardStyle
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
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.maps.FreeformMapWindowLauncher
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
import com.ruben.launcherruby.features.maps.location.movingGpsBearing
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.*

import com.ruben.launcherruby.ui.activities.HomeActivity

/** Owns Classic, Card and Performance presentation and their visual lifecycle. */
internal class HomeDashboardCoordinator(private val uptimeMillis: () -> Long = SystemClock::uptimeMillis) {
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
        val onMusicVisibilityChanged: () -> Unit = {},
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
    internal val freeformController = HomeFreeformController()
    internal val hasFreeformTapExclusion: Boolean get() = freeformController.hasTapExclusion

    internal var activity: HomeActivity? = null

    internal var detached = false

    internal var viewRefs: HomeViews? = null

    internal val host get() = checkNotNull(activity)

    internal val views get() = checkNotNull(viewRefs)

    internal val prefs get() = host.prefs

    internal val profilePrefs get() = host.profilePrefs

    internal val prefsCache get() = host.prefsCache

    internal val viewModel get() = host.viewModel

    val isAttached: Boolean get() = activity != null

    fun attach(activity: HomeActivity, output: Output = Output()) {
        check(!detached && (this.activity == null || this.activity === activity))
        this.activity = activity
        this.output = output
        viewRefs = activity.views
    }

    internal fun inflate() {
        val tipo = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        cardMapEnabledActual = profilePrefs.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED)
        cardFreeformEnabledActual = profilePrefs.getBoolean(
            Prefs.Key.CARD_FREEFORM_MAP_ENABLED,
            Prefs.Default.CARD_FREEFORM_MAP_ENABLED
        )
        freeformSupportedActual = FreeformMapWindowLauncher.isFreeformSupported(host)
        nightModeController.setMode(profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE))
        activeDashboard = when (tipo) {
            "card" -> HomeCardDashboardController(
                binding = ActivityHomeCardBinding.inflate(host.layoutInflater), views = views,
                onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) },
                onMapZoomIn = { host.mapManager?.zoomIn() },
                onMapZoomOut = { host.mapManager?.zoomOut() },
                onMapVolume = {
                    (host.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).adjustStreamVolume(
                        android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.ADJUST_SAME,
                        android.media.AudioManager.FLAG_SHOW_UI)
                },
                onMapCenter = { host.mapManager?.centrarEnMiUbicacion() })
            "performance" -> HomePerformanceDashboardController(
                ActivityHomePerformanceBinding.inflate(host.layoutInflater), views, tripComputer,
                renderCruiseWeather = { cruisePanel?.onWeatherUi(it) })
            else -> HomeClassicDashboardController(host, host.homeScope,
                ActivityHomeBinding.inflate(host.layoutInflater), views,
                onWeatherRefresh = { viewModel.weatherManager.pedirConPrefs(true) })
        }
        host.setContentView(root)
    }

    internal val root: View get() = requireNotNull(activeRoot())
    internal val cardDashboardForMap get() = cardDashboard
    internal fun activeRoot(): View? = activeDashboard?.root

    internal fun clearPresentationTree(view: View) {
        if (view !is android.widget.AdapterView<*>) {
            view.setOnClickListener(null)
            view.setOnLongClickListener(null)
        }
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

    internal var destructionPrepared = false
        private set

    internal var graphicsQualityAtLastResume: String? = null

    internal var hasResumedGraphicsPresentation = false

    internal var artworkDominantColor: Int? = null

    internal var artworkVibrantColor: Int? = null

    internal var artworkMusicModeAccentColor: Int? = null

    internal var lastArtworkAccentTheme: String? = null

    internal var lastArtworkAccentProfile: String? = null

    internal var graphicsPresentationInProgress = false

    internal val classicDashboard get() = activeDashboard as? HomeClassicDashboardController

    internal var activeDashboard: HomeDashboardPresentation? = null
        private set

    internal var clockFormatterRef: HomeClockFormatter? = null

    internal val clockFormatter: HomeClockFormatter
        get() = clockFormatterRef ?: run { HomeClockFormatter()
        }.also { clockFormatterRef = it }

    internal val musicManager: MusicManager get() = viewModel.musicManager

    internal var startupPresentationOwner = HomeStartupPresentationOwner.SHELL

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
                    performanceBinding = { perfDashboard?.binding },
                    views = views,
                    cardDashboard = { cardDashboard },
                    cruisePanel = { cruisePanel }
                )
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
                applyMapNight = { night -> host.mapManager?.setModoNoche(night) },
                applyModeAlpha = { alpha -> views.btnModoNoche?.alpha = alpha }
            )

        }.also { nightModeControllerRef = it }

    internal var phoneCardControllerRef: HomePhoneCardController? = null

    internal val phoneCardController: HomePhoneCardController
        get() = phoneCardControllerRef ?: run {
            HomePhoneCardController(
                phoneWidgetProvider = { views.phoneWidget },
                musicWidgetProvider = { views.musicWidget?.let { views.musicBackdropHost ?: it } },
                animatedBgProvider = { views.phoneAnimatedBackground },
                statusProvider = { views.txtPhoneStatus },
                primaryProvider = { views.txtPhonePrimary },
                secondaryProvider = { views.txtPhoneSecondary },
                themeNameProvider = { prefsCache.uiTheme },
                motionAmbientProvider = {
                    isStartupMotionAllowed() &&
                        prefsCache.motion.ambient &&
                        JancarMcuEventMonitor.state.value.let { !it.reverseActive && it.powerAwake }
                },
                thermalLevelProvider = { output?.thermalLevel?.invoke() ?: host.telemetryCoordinator.thermalBudget.level },
                motionSuppressedBySpeedProvider = {
                    (output?.motionSuppressedBySpeed?.invoke() == true)
                },
                onVisibilityChanged = {
                    classicDashboard?.binding?.let { b ->
                        val showCard = b.classicMusicPresentation.visibility == View.VISIBLE ||
                            views.phoneWidget?.visibility == View.VISIBLE
                        b.classicMusicCard.visibility = if (showCard) View.VISIBLE else View.GONE
                    }
                    publishFrameMetricsSection()
                },
                isHostAlive = { !detached && activity != null && !host.isFinishing && !host.isDestroyed },
                showMusicWidget = { prefsCache.showMusicWidget },
                onMusicVisibilityChanged = { output?.onMusicVisibilityChanged?.invoke() }
            )

        }.also { phoneCardControllerRef = it }

    internal val dashboardActual: String? get() = activeDashboard?.dashboardType

    internal var cardMapEnabledActual = Prefs.Default.CARD_MAP_ENABLED

    internal var cardFreeformEnabledActual = Prefs.Default.CARD_FREEFORM_MAP_ENABLED

    internal var freeformSupportedActual = false

    private val cardMapMode: HomeMapSurfacePolicy.CardMapMode
        get() = HomeMapSurfacePolicy.cardMapMode(
            dashboardActual, cardMapEnabledActual, cardFreeformEnabledActual, freeformSupportedActual
        )

    internal val isCardFreeformActive: Boolean
        get() = cardMapMode == HomeMapSurfacePolicy.CardMapMode.FREEFORM


    internal var needleSweepControllerRef: HomeNeedleSweepController? = null
    private val needleSweepReading = NeedleSweepReading(0, 0)

    internal val needleSweepController: HomeNeedleSweepController
        get() = needleSweepControllerRef ?: run {
            HomeNeedleSweepController(
                applyValues = ::aplicarValoresSweep,
                currentReading = {
                    val state = viewModel.telemetryUiState.value
                    needleSweepReading.apply {
                        rpm = perfDashboard?.currentMergedRpm() ?: state.rpm
                        speed = state.speed ?: 0
                    }
                },
                isHostDestroyed = { destructionPrepared || activity?.let { it.isDestroyed || it.isFinishing } != false },
                onCompleted = {
                    perfDashboard?.setSweepActive(false)
                    activeDashboard?.invalidateTelemetryCache()
                    actualizarRpmVisual(viewModel.telemetryUiState.value)
                },
                canAnimate = ::canRunNeedleSweep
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
                    mapDecorativeMotionAction = { host.mapManager?.setAnimacionesDecorativas(it) },
                    refreshMusicIconTheme = { theme -> output?.refreshMusicIconTheme?.invoke(theme) }
                ),
                environment = ::themeMotionEnvironment,
                animatedBackgroundEnabled = {
                    prefsCache.animatedBgMode != Prefs.BG_MODE_OFF
                },
                isHostAlive = { !detached && activity != null && !host.isFinishing && !host.isDestroyed }
            )

        }.also { themeMotionControllerRef = it }

    internal var accentViews: List<View> = emptyList()

    internal fun isStartupMotionAllowed(): Boolean =
        !detached && !destructionPrepared && startupPresentationOwner == HomeStartupPresentationOwner.DECORATIVE

    internal fun applyShellPresentation() {
        prefsCache.refresh()
        accentViews = buildAccentViews()
        themeMotionController.applyTheme(
            theme = prefsCache.uiTheme,
            applyMotion = false,
            reason = HomeThemeApplyReason.COLD_SHELL
        )
        applyStaticProfileState()
    }

    internal fun applyGraphicsQualityPresentation(allowEntryFeedback: Boolean) {
        if ((activeDashboard == null) || graphicsPresentationInProgress) return
        graphicsPresentationInProgress = true
        try {
            applyGraphicsQualityPresentationNow(allowEntryFeedback)
        } finally {
            graphicsPresentationInProgress = false
        }
    }

    internal fun applyGraphicsQualityPresentationNow(allowEntryFeedback: Boolean) {
        if (activeDashboard == null) return
        val dynamicMapZoom = profilePrefs.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, Prefs.Default.MAP_DYNAMIC_ZOOM)
        host.mapManager?.setZoomDinamico(dynamicMapZoom)
        val root = activeDashboard?.root ?: return
        val dashboard = dashboardActual ?: Prefs.Default.DASHBOARD_TIPO
        val normalizedQuality = profilePrefs.dashboardStyle(dashboard)
        val classicMinimal = dashboard == "classic" && normalizedQuality == "minimal"
        val hasObd = ObdDashboardTelemetry.hasConfiguredAdapter(prefs)
        val wasMinimal = classicDashboard?.isMinimal == true
        classicDashboard?.setMinimal(classicMinimal, showObd = hasObd)
        if (wasMinimal != classicMinimal) applyThemeAccents()
        val artworkAccentAllowed = normalizedQuality == "enhanced" &&
            prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC &&
            prefsCache.globalDynamicBackground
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
        val resolvedAccents = if (normalizedQuality == "enhanced") {
            HomeArtworkAccentPolicy.resolveBundle(
                dominantColor = artworkColor,
                vibrantColor = artworkVibrant,
                themeAccent = themeColors.accent
            )
        } else {
            HomeArtworkAccentPolicy.ResolvedAccents(
                surface = themeColors.accent,
                decorativeText = themeColors.accent,
                homeButton = themeColors.accent
            )
        }
        val surfaceAccent = resolvedAccents.surface
        val weatherSurfaceAccent = surfaceAccent.takeIf { artworkColor != null }
        artworkMusicModeAccentColor = if (artworkColor != null) {
            resolvedAccents.decorativeText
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
                isTransitionMotionAllowed(),
            primaryColor = themeColors.primary,
            secondaryColor = themeColors.secondary,
            resolvedAccents = resolvedAccents
        )
        aplicarWowModeEfectos()
        cardDashboard?.updateWeatherSurfaceAccent(weatherSurfaceAccent)
        val lightMinimalSurface = normalizedQuality == "minimal" && ThemeManager.isLightColor(themeColors.primary)
        val isDynamicArtworkAccent = artworkColor != null
        perfDashboard?.setLightSurface(lightMinimalSurface)
        classicDashboard?.setMinimalSurfaceTone(
            classicMinimal && ThemeManager.isLightColor(themeColors.primary)
        )
        classicDashboard?.applyThemeColors(
            primary = if (isDynamicArtworkAccent) {
                androidx.core.graphics.ColorUtils.blendARGB(android.graphics.Color.BLACK, surfaceAccent, 0.04f)
            } else {
                themeColors.primary
            },
            secondary = if (isDynamicArtworkAccent) {
                androidx.core.graphics.ColorUtils.blendARGB(android.graphics.Color.BLACK, surfaceAccent, 0.02f)
            } else {
                themeColors.secondary
            },
            accent = surfaceAccent
        )
        output?.renderMusicModes?.invoke()
        DiagnosticGraphicsContext.home.apply(host.diagnosticHomeToken, linkedMapOf(
            "profile" to profilePrefs.activeProfile,
            "dashboard" to DiagnosticGraphicsContext.home.current.dashboard,
            "cardMapEnabled" to cardMapEnabledActual.toString(),
            "cardFreeformMap" to cardFreeformEnabledActual.toString(),
            "freeformSupported" to freeformSupportedActual.toString(),
            "cardMapMode" to cardMapMode.wireValue,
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
        if (activeDashboard != null) applyGraphicsQualityPresentation(allowEntryFeedback = false)
    }

    internal fun artworkAccentViews(): List<View> = accentViews.filter { view ->
        view !== views.btnHome &&
            (classicDashboard?.isMinimal != true || view !== classicDashboard?.binding?.txtClockMap) &&
            view !== views.navProgressBar &&
            view !== views.musicProgress &&
            view !== views.musicProgressBlock &&
            view !== views.musicProgressRing &&
            (perfDashboard == null ||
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

    internal fun applyFunctionalHomeState() {
        output?.onTelemetryPreferencesChanged?.invoke()
        applyStaticProfileState()
        refreshDrivingMotion()
    }

    internal fun applyStaticProfileState() {
        phoneCardController.refreshVisibility()
        val isClassic = classicDashboard != null
        val safetyActive = (prefsCache.performanceTachoWidget == "safety") || isClassic
        performanceSafetyController.applyMode(
            safety = safetyActive,
            showSpeed = prefsCache.velocimetroVisible
        )
        host.telemetryCoordinator.applyRadarPreference()
        val showSpeed = prefsCache.velocimetroVisible && !isCardFreeformActive &&
            !(perfDashboard != null && performanceSafetyController.isActive)
        activeDashboard?.setSpeedUnit(prefsCache.velocidadEsKm)
        classicDashboard?.setSpeedVisible(showSpeed)
        views.txtVelocidad?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        views.txtKmh?.visibility = if (showSpeed && classicDashboard?.isMinimal != true) View.VISIBLE else View.GONE
        host.mapManager?.setPreferenciaEstilo(
            profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE)
        )
        nightModeController.setMode(
            profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        )
        host.window.ocultarBarrasSistema()
        nightModeController.apply()
        refreshCardMapSurfaceState()
    }

    internal fun initViews() {
        requireNotNull(activeDashboard).bindShell()
        views.activeSafeRouteView?.let { route ->
            route.setThermalLevel(LauncherEventBus.health.value.thermalLevel)
            route.setMotionActive(output?.hostResumed?.invoke() == true)
        }
        refreshCardMapSurfaceState()
        perfDashboard?.let { performance ->
            performance.bindTripReset()
            cruisePanel = HomeCruisePanelController(performance.binding, musicManager).also { panel ->
                panel.bind()
                panel.setMusicStripVisibilityListener { output?.onBackdropVisibilityChanged?.invoke() }
            }
        }
    }

    private fun refreshCardMapSurfaceState() {
        val card = cardDashboard ?: return
        val hadFreeform = isCardFreeformActive || hasFreeformTapExclusion
        cardFreeformEnabledActual = profilePrefs.getBoolean(
            Prefs.Key.CARD_FREEFORM_MAP_ENABLED,
            Prefs.Default.CARD_FREEFORM_MAP_ENABLED
        )
        freeformSupportedActual = FreeformMapWindowLauncher.isFreeformSupported(host)
        val freeformEnabled = isCardFreeformActive
        val preferredNav = profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
        card.setWazeFuelPanel(HomeFreeformController.isWazeFreeformActive(host, freeformEnabled, preferredNav))
        host.periodicTasksControllerRef?.startDashboard(com.ruben.launcherruby.ui.home.HomePeriodicTasksController.Dashboard.CARD)
        card.setOnRecordingClick(if (freeformEnabled) {
            { host.dock.mostrarRegistrosDesdeHome() }
        } else null)
        if (freeformEnabled && !hadFreeform) freeformController.markNeedsRestore()
        else if (!freeformEnabled) freeformController.dismissInPlace(host, hadFreeform)
        card.setMapSurfaceEnabled(
            enabled = cardMapEnabledActual,
            freeformEnabled = freeformEnabled,
            onLaunchFreeform = if (freeformEnabled) {
                { launchCardFreeformMap(card) }
            } else null
        )
        publishFrameMetricsSection()
    }

    internal fun launchCardFreeformMap(): Boolean = cardDashboard?.let(::launchCardFreeformMap) == true

    private fun launchCardFreeformMap(card: HomeCardDashboardController): Boolean =
        freeformController.launch(
            host = host,
            card = card,
            isFreeformActive = isCardFreeformActive,
            isCurrentCard = card === cardDashboard,
            preferredNav = profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
        )

    internal fun clearFreeformTapExclusion() = freeformController.clearTapExclusion()

    internal fun restoreCardFreeformMap(canRestoreAutomatically: () -> Boolean) {
        val host = activity ?: return
        freeformController.requestRestore(
            host = host,
            card = cardDashboard,
            isFreeformActive = { isCardFreeformActive },
            isCurrentCard = { it === cardDashboard },
            preferredNavProvider = { profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV) },
            canRestoreAutomatically = canRestoreAutomatically
        )
    }

    /** Presentation-only bindings intentionally wait until the dashboard is visible. */

    internal fun finishDeferredViewBindings() {
        classicDashboard?.bindPhoneWidget()
        output?.bindDeferredMedia?.invoke()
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
        classicDashboard?.let { c ->
            if (!c.isMinimal) add(c.binding.txtClockMap)
        }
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
        val style = profilePrefs.dashboardStyle(dashboardActual ?: Prefs.Default.DASHBOARD_TIPO)
        val cardMinimal = dashboardActual == "card" && style == "minimal"
        val performanceMinimal = dashboardActual == "performance" && style == "minimal"
        val neon = prefsCache.neonGlowOn && !cardMinimal && !performanceMinimal
        val thermal = prefsCache.thermalGlowOn
        val metal = prefsCache.metalGlowOn && !performanceMinimal

        views.tachoViewCard?.isNeonGlowEnabled = neon
        classicDashboard?.binding?.classicObdTacho?.isNeonGlowEnabled = neon
        views.radioWaveView?.setThermalGlow(thermal)

        perfDashboard?.applyVisualEffects(neon = neon, metal = metal)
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
            host.mapPresentationController.pauseTransientWork()
            host.mapManager?.pausar()
        } else {
            themeMotionController.applyMotionPreference()
            if (isStartupMotionAllowed()) {
                output?.manageWave?.invoke()
            }
            if (
                JancarMcuEventMonitor.state.value.powerAwake &&
                output?.hostResumed?.invoke() == true &&
                host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            ) {
                host.mapPresentationController.resumePresentation()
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

        actualizarRpmVisual(state)

        actualizarIconosEstadoSiProcede()
        refreshDrivingMotion()
    }

    internal fun actualizarRpmVisual(state: TelemetryUiState) {
        activeDashboard?.renderTelemetry(state, uptimeMillis())
    }

    internal fun aplicarValoresSweep(rpm: Int, speed: Int?) {
        if (needleSweepControllerRef?.isActive == true) {
            perfDashboard?.setSweepActive(true)
        }
        activeDashboard?.renderSweep(rpm, speed)
    }

    internal fun onWeatherUiStateChanged(state: WeatherUiState) {
        activeDashboard?.renderWeather(state)
    }

    internal fun publishFrameMetricsSection() {
        val homeSection = activeDashboard?.frameSection ?: return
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
        cancelNeedleSweepIfRestricted()
        val allowed = isTransitionMotionAllowed()
        if (decorativeMotionGate.shouldCancel(allowed)) cancelDecorativeTransitions()
    }

    private fun canRunNeedleSweep(): Boolean {
        if (!isTransitionMotionAllowed() || performanceSafetyController.isActive) return false
        val gps = host.telemetryCoordinator.speedSnapshot
        val gpsSpeed = gps.speedKmh.takeIf {
            gps.lastFixAtMs > 0L && SystemClock.elapsedRealtime() - gps.lastFixAtMs in 0 until 5_000L
        }
        val vehicleSpeed = viewModel.carManager.state.value.speedKmh
        val speed = maxOf(vehicleSpeed ?: -1, gpsSpeed ?: -1)
        return HomeNeedleSweepController.allowsSweep(
            speedKmh = speed,
            reverseActive = JancarMcuEventMonitor.state.value.reverseActive,
            thermalLevel = output?.thermalLevel?.invoke() ?: ThermalLevel.NORMAL,
            motionAllowed = prefsCache.motion.transitions
        )
    }

    internal fun cancelNeedleSweepIfRestricted() {
        if (needleSweepControllerRef?.isActive == true && !canRunNeedleSweep()) {
            needleSweepControllerRef?.cancelAndRestore()
        }
    }

    internal fun isTransitionMotionAllowed(): Boolean = !detached && activity != null && (output?.hostResumed?.invoke() == true) &&
        JancarMcuEventMonitor.state.value.powerAwake &&
        HomeTransitionMotionPolicy.allowsTransition(
            startupMotionAllowed = isStartupMotionAllowed(),
            transitionsEnabled = prefsCache.motion.transitions,
            thermalHot = (output?.thermalLevel?.invoke() ?: ThermalLevel.NORMAL) == ThermalLevel.HOT,
            suppressedBySpeed = (output?.motionSuppressedBySpeed?.invoke() == true),
            reverseActive = com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
        )

    internal fun cancelDecorativeTransitions() {
        needleSweepControllerRef?.cancelAndRestore()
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
        reverseActive = JancarMcuEventMonitor.state.value.reverseActive,
        powerAwake = JancarMcuEventMonitor.state.value.powerAwake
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
        classicDashboard?.renderBearing(location.movingGpsBearing())
    }

    internal fun onGpsStatusChanged(status: com.ruben.launcherruby.ui.home.map.HomeGpsStatus) {
        if (activity == null || detached || destructionPrepared) return
        classicDashboard?.onGpsStatus(status)
    }

    internal fun onGnssSignalChanged(signal: com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot) {
        if (activity == null || detached || destructionPrepared) return
        classicDashboard?.onGnssSignal(signal)
    }

    internal fun actualizarIconosEstadoSiProcede() {
        output?.updateStatusIcons?.invoke()
    }

    internal fun actualizarRelojYCalendario() {
        if (ThemeManager.syncAutomaticTheme(profilePrefs)) {
            prefsCache.refresh()
            themeMotionController.applyTheme(prefsCache.uiTheme)
            applyThemeAccents()
            applyGraphicsQualityPresentation(allowEntryFeedback = false)
        }
        val clock = clockFormatter.snapshot(prefsCache.formatoHora)

        if (clock.time != cacheUltimoReloj) {
            views.txtClock?.text = clock.time
            cacheUltimoReloj = clock.time
            perfDashboard?.renderDate("${clock.dayName}, ${clock.dayNumber} ${clock.month}")
        }
    }

    internal fun sincronizarLedsFisicos(c: Int?) {
        val f = if (prefsCache.ledMode == "static") prefsCache.ledStaticColor else (c ?: Color.RED)
        ThemeManager.updatePhysicalButtonsColor(host.applicationContext, f)
    }

    internal fun prepareDestroy() {
        if (destructionPrepared) return
        destructionPrepared = true
        com.ruben.launcherruby.features.maps.BestEffortCleanupRunner.run(
            { freeformController.cancelPendingRestore() },
            { clearFreeformTapExclusion() },
            { phoneCardControllerRef?.onDestroy() },
            { themeMotionControllerRef?.onDestroy() },
            { needleSweepControllerRef?.cancel() },
            { performanceSafetyControllerRef?.clear() },
            { nightModeControllerRef?.clear() },
            { viewRefs?.activeSafeRouteView?.setMotionActive(false) },
            { activeDashboard?.destroy() },
            { cruisePanel?.setMusicStripVisibilityListener(null) },
            { cruisePanel?.unbind() }
        )?.let { throw it }
    }

    internal fun clearPresentation() {
        check(!detached && activity != null)
        try {
            com.ruben.launcherruby.features.maps.BestEffortCleanupRunner.run(
                { prepareDestroy() },
                { activeRoot()?.let(::clearPresentationTree) },
                { viewRefs?.clearDashboardViews() }
            )?.let { throw it }
        } finally {
            clearPresentationReferences()
            destructionPrepared = false
        }
    }

    private fun clearPresentationReferences() {
        activeDashboard = null
        cruisePanel = null
        accentViews = emptyList()
        clockFormatterRef = null
        cacheUltimoReloj = null
        performanceSafetyControllerRef = null
        nightModeControllerRef = null
        phoneCardControllerRef = null
        needleSweepControllerRef = null
        themeMotionControllerRef = null
        graphicsQualityAtLastResume = null
        hasResumedGraphicsPresentation = false
        artworkDominantColor = null
        artworkVibrantColor = null
        artworkMusicModeAccentColor = null
        lastArtworkAccentTheme = null
        lastArtworkAccentProfile = null
    }

    fun detach() {
        if (detached) return
        detached = true
        try {
            com.ruben.launcherruby.features.maps.BestEffortCleanupRunner.run(
                { prepareDestroy() },
                { output?.onDetach?.invoke() },
                { activeRoot()?.let(::clearPresentationTree) },
                { viewRefs?.clearDashboardViews() }
            )?.let { throw it }
        } finally {
            clearPresentationReferences()
            viewRefs = null
            activity = null
            output = null
        }
    }

}

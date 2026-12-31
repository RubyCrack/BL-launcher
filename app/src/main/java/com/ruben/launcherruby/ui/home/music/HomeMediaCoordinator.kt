package com.ruben.launcherruby.ui.home.music

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.AnimatorScaleMonitor
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.MusicUiState
import com.ruben.launcherruby.ui.views.MiniEqualizerView
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Owns Home's media presentation; playback and its lifetime remain with HomeViewModel. */
internal class HomeMediaCoordinator {
    class Output(
        val dashboardType: () -> String? = { null },
        val applyTheme: (String) -> Unit = {},
        val applyCanvasMode: () -> Unit = {},
        val syncLeds: (Int?) -> Unit = {},
        val accentColor: () -> Int = { android.graphics.Color.WHITE },
        val onArtworkThemeColorsChanged: (Int?, Int?) -> Unit = { _, _ -> },
        val startupMotionAllowed: () -> Boolean = { false },
        val transitionMotionAllowed: () -> Boolean = { false },
        val updateCruiseMusicState: (MusicManager.MusicState) -> Unit = {},
        val updateCruiseMusicUi: (MusicUiState) -> Unit = {},
        val clearCruiseListener: () -> Unit = {},
        val updateAnimatedBackground: () -> Unit = {},
        val classicPresentation: () -> Boolean = { false },
        val artworkAccent: () -> Int? = { null },
        val thermalLevel: () -> ThermalLevel = { ThermalLevel.NORMAL },
        val motionSuppressedBySpeed: () -> Boolean = { false },
        val restoreGlobalBackground: (String) -> Unit = applyTheme
    )

    private var output: Output? = null
    private var activity: HomeActivity? = null
    private var viewRefs: HomeViews? = null
    private var detached = false
    private val host get() = checkNotNull(activity)
    private val views get() = checkNotNull(viewRefs)
    private val lifecycleScope get() = host.lifecycleScope
    private val prefs get() = host.prefs
    private val profilePrefs get() = host.profilePrefs
    private val prefsCache get() = host.prefsCache
    private val applicationContext get() = host.applicationContext
    private val resources get() = host.resources
    private val musicManager get() = host.viewModel.musicManager
    var hostResumed = false
        private set
    var visibleFreeformMusic = false
        private set
    private var musicObserver: Job? = null
    private var artworkObserver: Job? = null
    private var callbackManager: MusicManager? = null
    private var autoResumeCallback: ((String) -> Unit)? = null
    private var appOpeningCallback: ((String) -> Unit)? = null
    private data class PendingControlsLayout(val view: View, val token: Long, val callback: Runnable)
    private var pendingControlsLayout: PendingControlsLayout? = null
    private val musicControlsLogGate = ChangedOrHeartbeatGate(MUSIC_DIAGNOSTIC_HEARTBEAT_MS)
    private val musicLayoutLogGate = ChangedOrHeartbeatGate(MUSIC_DIAGNOSTIC_HEARTBEAT_MS)
    private var musicAppSelectorControllerRef: HomeMusicAppSelectorController? = null
    private var musicUiControllerRef: HomeMusicUiController? = null
    private var musicTextControllerRef: HomeMusicTextController? = null
    private var musicProgressControllerRef: HomeMusicProgressController? = null
    private var musicModeControlsControllerRef: HomeMusicModeControlsController? = null
    private var musicAppIconControllerRef: HomeMusicAppIconController? = null
    private var nativeRadioPresentationControllerRef: HomeNativeRadioPresentationController? = null
    private var radioWaveControllerRef: HomeRadioWaveController? = null
    private var vinylControllerRef: HomeVinylController? = null
    private var albumArtControllerRef: HomeAlbumArtController? = null
    private var musicStateCoordinatorRef: HomeMusicStateCoordinator? = null
    private var spotifyLibraryModelRef: HomeSpotifyLibraryModel? = null
    private var spotifyLibraryControllerRef: HomeSpotifyLibraryController? = null

    fun attach(activity: HomeActivity, output: Output = Output()) {
        check(!detached && (this.activity == null || this.activity === activity))
        this.activity = activity
        this.output = output
        viewRefs = activity.views
    }

    private fun isHostGone() = activity?.let { it.isDestroyed || it.isFinishing } ?: true

    fun bindManagerCallbacks() {
        val manager = musicManager
        val resume: (String) -> Unit = host.autoLaunchController::scheduleReturnAfterAutoResume
        val opening: (String) -> Unit = host.autoLaunchController::onMusicAppOpening
        callbackManager = manager
        autoResumeCallback = resume
        appOpeningCallback = opening
        manager.onAutoResumeReady = resume
        manager.onMusicAppOpening = opening
    }

    fun observeMusic(scope: CoroutineScope) {
        if (musicObserver?.isActive == true) return
        val state = musicManager.state
        musicObserver = scope.launch { state.collect { if (presentationVisible()) onMusicStateChanged(it) } }
    }

    fun observeArtwork(scope: CoroutineScope) {
        if (artworkObserver?.isActive == true) return
        val state = musicManager.artworkPublicationFlow
        artworkObserver = scope.launch {
            state.collect { publication ->
                if (!presentationVisible()) return@collect
                albumArtController.onMusicPublication(publication)
            }
        }
    }

    private fun presentationVisible() = !detached && (hostResumed || visibleFreeformMusic)

    fun setPresentationVisibility(hostResumed: Boolean, visibleFreeformMusic: Boolean) {
        val wasVisible = presentationVisible()
        this.hostResumed = hostResumed
        this.visibleFreeformMusic = visibleFreeformMusic
        if (detached) return
        val isVisible = presentationVisible()
        if (isVisible && !wasVisible) {
            musicAppIconControllerRef?.resumePresentation(musicManager.state.value.paqueteApp)
            if (musicObserver != null) {
                val state = musicManager.state.value
                val previous = musicStateCoordinatorRef?.currentState
                onMusicStateChanged(state)
                if (previous == state) syncProgressIfBound(state)
            }
            albumArtControllerRef?.onMusicPublication(musicManager.artworkPublicationFlow.value)
        } else if (!isVisible && wasVisible) {
            musicProgressControllerRef?.pausePresentation()
            musicAppIconControllerRef?.pausePresentation()
        }
    }

    fun bindViews() {
        musicUiController.bindViews(
            HomeMusicUiController.MusicViews(
                views.musicProgress,
                views.musicProgressBlock,
                views.musicProgressRing,
                views.musicProgressContainer,
                views.albumCard,
                views.txtTimeCurrent,
                views.txtTimeTotal,
                views.btnPlayPause,
                views.controlsLayout,
                views.btnPrev,
                views.btnNext,
                views.btnSelectorMusica
            ),
            output?.dashboardType?.invoke() == "card"
        )
        musicTextController.bindViews(views.txtSongName, views.txtArtistAndAlbum, views.txtNextTrack)
    }

    fun bindControls() {
        if (views.btnSpotifyPlaylists != null) {
            spotifyLibraryController.bind()
            spotifyLibraryController.onEnvironmentChanged(profilePrefs.activeProfile, musicManager.state.value.paqueteApp)
        }
        views.btnSelectorMusica?.setOnClickListener { musicAppSelectorController.showSelector(it) }
        views.btnPlayPause?.setOnClickListener { musicManager.togglePlayPause() }
        views.btnNext?.setOnClickListener { musicManager.siguiente() }; views.btnPrev?.setOnClickListener { musicManager.anterior() }
        views.btnShuffle?.setOnClickListener { musicManager.toggleShuffle() }
        views.btnRepeat?.setOnClickListener { musicManager.cicloRepeat() }
        musicProgressController.configurarSeekProgreso()
    }

    fun bindWidgetAccess() {
        // Tocar la tarjeta de radio nativa solo REANUDA si está pausada; nunca pausa una emisora en
        // marcha. El botón Play se oculta en radio nativa sin carátula, así que un toque en cualquier
        // parte de la tarjeta no debe enviar pause() a la sesión activa.
        views.musicWidget?.setOnClickListener {
            val musicState = musicManager.state.value
            val hasActiveMedia = musicState.paqueteApp.isNotBlank() ||
                musicState.playbackStatus != PlaybackStatus.IDLE
            val showAccessGuidance = !hasActiveMedia && !musicManager.tienePermisoNotificaciones()
            if (showAccessGuidance) {
                if (DrivingActionSignals.currentState() == DrivingState.MOVING) {
                    AlertUtils.show(host, "Disponible con el vehículo detenido")
                } else {
                    runCatching {
                        host.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                    }
                }
            } else {
                musicManager.resumeRadioIfPaused()
            }
        }
    }

    fun onDrivingStateChanged() { spotifyLibraryControllerRef?.onDrivingStateChanged() }
    fun pauseLibrary() { spotifyLibraryControllerRef?.onPause() }
    internal fun onArtworkUiHidden() { albumArtControllerRef?.onUiHidden() }
    internal fun trimArtworkMemoryIfInitialized(lowMemory: Boolean) {
        val controller = albumArtControllerRef ?: return
        if (lowMemory) controller.onLowMemory() else controller.onTrimMemory()
    }
    internal fun pauseArtworkIfBound() { albumArtControllerRef?.onPause() }
    internal fun resumeArtworkIfBound() {
        val controller = albumArtControllerRef ?: return
        controller.onResume()
        controller.reaplicarFondoMusicalActual()
    }
    internal fun hideRadioWaveIfBound() { radioWaveControllerRef?.ocultar() }
    internal fun pauseVinylIfBound() { vinylControllerRef?.onPause() }
    internal fun resumeVinylIfBound() { vinylControllerRef?.onResume() }
    internal fun stopProgressIfBound() { musicProgressControllerRef?.detener() }

    fun onMusicVisibilityChanged() {
        if (viewRefs?.musicWidget?.visibility == View.GONE) {
            pauseLibrary()
            musicAppSelectorControllerRef?.dismiss()
        }
        albumArtControllerRef?.onBackdropHostVisibilityChanged()
        musicTextControllerRef?.onStop()
        musicStateCoordinatorRef?.currentState?.let { musicProgressControllerRef?.actualizarProgreso(it) }
    }
    internal fun syncProgressIfBound(state: MusicManager.MusicState) { musicProgressControllerRef?.actualizarProgreso(state) }
    fun destroyLibrary() {
        val library = spotifyLibraryControllerRef
        spotifyLibraryControllerRef = null
        val model = spotifyLibraryModelRef
        spotifyLibraryModelRef = null
        try { library?.destroy() } finally { model?.close() }
    }
    fun dismissSelector() {
        val selector = musicAppSelectorControllerRef
        musicAppSelectorControllerRef = null
        selector?.destroy()
    }
    fun refreshIconTheme(theme: String) {
        if (viewRefs != null) {
            musicAppIconController.refreshTheme(theme)
        } else {
            musicAppIconControllerRef?.refreshTheme(theme)
        }
    }

    val musicAppSelectorController: HomeMusicAppSelectorController
        get() = musicAppSelectorControllerRef ?: HomeMusicAppSelectorController(
            host,
            lifecycleScope,
            musicManager,
            profilePrefs,
            freeformSelectorWidth = {
                if (host.dashboardCoordinator.isCardFreeformActive && host.dashboardCoordinator.hasFreeformTapExclusion) {
                    views.musicWidget?.width?.takeIf { it > 0 }
                } else null
            }
        ).also { musicAppSelectorControllerRef = it }

    val musicUiController: HomeMusicUiController
        get() = musicUiControllerRef ?: HomeMusicUiController().also { musicUiControllerRef = it }

    val musicTextController: HomeMusicTextController
        get() = musicTextControllerRef ?: HomeMusicTextController().also { musicTextControllerRef = it }

    val musicProgressController: HomeMusicProgressController
        get() = musicProgressControllerRef ?: HomeMusicProgressController(
            views = views,
            scope = lifecycleScope,
            seekTo = musicManager::seekTo,
            progressStyle = { prefsCache.musicProgressStyle },
            currentState = { musicStateCoordinator.currentState },
            lastTimestamp = { musicStateCoordinator.lastTimestampMs },
            isActivityGone = { isHostGone() || !presentationVisible() || !JancarMcuEventMonitor.state.value.powerAwake }
        ).also { musicProgressControllerRef = it }

    val musicModeControlsController: HomeMusicModeControlsController
        get() = musicModeControlsControllerRef ?: HomeMusicModeControlsController(views).also { musicModeControlsControllerRef = it }

    val musicAppIconController: HomeMusicAppIconController
        get() = musicAppIconControllerRef ?: HomeMusicAppIconController(
            scope = lifecycleScope,
            context = applicationContext,
            views = views,
            onDefaultIconRendered = {
                output?.applyTheme?.invoke(prefsCache.uiTheme)
                albumArtController.reaplicarFondoMusicalActual()
            },
            currentTheme = { profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) }
        ).also {
            if (!presentationVisible()) it.pausePresentation()
            musicAppIconControllerRef = it
        }

    val nativeRadioPresentationController: HomeNativeRadioPresentationController
        get() = nativeRadioPresentationControllerRef ?: HomeNativeRadioPresentationController(
            views = views,
            density = resources.displayMetrics.density,
            isCard = { output?.dashboardType?.invoke() == "card" }
        ).also { nativeRadioPresentationControllerRef = it }

    val radioWaveController: HomeRadioWaveController
        get() = radioWaveControllerRef ?: HomeRadioWaveController(
            views = views,
            scope = lifecycleScope,
            musicManager = musicManager,
            waveMode = { prefsCache.waveMode },
            environment = ::radioWaveEnvironment,
            hasAudioPermission = {
                ContextCompat.checkSelfPermission(host, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            },
            audioSessionId = { musicManager.getAudioSessionId() },
            requestAudioPermissionOnce = {
                if (
                    DrivingActionSignals.currentState() != DrivingState.MOVING &&
                    host.startupPermissionFollowUpGate.canRequestAudioPermission() &&
                    !prefs.getBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, false)
                ) {
                    prefs.edit { putBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, true) }
                    host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), HomeActivity.REQ_RECORD_AUDIO)
                }
            }
        ).also { radioWaveControllerRef = it }

    val vinylController: HomeVinylController
        get() = vinylControllerRef ?: HomeVinylController(
            prefsCache       = prefsCache,
            cardProvider     = { views.albumCard as? AlbumArtCardView },
            artworkProvider  = { views.imgAlbum },
            stateProvider    = { musicManager.state.value },
            isActivityDestroyed = { isHostGone() },
            motionAllowed = ::vinylMotionAllowed,
            onSpinningChanged = {
                activity?.let { DiagnosticGraphicsContext.home.setVinylSpinning(
                    it.diagnosticHomeToken, vinylControllerRef?.isSpinning == true
                ) }
                updateMiniEqualizerMotion()
            },
            onSpinFrame = { (views.btnSelectorMusica as? MiniEqualizerView)?.advanceWithVinyl() }
        ).also { vinylControllerRef = it }

    val albumArtController: HomeAlbumArtController
        get() = albumArtControllerRef ?: HomeAlbumArtController(
            context          = host,
            lifecycleScope   = lifecycleScope,
            prefsCache       = prefsCache,
            profilePrefs     = profilePrefs,
            views            = views,
            musicManager     = musicManager,
            vinylController  = vinylController,
            fmTunerActive    = { nativeRadioPresentationController.isActive },
            isActivityDestroyed = { isHostGone() },
            onApplyTheme        = { output?.applyTheme?.invoke(prefsCache.uiTheme) },
            onApplyCanvasMode   = { output?.applyCanvasMode?.invoke() },
            onApplyProgressColor = ::aplicarColorProgreso,
            onSyncLeds          = { output?.syncLeds?.invoke(it) },
            accentColor         = { output?.accentColor?.invoke() ?: android.graphics.Color.WHITE },
            onArtworkThemeColorsChanged = { dominant, vibrant -> output?.onArtworkThemeColorsChanged?.invoke(dominant, vibrant) },
            decorativeEffectsAllowed = { output?.startupMotionAllowed?.invoke() == true },
            backdropTransitionAllowed = { ValueAnimator.areAnimatorsEnabled() && output?.transitionMotionAllowed?.invoke() == true },
            onRestoreGlobalBackground = { output?.restoreGlobalBackground?.invoke(prefsCache.uiTheme) }
        ).also { albumArtControllerRef = it }

    val musicStateCoordinator: HomeMusicStateCoordinator
        get() = musicStateCoordinatorRef ?: HomeMusicStateCoordinator(
            HomeMusicStateCoordinator.Output(
                updateText = {
                    onMusicUiStateChanged(host.viewModel.musicPresentation(it))
                    musicTextController.setNextTrack(it.nextTrack)
                },
                updateControls = ::actualizarVisibilidadControles,
                updateNativeRadio = nativeRadioPresentationController::render,
                manageRadioWave = { radioWaveController.gestionar(it) },
                hideRadioWave = { radioWaveController.ocultar() },
                updateAppIcon = { musicAppIconController.render(it.paqueteApp) },
                updateProgress = { musicProgressController.actualizarProgreso(it) },
                updateAnimatedBackground = { output?.updateAnimatedBackground?.invoke() },
                updateModes = ::actualizarShuffleRepeat,
                updateVinyl = { vinylController.onMusicStateChanged(it) },
                updateCruisePanel = { output?.updateCruiseMusicState?.invoke(it) },
                recordControlsLayout = { registrarPosicionControles() }
            )
        ).also { musicStateCoordinatorRef = it }

    val spotifyLibraryModel: HomeSpotifyLibraryModel
        get() = spotifyLibraryModelRef ?: run {
            val services = com.ruben.launcherruby.features.spotify.SpotifyServices.get(applicationContext)
            HomeSpotifyLibraryModel(lifecycleScope, services.library, services.accounts)
        }.also { spotifyLibraryModelRef = it }

    val spotifyLibraryController: HomeSpotifyLibraryController
        get() = spotifyLibraryControllerRef ?: HomeSpotifyLibraryController(
            host, lifecycleScope, views, { profilePrefs.activeProfile },
            if (output?.dashboardType?.invoke() == "card") SpotifyPopupDirection.LEFT
            else SpotifyPopupDirection.BELOW,
            { spotifyLibraryModel },
            { profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) },
            openApp = { musicManager.abrirAppManualmente(it) },
            allowVisibleCard = {
                host.dashboardCoordinator.isCardFreeformActive && host.dashboardCoordinator.hasFreeformTapExclusion
            }
        ).also { spotifyLibraryControllerRef = it }
    private fun radioWaveEnvironment(): HomeRadioWaveController.Environment = HomeRadioWaveController.Environment(
        hostAvailable = !isHostGone() && com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake,
        startupMotionAllowed = output?.startupMotionAllowed?.invoke() == true,
        ambientMotionEnabled = prefsCache.motion.ambient,
        suppressedBySpeed = output?.motionSuppressedBySpeed?.invoke() == true,
        reverseActive = com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.reverseActive
    )

    private fun vinylMotionAllowed(): Boolean {
        if (!ValueAnimator.areAnimatorsEnabled() || output?.startupMotionAllowed?.invoke() != true ||
            output?.motionSuppressedBySpeed?.invoke() == true
        ) return false
        val mcu = JancarMcuEventMonitor.state.value
        return !mcu.reverseActive && mcu.powerAwake
    }

    private fun refreshAnimatorScale() {
        if (!presentationVisible() || !JancarMcuEventMonitor.state.value.powerAwake) return
        output?.updateAnimatedBackground?.invoke()
        vinylControllerRef?.onMotionPolicyChanged()
        albumArtControllerRef?.reevaluateBackdropTransition()
        updateMiniEqualizerMotion()
    }

    private val animatorScaleListener: (Boolean) -> Unit = { refreshAnimatorScale() }

    private var observingAnimatorScale = false

    fun bindMusicMotion() {
        if (views.btnSelectorMusica is MiniEqualizerView) {
            views.musicAnimatedBackground?.onAnimationChanged = ::updateMiniEqualizerMotion
        }
    }

    fun startAnimatorScaleObserver() {
        if (detached || observingAnimatorScale) return
        val host = activity ?: return
        AnimatorScaleMonitor.addListener(host, animatorScaleListener)
        observingAnimatorScale = true
    }

    fun stopAnimatorScaleObserver() {
        if (!observingAnimatorScale) return
        AnimatorScaleMonitor.removeListener(animatorScaleListener)
        observingAnimatorScale = false
    }

    fun updateMiniEqualizerMotion() {
        if (activity == null) return
        val equalizer = views.btnSelectorMusica as? MiniEqualizerView ?: return
        val vinylSpinning = vinylControllerRef?.isSpinning == true
        val mcu = JancarMcuEventMonitor.state.value
        val interval = MiniEqualizerMotionPolicy.intervalMs(
            hostResumed = (hostResumed || (visibleFreeformMusic && host.dashboardCoordinator.isCardFreeformActive &&
                host.dashboardCoordinator.hasFreeformTapExclusion)) &&
                mcu.powerAwake,
            startupMotionAllowed = output?.startupMotionAllowed?.invoke() == true,
            ambientMotionEnabled = prefsCache.motion.ambient,
            thermalLevel = output?.thermalLevel?.invoke() ?: ThermalLevel.NORMAL,
            suppressedBySpeed = output?.motionSuppressedBySpeed?.invoke() == true,
            reverseActive = mcu.reverseActive,
            sharesMusicFrames = vinylSpinning || views.musicAnimatedBackground?.isAnimating == true
        )
        equalizer.setAnimationBudget(interval.takeIf { ValueAnimator.areAnimatorsEnabled() }, followVinyl = vinylSpinning)
    }

    fun actualizarVisibilidadControles(state: MusicManager.MusicState) {
        if (detached) return
        val esRadio = state.esRadio
        val esRadioNativa = state.esRadioNativaSinCaratula
        val usaSkip = state.radioUsesSkip
        val style = prefsCache.musicProgressStyle
        // INSTRUMENTACIÓN BUG #3 (controles play/prev/next desaparecen al volver de Spotify) y BUG #2:
        // registra la decisión de visibilidad de controles + la fuente que la dicta. Si tras volver
        // de Spotify los controles quedan GONE, esperamos ver aquí esRadio=true (fuente proxy obsoleta)
        // mientras statePkg ya es Spotify. No-op sin sesión de log activa.
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val diagnostic = "esRadio=$esRadio esRadioNativa=$esRadioNativa usaSkip=$usaSkip " +
                "playing=${state.reproduciendo} statePkg=${state.paqueteApp} " +
                "[${musicManager.diagnosticoFuente()}]"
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
            state.duracion,
            state.reproduciendo,
            state.radioSeeking
        )
        if (views.musicBackdropProfile == HomeMusicBackdropProfile.CLASSIC) {
            val targetAlpha = if (esRadio) 1f else CLASSIC_MUSIC_BG_ALPHA
            views.musicAnimatedBackground?.let { bg -> if (bg.alpha != targetAlpha) bg.alpha = targetAlpha }
        }
    }

    fun onMusicStateChanged(state: MusicManager.MusicState) {
        if (detached) return
        val wasNativeRadio = nativeRadioPresentationControllerRef?.isActive ?: false
        spotifyLibraryControllerRef?.onEnvironmentChanged(profilePrefs.activeProfile, state.paqueteApp)
        val mcu = JancarMcuEventMonitor.state.value
        musicStateCoordinator.onMusicStateChanged(
            state = state,
            timestampMs = SystemClock.elapsedRealtime(),
            allowRadioWave = (output?.startupMotionAllowed?.invoke() == true) &&
                (output?.thermalLevel?.invoke() ?: ThermalLevel.NORMAL) != ThermalLevel.HOT &&
                !(output?.motionSuppressedBySpeed?.invoke() == true) &&
                !mcu.reverseActive &&
                mcu.powerAwake
        )
        if (nativeRadioPresentationControllerRef?.isActive != wasNativeRadio) {
            musicTextControllerRef?.onStop()
        }
    }

    private fun registrarPosicionControles() {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val controles = views.controlsLayout ?: return
        val token = CanBusDiagnosticLogger.activeSessionToken
        val pending = pendingControlsLayout
        if (pending?.view === controles && pending.token == token) return
        cancelControlsLayoutLog()
        val callback = Runnable {
            pendingControlsLayout = null
            if (activity?.isDestroyed != false) return@Runnable
            if (!CanBusDiagnosticLogger.isAcceptingEvents || CanBusDiagnosticLogger.activeSessionToken != token) return@Runnable
            val state = musicStateCoordinatorRef?.currentState ?: return@Runnable
            val loc = IntArray(2)
            controles.getLocationOnScreen(loc)
            val song = views.txtSongName
            val wave = views.radioWaveView
            val diagnostic = "controlsY=${loc[1]} controlsH=${controles.height} " +
                "controlsVis=${controles.visibility} btnPlayVis=${views.btnPlayPause?.visibility ?: -1} " +
                "songH=${song?.height ?: -1} songLines=${song?.lineCount ?: -1} " +
                "waveVis=${wave?.visibility ?: -1} waveH=${wave?.height ?: -1} " +
                "rootH=${(controles.parent as? View)?.height ?: -1} pkg=${state.paqueteApp}"
            val signature = "$token|$diagnostic"
            val decision = musicLayoutLogGate.evaluate(signature, SystemClock.elapsedRealtime())
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "MUSIC_LAYOUT $diagnostic suppressed=${decision.suppressed}", token
                )
            }
        }
        pendingControlsLayout = PendingControlsLayout(controles, token, callback)
        if (!controles.post(callback)) pendingControlsLayout = null
    }

    private fun cancelControlsLayoutLog() {
        pendingControlsLayout?.let { it.view.removeCallbacks(it.callback) }
        pendingControlsLayout = null
    }

    fun onMusicUiStateChanged(uiState: MusicUiState) {
        if (detached) return
        output?.updateCruiseMusicUi?.invoke(uiState)   // mini-player del cruise panel (Performance)
        musicTextController.render(
            title = uiState.tituloMostrable,
            subtitle = uiState.subtituloMostrable,
            motionAllowed = output?.transitionMotionAllowed?.invoke() == true,
            isPlaying = uiState.isPlaying
        )
    }

    fun actualizarShuffleRepeat(state: MusicManager.MusicState) {
        if (detached) return
        val useClassicPresentation = output?.classicPresentation?.invoke() == true
        musicModeControlsController.render(
            state = state,
            isRadio = state.esRadio,
            useClassicPresentation = useClassicPresentation,
            accent = output?.artworkAccent?.invoke() ?: output?.accentColor?.invoke() ?: android.graphics.Color.WHITE
        )
    }

    fun aplicarColorProgreso(color: Int) {
        musicModeControlsController.applyProgressColor(color)
    }

    fun releasePlaybackUi() {
        val vinyl = vinylControllerRef
        val album = albumArtControllerRef
        val progress = musicProgressControllerRef
        val wave = radioWaveControllerRef
        val icon = musicAppIconControllerRef
        vinylControllerRef = null
        albumArtControllerRef = null
        musicProgressControllerRef = null
        radioWaveControllerRef = null
        musicAppIconControllerRef = null
        try { vinyl?.onDestroy() } finally {
            try { album?.onDestroy() } finally {
                try { progress?.detach() } finally {
                    try { wave?.onDestroy() } finally { icon?.onDestroy() }
                }
            }
        }
    }

    fun detach() {
        if (detached) return
        detached = true
        hostResumed = false
        visibleFreeformMusic = false
        stopAnimatorScaleObserver()
        val boundViews = viewRefs
        boundViews?.musicAnimatedBackground?.onAnimationChanged = null
        val manager = callbackManager
        callbackManager = null
        if (manager?.onAutoResumeReady === autoResumeCallback) manager?.onAutoResumeReady = null
        if (manager?.onMusicAppOpening === appOpeningCallback) manager?.onMusicAppOpening = null
        autoResumeCallback = null
        appOpeningCallback = null
        val clearCruiseListener = output?.clearCruiseListener
        output = null
        activity = null
        val music = musicObserver
        val artwork = artworkObserver
        musicObserver = null
        artworkObserver = null
        music?.cancel()
        artwork?.cancel()
        cancelControlsLayoutLog()
        val text = musicTextControllerRef
        val controls = musicUiControllerRef
        musicTextControllerRef = null
        musicUiControllerRef = null
        musicStateCoordinatorRef = null
        musicModeControlsControllerRef = null
        nativeRadioPresentationControllerRef = null
        try { clearCruiseListener?.invoke() } finally {
            try { destroyLibrary() } finally {
                try {
                    try { text?.clear() } finally { controls?.clear() }
                } finally {
                    try { releasePlaybackUi() } finally {
                        try { dismissSelector() } finally {
                            try { boundViews?.clearMusicViews() } finally { viewRefs = null }
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val CLASSIC_MUSIC_BG_ALPHA = 0.72f
        const val MUSIC_DIAGNOSTIC_HEARTBEAT_MS = 60_000L
    }
}

package com.ruben.launcherruby.ui.home.map

import android.content.Context
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.MapsInitializer
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.core.diagnostics.performance.StartupMilestone
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.maps.BestEffortCleanupRunner
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapFallbackPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAP_RETENTION_MS = 30_000L

internal enum class HomeMapStatusMessage {
    NONE,
    FATAL_CONFIGURATION,
    FATAL_PLAY_SERVICES,
    FATAL_STARTUP,
    NETWORK,
    MAP_LOADING,
    MAP_UNCONFIRMED,
    GPS_DISABLED,
    GPS_PERMISSION_REQUIRED,
    GPS_PROVIDERS_DISABLED,
    GPS_UNAVAILABLE,
    GPS_WAITING,
    GPS_STALE,
}

internal object HomeMapStatusPolicy {
    fun resolve(
        mapState: MapDiagnostics.State,
        gpsStatus: HomeGpsStatus,
        mapLoadTimedOut: Boolean,
        mapInitializationActive: Boolean = false,
    ): HomeMapStatusMessage {
        val fallback = MapFallbackPolicy.resolve(mapState)
        when (fallback.mode) {
            MapFallbackPolicy.Mode.FATAL -> return when (fallback.fatalReason) {
                MapFallbackPolicy.FatalReason.MISSING_CONFIGURATION -> HomeMapStatusMessage.FATAL_CONFIGURATION
                MapFallbackPolicy.FatalReason.PLAY_SERVICES -> HomeMapStatusMessage.FATAL_PLAY_SERVICES
                MapFallbackPolicy.FatalReason.STARTUP_FAILURE, null -> HomeMapStatusMessage.FATAL_STARTUP
            }
            MapFallbackPolicy.Mode.NETWORK_WARNING -> return HomeMapStatusMessage.NETWORK
            MapFallbackPolicy.Mode.HIDDEN -> Unit
        }

        if (mapInitializationActive ||
            (mapState.lastMapReadyAgeMs != null && mapState.lastMapLoadedAgeMs == null)
        ) {
            if (!mapLoadTimedOut) return HomeMapStatusMessage.MAP_LOADING
            // OnMapLoaded can remain pending while an otherwise usable map keeps moving.
            if (mapState.lastMapReadyAgeMs == null) return HomeMapStatusMessage.MAP_UNCONFIRMED
        }

        return when (gpsStatus) {
            HomeGpsStatus.DISABLED -> HomeMapStatusMessage.GPS_DISABLED
            HomeGpsStatus.PERMISSION_REQUIRED -> HomeMapStatusMessage.GPS_PERMISSION_REQUIRED
            HomeGpsStatus.PROVIDERS_DISABLED -> HomeMapStatusMessage.GPS_PROVIDERS_DISABLED
            HomeGpsStatus.UNAVAILABLE -> HomeMapStatusMessage.GPS_UNAVAILABLE
            HomeGpsStatus.WAITING -> HomeMapStatusMessage.GPS_WAITING
            HomeGpsStatus.STALE -> HomeMapStatusMessage.GPS_STALE
            HomeGpsStatus.INACTIVE,
            HomeGpsStatus.FRESH -> HomeMapStatusMessage.NONE
        }
    }
}

class HomeMapPresentationController(
    private val readEnvironment: (Context) -> MapDiagnostics.Environment = MapDiagnostics::readEnvironment
) {
    private var activity: HomeActivity? = null
    private var root: View? = null
    private var dashboardType: String? = null
    private var boundProfile: String? = null
    private var cardMapEnabled = true
    private var detached = false
    private var mapWorkCancelled = false
    private var firstFrameReached = false
    private var initializationPending = false
    private var sdkPreparation: Job? = null
    private var mapStartupJob: Job? = null
    private var mapInitializationQueued = false
    private var lastRealPosition: Location? = null
    private var mapInflated = false
    private var pendingSavedState: Bundle? = null
    private var environment: MapDiagnostics.Environment? = null
    private var environmentJob: Job? = null
    private val environmentRead = Mutex()
    private var mapPreDraw: OneShotPreDrawListener? = null
    private var backgroundPreDraw: OneShotPreDrawListener? = null
    private var inflateCardMap: (() -> Boolean)? = null
    private var onPanelBound: (() -> Unit)? = null
    private var onMapSubmitted: (() -> Unit)? = null
    private var onPhase: ((StartupMapPhase, String?) -> Unit)? = null
    private var onInitialized: (() -> Unit)? = null
    private var motionAllowed: (() -> Boolean)? = null
    private var thermalLevel: (() -> ThermalLevel)? = null
    private var radarRecords: (() -> List<RadarRecord>)? = null
    private var applyMotion: (() -> Unit)? = null
    private var isRealPositionFresh: ((Location) -> Boolean)? = null
    var manager: MapManager? = null
        private set
    internal val requiresMap get() = HomeMapSurfacePolicy.requiresMap(dashboardType, cardMapEnabled)
    private var mapLoaded = false
    private data class ParkedMap(val view: MapView, val manager: MapManager, val expiresAt: Long)
    private var parkedMap: ParkedMap? = null
    private val expireParkedMap = Runnable { releaseParkedMap() }

    private val mapInitializationRunnable = Runnable {
        val host = activity ?: return@Runnable
        mapInitializationQueued = false
        if (detached || mapWorkCancelled) return@Runnable
        mapStartupJob = host.homeScope.launch(DispatcherProvider.main) {
            kotlinx.coroutines.withTimeoutOrNull(SDK_PREPARATION_WAIT_MS) { sdkPreparation?.join() }
            host.lifecycle.withResumed {
                initializationPending = true
                initializeIfSafe()
            }
        }
    }
    private val postMapStartupRunnable = Runnable {
        val host = activity ?: return@Runnable
        if (detached || mapWorkCancelled) return@Runnable
        // Arm GPS buffering before onMapSubmitted triggers the initial location request.
        if (requiresMap) mapInitializationQueued = true
        onMapSubmitted?.invoke()
        if (requiresMap) {
            // Let the essentials stage request GPS before MapView takes over Main.
            host.window.decorView.postOnAnimation(mapInitializationRunnable)
        } else {
            initializationPending = true
            initializeIfSafe()
        }
    }

    fun attach(
        activity: HomeActivity,
        root: View,
        dashboardType: String,
        cardMapEnabled: Boolean,
        inflateCardMap: () -> Boolean,
        onPanelBound: () -> Unit,
        onMapSubmitted: () -> Unit,
        onPhase: (StartupMapPhase, String?) -> Unit,
        onInitialized: () -> Unit,
        motionAllowed: () -> Boolean,
        thermalLevel: () -> ThermalLevel,
        radarRecords: () -> List<RadarRecord>,
        applyMotion: () -> Unit,
        isRealPositionFresh: (Location) -> Boolean = { true },
    ) {
        check(!detached && (this.activity == null || this.activity === activity))
        val profile = activity.profilePrefs.activeProfile
        if (boundProfile != profile || !cardMapEnabled) releaseParkedMap()
        boundProfile = profile
        mapWorkCancelled = false
        firstFrameReached = false
        mapInflated = false
        this.activity = activity
        this.root = root
        this.dashboardType = dashboardType
        this.cardMapEnabled = cardMapEnabled
        this.inflateCardMap = inflateCardMap
        this.onPanelBound = onPanelBound
        this.onMapSubmitted = onMapSubmitted
        this.onPhase = onPhase
        this.onInitialized = onInitialized
        this.motionAllowed = motionAllowed
        this.thermalLevel = thermalLevel
        this.radarRecords = radarRecords
        this.applyMotion = applyMotion
        this.isRealPositionFresh = isRealPositionFresh
    }

    fun scheduleAfterFirstFrame(savedState: Bundle?) {
        val host = activity ?: return
        if (detached || mapWorkCancelled || firstFrameReached || mapPreDraw != null) return
        val mcu = JancarMcuEventMonitor.state.value
        if (requiresMap && parkedMap == null && mcu.powerAwake && !mcu.reverseActive) {
            val appContext = host.applicationContext
            sdkPreparation = host.homeScope.launch(DispatcherProvider.io) {
                try {
                    MapsInitializer.initialize(appContext)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: RuntimeException) {
                    android.util.Log.w("HomeMap", "Se reintentará al crear MapView", error)
                }
            }
        }
        pendingSavedState = savedState
        publishPhase(StartupMapPhase.DEFERRED)
        PerfProbe.mark("Home.map.deferred")
        mapPreDraw = host.window.decorView.doOnPreDraw {
            mapPreDraw = null
            if (activity == null || detached || mapWorkCancelled) return@doOnPreDraw
            firstFrameReached = true
            PerfProbe.mark("Home.shell.preDraw")
            host.window.decorView.post(postMapStartupRunnable)
        }
        backgroundPreDraw = host.window.decorView.doOnPreDraw {
            backgroundPreDraw = null
            if (!detached && !mapWorkCancelled) activity?.window?.setBackgroundDrawable(null)
        }
    }

    fun initializeIfSafe(): Boolean {
        val host = activity ?: return false
        if (detached || mapWorkCancelled || !firstFrameReached || !initializationPending || manager != null ||
            !host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            host.isFinishing || host.isDestroyed ||
            (requiresMap &&
                (!JancarMcuEventMonitor.state.value.powerAwake || JancarMcuEventMonitor.state.value.reverseActive))
        ) return false
        initializationPending = false
        mapInitializationQueued = false
        if (requiresMap) {
            if (parkedMap?.let { SystemClock.elapsedRealtime() >= it.expiresAt } == true) releaseParkedMap()
            if (parkedMap == null) {
                MapDiagnostics.beginMapAttempt()
                onMapAttemptStarting()
            }
            publishPhase(StartupMapPhase.INFLATE_START)
            PerfProbe.mark("Home.map.inflate.start")
            try {
                try {
                    if (inflateCardMap?.invoke() == true) {
                        mapInflated = true
                        onPanelBound?.invoke()
                    }
                } finally {
                    PerfProbe.mark("Home.map.inflate.end")
                }
                initializeMap(pendingSavedState)
            } catch (error: Exception) {
                val failedManager = manager.also { manager = null }
                BestEffortCleanupRunner.run(
                    { failedManager?.liberar() },
                    ::releaseParkedMap,
                    ::onMapInitializationFailed,
                    { root?.findViewById<View>(R.id.mapFlashbangShield)?.visibility = View.GONE },
                )?.takeIf { it !== error }?.let(error::addSuppressed)
                val failureClass = error.javaClass.simpleName
                MapDiagnostics.markFatalError("Home map startup: $failureClass")
                publishPhase(StartupMapPhase.FAILED, failureClass)
                android.util.Log.e("HomeActivity", "No se pudo iniciar la superficie del mapa", error)
                refreshFallback()
            } finally {
                pendingSavedState = null
                if (manager == null) lastRealPosition = null
            }
        } else {
            if (dashboardType == "card") onPanelBound?.invoke()
            pendingSavedState = null
            publishPhase(StartupMapPhase.UNAVAILABLE)
            PerfProbe.mark("Home.map.skipped:$dashboardType")
        }
        PerfProbe.startupMilestone(StartupMilestone.MAP_INITIALIZED)
        PerfProbe.mark("Home.map.init.end")
        onInitialized?.invoke()
        return true
    }

    fun updateRealPosition(location: Location) {
        val active = manager
        if (active != null || parkedMap != null ||
            requiresMap && (initializationPending || mapInitializationQueued || mapStartupJob?.isActive == true)
        ) {
            lastRealPosition = Location(location)
        }
        active?.actualizarPosicion(location)
    }

    private fun freshRealPosition(): Location? = lastRealPosition?.takeIf {
        isRealPositionFresh?.invoke(it) == true
    }

    fun expirePosition() {
        lastRealPosition = null
        (manager ?: parkedMap?.manager)?.expireLocation()
    }

    private fun initializeMap(savedState: Bundle?): Boolean {
        val host = activity ?: return false
        // Binding root avoids the intermediate DecorView layers on Android 9 head units.
        val bindingRoot = root ?: return false
        val mapHost = bindingRoot.findViewById<ViewGroup>(R.id.mapContainerRoot)
        bind(bindingRoot, cardDashboard = dashboardType == "card", onMapLoadUnconfirmed = {
            root?.findViewById<View>(R.id.mapFlashbangShield)?.visibility = View.GONE
        })
        refreshFallback()
        if (mapHost == null) {
            releaseParkedMap()
            publishPhase(StartupMapPhase.UNAVAILABLE)
            MapDiagnostics.markFatalError("Home mapView null; mapInflated=$mapInflated")
            refreshFallback()
            android.util.Log.e("HomeActivity", "inicializarMapaPostLaunch: mapView es null — " +
                "stub no inflado o id incorrecto. mapInflated=$mapInflated")
            return false
        }
        publishPhase(StartupMapPhase.INFLATE_END)
        val retained = parkedMap
        val mapView = retained?.view ?: MapView(host).apply { id = R.id.mapView }
        val createdManager = retained?.manager ?: MapManager(
            context = host,
            mapView = mapView,
            onMapLoaded = loaded@{
                if (activity == null || detached || mapWorkCancelled) return@loaded
                mapLoaded = true
                onMapLoaded()
                refreshFallback()
                PerfProbe.mark("Home.map.loaded")
                val shield = root?.findViewById<View>(R.id.mapFlashbangShield)
                if (motionAllowed?.invoke() == true) {
                    shield?.animate()?.alpha(0f)?.setDuration(500)?.withEndAction {
                        shield.visibility = View.GONE
                    }
                } else shield?.visibility = View.GONE
            },
            onAutoCenterPausedChanged = center@{ paused ->
                if (activity == null || detached || mapWorkCancelled) return@center
                renderAutoCenterPaused(paused)
            },
            onStartupPhase = phase@{ phase, failureClass ->
                if (activity == null || detached || mapWorkCancelled) return@phase
                publishPhase(phase, failureClass)
                when (phase) {
                    StartupMapPhase.MAP_READY_CONFIGURED -> refreshFallback()
                    StartupMapPhase.FAILED -> {
                        onMapInitializationFailed()
                        root?.findViewById<View>(R.id.mapFlashbangShield)?.visibility = View.GONE
                        refreshFallback()
                    }
                    StartupMapPhase.UNAVAILABLE -> onMapInitializationFailed()
                    else -> Unit
                }
            },
        )
        // Own the instance before SDK lifecycle calls can fail.
        manager = createdManager
        parkedMap = null
        statusHandler.removeCallbacks(expireParkedMap)
        val matchParent = ViewGroup.LayoutParams.MATCH_PARENT
        mapHost.addView(mapView, 0, ViewGroup.LayoutParams(matchParent, matchParent))
        createdManager.setCamaraCalmada(thermalLevel?.invoke() != ThermalLevel.NORMAL)
        if (retained == null) {
            mapLoaded = false
            renderAutoCenterPaused(false)
            startMapInitialization(MapDiagnostics.snapshot(environment))
            createdManager.inicializar(savedState)
        } else {
            mapLoaded = true
            resumeActivePresentation()
        }
        val freshFix = freshRealPosition()
        if (freshFix != null) createdManager.actualizarPosicion(freshFix)
        else if (retained != null) expirePosition()
        createdManager.updateRadarRecords(radarRecords?.invoke().orEmpty())
        createdManager.setPreferenciaEstilo(
            host.profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE)
        )
        if (retained != null) createdManager.notificarCambioTemaLauncher()
        if (host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) createdManager.iniciar()
        if (host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            !JancarMcuEventMonitor.state.value.reverseActive
        ) createdManager.reanudar()
        if (retained != null) publishPhase(StartupMapPhase.MAP_LOADED)
        applyMotion?.invoke()
        refreshFallback()
        return true
    }

    private fun publishPhase(phase: StartupMapPhase, failureClass: String? = null) {
        if (activity != null) PerfProbe.mapPhase(phase, failureClass)
        onPhase?.invoke(phase, failureClass)
    }

    private fun canRefreshFallback(powerRevision: Long): Boolean {
        val mcu = JancarMcuEventMonitor.state.value
        return isBound && !detached && !mapWorkCancelled &&
            mcu.powerAwake && mcu.powerRevision == powerRevision && !mcu.reverseActive
    }

    fun refreshFallback() {
        val host = activity ?: return
        val powerRevision = JancarMcuEventMonitor.state.value.powerRevision
        if (!canRefreshFallback(powerRevision)) return
        render(MapDiagnostics.snapshot(environment))
        if (environmentJob?.isActive == true) return
        val appContext = host.applicationContext
        environmentJob = host.homeScope.launch(DispatcherProvider.mainImmediate) {
            val sampled = try {
                // Cancellation cannot interrupt a Binder call already running during a pause.
                environmentRead.withLock {
                    if (!canRefreshFallback(powerRevision)) return@launch
                    withContext(DispatcherProvider.telemetry) { readEnvironment(appContext) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("HomeMap", "No se pudo muestrear el entorno del mapa", error)
                return@launch
            }
            if (!canRefreshFallback(powerRevision)) return@launch
            environment = sampled
            render(MapDiagnostics.snapshot(environment))
        }
    }

    fun pauseTransientWork() {
        environmentJob?.cancel()
        environmentJob = null
        cancelMapLoadTimeoutRunnable()
        val shield = root?.findViewById<View>(R.id.mapFlashbangShield)
        shield?.animate()?.withEndAction(null)?.setListener(null)?.cancel()
        if (shield != null && !mapInitializationActive) {
            shield.visibility = View.GONE
            shield.alpha = 1f
        }
    }

    fun resumeIfVisible(owner: HomeActivity, reverseActive: Boolean) {
        if (manager != null &&
            owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            owner.mediaCoordinator.hostResumed &&
            root?.findViewById<View>(R.id.mapView)?.isShown == true &&
            !reverseActive
        ) {
            resumePresentation()
        }
    }

    fun resumePresentation() {
        if (detached || mapWorkCancelled) return
        if (manager == null) {
            initializeIfSafe()
            return
        }
        if (activity == null) return
        // The OEM receiver can publish a new state after the caller checked its snapshot.
        val mcu = JancarMcuEventMonitor.state.value
        if (!mcu.powerAwake || mcu.reverseActive) return
        if (freshRealPosition() == null) expirePosition()
        manager?.reanudar()
        resumeActivePresentation()
    }

    fun resumeActivePresentation() {
        if (detached || mapWorkCancelled) return
        if (mapInitializationActive && mapLoadTimeoutRunnable == null && !mapLoadTimedOut) {
            scheduleMapLoadTimeout(watchdogGeneration)
        } else if (!mapInitializationActive) {
            root?.findViewById<View>(R.id.mapFlashbangShield)?.apply {
                visibility = View.GONE
                alpha = 1f
            }
        }
    }

    fun cancelPendingMapWork() {
        mapWorkCancelled = true
        sdkPreparation?.cancel()
        sdkPreparation = null
        mapStartupJob?.cancel()
        mapStartupJob = null
        lastRealPosition = null
        environmentJob?.cancel()
        environmentJob = null
        initializationPending = false
        mapInitializationQueued = false
        pendingSavedState = null
        val mapListener = mapPreDraw.also { mapPreDraw = null }
        val backgroundListener = backgroundPreDraw.also { backgroundPreDraw = null }
        BestEffortCleanupRunner.run(
            { activity?.window?.decorView?.removeCallbacks(mapInitializationRunnable) },
            { activity?.window?.decorView?.removeCallbacks(postMapStartupRunnable) },
            { mapListener?.removeListener() },
            { backgroundListener?.removeListener() },
        )?.let { throw it }
    }

    fun detach() {
        if (detached) return
        detached = true
        try {
            BestEffortCleanupRunner.run(
                ::cancelPendingMapWork,
                { root?.findViewById<View>(R.id.mapFlashbangShield)?.animate()
                    ?.withEndAction(null)?.setListener(null)?.cancel() },
                { manager?.liberar() },
                ::clear,
                ::releaseParkedMap,
            )?.let { throw it }
        } finally {
            manager = null
            root = null
            activity = null
            dashboardType = null
            boundProfile = null
            inflateCardMap = null
            onPanelBound = null
            onMapSubmitted = null
            onPhase = null
            onInitialized = null
            motionAllowed = null
            thermalLevel = null
            radarRecords = null
            applyMotion = null
            isRealPositionFresh = null
        }
    }

    // Keep only the initialized map and its renderer while the dashboard tree is rebuilt.
    internal fun parkForDashboardReplacement(): Boolean {
        val host = activity ?: return false
        if (boundProfile != host.profilePrefs.activeProfile || !JancarMcuEventMonitor.state.value.powerAwake) return false
        if (parkedMap == null) {
            val active = manager ?: return false
            val view = root?.findViewById<MapView>(R.id.mapView) ?: return false
            val parent = view.parent as? ViewGroup ?: return false
            if (!mapLoaded) return false
            active.pausar()
            active.detener()
            parent.removeView(view)
            parkedMap = ParkedMap(view, active, SystemClock.elapsedRealtime() + MAP_RETENTION_MS)
            manager = null
            statusHandler.postDelayed(expireParkedMap, MAP_RETENTION_MS)
        }
        val fix = lastRealPosition
        cancelPendingMapWork()
        lastRealPosition = fix
        pauseTransientWork()
        clear()
        root = null
        return true
    }

    internal fun releaseParkedMap() {
        statusHandler.removeCallbacks(expireParkedMap)
        val retained = parkedMap
        parkedMap = null
        if (retained != null) {
            lastRealPosition = null
            retained.manager.liberar()
        }
    }

    private var fallbackContainer: View? = null
    private var fallbackReason: TextView? = null
    private var statusBanner: TextView? = null
    private var startupStatusBanner: TextView? = null
    private var autoCenterPausedBanner: TextView? = null
    private var autoCenterPaused = false
    private var isCardDashboard = false
    private var latestMapState: MapDiagnostics.State? = null
    private var gpsStatus = HomeGpsStatus.INACTIVE
    private var mapInitializationActive = false
    private var mapLoadTimedOut = false
    private var mapLoadTimeoutRunnable: Runnable? = null
    private var watchdogGeneration = 0L
    private var onMapLoadUnconfirmed: (() -> Unit)? = null
    private val statusHandler = Handler(Looper.getMainLooper())

    val isBound: Boolean
        get() = fallbackContainer != null && fallbackReason != null && statusBanner != null &&
            autoCenterPausedBanner != null

    fun bind(
        root: View,
        cardDashboard: Boolean = false,
        onMapLoadUnconfirmed: () -> Unit = {},
    ) {
        fallbackContainer = root.findViewById(R.id.mapFallbackContainer)
        fallbackReason = root.findViewById(R.id.mapFallbackReason)
        statusBanner = root.findViewById(R.id.mapNetworkBanner)
        startupStatusBanner = root.findViewById(R.id.mapStartupStatusBanner)
        autoCenterPausedBanner = root.findViewById(R.id.mapAutoCenterPausedBanner)
        renderAutoCenterPaused(autoCenterPaused)
        isCardDashboard = cardDashboard
        this.onMapLoadUnconfirmed = onMapLoadUnconfirmed
        latestMapState?.let(::render)
    }

    fun onMapAttemptStarting() {
        finishMapInitialization()
        latestMapState = null
        fallbackContainer?.visibility = View.GONE
        statusBanner?.visibility = View.GONE
    }

    /** Starts the bounded watchdog before MapView asks the SDK for a GoogleMap. */
    fun startMapInitialization(state: MapDiagnostics.State) {
        cancelMapLoadTimeoutRunnable()
        watchdogGeneration += 1L
        val generation = watchdogGeneration
        mapInitializationActive = true
        mapLoadTimedOut = false
        latestMapState = state
        render(state)

        scheduleMapLoadTimeout(generation)
    }

    private fun scheduleMapLoadTimeout(generation: Long) {
        cancelMapLoadTimeoutRunnable()
        mapLoadTimeoutRunnable = Runnable {
            mapLoadTimeoutRunnable = null
            if (detached || mapWorkCancelled || generation != watchdogGeneration || !mapInitializationActive) return@Runnable
            mapLoadTimedOut = true
            latestMapState?.let(::render)
            onMapLoadUnconfirmed?.invoke()
            startupStatusBanner?.visibility = View.GONE
        }.also {
            statusHandler.postDelayed(it, MAP_LOAD_CONFIRMATION_TIMEOUT_MS)
        }
    }

    fun onMapLoaded() {
        finishMapInitialization()
    }

    fun onMapInitializationFailed() {
        finishMapInitialization()
    }

    fun updateGpsStatus(status: HomeGpsStatus) {
        if (status == HomeGpsStatus.DISABLED || status == HomeGpsStatus.PERMISSION_REQUIRED ||
            status == HomeGpsStatus.PROVIDERS_DISABLED || status == HomeGpsStatus.UNAVAILABLE
        ) expirePosition()
        if (gpsStatus == status) return
        gpsStatus = status
        latestMapState?.let(::render)
    }

    fun render(state: MapDiagnostics.State) {
        latestMapState = state
        if (!isBound) return

        if (!isCardDashboard) {
            renderLegacyMapStatus(state)
            return
        }

        // Card keeps every status nonblocking in the same top banner.
        fallbackContainer?.visibility = View.GONE
        val message = HomeMapStatusPolicy.resolve(
            state,
            gpsStatus,
            mapLoadTimedOut,
            mapInitializationActive
        )
        if (message == HomeMapStatusMessage.NONE) {
            statusBanner?.visibility = View.GONE
            startupStatusBanner?.visibility = View.GONE
            return
        }
        val messageRes = message.stringRes()
        statusBanner?.setText(messageRes)
        if (mapInitializationActive && !mapLoadTimedOut) {
            statusBanner?.visibility = View.GONE
            startupStatusBanner?.setText(messageRes)
            startupStatusBanner?.visibility = View.VISIBLE
        } else {
            statusBanner?.visibility = View.VISIBLE
            startupStatusBanner?.visibility = View.GONE
        }
    }

    fun renderAutoCenterPaused(paused: Boolean) {
        autoCenterPaused = paused
        autoCenterPausedBanner?.visibility = if (paused) View.VISIBLE else View.GONE
    }

    fun clear() {
        environmentJob?.cancel()
        environmentJob = null
        environment = null
        try {
            finishMapInitialization()
        } finally {
            fallbackContainer = null
            fallbackReason = null
            statusBanner = null
            startupStatusBanner = null
            autoCenterPausedBanner = null
            latestMapState = null
            onMapLoadUnconfirmed = null
        }
    }

    private fun renderLegacyMapStatus(state: MapDiagnostics.State) {
        val presentation = MapFallbackPolicy.resolve(state)
        when (presentation.mode) {
            MapFallbackPolicy.Mode.HIDDEN -> {
                fallbackContainer?.visibility = View.GONE
                statusBanner?.visibility = View.GONE
            }
            MapFallbackPolicy.Mode.NETWORK_WARNING -> {
                fallbackContainer?.visibility = View.GONE
                statusBanner?.setText(R.string.map_status_network)
                statusBanner?.visibility = View.VISIBLE
            }
            MapFallbackPolicy.Mode.FATAL -> {
                statusBanner?.visibility = View.GONE
                fallbackReason?.setText(
                    when (presentation.fatalReason) {
                        MapFallbackPolicy.FatalReason.MISSING_CONFIGURATION ->
                            R.string.map_fallback_configuration
                        MapFallbackPolicy.FatalReason.PLAY_SERVICES ->
                            R.string.map_fallback_play_services
                        MapFallbackPolicy.FatalReason.STARTUP_FAILURE,
                        null -> R.string.map_fallback_startup
                    }
                )
                fallbackContainer?.visibility = View.VISIBLE
            }
        }
    }

    private fun finishMapInitialization() {
        watchdogGeneration += 1L
        mapInitializationActive = false
        mapLoadTimedOut = false
        cancelMapLoadTimeoutRunnable()
        startupStatusBanner?.visibility = View.GONE
    }

    private fun cancelMapLoadTimeoutRunnable() {
        mapLoadTimeoutRunnable?.let(statusHandler::removeCallbacks)
        mapLoadTimeoutRunnable = null
    }

    private fun HomeMapStatusMessage.stringRes(): Int = when (this) {
        HomeMapStatusMessage.NONE -> 0
        HomeMapStatusMessage.FATAL_CONFIGURATION -> R.string.map_fallback_configuration
        HomeMapStatusMessage.FATAL_PLAY_SERVICES -> R.string.map_fallback_play_services
        HomeMapStatusMessage.FATAL_STARTUP -> R.string.map_fallback_startup
        HomeMapStatusMessage.NETWORK -> R.string.map_status_network
        HomeMapStatusMessage.MAP_LOADING -> R.string.map_status_map_loading
        HomeMapStatusMessage.MAP_UNCONFIRMED -> R.string.map_status_map_unconfirmed
        HomeMapStatusMessage.GPS_DISABLED -> R.string.map_status_gps_disabled
        HomeMapStatusMessage.GPS_PERMISSION_REQUIRED -> R.string.map_status_gps_permission
        HomeMapStatusMessage.GPS_PROVIDERS_DISABLED -> R.string.map_status_gps_providers_disabled
        HomeMapStatusMessage.GPS_UNAVAILABLE -> R.string.map_status_gps_unavailable
        HomeMapStatusMessage.GPS_WAITING -> R.string.map_status_gps_waiting
        HomeMapStatusMessage.GPS_STALE -> R.string.map_status_gps_stale
    }

    private companion object {
        const val MAP_LOAD_CONFIRMATION_TIMEOUT_MS = 12_000L
        const val SDK_PREPARATION_WAIT_MS = 2_000L
    }
}

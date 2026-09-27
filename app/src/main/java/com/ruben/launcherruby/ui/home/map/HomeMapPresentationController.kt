package com.ruben.launcherruby.ui.home.map

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapFallbackPolicy

enum class HomeGpsStatus {
    INACTIVE,
    DISABLED,
    WAITING,
    FRESH,
    STALE,
}

internal enum class HomeMapStatusMessage {
    NONE,
    FATAL_CONFIGURATION,
    FATAL_PLAY_SERVICES,
    FATAL_STARTUP,
    NETWORK,
    MAP_LOADING,
    MAP_UNCONFIRMED,
    GPS_DISABLED,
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
            HomeGpsStatus.WAITING -> HomeMapStatusMessage.GPS_WAITING
            HomeGpsStatus.STALE -> HomeMapStatusMessage.GPS_STALE
            HomeGpsStatus.INACTIVE,
            HomeGpsStatus.FRESH -> HomeMapStatusMessage.NONE
        }
    }
}

class HomeMapPresentationController {
    private var fallbackContainer: View? = null
    private var fallbackReason: TextView? = null
    private var statusBanner: TextView? = null
    private var startupStatusBanner: TextView? = null
    private var autoCenterPausedBanner: TextView? = null
    private var isCardDashboard = false
    private var latestMapState: MapDiagnostics.State? = null
    private var gpsStatus = HomeGpsStatus.INACTIVE
    private var mapInitializationActive = false
    private var mapLoadTimedOut = false
    private var mapLoadTimeoutRunnable: Runnable? = null
    private var watchdogGeneration = 0L
    private var onMapLoadUnconfirmed: () -> Unit = {}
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

        mapLoadTimeoutRunnable = Runnable {
            mapLoadTimeoutRunnable = null
            if (generation != watchdogGeneration || !mapInitializationActive) return@Runnable
            mapLoadTimedOut = true
            latestMapState?.let(::render)
            onMapLoadUnconfirmed()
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
        autoCenterPausedBanner?.visibility = if (paused) View.VISIBLE else View.GONE
    }

    fun clear() {
        finishMapInitialization()
        fallbackContainer = null
        fallbackReason = null
        statusBanner = null
        startupStatusBanner = null
        autoCenterPausedBanner = null
        latestMapState = null
        onMapLoadUnconfirmed = {}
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
        HomeMapStatusMessage.GPS_WAITING -> R.string.map_status_gps_waiting
        HomeMapStatusMessage.GPS_STALE -> R.string.map_status_gps_stale
    }

    private companion object {
        const val MAP_LOAD_CONFIRMATION_TIMEOUT_MS = 12_000L
    }
}

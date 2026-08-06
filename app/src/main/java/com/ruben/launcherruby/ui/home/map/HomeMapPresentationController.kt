package com.ruben.launcherruby.ui.home.map

import android.view.View
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapFallbackPolicy

class HomeMapPresentationController {
    private var fallbackContainer: View? = null
    private var fallbackReason: TextView? = null
    private var networkBanner: TextView? = null
    private var autoCenterPausedBanner: TextView? = null

    val isBound: Boolean
        get() = fallbackContainer != null && fallbackReason != null && networkBanner != null &&
            autoCenterPausedBanner != null

    fun bind(root: View) {
        fallbackContainer = root.findViewById(R.id.mapFallbackContainer)
        fallbackReason = root.findViewById(R.id.mapFallbackReason)
        networkBanner = root.findViewById(R.id.mapNetworkBanner)
        autoCenterPausedBanner = root.findViewById(R.id.mapAutoCenterPausedBanner)
    }

    fun render(state: MapDiagnostics.State) {
        if (!isBound) return
        val presentation = MapFallbackPolicy.resolve(state)
        when (presentation.mode) {
            MapFallbackPolicy.Mode.HIDDEN -> {
                fallbackContainer?.visibility = View.GONE
                networkBanner?.visibility = View.GONE
            }
            MapFallbackPolicy.Mode.NETWORK_WARNING -> {
                fallbackContainer?.visibility = View.GONE
                networkBanner?.visibility = View.VISIBLE
            }
            MapFallbackPolicy.Mode.FATAL -> {
                networkBanner?.visibility = View.GONE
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

    fun renderAutoCenterPaused(paused: Boolean) {
        autoCenterPausedBanner?.visibility = if (paused) View.VISIBLE else View.GONE
    }

    fun clear() {
        fallbackContainer = null
        fallbackReason = null
        networkBanner = null
        autoCenterPausedBanner = null
    }
}

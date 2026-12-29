package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.features.maps.radar.RadarSelection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

internal enum class RadarPosition { MISSING, IMPRECISE, FRESH }

object MapSafetyState {

    data class RadarInfo(
        val title: String,
        val distanceText: String,
        val ahead: Boolean
    )

    @ConsistentCopyVisibility
    data class State internal constructor(
        val radar: RadarInfo? = null,
        internal val radarStatus: RadarRuntimeStatus = RadarRuntimeStatus.DISABLED,
        internal val radarPosition: RadarPosition = RadarPosition.MISSING,
    ) {
        internal val radarPositionFresh: Boolean get() = radarPosition == RadarPosition.FRESH
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    internal fun updateRadar(
        selection: RadarSelection?,
        status: RadarRuntimeStatus,
    ) {
        _state.update { previous ->
            val visibleSelection = selection.takeIf { previous.radarPositionFresh }
            previous.copy(
                radar = visibleSelection?.let {
                    RadarInfo(
                        title = it.record.title,
                        distanceText = distanceText(it.distanceMeters),
                        ahead = it.ahead,
                    )
                },
                radarStatus = status,
            )
        }
    }

    internal fun setRadarPosition(position: RadarPosition) {
        _state.update { previous ->
            if (previous.radarPosition == position) previous else previous.copy(
                radarPosition = position,
                radar = null,
            )
        }
    }

    fun distanceText(distanceMeters: Float): String {
        if (!distanceMeters.isFinite()) return ""
        val meters = distanceMeters.coerceAtLeast(0f)
        return if (meters >= METERS_IN_KM) {
            val km = meters / METERS_IN_KM
            String.format(java.util.Locale.US, "%.1f km", km)
        } else {
            "${(meters / 10f).roundToInt() * 10} m"
        }
    }

    private const val METERS_IN_KM = 1_000f
}

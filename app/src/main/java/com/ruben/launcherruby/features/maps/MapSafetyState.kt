package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.features.maps.radar.RadarSelection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

object MapSafetyState {

    data class RadarInfo(
        val title: String,
        val distanceText: String,
        val ahead: Boolean
    )

    @ConsistentCopyVisibility
    data class State internal constructor(
        val headingDegrees: Float? = null,
        val headingLabel: String = "--",
        val hasHeading: Boolean = false,
        val radar: RadarInfo? = null,
        internal val radarRecords: List<RadarRecord> = emptyList(),
        internal val radarSelection: RadarSelection? = null,
        internal val radarStatus: RadarRuntimeStatus = RadarRuntimeStatus.DISABLED,
        internal val radarPositionFresh: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun update(headingDegrees: Float?, hasHeading: Boolean, radar: RadarInfo?) {
        val normalized = headingDegrees?.let { ((it % FULL_CIRCLE) + FULL_CIRCLE) % FULL_CIRCLE }
        _state.update { previous ->
            previous.copy(
                headingDegrees = normalized,
                headingLabel = normalized?.let(::headingLabel) ?: "--",
                hasHeading = hasHeading,
                radar = radar
            )
        }
    }

    internal fun updateRadar(
        records: List<RadarRecord>,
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
                radarRecords = records,
                radarSelection = visibleSelection,
                radarStatus = status,
            )
        }
    }

    internal fun setRadarPositionFresh(fresh: Boolean) {
        _state.update { previous ->
            if (previous.radarPositionFresh == fresh) previous else previous.copy(
                radarPositionFresh = fresh,
                radar = if (fresh) previous.radar else null,
                radarSelection = if (fresh) previous.radarSelection else null,
            )
        }
    }

    fun distanceText(distanceMeters: Float): String =
        if (distanceMeters >= METERS_IN_KM) {
            val km = distanceMeters / METERS_IN_KM
            String.format(java.util.Locale.US, "%.1f km", km)
        } else {
            "${(distanceMeters / 10f).roundToInt() * 10} m"
        }

    private fun headingLabel(degrees: Float): String {
        val index = ((degrees + SECTOR_HALF) / SECTOR_SIZE).toInt() % LABELS.size
        return LABELS[index]
    }

    private const val FULL_CIRCLE = 360f
    private const val SECTOR_SIZE = 45f
    private const val SECTOR_HALF = SECTOR_SIZE / 2f
    private const val METERS_IN_KM = 1_000f
    private val LABELS = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
}

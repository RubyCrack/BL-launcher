package com.ruben.launcherruby.ui.main.location

internal interface SpeedLocationSource {
    fun start(
        intervalMs: Long,
        minDistanceMeters: Float,
        onSpeedMetersPerSecond: (Float) -> Unit
    )

    fun stop()
}

/** Owns speedometer state independently from Activity lifecycle and views. */
internal class MainSpeedController(
    private val locationSource: SpeedLocationSource
) {
    private var visible = false
    private var onSpeedText: ((String) -> Unit)? = null

    fun start(
        enabled: Boolean,
        visible: Boolean,
        onSpeedText: (String) -> Unit,
        intervalMs: Long = 1_000L,
        minDistanceMeters: Float = 0f
    ) {
        stop()
        if (!enabled) {
            onSpeedText("--")
            return
        }

        this.visible = visible
        this.onSpeedText = onSpeedText
        locationSource.start(intervalMs, minDistanceMeters) { speedMetersPerSecond ->
            if (this.visible) {
                this.onSpeedText?.invoke((speedMetersPerSecond * 3.6f).toInt().toString())
            }
        }
    }

    fun stop() {
        visible = false
        onSpeedText = null
        locationSource.stop()
    }
}

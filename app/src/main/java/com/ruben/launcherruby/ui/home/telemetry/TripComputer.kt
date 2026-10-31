package com.ruben.launcherruby.ui.home.telemetry

/** In-memory trip for covered CAN/OBD intervals; no persistence between sessions. */
class TripComputer {
    private var lastTickMillis = -1L
    private var lastSpeedKmh = -1
    private var powerRevision: Long? = 0L
    private var minimumSampleAtMs = 1L

    var distanceKm = 0.0
        private set
    var elapsedMillis = 0L
        private set
    val avgSpeedKmh: Double
        get() = if (elapsedMillis == 0L) 0.0 else distanceKm * 3_600_000.0 / elapsedMillis

    fun reset() {
        pause()
        distanceKm = 0.0
        elapsedMillis = 0L
    }

    /** Cut the interval without losing totals when Home pauses or speed becomes unavailable. */
    fun pause() {
        lastTickMillis = -1L
        lastSpeedKmh = -1
    }

    /** Called at 1 Hz even when the speed value remains unchanged. */
    fun tick(speedKmh: Int?, sampledAtMs: Long?, nowMillis: Long,
             powerAwake: Boolean = true, powerRevision: Long = 0L) {
        if (!powerAwake) {
            this.powerRevision = null
            pause()
            return
        }
        if (this.powerRevision != powerRevision) {
            this.powerRevision = powerRevision
            minimumSampleAtMs = nowMillis
            pause()
        }
        if (speedKmh == null || speedKmh < 0 || sampledAtMs == null ||
            sampledAtMs !in minimumSampleAtMs..nowMillis || nowMillis - sampledAtMs > MAX_INTERVAL_MS) {
            pause()
            return
        }
        val dtMillis = nowMillis - lastTickMillis
        if (lastTickMillis >= 0L && dtMillis in 1..MAX_INTERVAL_MS) {
            elapsedMillis += dtMillis
            distanceKm += (speedKmh.toDouble() + lastSpeedKmh) * 0.5 * dtMillis / 3_600_000.0
        }
        lastTickMillis = nowMillis
        lastSpeedKmh = speedKmh
    }

    private companion object {
        const val MAX_INTERVAL_MS = 5_000L
    }
}

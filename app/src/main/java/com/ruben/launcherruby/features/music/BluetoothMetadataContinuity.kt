package com.ruben.launcherruby.features.music

data class TrackMetadata(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L
) {
    val hasDisplayText: Boolean
        get() = title.isNotBlank() || artist.isNotBlank() || album.isNotBlank()
}

/** Resolves short A2DP metadata gaps without leaking a previous Bluetooth source. */
class BluetoothMetadataContinuity(private val ttlMs: Long) {
    private var lastValid = TrackMetadata()
    private var lastValidAtMs = 0L

    fun resolve(
        bluetoothActive: Boolean,
        mediaSession: TrackMetadata,
        oem: TrackMetadata,
        nowMs: Long
    ): TrackMetadata {
        if (!bluetoothActive) {
            reset()
            return mediaSession
        }
        val candidate = when {
            mediaSession.hasDisplayText -> mediaSession
            oem.hasDisplayText -> oem
            else -> TrackMetadata()
        }
        if (candidate.hasDisplayText) {
            lastValid = candidate
            lastValidAtMs = nowMs
            return candidate
        }
        return lastValid.takeIf {
            it.hasDisplayText && nowMs - lastValidAtMs < ttlMs
        } ?: TrackMetadata()
    }

    fun reset() {
        lastValid = TrackMetadata()
        lastValidAtMs = 0L
    }
}

package com.ruben.launcherruby.features.music.policy

data class TrackMetadata(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L
) {
    val hasDisplayText: Boolean
        get() = title.isNotBlank() || artist.isNotBlank() || album.isNotBlank()
}

enum class MetadataOrigin { MEDIA_SESSION, OEM_BLUETOOTH, OEM_LOCAL, CACHE, NONE }

internal fun MetadataOrigin.exposesMediaId(): Boolean =
    this == MetadataOrigin.MEDIA_SESSION || this == MetadataOrigin.OEM_LOCAL

data class ResolvedTrackMetadata(
    val metadata: TrackMetadata = TrackMetadata(),
    val origin: MetadataOrigin = MetadataOrigin.NONE
)

/** Resolves short A2DP metadata gaps without leaking a previous Bluetooth source. */
class BluetoothMetadataContinuity(private val ttlMs: Long) {
    private var lastValid = TrackMetadata()
    private var lastValidAtMs = 0L

    fun resolve(
        bluetoothActive: Boolean,
        mediaSession: TrackMetadata,
        oem: TrackMetadata,
        nowMs: Long
    ): ResolvedTrackMetadata {
        if (!bluetoothActive) {
            reset()
            return ResolvedTrackMetadata(
                metadata = mediaSession,
                origin = if (mediaSession.hasDisplayText) MetadataOrigin.MEDIA_SESSION else MetadataOrigin.NONE
            )
        }
        val candidate = when {
            mediaSession.hasDisplayText ->
                ResolvedTrackMetadata(mediaSession, MetadataOrigin.MEDIA_SESSION)
            oem.hasDisplayText ->
                ResolvedTrackMetadata(oem, MetadataOrigin.OEM_BLUETOOTH)
            else -> ResolvedTrackMetadata()
        }
        if (candidate.metadata.hasDisplayText) {
            lastValid = candidate.metadata
            lastValidAtMs = nowMs
            return candidate
        }
        val cached = lastValid.takeIf {
            it.hasDisplayText && (nowMs - lastValidAtMs) in 0L until ttlMs
        }
        return if (cached != null) {
            ResolvedTrackMetadata(cached, MetadataOrigin.CACHE)
        } else {
            reset()
            ResolvedTrackMetadata()
        }
    }

    internal val expiresAtMs: Long?
        get() = if (lastValid.hasDisplayText) lastValidAtMs + ttlMs else null

    fun reset() {
        lastValid = TrackMetadata()
        lastValidAtMs = 0L
    }
}

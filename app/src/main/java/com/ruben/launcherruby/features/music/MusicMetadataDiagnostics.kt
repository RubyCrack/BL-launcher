package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus

internal class MusicMetadataDiagnostics {
    private data class Event(
        val packageName: String,
        val origin: MetadataOrigin,
        val status: PlaybackStatus,
        val revision: Long,
        val titlePresent: Boolean,
        val artistPresent: Boolean,
        val nextKnown: Boolean
    )

    private var lastEvent: Event? = null
    private var sessionToken = -1L
    private var eventCount = 0

    fun event(token: Long, packageName: String, state: MusicManager.MusicState, revision: Long): String? {
        if (sessionToken != token) {
            sessionToken = token
            eventCount = 0
            clearLastEvent()
        }
        if (eventCount >= 120) return null

        val pkg = packageName.ifBlank { "--" }
        val titlePresent = state.titulo.isNotBlank()
        val artistPresent = state.artista.isNotBlank()
        val nextKnown = state.nextTrack != null
        val previous = lastEvent
        if (previous != null && previous.packageName == pkg &&
            previous.origin == state.metadataOrigin && previous.status == state.playbackStatus &&
            previous.revision == revision && previous.titlePresent == titlePresent &&
            previous.artistPresent == artistPresent && previous.nextKnown == nextKnown
        ) return null

        lastEvent = Event(pkg, state.metadataOrigin, state.playbackStatus, revision, titlePresent, artistPresent, nextKnown)
        eventCount++
        return "pkg=$pkg origin=${state.metadataOrigin} status=${state.playbackStatus} " +
            "revision=$revision titlePresent=$titlePresent artistPresent=$artistPresent nextKnown=$nextKnown"
    }

    fun clearLastEvent() {
        lastEvent = null
    }
}

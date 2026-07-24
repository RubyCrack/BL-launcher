package com.ruben.launcherruby.features.music

import android.graphics.Bitmap

data class MusicArtworkSource(
    val packageName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val revision: Long = 0L
)

data class MusicArtworkPublication(
    val source: MusicArtworkSource = MusicArtworkSource(),
    val state: MusicManager.MusicState = MusicManager.MusicState(),
    val artwork: Bitmap? = null
)

internal data class MusicArtworkBitmapIdentity(
    val instanceId: Int,
    val generationId: Int
)

internal data class MusicArtworkSemanticIdentity(
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String,
    val artwork: MusicArtworkBitmapIdentity?
)

internal class MusicArtworkRevisionState {
    private var lastIdentity: MusicArtworkSemanticIdentity? = null
    private var revision = 0L

    fun revisionFor(identity: MusicArtworkSemanticIdentity): Long {
        if (identity != lastIdentity) {
            revision++
            lastIdentity = identity
        }
        return revision
    }
}

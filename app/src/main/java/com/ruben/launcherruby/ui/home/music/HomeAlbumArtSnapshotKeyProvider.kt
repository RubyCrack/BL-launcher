package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey

internal class HomeAlbumArtSnapshotKeyProvider(
    private val activeProfile: () -> String,
    private val preferredPackage: () -> String
) {
    fun keyFor(sourcePackage: String): AlbumArtSnapshotKey = AlbumArtSnapshotKey(
        profileId = activeProfile(),
        packageName = sourcePackage.ifBlank(preferredPackage)
    )
}

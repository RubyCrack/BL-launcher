package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import com.ruben.launcherruby.features.music.MusicArtworkSource
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtAsyncCoordinatorTest {

    @Test fun replacingSnapshotReadCancelsFirstOperation() = runBlocking {
        val firstResult = CompletableDeferred<Bitmap?>()
        var reads = 0
        var firstCancelled = false
        val coordinator = coordinator(
            snapshotRead = {
                reads++
                if (reads == 1) {
                    try {
                        firstResult.await()
                    } finally {
                        firstCancelled = true
                    }
                } else {
                    null
                }
            }
        )

        coordinator.readSnapshot(key("spotify"), canDeliver = { true }) { }
        coordinator.readSnapshot(key("deezer"), canDeliver = { true }) { }
        yield()

        assertTrue(firstCancelled)
    }

    @Test fun duplicateRadioRequestStartsOnlyOneLoad() = runBlocking {
        val loading = CompletableDeferred<Drawable?>()
        var loads = 0
        val request = radioRequest(revision = 1L)
        val coordinator = coordinator(loadRadioIcon = { loads++; loading.await() })

        coordinator.requestRadioIcon(request, canDeliver = { true }) { }
        coordinator.requestRadioIcon(request, canDeliver = { true }) { }

        assertEquals(1, loads)
        assertTrue(loading.complete(null))
    }

    @Test fun destroyRejectsFallbackDelivery() = runBlocking {
        val delivered = mutableListOf<Unit>()
        val coordinator = coordinator()

        coordinator.scheduleFallback(60_000L, canDeliver = { true }) { delivered += Unit }
        coordinator.onDestroy()
        yield()

        assertTrue(delivered.isEmpty())
    }

    private fun coordinator(
        snapshotRead: suspend (AlbumArtSnapshotKey) -> Bitmap? = { null },
        snapshotWrite: suspend (AlbumArtSnapshotKey, Bitmap) -> Boolean = { _, _ -> false },
        cachedIcon: (String) -> Drawable? = { null },
        loadRadioIcon: suspend (String) -> Drawable? = { null }
    ) = HomeAlbumArtAsyncCoordinator(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        readSnapshotValue = snapshotRead,
        writeSnapshotValue = snapshotWrite,
        cachedRadioIcon = cachedIcon,
        loadRadioIconValue = loadRadioIcon
    )

    private fun key(packageName: String) =
        AlbumArtSnapshotKey("RUBEN", "com.example.$packageName")

    private fun radioRequest(revision: Long): HomeAlbumArtRadioRequest {
        val key = AlbumArtSnapshotKey("RUBEN", "com.jancar.radio")
        val source = MusicArtworkSource(
            packageName = "com.jancar.radio",
            title = "Radio",
            revision = revision
        )
        return HomeAlbumArtRadioRequest(
            packageName = source.packageName,
            key = key,
            publicationToken = HomeAlbumArtHandoffState.PublicationToken(source, key)
        )
    }
}

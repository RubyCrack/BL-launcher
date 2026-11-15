package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import com.ruben.launcherruby.features.music.MusicArtworkSource
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtAsyncCoordinatorTest {

    @Test fun replacingSnapshotReadCancelsFirstOperation() = runTest {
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

    @Test fun duplicateRadioRequestStartsOnlyOneLoad() = runTest {
        val loading = CompletableDeferred<Drawable?>()
        val started = CompletableDeferred<Unit>()
        var loads = 0
        val request = radioRequest(revision = 1L)
        val coordinator = coordinator(
            loadRadioIcon = {
                loads++
                started.complete(Unit)
                loading.await()
            }
        )

        coordinator.requestRadioIcon(request, canDeliver = { true }) { }
        coordinator.requestRadioIcon(request, canDeliver = { true }) { }

        started.await()
        assertEquals(1, loads)
        assertTrue(loading.complete(null))
    }

    @Test fun sameRadioLoadUsesLatestPublicationDeliveryWithoutRestarting() = runTest {
        val loading = CompletableDeferred<Drawable?>()
        val started = CompletableDeferred<Unit>()
        val delivered = CompletableDeferred<Unit>()
        val deliveredRevisions = mutableListOf<Long>()
        var loads = 0
        val coordinator = coordinator(
            loadRadioIcon = {
                loads++
                started.complete(Unit)
                loading.await()
            }
        )

        coordinator.requestRadioIcon(radioRequest(revision = 1L), canDeliver = { true }) {
            deliveredRevisions += 1L
        }
        coordinator.requestRadioIcon(radioRequest(revision = 2L), canDeliver = { true }) {
            deliveredRevisions += 2L
            delivered.complete(Unit)
        }

        started.await()
        assertEquals(1, loads)
        assertTrue(loading.complete(null))
        delivered.await()
        assertEquals(listOf(2L), deliveredRevisions)
    }

    @Test fun cancelSnapshotReadCancelsPendingOperation() = runTest {
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        val coordinator = coordinator(
            snapshotRead = {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        )

        coordinator.readSnapshot(key("spotify"), canDeliver = { true }) { }
        started.await()
        coordinator.cancelSnapshotRead()

        assertTrue(cancelled)
    }

    @Test fun trimMemoryCancelsPendingSnapshotRead() = runTest {
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        val coordinator = coordinator(
            snapshotRead = {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        )

        coordinator.readSnapshot(key("spotify"), canDeliver = { true }) { }
        started.await()
        coordinator.onTrimMemory()

        assertTrue(cancelled)
    }

    @Test fun cancelRadioIconRejectsLoadThatCompletesDuringCancellation() = runTest {
        val started = CompletableDeferred<Unit>()
        val delivered = mutableListOf<Drawable?>()
        val coordinator = coordinator(
            loadRadioIcon = {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } catch (_: CancellationException) {
                    null
                }
            }
        )

        coordinator.requestRadioIcon(radioRequest(revision = 1L), canDeliver = { true }) {
            delivered += it
        }
        started.await()
        coordinator.cancelRadioIcon()

        assertTrue(delivered.isEmpty())
    }

    @Test fun radioIconLoadLeavesLifecycleDispatcher() = runBlocking {
        val lifecycleDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "album-art-lifecycle")
        }.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + lifecycleDispatcher)
        val scopeThread = CompletableDeferred<String>()
        val loadThread = CompletableDeferred<String>()
        val delivered = CompletableDeferred<Unit>()
        try {
            scope.launch {
                scopeThread.complete(Thread.currentThread().name)
            }
            val coordinator = coordinator(
                scope = scope,
                loadRadioIcon = {
                    loadThread.complete(Thread.currentThread().name)
                    null
                }
            )

            coordinator.requestRadioIcon(radioRequest(revision = 1L), canDeliver = { true }) {
                delivered.complete(Unit)
            }

            assertNotEquals(scopeThread.await(), loadThread.await())
            delivered.await()
        } finally {
            lifecycleDispatcher.close()
        }
    }

    @Test fun destroyRejectsFallbackDelivery() = runTest {
        val delivered = mutableListOf<Unit>()
        val coordinator = coordinator()

        coordinator.scheduleFallback(60_000L, canDeliver = { true }) { delivered += Unit }
        coordinator.onDestroy()
        yield()

        assertTrue(delivered.isEmpty())
    }

    @Test fun destroyCancelsPendingRadioAndRejectsLaterRequests() = runTest {
        val started = CompletableDeferred<Unit>()
        var loads = 0
        val cancelled = CompletableDeferred<Unit>()
        val delivered = mutableListOf<Drawable?>()
        val coordinator = coordinator(
            loadRadioIcon = {
                loads++
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        )

        coordinator.requestRadioIcon(radioRequest(revision = 1L), canDeliver = { true }) {
            delivered += it
        }
        started.await()
        coordinator.onDestroy()
        coordinator.requestRadioIcon(radioRequest(revision = 2L), canDeliver = { true }) {
            delivered += it
        }
        cancelled.await()

        assertEquals(1, loads)
        assertTrue(delivered.isEmpty())
    }

    private fun coordinator(
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        snapshotRead: suspend (AlbumArtSnapshotKey) -> Bitmap? = { null },
        snapshotWrite: suspend (AlbumArtSnapshotKey, Bitmap) -> Boolean = { _, _ -> false },
        cachedIcon: (String) -> Drawable? = { null },
        loadRadioIcon: suspend (String) -> Drawable? = { null }
    ) = HomeAlbumArtAsyncCoordinator(
        scope = scope,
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

package com.ruben.launcherruby.features.music.artwork

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AlbumArtConversionFailureTest {
    @Test fun currentTrackKeepsArtworkThroughMissingAndPendingMetadata() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val first = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
        val replacement = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
        val result = CompletableDeferred<Bitmap?>()
        val processor = AlbumArtProcessor(workerDispatcher = dispatcher, deliveryDispatcher = dispatcher)
        fun metadata(id: String, uri: String? = null) = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, id)
            .apply { if (uri != null) putString(MediaMetadata.METADATA_KEY_ART_URI, uri) }
            .build()
        val read: suspend (List<String>) -> Bitmap? = { uris ->
            when (uris.single().substringAfterLast('/')) {
                "initial" -> first
                "replacement" -> result.await()
                else -> null
            }
        }
        try {
            val initial = metadata("track-a", "content://player/initial")
            val missing = metadata("track-a")
            val pending = metadata("track-a", "content://player/replacement")
            val broken = metadata("track-a", "content://player/missing")
            assertNull(processor.sessionArtwork(initial, this, loadUri = read))
            runCurrent()
            assertSame(first, processor.sessionArtwork(initial, this, loadUri = read))
            assertSame(first, processor.sessionArtwork(missing, this, loadUri = read))
            assertSame(first, processor.sessionArtwork(pending, this, loadUri = read))
            runCurrent()
            assertSame(first, processor.sessionArtwork(missing, this, loadUri = read))
            result.complete(replacement)
            runCurrent()
            assertSame(replacement, processor.sessionArtwork(missing, this, loadUri = read))
            assertSame(replacement, processor.sessionArtwork(broken, this, loadUri = read))
            runCurrent()
            assertSame(replacement, processor.sessionArtwork(broken, this, loadUri = read))
            assertNull(processor.sessionArtwork(metadata("track-b"), this, loadUri = read))
            assertNull(processor.currentArtwork)
        } finally {
            processor.reset()
            first.recycle()
            replacement.recycle()
        }
    }

    @Test fun repeatedMetadataDoesNotCancelTheSamePendingUri() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val result = CompletableDeferred<Bitmap>()
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
        val processor = AlbumArtProcessor(workerDispatcher = dispatcher, deliveryDispatcher = dispatcher)
        var loads = 0
        fun metadata() = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "track-a")
            .putString(MediaMetadata.METADATA_KEY_ART_URI, "content://player/cover")
            .build()
        val read: suspend (List<String>) -> Bitmap? = { loads++; result.await() }
        try {
            assertNull(processor.sessionArtwork(metadata(), this, loadUri = read))
            runCurrent()
            repeat(5) {
                assertNull(processor.sessionArtwork(metadata(), this, loadUri = read))
                runCurrent()
            }
            assertEquals(1, loads)
            result.complete(bitmap)
            runCurrent()
            assertSame(bitmap, processor.sessionArtwork(metadata(), this, loadUri = read))
            assertEquals(1, loads)
        } finally {
            processor.reset()
            bitmap.recycle()
        }
    }

    @Test fun freshMetadataDuringCooldownSchedulesOneRetry() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var nowMs = 1_000L
        val processor = AlbumArtProcessor(workerDispatcher = dispatcher, deliveryDispatcher = dispatcher).apply {
            elapsedRealtimeMs = { nowMs }
        }
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
        fun metadata() = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "track-a")
            .putString(MediaMetadata.METADATA_KEY_ART_URI, "content://player/cover")
            .build()
        var loads = 0
        val read: suspend (List<String>) -> Bitmap? = { if (++loads == 1) null else bitmap }
        try {
            processor.sessionArtwork(metadata(), this, loadUri = read)
            runCurrent()
            repeat(5) { processor.sessionArtwork(metadata(), this, loadUri = read) }
            runCurrent()
            assertEquals(1, loads)
            advanceTimeBy(AlbumArtProcessor.URI_RETRY_DELAY_MS - 1L)
            nowMs += AlbumArtProcessor.URI_RETRY_DELAY_MS - 1L
            runCurrent()
            assertEquals(1, loads)
            advanceTimeBy(1L)
            nowMs += 1L
            runCurrent()
            assertEquals(2, loads)
            assertSame(bitmap, processor.sessionArtwork(metadata(), this, loadUri = read))
        } finally {
            processor.reset()
            bitmap.recycle()
        }
    }

    @Test fun newMetadataDuringCooldownCancelsQueuedRetry() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var nowMs = 1_000L
        val processor = AlbumArtProcessor(workerDispatcher = dispatcher, deliveryDispatcher = dispatcher).apply {
            elapsedRealtimeMs = { nowMs }
        }
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
        fun metadata(id: String, uri: String) = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, id)
            .putString(MediaMetadata.METADATA_KEY_ART_URI, uri)
            .build()
        val requested = mutableListOf<List<String>>()
        val read: suspend (List<String>) -> Bitmap? = { uris ->
            requested += uris
            if (uris.single().endsWith("/b")) bitmap else null
        }
        try {
            processor.sessionArtwork(metadata("track-a", "content://player/a"), this, loadUri = read)
            runCurrent()
            processor.sessionArtwork(metadata("track-a", "content://player/a"), this, loadUri = read)
            runCurrent()
            processor.sessionArtwork(metadata("track-b", "content://player/b"), this, loadUri = read)
            advanceTimeBy(AlbumArtProcessor.URI_RETRY_DELAY_MS)
            nowMs += AlbumArtProcessor.URI_RETRY_DELAY_MS
            runCurrent()
            assertEquals(
                listOf(listOf("content://player/a"), listOf("content://player/b")),
                requested
            )
        } finally {
            processor.reset()
            bitmap.recycle()
        }
    }

    @Test fun disabledUriFallbackIgnoresMediaIdAndNeverLoadsUris() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rawA = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val rawB = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val outA = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
        val outB = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
        var conversions = 0
        var uriLoads = 0
        val processor = AlbumArtProcessor(
            workerDispatcher = dispatcher, deliveryDispatcher = dispatcher,
            processBitmap = { if (conversions++ == 0) outA else outB }
        )
        try {
            val metaA = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "same-id")
                .putString(MediaMetadata.METADATA_KEY_TITLE, "A")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, rawA)
                .build()
            val metaB = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "same-id")
                .putString(MediaMetadata.METADATA_KEY_TITLE, "B")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, rawB)
                .build()
            val uriOnly = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "uri-id")
                .putString(MediaMetadata.METADATA_KEY_ART_URI, "content://player/cover")
                .build()
            processor.sessionArtwork(metaA, this, allowUriFallback = false) { uriLoads++; null }
            runCurrent()
            assertSame(outA, processor.currentArtwork)
            assertEquals(1, conversions)
            // Same METADATA_KEY_MEDIA_ID with different title must reset and reprocess when allowUriFallback = false.
            processor.sessionArtwork(metaB, this, allowUriFallback = false) { uriLoads++; null }
            runCurrent()
            assertSame(outB, processor.currentArtwork)
            assertEquals(2, conversions)
            processor.sessionArtwork(uriOnly, this, allowUriFallback = false) { uriLoads++; null }
            runCurrent()
            assertEquals(0, uriLoads)
            assertNull(processor.currentArtwork)
        } finally {
            processor.reset()
            listOf(rawA, rawB, outA, outB).forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    @Test fun recycledInputReleasesMetadataAndAllowsAnotherRequest() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val raw = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val metadata = MediaMetadata.Builder().putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, raw).build()
        var attempts = 0
        val processor = AlbumArtProcessor(workerDispatcher = dispatcher, deliveryDispatcher = dispatcher,
            processBitmap = { input ->
                attempts++
                if (attempts == 1) input.recycle()
                null
            })
        try {
            processor.sessionArtwork(metadata, this) { null }
            runCurrent()
            val retained = processor.javaClass.getDeclaredField("ultimaCaratulaMetadata").apply { isAccessible = true }
            assertNull(retained.get(processor))
            assertFalse(processor.hasSettledArtwork)
            val replacement = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            try {
                processor.artwork(replacement, this)
                runCurrent()
                assertEquals(2, attempts)
            } finally { replacement.recycle() }
        } finally { processor.reset(); if (!raw.isRecycled) raw.recycle() }
    }

    @Test fun repeatedPublicationsOnlyRetryFailedConversionAfterResetOrBitmapChange() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0
        val processor = AlbumArtProcessor(
            workerDispatcher = dispatcher,
            deliveryDispatcher = dispatcher,
            processBitmap = {
                attempts++
                if (attempts == 1) throw OutOfMemoryError("Simulated allocation failure")
                null
            }
        )
        val first = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val second = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        try {
            assertNull(processor.artwork(first, this))
            runCurrent()
            repeat(5) {
                assertNull(processor.artwork(first, this))
                runCurrent()
            }
            assertEquals(1, attempts)

            processor.reset()
            assertNull(processor.artwork(first, this))
            runCurrent()
            assertEquals(2, attempts)

            assertNull(processor.artwork(second, this))
            runCurrent()
            assertEquals(3, attempts)
        } finally {
            processor.reset()
            first.recycle()
            second.recycle()
        }
    }

    @Test fun cancelledConversionCanBeRequestedAgain() = runTest {
        val worker = StandardTestDispatcher(testScheduler)
        val firstScope = CoroutineScope(coroutineContext + Job())
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        var attempts = 0
        val processor = AlbumArtProcessor(workerDispatcher = worker, deliveryDispatcher = worker,
            processBitmap = {
                attempts++
                firstScope.cancel()
                null
            }
        )
        try {
            processor.artwork(bitmap, firstScope)
            runCurrent()
            processor.artwork(bitmap, this)
            runCurrent()
            assertEquals(2, attempts)
        } finally {
            firstScope.cancel()
            processor.reset()
            bitmap.recycle()
        }
    }

    @Test fun clearedWeakReferenceDoesNotReusePreviousArtworkForNewBitmap() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val outputs = mutableListOf<Bitmap>()
        val processor = AlbumArtProcessor(
            workerDispatcher = dispatcher,
            deliveryDispatcher = dispatcher,
            processBitmap = { input ->
                input.copy(Bitmap.Config.RGB_565, false)!!.also(outputs::add)
            }
        )
        val first = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val second = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        try {
            assertNull(processor.artwork(first, this))
            runCurrent()
            val firstProcessed = processor.artwork(first, this)
            assertNotNull(firstProcessed)
            assertTrue(processor.hasSettledArtwork)

            @Suppress("UNCHECKED_CAST")
            val rawRef = processor.javaClass.getDeclaredField("ultimaCaratulaRaw")
                .apply { isAccessible = true }.get(processor) as java.lang.ref.WeakReference<Bitmap>
            rawRef.clear()

            assertNull(processor.artwork(second, this))
            runCurrent()
            val secondProcessed = processor.artwork(second, this)
            assertNotNull(secondProcessed)
            assertNotSame(firstProcessed, secondProcessed)
            assertEquals(2, outputs.size)
        } finally {
            processor.reset()
            outputs.forEach { if (!it.isRecycled) it.recycle() }
            first.recycle()
            second.recycle()
        }
    }

    @Test fun failedUriLoadSettlesAndClosesJobWithoutRetryingUntilReset() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var loads = 0
        val processor = AlbumArtProcessor(
            workerDispatcher = dispatcher,
            deliveryDispatcher = dispatcher
        )
        val uris = listOf("content://player/missing-art")
        try {
            assertNull(processor.artwork(null, this, uris) { loads++; null })
            assertFalse(processor.hasSettledArtwork)

            runCurrent()
            assertTrue("Failed URI load must close job and settle", processor.hasSettledArtwork)
            assertNull(processor.javaClass.getDeclaredField("job").apply { isAccessible = true }.get(processor))

            repeat(5) {
                assertNull(processor.artwork(null, this, uris) { loads++; null })
                runCurrent()
            }
            assertEquals(1, loads)

            processor.reset()
            assertFalse(processor.hasSettledArtwork)
            assertNull(processor.artwork(null, this, uris) { loads++; null })
            runCurrent()
            assertEquals(2, loads)
            assertTrue(processor.hasSettledArtwork)
        } finally {
            processor.reset()
        }
    }

    @Test fun scaleCatchesConversionFailureAndConvertScalesLargeBitmapsSafely() {
        val large = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
        val scaled = AlbumArtProcessor.convert(large)
        try {
            assertNotNull(scaled)
            assertEquals(AlbumArtProcessor.MAX_CARATULA_PX, scaled!!.width)
            assertEquals(320, scaled.height)
            assertEquals(Bitmap.Config.RGB_565, scaled.config)
        } finally {
            scaled?.recycle()
            large.recycle()
        }

        val base = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val failing = io.mockk.spyk(base)
        io.mockk.every { failing.copy(Bitmap.Config.RGB_565, false) } throws IllegalStateException("copy failed")

        val processor = AlbumArtProcessor()
        try {
            assertNull(processor.scale(failing))
        } finally {
            processor.reset()
            base.recycle()
        }
    }
}

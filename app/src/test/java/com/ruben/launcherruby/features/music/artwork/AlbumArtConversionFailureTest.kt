package com.ruben.launcherruby.features.music.artwork

import android.app.Application
import android.graphics.Bitmap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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
}

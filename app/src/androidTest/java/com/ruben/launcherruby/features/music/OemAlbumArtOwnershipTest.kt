package com.ruben.launcherruby.features.music

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.features.music.artwork.OemAlbumArtProcessor
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient.MediaMetadataSnapshot
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class OemAlbumArtOwnershipTest {
    private class Queued : CoroutineDispatcher() {
        val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.add(block) }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    @Test fun cancellationBeforeMainDeliveryRecyclesOnlyUnpublishedBitmaps() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        for (cancel in listOf(true, false)) {
            val worker = Queued()
            val main = Queued()
            val scope = CoroutineScope(SupervisorJob() + worker)
            val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
            val metadata = MediaMetadataSnapshot(artPixels = ByteArray(16), artWidth = 2, artHeight = 2)
            var callbacks = 0
            val processor = OemAlbumArtProcessor({ callbacks++ }, worker, main) { _, _, _ -> bitmap }
            try {
                instrumentation.runOnMainSync { processor.artwork(metadata, scope) }
                worker.drain()
                assertFalse(bitmap.isRecycled)
                assertTrue(main.tasks.isNotEmpty())
                instrumentation.runOnMainSync {
                    if (cancel) processor.reset()
                    main.drain()
                }
                worker.drain()
                assertEquals(if (cancel) 0 else 1, callbacks)
                assertEquals(cancel, bitmap.isRecycled)
                if (!cancel) instrumentation.runOnMainSync {
                    assertSame(bitmap, processor.artwork(metadata, scope))
                    processor.reset()
                    assertFalse("A published image may still be displayed", bitmap.isRecycled)
                }
            } finally {
                instrumentation.runOnMainSync { processor.reset(); main.drain() }
                scope.cancel()
                worker.drain()
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }
}

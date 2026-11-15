package com.ruben.launcherruby.features.music.artwork

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class AlbumArtAsyncProcessingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun uriFallbackLoadsOnceAndBitmapTakesPriority() = withFixture {
        var loads = 0
        val uris = listOf("content://player/art/42")
        val load: suspend (List<String>) -> Bitmap? = { loads++; bitmap(Color.BLUE).also { outputs += it } }
        onMain { processor.artwork(null, scope, uris, load) }
        flush()
        onMain { repeat(5) { assertSame(outputs.single(), processor.artwork(null, scope, uris, load)) } }
        assertEquals(1, loads)
        onMain { processor.artwork(raw, scope, uris, load) }
        flush()
        assertEquals(1, loads)
        onMain { assertEquals(Color.RED, processor.artwork(raw, scope, uris, load)!!.getPixel(0, 0)) }
    }

    @Test fun uriFailureDoesNotRetryOnEveryPlaybackPublication() = withFixture {
        var loads = 0
        val load: suspend (List<String>) -> Bitmap? = { loads++; null }
        val uris = listOf("content://player/missing")
        onMain { processor.artwork(null, scope, uris, load) }
        flush()
        onMain { repeat(10) { assertNull(processor.artwork(null, scope, uris, load)) } }
        flush()
        assertEquals(1, loads)
        onMain { processor.reset(); processor.artwork(null, scope, uris, load) }
        flush()
        assertEquals(2, loads)
    }

    @Test fun replacedUriAndProfileResetCannotDeliverOldImages() = withFixture {
        val load: suspend (List<String>) -> Bitmap? = { bitmap(Color.BLUE).also { outputs += it } }
        onMain { processor.artwork(null, scope, listOf("content://player/A"), load) }
        worker.drain()
        onMain { processor.artwork(null, scope, listOf("content://player/B"), load) }
        flush()
        assertTrue(outputs.first().isRecycled)
        assertEquals(1, callbacks)
        onMain {
            processor.artwork(null, scope, listOf("content://player/C"), load)
        }
        worker.drain()
        onMain { processor.reset() }
        flush()
        assertTrue(outputs.last().isRecycled)
        assertEquals(1, callbacks)
    }

    @Test fun tenTrackChangesSerializeConversionAndOnlyDeliverLatest() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val delivered = CountDownLatch(1)
        val overlap = CountDownLatch(1)
        val active = AtomicInteger()
        val conversions = AtomicInteger()
        val callbacks = AtomicInteger()
        val outputs = ConcurrentLinkedQueue<Bitmap>()
        val failures = ConcurrentLinkedQueue<Throwable>()
        val inputs = List(10) { bitmap(if (it == 9) Color.BLUE else Color.RED) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, error -> failures.add(error); delivered.countDown() })
        val processor = AlbumArtProcessor(onReady = {
            callbacks.incrementAndGet()
            delivered.countDown()
        }, processBitmap = { input ->
            if (active.incrementAndGet() > 1) overlap.countDown()
            try {
                if (conversions.incrementAndGet() == 1) {
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
                input.copy(Bitmap.Config.RGB_565, false)!!.also { outputs.add(it) }
            } finally { active.decrementAndGet() }
        })
        try {
            onMain { processor.artwork(inputs.first(), scope) }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            onMain { inputs.drop(1).forEach { processor.artwork(it, scope) } }
            assertFalse("Obsolete native conversion still running", overlap.await(100, TimeUnit.MILLISECONDS))
            release.countDown()
            assertTrue(delivered.await(5, TimeUnit.SECONDS))
            runBlocking { scope.coroutineContext[Job]!!.children.toList().joinAll() }
            assertTrue(failures.toString(), failures.isEmpty())
            assertEquals(2, conversions.get())
            assertEquals(1, callbacks.get())
            assertTrue(outputs.first().isRecycled)
            onMain {
                val latest = processor.artwork(inputs.last(), scope)!!
                assertSame(outputs.last(), latest)
                assertEquals(Color.BLUE, latest.getPixel(0, 0))
            }
            assertTrue(inputs.none { it.isRecycled })
        } finally {
            release.countDown()
            onMain { processor.reset() }
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            outputs.forEach { if (!it.isRecycled) it.recycle() }
            inputs.forEach { it.recycle() }
        }
    }

    @Test fun tenQueuedRequestsSkipAllNineObsoleteConversions() = withFixture {
        val replacements = List(9) { bitmap(Color.BLUE) }
        try {
            onMain {
                processor.artwork(raw, scope)
                replacements.forEach { processor.artwork(it, scope) }
            }
            flush()
            assertEquals(1, outputs.size)
            assertEquals(1, callbacks)
            onMain { assertSame(outputs.single(), processor.artwork(replacements.last(), scope)) }
        } finally { replacements.forEach { it.recycle() } }
    }

    @Test fun conversionDoesNotBlockMainAndDeliveryReturnsToMain() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val delivered = CountDownLatch(1)
        val failures = ConcurrentLinkedQueue<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, failure -> failures.add(failure); delivered.countDown() })
        val raw = bitmap()
        var output: Bitmap? = null
        val processor = AlbumArtProcessor(onReady = {
            assertSame(Looper.getMainLooper(), Looper.myLooper())
            delivered.countDown()
        }, processBitmap = { input ->
            assertNotSame("Pixel conversion must leave Main", Looper.getMainLooper(), Looper.myLooper())
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            input.copy(Bitmap.Config.RGB_565, false).also { output = it }
        })
        try {
            onMain { assertNull(processor.artwork(raw, scope)) }
            assertTrue("Worker did not start", started.await(5, TimeUnit.SECONDS))
            onMain { assertNull(processor.artwork(raw, scope)) }
            release.countDown()
            assertTrue("No delivery", delivered.await(5, TimeUnit.SECONDS))
            assertTrue(failures.toString(), failures.isEmpty())
            onMain { assertSame(output, processor.artwork(raw, scope)) }
        } finally {
            release.countDown()
            onMain { processor.reset() }
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            output?.recycle()
            raw.recycle()
        }
    }

    @Test fun pendingAndCompletedRequestsDeduplicateByIdentityAndGeneration() = withFixture {
        onMain { repeat(20) { assertNull(processor.artwork(raw, scope)) } }
        flush()
        assertEquals(1, outputs.size)
        assertEquals(1, callbacks)
        onMain { repeat(20) { assertSame(outputs.single(), processor.artwork(raw, scope)) } }
        raw.eraseColor(Color.BLUE)
        onMain { assertNull(processor.artwork(raw, scope)) }
        flush()
        assertEquals(2, outputs.size)
        assertEquals(Color.BLUE, outputs.last().getPixel(0, 0))
        assertFalse(outputs.first().isRecycled)
    }

    @Test fun replacementBeforeDeliveryRecyclesOnlyObsoletePrivateOutput() = withFixture {
        onMain { processor.artwork(raw, scope) }
        worker.drain()
        val replacement = bitmap(Color.BLUE)
        try {
            onMain { assertNull(processor.artwork(replacement, scope)) }
            flush()
            assertEquals(1, callbacks)
            assertTrue(outputs.first().isRecycled)
            assertFalse(raw.isRecycled)
            assertFalse(replacement.isRecycled)
            onMain { assertSame(outputs.last(), processor.artwork(replacement, scope)) }
        } finally { replacement.recycle() }
    }

    @Test fun mutationBeforeDeliveryCannotPublishAnOlderGeneration() = withFixture {
        onMain { processor.artwork(raw, scope) }
        worker.drain()
        raw.eraseColor(Color.BLUE)
        flush()
        assertEquals(0, callbacks)
        assertTrue(outputs.single().isRecycled)
        onMain { assertNull(processor.artwork(raw, scope)) }
        flush()
        assertEquals(1, callbacks)
        assertEquals(Color.BLUE, outputs.last().getPixel(0, 0))
    }

    @Test fun nullResetAndScopeCancellationRejectPendingDelivery() {
        for (retire in 0..2) withFixture {
            onMain { processor.artwork(raw, scope) }
            worker.drain()
            onMain {
                when (retire) {
                    0 -> assertNull(processor.artwork(null, scope))
                    1 -> processor.reset()
                    else -> scope.cancel()
                }
            }
            flush()
            assertEquals(0, callbacks)
            assertTrue(outputs.single().isRecycled)
            assertFalse(raw.isRecycled)
        }
    }

    @Test fun resetFromReadyCallbackDoesNotRecycleTransferredOutput() = withFixture {
        processor = AlbumArtProcessor({ callbacks++; processor.reset() }, worker, main, ::convert)
        onMain { processor.artwork(raw, scope) }
        flush()
        assertEquals(1, callbacks)
        assertFalse(outputs.single().isRecycled)
        assertFalse(raw.isRecycled)
    }

    @Test fun nonCooperativeConversionFinishingAfterRetirementIsRecycled() {
        for (cancelScope in listOf(false, true)) withFixture {
            processor = AlbumArtProcessor({ callbacks++ }, worker, main) {
                onMain { if (cancelScope) scope.cancel() else processor.reset() }
                convert(it)
            }
            onMain { processor.artwork(raw, scope) }
            flush()
            assertEquals(0, callbacks)
            assertTrue(outputs.single().isRecycled)
            assertFalse(raw.isRecycled)
        }
    }

    @Test fun conversionFailuresDoNotPublishOrLoopAndLaterRequestCanRecover() {
        for (failure in listOf(IllegalArgumentException(), IllegalStateException(),
            RuntimeException("Canvas: trying to use a recycled bitmap"), OutOfMemoryError(),
            CancellationException("Retired artwork"))) withFixture {
            var fail = true
            processor = AlbumArtProcessor({ callbacks++ }, worker, main) {
                if (fail) throw failure else convert(it)
            }
            onMain { processor.artwork(raw, scope) }
            flush()
            assertEquals(0, callbacks)
            assertTrue(outputs.isEmpty())
            assertTrue(failures.toString(), failures.isEmpty())
            onMain { fail = false; assertNull(processor.artwork(raw, scope)) }
            flush()
            if (failure !is CancellationException) {
                assertEquals(0, callbacks)
                onMain { processor.reset(); assertNull(processor.artwork(raw, scope)) }
                flush()
            }
            assertEquals(1, callbacks)
        }
    }

    @Test fun recycledInputIsAbsentAndLargeArtworkKeepsAspectRatio() = withFixture {
        val recycled = bitmap().apply { recycle() }
        onMain { assertNull(processor.artwork(recycled, scope)) }
        flush()
        assertTrue(outputs.isEmpty())
        val large = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888)
        processor = AlbumArtProcessor({ callbacks++ }, worker, main)
        var result: Bitmap? = null
        try {
            onMain { assertNull(processor.artwork(large, scope)) }
            flush()
            onMain { result = processor.artwork(large, scope) }
            assertEquals(640, result!!.width)
            assertEquals(400, result!!.height)
            assertEquals(Bitmap.Config.RGB_565, result!!.config)
            onMain { processor.reset() }
            assertFalse(result!!.isRecycled)
        } finally { result?.recycle(); large.recycle() }
    }

    private inner class Fixture {
        val worker = Queued()
        val main = Queued()
        val failures = mutableListOf<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + worker + CoroutineExceptionHandler { _, error -> failures += error })
        val raw = bitmap()
        val outputs = mutableListOf<Bitmap>()
        var callbacks = 0
        var processor = AlbumArtProcessor({ callbacks++ }, worker, main, ::convert)
        fun convert(input: Bitmap): Bitmap = input.copy(Bitmap.Config.RGB_565, false)!!.also { outputs += it }
        fun flush() { worker.drain(); onMain { main.drain() }; worker.drain() }
        fun close() {
            onMain { processor.reset(); scope.cancel(); main.drain() }
            worker.drain()
            outputs.forEach { if (!it.isRecycled) it.recycle() }
            raw.recycle()
        }
    }

    private fun withFixture(test: Fixture.() -> Unit) {
        val fixture = Fixture()
        try { fixture.test() } finally { fixture.close() }
    }

    private class Queued : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.add(block) }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private fun bitmap(color: Int = Color.RED) = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(color) }
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}

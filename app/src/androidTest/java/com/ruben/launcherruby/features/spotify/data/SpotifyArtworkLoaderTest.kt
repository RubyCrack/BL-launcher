package com.ruben.launcherruby.features.spotify.data

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpotifyArtworkLoaderTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun newLoadWaitsForProfileDiskPurge() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocker = launch(DispatcherProvider.storage) {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val transport = Transport(image(16, 16))
        val loader = SpotifyArtworkLoader(context, transport)
        try {
            loader.invalidate("PAPA")
            val load = async { loader.load("PAPA", 2L, URL, 128) }
            delay(100)
            assertTrue(transport.requests.isEmpty())
            release.countDown()
            val bitmap = withTimeout(3_000L) { load.await() }
            assertNotNull(bitmap)
            bitmap?.recycle()
            assertEquals(1, transport.requests.size)
        } finally {
            release.countDown()
            blocker.join()
        }
    }

    @Test fun sampledImageIsCachedByProfileGenerationAndSizeWithoutCredentials() = runBlocking {
        val transport = Transport(image(1024, 768))
        val loader = SpotifyArtworkLoader(context, transport)
        val owned = mutableListOf<Bitmap>()
        try {
            val first = loader.load("PAPA", 1L, URL, 128)!!.also(owned::add)
            assertEquals(128, first.width)
            assertEquals(96, first.height)
            assertSame(first, loader.load("PAPA", 1L, URL, 128))
            assertEquals(1, transport.requests.size)
            assertNull(transport.requests.single().header("Authorization"))
            val second = loader.load("PAPA", 2L, URL, 128)!!.also(owned::add)
            assertNotSame(first, second)
            val other = loader.load("RUBEN", 2L, URL, 128)!!.also(owned::add)
            assertNotSame(second, other)
            val larger = loader.load("RUBEN", 2L, URL, 256)!!.also(owned::add)
            assertEquals(256, larger.width)
            assertEquals(4, transport.requests.size)
        } finally { owned.forEach { it.recycle() } }
    }

    @Test fun unsafeUrlsAndInvalidImagesUsePlaceholderWithoutUnboundedRetries() = runBlocking {
        val transport = Transport(ByteArray(32))
        val loader = SpotifyArtworkLoader(context, transport)
        for (url in listOf("http://i.scdn.co/image/test", "https://scdn.co.evil.test/image/test",
            "https://evilscdn.co/image/test", "https://api.spotify.com/image/test", "https://user:pass@i.scdn.co/image/test",
            "https://i.scdn.co:444/image/test", "invalid")) {
            assertNull(loader.load("PAPA", 1L, url, 128))
        }
        assertTrue(transport.requests.isEmpty())
        assertNull(loader.load("PAPA", 1L, URL, 128))
        assertEquals(1, transport.requests.size)
        assertNull(loader.load("PAPA", 1L, URL, 128))
        assertEquals(2, transport.requests.size)
        val oversized = Transport(ByteArray(2 * 1024 * 1024 + 1))
        assertNull(SpotifyArtworkLoader(context, oversized).load("PAPA", 1L, URL, 128))
    }

    @Test fun callerCancellationCancelsTheNetworkCall() = runBlocking {
        val transport = Transport(image(16, 16), manual = true)
        val loader = SpotifyArtworkLoader(context, transport)
        val job = async { loader.load("PAPA", 1L, URL, 128) }
        val pending = withTimeout(2_000L) { transport.pending.receive() }
        job.cancel()
        job.join()
        assertTrue(pending.call.isCanceled())
        transport.reply(pending)
        assertTrue(job.isCancelled)
    }

    @Test fun profileInvalidationDiscardsAnAlreadyDeliveredLateResponse() = runBlocking {
        val transport = Transport(image(16, 16), manual = true)
        val loader = SpotifyArtworkLoader(context, transport)
        val old = async { loader.load("PAPA", 1L, URL, 128) }
        val pending = withTimeout(2_000L) { transport.pending.receive() }
        loader.invalidate("PAPA")
        assertTrue(pending.call.isCanceled())
        transport.reply(pending) // A dequeued callback can still arrive after Call.cancel().
        assertNull(old.await())
        val current = async { loader.load("PAPA", 2L, URL, 128) }
        transport.reply(withTimeout(2_000L) { transport.pending.receive() })
        val bitmap = current.await()!!
        try { assertEquals(2, transport.requests.size) } finally { bitmap.recycle() }
    }

    @Test fun inFlightArtworkCanStillDisplayButCannotRefillTrimmedCache() = runBlocking {
        val transport = Transport(image(16, 16), manual = true)
        val loader = SpotifyArtworkLoader(context, transport)
        var displayed: Bitmap? = null
        var refreshed: Bitmap? = null
        try {
            val first = async { loader.load("PAPA", 1L, URL, 128) }
            val pending = withTimeout(2_000L) { transport.pending.receive() }
            loader.trimMemory()
            transport.reply(pending)
            displayed = first.await()!!
            assertFalse(displayed.isRecycled)
            val second = async { loader.load("PAPA", 1L, URL, 128) }
            transport.reply(withTimeout(2_000L) { transport.pending.receive() })
            refreshed = second.await()!!
            assertNotSame(displayed, refreshed)
            assertSame(refreshed, loader.load("PAPA", 1L, URL, 128))
            assertEquals(2, transport.requests.size)
            assertFalse(displayed.isRecycled)
        } finally {
            displayed?.takeUnless(Bitmap::isRecycled)?.recycle()
            refreshed?.takeUnless(Bitmap::isRecycled)?.recycle()
        }
    }

    @Test fun memoryEvictionDoesNotRecycleImagesStillHeldByTheUi() = runBlocking {
        val transport = Transport(image(512, 512))
        val loader = SpotifyArtworkLoader(context, transport)
        val owned = mutableListOf<Bitmap>()
        try {
            val first = loader.load("PAPA", 1L, URL, 512)!!.also(owned::add)
            for (index in 1..12) {
                owned += loader.load("PAPA", 1L, "$URL-$index", 512)!!
            }
            assertFalse(first.isRecycled)
            assertEquals(512, first.width)
            val reloaded = loader.load("PAPA", 1L, URL, 512)!!.also(owned::add)
            assertNotSame(first, reloaded)
            loader.invalidate("PAPA")
            assertFalse(reloaded.isRecycled)
        } finally { owned.forEach { if (!it.isRecycled) it.recycle() } }
    }

    @Test fun invalidProfileOrNonPositiveSizeReturnsNullWithoutNetworkRequest() = runBlocking {
        val transport = Transport(image(16, 16))
        val loader = SpotifyArtworkLoader(context, transport)
        assertNull(loader.load("UNKNOWN", 1L, URL, 128))
        assertNull(loader.load("", 1L, URL, 128))
        assertNull(loader.load("PAPA", 1L, URL, 0))
        assertNull(loader.load("PAPA", 1L, URL, -64))
        assertTrue(transport.requests.isEmpty())
    }

    private fun image(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        return try { ByteArrayOutputStream().use { stream ->
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)); stream.toByteArray()
        } } finally { bitmap.recycle() }
    }

    private class Transport(private val bytes: ByteArray, private val manual: Boolean = false) : Call.Factory {
        val requests = CopyOnWriteArrayList<Request>()
        val pending = Channel<Pending>(Channel.UNLIMITED)
        class Pending(val call: FakeCall, val callback: Callback)
        inner class FakeCall(private val request: Request) : Call {
            @Volatile private var cancelled = false
            override fun request() = request
            override fun execute(): Response = error("Synchronous network is forbidden")
            override fun enqueue(responseCallback: Callback) {
                val next = Pending(this, responseCallback)
                if (manual) pending.trySend(next) else reply(next)
            }
            override fun cancel() { cancelled = true }
            override fun isExecuted() = true
            override fun isCanceled() = cancelled
            override fun timeout() = Timeout()
            override fun clone(): Call = newCall(request)
        }
        override fun newCall(request: Request): Call = FakeCall(request).also { requests += request }
        fun reply(pending: Pending) {
            pending.callback.onResponse(pending.call, Response.Builder().request(pending.call.request())
                .protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(bytes.toResponseBody("image/png".toMediaType())).build())
        }
    }

    private companion object { const val URL = "https://i.scdn.co/image/test" }
}

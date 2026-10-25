package com.ruben.launcherruby.features.music.artwork

import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionArtworkLoaderTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun deniedUriFallsThroughAndLocalImageIsBoundedOffMain() = runBlocking {
        val file = File.createTempFile("session-cover", ".png", context.cacheDir)
        val raw = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { assertTrue(raw.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val opened = mutableListOf<String>()
            val loader = SessionArtworkLoader(context) { uri, _ ->
                assertNotSame(Looper.getMainLooper(), Looper.myLooper())
                opened += uri.lastPathSegment!!
                if (uri.lastPathSegment == "denied") throw SecurityException("denied")
                AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length())
            }
            val result = loader.load("PAPA", 1, listOf("content://player/denied", "content://player/cover"))!!
            try {
                assertEquals(listOf("denied", "cover"), opened)
                assertEquals(640, result.width)
                assertEquals(400, result.height)
                assertEquals(Bitmap.Config.RGB_565, result.config)
            } finally { result.recycle() }
        } finally { raw.recycle(); file.delete() }
    }

    @Test fun oversizedOrInvalidLocalImageIsRejectedWithoutRetrying() = runBlocking {
        val file = File.createTempFile("invalid-cover", ".bin", context.cacheDir)
        var opens = 0
        val loader = SessionArtworkLoader(context) { _, _ ->
            opens++
            AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length())
        }
        try {
            file.writeBytes(ByteArray(2 * 1024 * 1024 + 1))
            assertNull(loader.load("PAPA", 1, listOf("content://player/cover")))
            file.writeBytes(byteArrayOf(1, 2, 3))
            assertNull(loader.load("PAPA", 1, listOf("content://player/cover")))
            assertNull(loader.load("PAPA", 1, listOf("file:/cover", "https://localhost/cover")))
            assertEquals(2, opens)
        } finally { file.delete() }
    }

    @Test fun cancellationSignalsAnOpeningProvider() = runBlocking {
        val opened = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val loader = SessionArtworkLoader(context) { _, signal ->
            signal.setOnCancelListener { cancelled.countDown() }
            opened.countDown()
            check(cancelled.await(5, TimeUnit.SECONDS))
            signal.throwIfCanceled()
            null
        }
        val job = async { loader.load("PAPA", 1, listOf("content://player/slow")) }
        try {
            withContext(Dispatchers.IO) { assertTrue(opened.await(5, TimeUnit.SECONDS)) }
            job.cancelAndJoin()
            assertEquals(0L, cancelled.count)
        } finally { job.cancelAndJoin() }
    }

    @Test fun spotifyHttpsMetadataIsUsedWhenTheGenericUriIsUnsupported() {
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_ART_URI, "spotify:image:opaque")
            .putString("com.spotify.music.extra.ART_HTTPS_URI", "https://i.scdn.co/image/42")
            .putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, "content://player/fallback").build()
        assertEquals(listOf("https://i.scdn.co/image/42", "content://player/fallback"), SessionArtworkLoader.uris(metadata))
    }
}

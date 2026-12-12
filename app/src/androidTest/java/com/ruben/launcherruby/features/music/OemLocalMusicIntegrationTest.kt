package com.ruben.launcherruby.features.music

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.artwork.OemAlbumArtProcessor
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OemLocalMusicIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun binderMetadataFeedsMusicAndArtworkWithoutANotificationSessionAndClearsOnSourceChange() = runBlocking {
        val f = fixture()
        try {
            f.media("USB A", pixels())
            f.play(3, 2_000, 10_000)
            val state = withTimeout(5_000L) { f.manager.state.first { it.titulo == "USB A" && it.reproduciendo } }
            assertEquals("Artist", state.artista)
            assertEquals(10_000L, state.duracion)
            assertEquals(2_000L, state.posicion)
            assertEquals(MetadataOrigin.OEM_LOCAL, state.metadataOrigin)
            onMain { assertEquals("com.jancar.music", f.manager.getPaqueteActivo()); assertFalse(f.manager.esRadioActiva()) }
            val artwork = withTimeout(5_000L) { f.manager.artworkPublicationFlow.first { it.artwork != null } }.artwork!!
            assertEquals(2, artwork.width)
            f.media("USB B", null)
            assertEquals(0, JancarMediaSourceClient.metadata.value.durationMs)
            assertEquals(0, JancarMediaSourceClient.metadata.value.positionMs)
            f.play(2, 3_000, 20_000)
            withTimeout(5_000L) { f.manager.state.first { it.titulo == "USB B" && !it.reproduciendo && it.duracion == 20_000L } }
            f.source(MediaSourceCatalog.SOURCE_RADIO)
            f.play(3, 9_000, 20_000) // A late local-player event must not replace the active radio.
            assertEquals("", JancarMediaSourceClient.metadata.value.name)
            assertNull(JancarMediaSourceClient.metadata.value.artPixels)
            withTimeout(5_000L) { f.manager.state.first { it.metadataOrigin != MetadataOrigin.OEM_LOCAL } }
            Unit
        } finally { f.close() }
    }

    @Test fun accSuspendAndResumeRetainsTheCurrentCallbackAndClearsOldMetadata() = runBlocking {
        val f = fixture()
        val context = instrumentation.targetContext
        try {
            val callback = f.binder.callback!!
            f.media("Before sleep", null)
            assertEquals("Before sleep", JancarMediaSourceClient.metadata.value.name)

            onMain { JancarMediaSourceClient.setPowerAwake(context, false) }
            f.media("During sleep", null)
            assertEquals("", JancarMediaSourceClient.metadata.value.name)

            onMain { JancarMediaSourceClient.setPowerAwake(context, true) }
            f.media("After wake", null)
            assertSame(callback, f.binder.callback)
            assertEquals("After wake", JancarMediaSourceClient.metadata.value.name)
        } finally {
            onMain { JancarMediaSourceClient.setPowerAwake(context, true) }
            f.close()
        }
    }

    @Test fun binderLossAndReplacementRejectOldCallbacks() = runBlocking {
        val f = fixture()
        try {
            f.media("Old owner", pixels())
            val old = f.binder.callback!!
            onMain {
                f.binder.die()
                (field(f.controller, "reconnect") as ServiceReconnectController).connected()
            }
            send(old, 2) { writeInt(0); writeInt(3); writeInt(1); writeInt(100) }
            assertEquals(-1, JancarMediaSourceClient.metadata.value.mediaType)
            val replacement = FakeMediaBinder()
            f.install(replacement)
            f.source(0)
            send(old, 2) { writeInt(0); writeInt(3); writeInt(99); writeInt(100) }
            assertEquals(-1, JancarMediaSourceClient.metadata.value.mediaType)
            send(replacement.callback!!, 2) { writeInt(0); writeInt(2); writeInt(4); writeInt(100) }
            assertEquals(4, JancarMediaSourceClient.metadata.value.positionMs)
            assertEquals("", JancarMediaSourceClient.metadata.value.name)
        } finally { f.close() }
    }

    @Test fun independentAndroidSessionStillWinsOverTheLocalPlayer() = runBlocking {
        val f = fixture()
        val session = MediaSession(instrumentation.targetContext, "independent-player")
        try {
            session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Android song").build())
            session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 10L, 1f).build())
            onMain {
                val connection = (field(f.manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
                val controller = MediaController(instrumentation.targetContext, session.sessionToken)
                set(connection, "activeController", controller)
                @Suppress("UNCHECKED_CAST")
                (field(connection, "warmedTokens") as MutableSet<android.media.session.MediaSession.Token>).add(session.sessionToken)
                set(connection, "snapshot", com.ruben.launcherruby.features.music.session.MusicSessionSnapshot.read(controller, null))
            }
            f.media("USB must not win", null)
            f.play(3, 0, 1_000)
            withTimeout(5_000L) { f.manager.state.first { it.titulo == "Android song" } }
            assertEquals(MetadataOrigin.MEDIA_SESSION, f.manager.state.value.metadataOrigin)
        } finally { f.close(); session.release() }
    }

    @Test fun rawArtworkIsDecodedScaledAndInvalidBuffersAreRejected() {
        val bitmap = OemAlbumArtProcessor.decode(2, 2, pixels())!!
        try { assertEquals(Color.RED, bitmap.getPixel(0, 0)) } finally { bitmap.recycle() }
        assertNull(OemAlbumArtProcessor.decode(2, 2, ByteArray(15)))
        assertNull(OemAlbumArtProcessor.decode(Int.MAX_VALUE, Int.MAX_VALUE, ByteArray(4)))
        val large = OemAlbumArtProcessor.decode(1024, 1, ByteArray(4096))!!
        try { assertEquals(640, large.width) } finally { large.recycle() }
    }

    @Test fun pendingArtworkCannotPublishAfterItsOwnerResets() = runBlocking {
        var callbacks = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val processor = OemAlbumArtProcessor(onReady = { callbacks++ })
        try {
            onMain {
                processor.artwork(JancarMediaSourceClient.MediaMetadataSnapshot(artPixels = pixels(), artWidth = 2, artHeight = 2), scope)
                processor.reset()
            }
            delay(150L)
            assertEquals(0, callbacks)
        } finally { scope.cancel() }
    }

    private fun fixture(): Fixture = onMain { Fixture() }
    private fun <T> onMain(action: () -> T): T {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return action()
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return result!!.getOrThrow()
    }
    private fun pixels(): ByteArray {
        val raw = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        return try {
            raw.eraseColor(Color.RED)
            ByteBuffer.allocate(16).also(raw::copyPixelsToBuffer).array()
        } finally { raw.recycle() }
    }
    @Suppress("UNCHECKED_CAST")
    private inner class Fixture {
        val controller = field(JancarMediaSourceClient, "connectionController")!!
        private val originalSource = JancarMediaSourceClient.source.value
        private val originalMetadata = JancarMediaSourceClient.metadata.value
        private val snapshots = field(JancarMediaSourceClient, "_snapshot") as MutableStateFlow<JancarMediaSourceClient.MediaSourceSnapshot>
        private val originalSnapshot = snapshots.value
        private val originalRegistration = field(JancarMediaSourceClient, "registeredCallback")
        private val originallyBound = field(controller, "bound")
        val binder = FakeMediaBinder()
        private val context = IsolatedContext(instrumentation.targetContext)
        val manager: MusicManager
        init {
            assumeTrue("Do not replace a real OEM connection", field(controller, "binder") == null)
            (field(controller, "reconnect") as ServiceReconnectController).connected()
            source(MediaSourceCatalog.SOURCE_NONE)
            install(binder)
            source(MediaSourceCatalog.SOURCE_MUSIC)
            manager = MusicManager(context, ProfilePrefsManager(context))
            manager.iniciar()
        }
        fun install(owner: FakeMediaBinder) = onMain {
            set(controller, "bound", true)
            assertEquals(true, method(controller, "installBinder", IBinder::class.java).invoke(controller, owner))
            assertEquals(true, method(JancarMediaSourceClient, "registerInfoCallback", IBinder::class.java).invoke(JancarMediaSourceClient, owner))
        }
        fun source(value: Int) = onMain {
            method(JancarMediaSourceClient, "publishSource", Int::class.javaPrimitiveType!!, String::class.java, java.lang.Long::class.java)
                .invoke(JancarMediaSourceClient, value, "test", null)
        }
        fun media(title: String, pixels: ByteArray?) = send(binder.callback!!, 1) {
            writeInt(0); writeString(title); writeString("Artist"); writeInt(if (pixels == null) 0 else 2)
            writeInt(if (pixels == null) 0 else 2); writeByteArray(pixels); writeInt(if (title.endsWith("B")) 2 else 1)
            writeInt(10); writeInt(0)
        }
        fun play(state: Int, position: Int, duration: Int) = send(binder.callback!!, 2) {
            writeInt(0); writeInt(state); writeInt(position); writeInt(duration)
        }
        fun close() = onMain {
            manager.liberar()
            (field(controller, "binder") as? FakeMediaBinder)?.die()
            (field(controller, "reconnect") as ServiceReconnectController).connected()
            set(controller, "bound", originallyBound)
            set(JancarMediaSourceClient, "registeredCallback", originalRegistration)
            (field(JancarMediaSourceClient, "_source") as MutableStateFlow<Int>).value = originalSource
            (field(JancarMediaSourceClient, "_metadata") as MutableStateFlow<JancarMediaSourceClient.MediaMetadataSnapshot>).value = originalMetadata
            snapshots.value = originalSnapshot
            context.clear()
        }
    }
    private class FakeMediaBinder : Binder() {
        var callback: IBinder? = null
        private var recipient: IBinder.DeathRecipient? = null
        override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) {
            this.recipient = recipient
        }
        override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean {
            if (this.recipient !== recipient) return false
            this.recipient = null
            return true
        }
        fun die() { recipient?.binderDied() }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jancar.services.media.IMedia")
            when (code) { 5 -> callback = data.readStrongBinder(); 6 -> { if (data.readStrongBinder() === callback) callback = null } }
            reply!!.writeNoException()
            return true
        }
    }
    private fun send(callback: IBinder, code: Int, args: Parcel.() -> Unit) {
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken("com.jancar.services.media.IMediaInfoCallback")
            data.args()
            assertTrue(callback.transact(code, data, reply, 0))
            reply.readException()
        } finally { data.recycle(); reply.recycle() }
    }
    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)
    private fun set(owner: Any, name: String, value: Any?) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(owner, value)
    private fun method(owner: Any, name: String, vararg params: Class<*>) = owner.javaClass.getDeclaredMethod(name, *params).apply { isAccessible = true }
    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val prefix = "OemMusic_${UUID.randomUUID()}_"
        private val names = mutableSetOf<String>()
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? {
            if (name == Context.MEDIA_SESSION_SERVICE) throw SecurityException("Notification listener unavailable in fixture")
            return super.getSystemService(name)
        }
        @Synchronized override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = prefix + name; names += isolated
            return baseContext.getSharedPreferences(isolated, mode)
        }
        fun clear() { names.forEach { baseContext.deleteSharedPreferences(it) } }
    }
}

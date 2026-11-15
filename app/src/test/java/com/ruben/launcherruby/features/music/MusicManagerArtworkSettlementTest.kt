package com.ruben.launcherruby.features.music

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.artwork.AlbumArtProcessor
import com.ruben.launcherruby.features.music.artwork.SessionArtworkLoader
import com.ruben.launcherruby.features.music.session.MusicSessionSnapshot
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import io.mockk.every
import io.mockk.spyk
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MusicManagerArtworkSettlementTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var manager: MusicManager
    private lateinit var session: MediaSession
    private lateinit var controller: MediaController
    private lateinit var sourceFlow: MutableStateFlow<Int>
    private var currentMetadata: MediaMetadata? = null
    private var originalSource = MediaSourceCatalog.SOURCE_NONE

    @Suppress("UNCHECKED_CAST")
    @Before
    fun setUp() {
        sourceFlow = field(JancarMediaSourceClient, "_source") as MutableStateFlow<Int>
        originalSource = sourceFlow.value
        sourceFlow.value = MediaSourceCatalog.SOURCE_NONE
        manager = MusicManager(context, ProfilePrefsManager(context))
        setField(manager, "paquetePreferidoCache", MusicPreferredPackageCache({ "player" }, {}))
        session = MediaSession(context, "artwork-settlement-test")
        val playingState = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0L, 1f).build()
        currentMetadata = null
        controller = spyk(MediaController(context, session.sessionToken)) {
            every { packageName } returns "com.spotify.music"
            every { playbackState } returns playingState
            every { metadata } answers { currentMetadata }
            every { queue } returns emptyList()
        }
        val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
        setField(connection, "activeController", controller)
    }

    @After
    fun tearDown() {
        manager.liberar()
        session.release()
        sourceFlow.value = originalSource
    }

    @Test
    fun `track change releases settled metadata and replaces artwork`() = runTest {
        val outputs = mutableListOf<Bitmap>()
        val scope = installDeterministicProcessor { input ->
            input.copy(Bitmap.Config.RGB_565, false)!!.also(outputs::add)
        }
        val firstRaw = bitmap(Color.BLUE)
        val secondRaw = bitmap(Color.GREEN)
        try {
            currentMetadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Song 1")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, firstRaw)
                .build()

            publishCurrentState()
            assertNotNull("In-flight conversion retains metadata against Binder copies", currentRetainedMetadata())
            assertNull(manager.artworkPublicationFlow.value.artwork)

            runCurrent()
            publishCurrentState()
            val firstPublished = manager.artworkPublicationFlow.value.artwork
            assertNotNull(firstPublished)
            assertNull("Settled artwork must release retained MediaMetadata", currentRetainedMetadata())

            publishCurrentState()
            assertSame(firstPublished, manager.artworkPublicationFlow.value.artwork)
            assertNull(currentRetainedMetadata())
            assertEquals(1, outputs.size)

            currentMetadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Song 2")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, secondRaw)
                .build()
            triggerMetadataChanged()
            assertNull(currentRetainedMetadata())

            publishCurrentState()
            assertNotNull(currentRetainedMetadata())
            assertNull(manager.artworkPublicationFlow.value.artwork)

            runCurrent()
            publishCurrentState()
            val secondPublished = manager.artworkPublicationFlow.value.artwork
            assertNotNull(secondPublished)
            assertNotSame(firstPublished, secondPublished)
            assertNull(currentRetainedMetadata())
            assertEquals(2, outputs.size)
        } finally {
            scope.cancel()
            outputs.forEach { if (!it.isRecycled) it.recycle() }
            firstRaw.recycle()
            secondRaw.recycle()
        }
    }

    @Test
    fun `late artwork after artless metadata is read and then releases metadata`() = runTest {
        val outputs = mutableListOf<Bitmap>()
        val scope = installDeterministicProcessor { input ->
            input.copy(Bitmap.Config.RGB_565, false)!!.also(outputs::add)
        }
        val lateRaw = bitmap(Color.RED)
        try {
            currentMetadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Late Art Song")
                .build()

            publishCurrentState()
            assertEquals("Late Art Song", manager.state.value.titulo)
            assertNull(manager.artworkPublicationFlow.value.artwork)
            assertNull("Artless metadata must not be pinned in albumArtMetadata", currentRetainedMetadata())

            // Simulate late artwork arriving on the controller even before or without a separate reset
            currentMetadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Late Art Song")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, lateRaw)
                .build()

            publishCurrentState()
            assertNotNull("In-flight late artwork retains metadata until settled", currentRetainedMetadata())
            assertNull(manager.artworkPublicationFlow.value.artwork)

            runCurrent()
            publishCurrentState()
            val published = manager.artworkPublicationFlow.value.artwork
            assertNotNull(published)
            assertNull("Settled late artwork releases retained MediaMetadata", currentRetainedMetadata())
            assertEquals(1, outputs.size)
        } finally {
            scope.cancel()
            outputs.forEach { if (!it.isRecycled) it.recycle() }
            lateRaw.recycle()
        }
    }

    @Test
    fun `failed conversion settles releases metadata and retries when replacement art arrives`() = runTest {
        var attempts = 0
        val outputs = mutableListOf<Bitmap>()
        val scope = installDeterministicProcessor { input ->
            attempts++
            if (attempts == 1) null
            else input.copy(Bitmap.Config.RGB_565, false)!!.also(outputs::add)
        }
        val raw = bitmap(Color.YELLOW)
        try {
            currentMetadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Broken Art Song")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, raw)
                .build()

            publishCurrentState()
            assertNotNull(currentRetainedMetadata())

            runCurrent()
            publishCurrentState()
            assertEquals(1, attempts)
            assertNull(manager.artworkPublicationFlow.value.artwork)
            assertNull("Failed conversion is settled and must release retained MediaMetadata", currentRetainedMetadata())

            repeat(3) {
                publishCurrentState()
                runCurrent()
            }
            assertEquals("Settled failure must not re-read or retry on subsequent ticks", 1, attempts)
            assertNull(currentRetainedMetadata())

            val replacement = bitmap(Color.MAGENTA)
            try {
                currentMetadata = MediaMetadata.Builder(currentMetadata!!)
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, replacement).build()
                triggerMetadataChanged()
                publishCurrentState()
                runCurrent()
                publishCurrentState()
                assertEquals(2, attempts)
                assertNotNull(manager.artworkPublicationFlow.value.artwork)
                assertNull(currentRetainedMetadata())
            } finally { replacement.recycle() }
        } finally {
            scope.cancel()
            outputs.forEach { if (!it.isRecycled) it.recycle() }
            raw.recycle()
        }
    }

    @Test
    fun `failed uri load settles releases metadata and does not rebuild uri list on subsequent ticks`() = runTest {
        val scope = installDeterministicProcessor { null }
        val processor = field(manager, "albumArt") as AlbumArtProcessor
        val loader = SessionArtworkLoader(context) { _, _ -> null }
        setField(manager, "sessionArtworkLoader\$delegate", lazyOf(loader))
        val metadataSpy = spyk(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "URI Song")
                .putString(MediaMetadata.METADATA_KEY_ART_URI, "content://missing.player/art/1")
                .build()
        )
        var uriReads = 0
        every { metadataSpy.getString(MediaMetadata.METADATA_KEY_ART_URI) } answers {
            uriReads++
            "content://missing.player/art/1"
        }
        try {
            currentMetadata = metadataSpy

            publishCurrentState()
            assertEquals(1, uriReads)
            assertNotNull("In-flight URI request retains metadata until delivery settles", currentRetainedMetadata())

            for (attempt in 1..20) {
                runCurrent()
                if (processor.hasSettledArtwork) break
                Thread.sleep(10)
            }
            assertEquals(true, processor.hasSettledArtwork)
            assertNull("Failed URI delivery must release retained MediaMetadata immediately", currentRetainedMetadata())

            repeat(3) {
                publishCurrentState()
                runCurrent()
            }
            assertEquals("Settled URI failure must not rebuild URI candidates on later ticks", 1, uriReads)
            assertNull(currentRetainedMetadata())
        } finally {
            scope.cancel()
        }
    }

    private fun TestScope.installDeterministicProcessor(
        processBitmap: (Bitmap) -> Bitmap?
    ): CoroutineScope {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        setField(manager, "scope", workerScope)
        setField(
            manager,
            "albumArt",
            AlbumArtProcessor(
                onReady = {},
                workerDispatcher = dispatcher,
                deliveryDispatcher = dispatcher,
                processBitmap = processBitmap
            )
        )
        return workerScope
    }

    private fun publishCurrentState() {
        val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
        setField(connection, "snapshot", MusicSessionSnapshot(metadata = currentMetadata, playback = controller.playbackState))
        val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
        MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(manager, generation)
    }

    @Suppress("UNCHECKED_CAST")
    private fun triggerMetadataChanged() {
        val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
        val changed = field(connection, "onMetadataChanged") as (MediaController?) -> Unit
        changed(field(connection, "activeController") as MediaController)
    }

    private fun currentRetainedMetadata(): MediaMetadata? =
        field(field(manager, "albumArt")!!, "ultimaCaratulaMetadata") as MediaMetadata?

    private fun bitmap(color: Int): Bitmap =
        Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any?) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }
}

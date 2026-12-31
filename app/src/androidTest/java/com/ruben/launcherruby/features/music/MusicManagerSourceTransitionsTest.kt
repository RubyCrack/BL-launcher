package com.ruben.launcherruby.features.music

import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.media.MediaMetadata
import android.graphics.Bitmap
import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.music.packageinfo.*
import com.ruben.launcherruby.features.music.playback.MusicOptimisticPlaybackCoordinator
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.policy.playbackIdentity
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.features.music.session.MusicNativeSourceCoordinator
import com.ruben.launcherruby.features.music.session.MusicSessionSnapshot
import com.ruben.launcherruby.features.music.queue.NextTrack
import com.ruben.launcherruby.features.music.artwork.AlbumArtProcessor
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(AndroidJUnit4::class)
class MusicManagerSourceTransitionsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var manager: MusicManager
    private lateinit var source: MutableStateFlow<Int>
    private var originalSource = MediaSourceCatalog.SOURCE_NONE

    @Test fun continuousMetadataPublishesBeforeTheSourceFallsSilent() {
        var session: MediaSession? = null
        val observed = mutableSetOf<String>()
        try {
            onMain {
                val created = MediaSession(instrumentation.targetContext, "continuous-metadata")
                session = created
                created.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
                val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
                activateSession(connection, MediaController(instrumentation.targetContext, created.sessionToken))
                val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
                MusicManager::class.java.getDeclaredMethod("startPublication", Long::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(manager, generation)
            }
            repeat(8) { index ->
                onMain {
                    session!!.setMetadata(MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, "Track $index").build())
                    val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
                    @Suppress("UNCHECKED_CAST")
                    val changed = field(connection, "onMetadataChanged") as (MediaController?) -> Unit
                    val controller = field(connection, "activeController") as MediaController
                    seedFixture(connection, controller)
                    changed(controller)
                }
                Thread.sleep(150)
                onMain { manager.state.value.titulo.takeIf { it.startsWith("Track ") }?.let(observed::add) }
            }
            assertTrue("Metadata must publish while callbacks keep arriving: $observed", observed.size >= 3)
        } finally { onMain { manager.liberar(); session?.release() } }
    }

    @Test fun uriOnlySessionPublishesArtworkWithoutAnotherMetadataEvent() {
        val context = instrumentation.targetContext
        val directory = java.io.File(context.filesDir, "updates").apply { mkdirs() }
        val file = java.io.File.createTempFile("session-art-", ".png", directory)
        val raw = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
        val delivered = CountDownLatch(1)
        val result = AtomicReference<Bitmap?>()
        val observer = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var session: MediaSession? = null
        try {
            file.outputStream().use { assertTrue(raw.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.updater", file)
            onMain {
                val created = MediaSession(context, "uri-only-artwork")
                session = created
                created.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "URI track")
                    .putString(MediaMetadata.METADATA_KEY_ART_URI, uri.toString()).build())
                created.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
                val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
                activateSession(connection, MediaController(context, created.sessionToken))
                val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
                MusicManager::class.java.getDeclaredMethod("startPublication", Long::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(manager, generation)
                observer.launch {
                    manager.artworkPublicationFlow.collect { publication ->
                        publication.artwork?.let { result.set(it); delivered.countDown() }
                    }
                }
                MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(manager, generation)
                assertNull(manager.artworkPublicationFlow.value.artwork)
            }
            assertTrue(delivered.await(5, TimeUnit.SECONDS))
            assertEquals(640, result.get()!!.width)
            assertEquals(android.graphics.Color.BLUE, result.get()!!.getPixel(0, 0))
        } finally {
            onMain { observer.cancel(); manager.liberar(); session?.release() }
            result.get()?.recycle(); raw.recycle(); file.delete()
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Before fun setUp() = onMain {
        val context = instrumentation.targetContext
        source = field(JancarMediaSourceClient, "_source") as MutableStateFlow<Int>
        originalSource = source.value
        source.value = MediaSourceCatalog.SOURCE_NONE
        manager = MusicManager(context, ProfilePrefsManager(context))
        setField(manager, "paquetePreferidoCache", MusicPreferredPackageCache({ "player" }, {}))
    }

    @After fun tearDown() = onMain {
        manager.liberar()
        source.value = originalSource
    }

    @Test fun sessionArtworkIsPublishedAfterWorkerCompletionWithoutAnotherSessionEvent() {
        val delivered = CountDownLatch(1)
        val replaced = CountDownLatch(1)
        val received = AtomicReference<Bitmap?>()
        val published = ConcurrentLinkedQueue<Bitmap>()
        val observer = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val raw = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888)
            .apply { eraseColor(android.graphics.Color.BLUE) }
        var session: MediaSession? = null
        try {
            onMain {
                val created = MediaSession(instrumentation.targetContext, "async-artwork-publication")
                session = created
                created.setMetadata(MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "Worker artwork")
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, raw).build())
                created.setPlaybackState(PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, 0L, 1f).build())
                val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
                activateSession(connection, MediaController(instrumentation.targetContext, created.sessionToken))
                val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
                MusicManager::class.java.getDeclaredMethod("startPublication", Long::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(manager, generation)
                observer.launch {
                    manager.artworkPublicationFlow.collect { publication ->
                        publication.artwork?.let {
                            received.set(it)
                            published.add(it)
                            delivered.countDown()
                            if (it.getPixel(0, 0) == android.graphics.Color.RED) replaced.countDown()
                        }
                    }
                }
                MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(manager, generation)
                assertEquals("Worker artwork", manager.state.value.titulo)
                assertNull("First publication must not wait for pixels", manager.artworkPublicationFlow.value.artwork)
            }
            assertTrue("Worker completion must request a fresh publication", delivered.await(5, TimeUnit.SECONDS))
            val artwork = received.get()!!
            // MediaSession may already downscale before transferring metadata through Binder.
            assertTrue(artwork.width in 1..640)
            assertEquals(artwork.width * 5, artwork.height * 8)
            assertEquals(Bitmap.Config.RGB_565, artwork.config)
            assertEquals(android.graphics.Color.BLUE, artwork.getPixel(0, 0))
            onMain {
                val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
                val publish = MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
                    .apply { isAccessible = true }
                repeat(3) {
                    publish.invoke(manager, generation)
                    assertSame("Binder copies must not restart conversion", artwork, manager.artworkPublicationFlow.value.artwork)
                }
                val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
                @Suppress("UNCHECKED_CAST")
                val changed = field(connection, "onMetadataChanged") as (MediaController?) -> Unit
                val controller = field(connection, "activeController") as MediaController

                session!!.setMetadata(MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "Worker artwork").build())
                seedFixture(connection, controller)
                changed(controller)
                publish.invoke(manager, generation)
                assertSame("Partial metadata must keep the published cover", artwork, manager.artworkPublicationFlow.value.artwork)

                raw.eraseColor(android.graphics.Color.RED)
                session!!.setMetadata(MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "Worker artwork")
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, raw).build())
                seedFixture(connection, controller)
                changed(controller)
                publish.invoke(manager, generation)
                assertSame("Keep the published cover until its replacement is ready", artwork, manager.artworkPublicationFlow.value.artwork)
            }
            assertTrue("Metadata callback must replace artwork even with identical text", replaced.await(5, TimeUnit.SECONDS))
            assertFalse(artwork.isRecycled)
            onMain { manager.liberar() }
            assertFalse("Published artwork may still be displayed after release", artwork.isRecycled)
            assertFalse(raw.isRecycled)
        } finally {
            onMain { observer.cancel(); manager.liberar(); session?.release() }
            published.toSet().forEach { it.recycle() }
            raw.recycle()
        }
    }

    @Test fun startupReadinessCannotOverrideItsConfiguredReturnOrCancelSecondApp() = onMain {
        val session = MediaSession(instrumentation.targetContext, "startup-return")
        try {
            session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0L, 1f).build())
            val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
            activateSession(connection, MediaController(instrumentation.targetContext, session.sessionToken))
            val ready = mutableListOf<String>()
            manager.onAutoResumeReady = { ready += it }
            manager.markStartupAutoLaunch(instrumentation.targetContext.packageName)
            assertTrue(ready.isEmpty())
            manager.markAutoResumeLaunch(instrumentation.targetContext.packageName)
            assertEquals(listOf(instrumentation.targetContext.packageName), ready)
        } finally { session.release() }
    }

    @Test fun homeReturnSuppressesLateReadinessWithoutDroppingPlaybackRetry() = onMain {
        val ready = mutableListOf<String>()
        manager.onAutoResumeReady = { ready += it }
        manager.markAutoResumeLaunch("player")
        manager.cancelAutoResumeReturn()
        val controller = field(manager, "autoResumeController") as com.ruben.launcherruby.features.music.session.MusicAutoResumeController
        assertTrue(controller.hasPendingRequests())
        controller.evaluate(com.ruben.launcherruby.features.music.session.MusicAutoResumeSession(
            "player", true, false, false, {}
        ))
        assertTrue(ready.isEmpty())
        assertFalse(controller.hasPendingRequests())
    }

    @Test fun disabledAutoResumeDoesNotSendPlayToAPausedSession() = onMain {
        val context = instrumentation.targetContext
        val prefs = ProfilePrefsManager(context)
        val enabled = prefs.getBoolean(Prefs.Key.AUTO_RESUME, Prefs.Default.AUTO_RESUME)
        val session = MediaSession(context, "startup-paused")
        try {
            session.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY)
                .setState(PlaybackState.STATE_PAUSED, 0L, 0f).build())
            val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
            activateSession(connection, MediaController(context, session.sessionToken))
            prefs.putBoolean(Prefs.Key.AUTO_RESUME, false)
            assertFalse(manager.tryResumePackageInBackground(context.packageName))
            prefs.putBoolean(Prefs.Key.AUTO_RESUME, true)
            assertTrue(manager.tryResumePackageInBackground(context.packageName))
        } finally {
            prefs.putBoolean(Prefs.Key.AUTO_RESUME, enabled)
            session.release()
        }
    }

    @Test fun openingDrawerCancelsOldPlaybackRequestsAndLateReadiness() = onMain {
        val prefs = ProfilePrefsManager(instrumentation.targetContext)
        val hadAutoResume = prefs.getBoolean(Prefs.Key.AUTO_RESUME, Prefs.Default.AUTO_RESUME)
        prefs.putBoolean(Prefs.Key.AUTO_RESUME, true)
        try {
            val ready = mutableListOf<String>()
            var plays = 0
            manager.onAutoResumeReady = { ready += it }
            manager.markStartupAutoLaunch("player")
            val controller = field(manager, "autoResumeController") as com.ruben.launcherruby.features.music.session.MusicAutoResumeController
            assertTrue(controller.hasPendingRequests())
            val preferred = manager.paquetePreferido

            manager.cancelPendingAutoResume()
            controller.evaluate(com.ruben.launcherruby.features.music.session.MusicAutoResumeSession(
                "player", false, true, false, { plays++ }
            ))
            controller.evaluate(com.ruben.launcherruby.features.music.session.MusicAutoResumeSession(
                "player", true, false, false, {}
            ))
            assertEquals(0, plays)
            assertTrue(ready.isEmpty())
            assertFalse(controller.hasPendingRequests())
            assertEquals(preferred, manager.paquetePreferido)
        } finally {
            prefs.putBoolean(Prefs.Key.AUTO_RESUME, hadAutoResume)
        }
    }

    @Test fun nativeStartupDoesNotArmReturnButExplicitSelectionStillDoes() = onMain {
        source.value = MediaSourceCatalog.SOURCE_RADIO
        val ready = mutableListOf<String>()
        manager.onAutoResumeReady = { ready += it }
        val native = field(manager, "nativeSourceCoordinator") as MusicNativeSourceCoordinator
        val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
        val snapshot = com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient.RadioSnapshot(freqRaw = 100_300)
        manager.markStartupAutoLaunch("com.jancar.radio")
        native.onRadioSnapshotChanged(generation, snapshot)
        assertTrue(ready.isEmpty())
        manager.markAutoResumeLaunch("com.jancar.radio")
        native.onRadioSnapshotChanged(generation, snapshot)
        assertEquals(listOf("com.jancar.radio"), ready)
    }

    @Test fun nativeRadioWithoutSessionDispatchesBothStationDirections() = onMain {
        source.value = MediaSourceCatalog.SOURCE_RADIO
        val backend = RecordingTransport()
        var nowMs = 1000L
        setField(manager, "transportController", MusicTransportController(backend, 600L) { nowMs })
        assertTrue(manager.esRadioActiva())
        manager.siguiente()
        nowMs += 601L
        manager.anterior()
        assertEquals(listOf(true, false), backend.seeks)
        assertEquals(0, backend.skips)
    }

    @Test fun pendingFallbackCannotReplaceNewSession() = onMain {
        val runner = queueFallback()
        val session = MediaSession(instrumentation.targetContext, "fallback-transition")
        try {
            val connection = field(manager, "sessionConnectionController\$delegate") as Lazy<*>
            activateSession(connection.value!!, MediaController(instrumentation.targetContext, session.sessionToken))
            publishTrack("New session")
            runner.drain()
            assertEquals("New session", manager.state.value.titulo)
            assertTrue(manager.state.value.reproduciendo)
        } finally {
            session.release()
        }
    }

    @Test fun pendingFallbackCannotReplaceNewOemSource() = onMain {
        val runner = queueFallback()
        source.value = MediaSourceCatalog.SOURCE_BT_MUSIC
        publishTrack("Bluetooth track")
        runner.drain()
        assertEquals("Bluetooth track", manager.state.value.titulo)
    }

    @Test fun pendingFallbackCannotPublishForPreviousPreferredPackage() = onMain {
        val runner = queueFallback()
        manager.paquetePreferido = "another.player"
        publishTrack("Current preference")
        runner.drain()
        assertEquals("Current preference", manager.state.value.titulo)
    }

    @Test fun profileSwitchWithSamePreferredPackageRetiresPendingContext() = onMain {
        manager.liberar()
        val prefix = "music_context_${System.nanoTime()}_"
        val isolated = object : ContextWrapper(instrumentation.targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
        }
        val prefs = ProfilePrefsManager(isolated)
        manager = MusicManager(isolated, prefs)
        setField(manager, "paquetePreferidoCache", MusicPreferredPackageCache({ "player" }, {}))
        try {
            val runner = queueFallback()
            val optimism = field(manager, "optimisticPlaybackCoordinator") as MusicOptimisticPlaybackCoordinator
            publishTrack("Previous profile")
            optimism.applyOptimism(true)
            optimism.togglePlayPause { target -> assertFalse(target()); true }
            val previous = field(manager, "playbackContextRevision") as Long
            prefs.setActiveProfile("RUBEN")
            manager.synchronizeActiveProfile()
            assertTrue((field(manager, "playbackContextRevision") as Long) > previous)
            assertTrue(optimism.applyOptimism(true))
            assertNull(field(optimism, "optimisticRollbackJob"))
            publishTrack("Current profile")
            runner.drain()
            assertEquals("Current profile", manager.state.value.titulo)
        } finally {
            manager.liberar()
            for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben"))
                isolated.deleteSharedPreferences(prefix + name)
        }
    }

    @Test fun seekRejectsContextChangeBeforeStatePublication() = runBlocking(Dispatchers.Main.immediate) {
        val expected = MusicManager.MusicState(duracion = 300_000, soportaSeek = true)
        val backend = RecordingTransport()
        setField(manager, "transportController", MusicTransportController(backend, 600L) { 1_000L })
        publishTrack("Old source")
        source.value = MediaSourceCatalog.SOURCE_BT_MUSIC
        assertFalse(manager.seekTo(200_000L, expected))
        assertTrue(backend.positions.isEmpty())
    }

    @Test fun oemPublicationDoesNotBorrowControllerArtworkOrMediaId() = onMain {
        val session = MediaSession(instrumentation.targetContext, "mixed-metadata-origin")
        val raw = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val processed = Bitmap.createBitmap(8, 8, Bitmap.Config.RGB_565)
        var conversions = 0
        val processor = com.ruben.launcherruby.features.music.artwork.AlbumArtProcessor(
            workerDispatcher = Dispatchers.Unconfined, deliveryDispatcher = Dispatchers.Unconfined,
            processBitmap = { conversions++; processed }
        )
        val previousProcessor = field(manager, "albumArt")
        setField(manager, "albumArt", processor)
        try {
            val artOnly = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "late-controller-id")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, raw).build()
            val controller = MediaController(instrumentation.targetContext, session.sessionToken)
            val resolver = MusicPlaybackSnapshotResolver(3_000L)
            fun snapshot(title: String) = resolver.resolve(MusicPlaybackSnapshotResolver.Input(
                sourceInput = MediaSourceResolver.Input(false, true, false, true, true),
                hasController = true, playbackState = PlaybackState.STATE_PLAYING, bluetoothConnected = true,
                mediaSessionMetadata = TrackMetadata(), oemBluetoothMetadata = TrackMetadata(title = title, durationMs = 30_000),
                originalArtistRaw = null, fallbackArtist = "", position = 0L, playbackSpeed = 1f,
                positionUpdatedAtMs = 0L, transportActions = 256L, shuffleMode = null, repeatMode = null, nowMs = 1_000L
            ))
            val publish = manager.javaClass.getDeclaredMethod("publicarEstadoControlador", Long::class.javaPrimitiveType,
                MediaController::class.java, MusicAppProfile::class.java, MusicPlaybackSnapshotResolver.Snapshot::class.java,
                String::class.java, NextTrack::class.java, MediaMetadata::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }
            val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
            val firstSnapshot = snapshot("A")
            assertEquals(MetadataOrigin.OEM_BLUETOOTH, firstSnapshot.metadataOrigin)
            publish.invoke(manager, generation, controller, null, firstSnapshot, "stale-controller-id", null, artOnly, source.value)
            val first = manager.state.value
            assertEquals("", first.mediaId)
            publish.invoke(manager, generation, controller, null, snapshot("B"), "stale-controller-id", null, artOnly, source.value)
            assertNotEquals(first.playbackIdentity(), manager.state.value.playbackIdentity())
            publish.invoke(manager, generation, controller, null, firstSnapshot.copy(metadataOrigin = MetadataOrigin.CACHE),
                "stale-controller-id", null, artOnly, source.value)
            assertEquals("", manager.state.value.mediaId)
            assertEquals(0, conversions)
            assertNull(manager.artworkPublicationFlow.value.artwork)
            val matching = MediaMetadata.Builder(artOnly).putString(MediaMetadata.METADATA_KEY_TITLE, "A").build()
            repeat(2) {
                publish.invoke(manager, generation, controller, null, firstSnapshot.copy(metadataOrigin = MetadataOrigin.MEDIA_SESSION),
                    "captured-track-id", null, matching, source.value)
            }
            assertEquals("captured-track-id", manager.state.value.mediaId)
            assertEquals(1, conversions)
            assertSame(processed, manager.artworkPublicationFlow.value.artwork)
            processor.reset()
            repeat(2) {
                publish.invoke(manager, generation, controller, null, firstSnapshot.copy(metadataOrigin = MetadataOrigin.NONE),
                    "late-controller-id", null, artOnly, source.value)
            }
            assertEquals(2, conversions)
            assertSame(processed, manager.artworkPublicationFlow.value.artwork)
            assertEquals("", manager.state.value.mediaId)
            processor.reset()
            source.value = MediaSourceCatalog.SOURCE_BT_MUSIC
            try {
                publish.invoke(manager, generation, controller, null, firstSnapshot.copy(metadataOrigin = MetadataOrigin.NONE),
                    "late-controller-id", null, artOnly, source.value)
                assertEquals(2, conversions)
                assertNull(manager.artworkPublicationFlow.value.artwork)
                assertEquals("", manager.state.value.mediaId)
            } finally {
                source.value = MediaSourceCatalog.SOURCE_NONE
            }
        } finally {
            setField(manager, "albumArt", previousProcessor)
            processor.reset()
            session.release()
            raw.recycle()
            processed.recycle()
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun sessionChangeDiscardsPendingPauseExpectation() = onMain {
        val coordinator = field(manager, "optimisticPlaybackCoordinator") as MusicOptimisticPlaybackCoordinator
        (field(manager, "_state") as MutableStateFlow<MusicManager.MusicState>).value =
            MusicManager.MusicState(reproduciendo = coordinator.applyOptimism(true))
        coordinator.togglePlayPause { target -> assertFalse(target()); true }
        assertFalse(manager.state.value.reproduciendo)
        MusicManager::class.java.getDeclaredMethod("onSessionControllerChanged", MediaController::class.java)
            .apply { isAccessible = true }.invoke(manager, null)
        assertTrue(coordinator.applyOptimism(true))
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun sourceChangeDiscardsPendingPauseEvenWithoutASessionChange() = onMain {
        val coordinator = field(manager, "optimisticPlaybackCoordinator") as MusicOptimisticPlaybackCoordinator
        (field(manager, "_state") as MutableStateFlow<MusicManager.MusicState>).value =
            MusicManager.MusicState(reproduciendo = coordinator.applyOptimism(true))
        coordinator.togglePlayPause { target -> assertFalse(target()); true }
        assertFalse(manager.state.value.reproduciendo)
        source.value = MediaSourceCatalog.SOURCE_BT_MUSIC
        val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
        (field(manager, "nativeSourceCoordinator") as MusicNativeSourceCoordinator)
            .onMediaSourceChanged(generation, source.value)
        assertTrue(coordinator.applyOptimism(true))
        assertNull(field(coordinator, "optimisticRollbackJob"))
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun nativeRadioWithoutSessionOverridesDisconnectedBluetoothAndPreferredPlayer() = onMain {
        val bluetooth = field(com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient, "_snapshot") as
            MutableStateFlow<com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient.BtSnapshot>
        val radio = field(com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient, "_snapshot") as
            MutableStateFlow<com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient.RadioSnapshot>
        val savedBluetooth = bluetooth.value
        val savedRadio = radio.value
        try {
            bluetooth.value = savedBluetooth.copy(a2dpConnected = false)
            radio.value = savedRadio.copy(freqRaw = 100_300, stationName = "Radio actual", seeking = true)
            source.value = MediaSourceCatalog.SOURCE_RADIO
            val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
            for (preferred in listOf("com.jancar.bluetooth", "com.spotify.music", "com.jancar.radio")) {
                setField(manager, "paquetePreferidoCache", MusicPreferredPackageCache({ preferred }, {}))
                MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(manager, generation)
                val state = manager.state.value
                assertTrue(preferred, state.esRadio)
                assertTrue(state.reproduciendo)
                assertTrue(manager.estaReproduciendo())
                assertEquals(com.ruben.launcherruby.features.music.policy.PlaybackStatus.PLAYING, state.playbackStatus)
                assertTrue(state.esRadioNativaSinCaratula)
                assertTrue(state.radioUsesSkip)
                assertTrue(state.radioSeeking)
                assertEquals("Radio actual", state.titulo)
                assertEquals("100.3 MHz", state.frecuenciaRadio)
                assertFalse(state.esCaratulaParaPalette)
                assertNotEquals("com.jancar.bluetooth", state.paqueteApp)
                assertNotEquals("com.spotify.music", state.paqueteApp)
                assertEquals(manager.getPaqueteActivo().orEmpty(), state.paqueteApp)
                assertNull(manager.artworkPublicationFlow.value.artwork)
            }
        } finally { bluetooth.value = savedBluetooth; radio.value = savedRadio }
    }

    @Test fun lateStreamingSessionCannotReplaceThePreferredFmSource() = onMain {
        manager.paquetePreferido = "com.jancar.radio"
        source.value = MediaSourceCatalog.SOURCE_RADIO
        val session = MediaSession(instrumentation.targetContext, "late-streaming")
        try {
            session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
            val controller = MediaController(instrumentation.targetContext, session.sessionToken)
            val selected = MusicManager::class.java.getDeclaredMethod("seleccionarSesionActiva", List::class.java)
                .apply { isAccessible = true }.invoke(manager, listOf(controller))
            assertNull(selected)
            MusicManager::class.java.getDeclaredMethod("onSessionControllerChanged", MediaController::class.java)
                .apply { isAccessible = true }.invoke(manager, controller)
            assertEquals("com.jancar.radio", manager.paquetePreferido)
        } finally { session.release() }
    }

    @Test fun confirmedBluetoothWithoutControllerUsesBluetoothPackage() = onMain {
        manager.paquetePreferido = "com.jancar.radio"
        source.value = MediaSourceCatalog.SOURCE_BT_MUSIC
        val generation = field(manager, "lifecycleGeneration") as AtomicLong
        MusicManager::class.java.getDeclaredMethod("publicarEstadoSinControlador", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(manager, generation.get())
        assertEquals("com.jancar.bluetooth", manager.state.value.paqueteApp)
        assertEquals("com.jancar.bluetooth", manager.getPaqueteActivo())
        assertFalse(manager.esRadioActiva())
        assertFalse(manager.state.value.esRadio)
    }

    @Test fun sessionRetirementAndNoControllerReleaseArtworkCache() = onMain {
        val processor = field(manager, "albumArt") as AlbumArtProcessor
        val raw = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            val processed = processor.scale(raw)!!
            MusicManager::class.java.getDeclaredMethod("onSessionControllerChanged", MediaController::class.java)
                .apply { isAccessible = true }.invoke(manager, null)
            assertNull(field(processor, "ultimaCaratulaRaw"))
            assertNull(field(processor, "ultimaCaratulaProcesada"))
            assertFalse(processed.isRecycled)
            processor.scale(raw)
            queueFallback()
            assertNull(field(processor, "ultimaCaratulaRaw"))
            assertFalse(raw.isRecycled)
        } finally { processor.reset(); raw.recycle() }
    }

    @Test fun sampledCurrentAndNextStayCoherentAcrossBothCallbackOrders() = onMain {
        source.value = MediaSourceCatalog.SOURCE_NONE
        val session = MediaSession(instrumentation.targetContext, "coherent-next")
        try {
            val controller = MediaController(instrumentation.targetContext, session.sessionToken)
            val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
            activateSession(connection, controller)
            setField(manager, "activeProfileLookup", { MusicAppProfile(estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING)) })
            session.setQueue(listOf("A", "B", "C").mapIndexed { index, title ->
                MediaSession.QueueItem(android.media.MediaDescription.Builder().setMediaId(title).setTitle(title).build(), index + 1L)
            })
            val publish = MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }
            val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
            fun metadata(title: String) = session.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_MEDIA_ID, title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 60_000L).build())
            fun playback(id: Long) = session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .setActiveQueueItemId(id).build())
            fun check(title: String, next: String?) {
                seedFixture(connection, controller)
                publish.invoke(manager, generation)
                assertEquals(title, manager.state.value.titulo)
                assertEquals(next, manager.state.value.nextTrack?.title)
            }
            metadata("A"); playback(1); check("A", "B")
            metadata("B"); check("B", null)
            playback(2); check("B", "C")
            playback(3); check("B", null)
            metadata("C"); check("C", null)
        } finally { session.release() }
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun radioSourceRetiresStandardControllerAndClearsNextTrack() = onMain {
        val session = MediaSession(instrumentation.targetContext, "same-token-source")
        try {
            val controller = MediaController(instrumentation.targetContext, session.sessionToken)
            val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
            activateSession(connection, controller)
            setField(connection, "candidates", listOf(controller))
            setField(connection, "isStarted", true)
            setField(manager, "activeProfileLookup", {
                MusicAppProfile(esRadio = source.value == MediaSourceCatalog.SOURCE_RADIO,
                    esRadioNativa = source.value == MediaSourceCatalog.SOURCE_RADIO,
                    estadosReproduciendo = emptySet())
            })
            (field(manager, "_state") as MutableStateFlow<MusicManager.MusicState>).value =
                MusicManager.MusicState(nextTrack = NextTrack("Old queue", "Artist"))
            source.value = MediaSourceCatalog.SOURCE_RADIO
            val generation = field(manager, "lifecycleGeneration") as AtomicLong
            (field(manager, "nativeSourceCoordinator") as MusicNativeSourceCoordinator)
                .onMediaSourceChanged(generation.get(), source.value)
            assertNull(field(connection, "activeController"))
            MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(manager, generation.get())
            assertNull(manager.state.value.nextTrack)
        } finally { session.release() }
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun lateFallbackCannotOverwriteOemLocalMetadataFromTheSameSource() = onMain {
        val metadata = field(JancarMediaSourceClient, "_metadata") as MutableStateFlow<JancarMediaSourceClient.MediaMetadataSnapshot>
        val previous = metadata.value
        try {
            source.value = MediaSourceCatalog.SOURCE_MUSIC
            metadata.value = JancarMediaSourceClient.MediaMetadataSnapshot()
            val runner = queueFallback()
            metadata.value = JancarMediaSourceClient.MediaMetadataSnapshot(mediaType = MediaSourceCatalog.SOURCE_MUSIC,
                name = "USB song", playState = MediaSourceCatalog.PLAY_STATE_PLAYING)
            val generation = field(manager, "lifecycleGeneration") as AtomicLong
            MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(manager, generation.get())
            assertEquals("USB song", manager.state.value.titulo)
            runner.drain()
            assertEquals("USB song", manager.state.value.titulo)
            assertEquals(MetadataOrigin.OEM_LOCAL, manager.state.value.metadataOrigin)
        } finally { metadata.value = previous }
    }

    private fun queueFallback(): ManualRunner {
        val runner = ManualRunner()
        val generation = field(manager, "lifecycleGeneration") as AtomicLong
        setField(manager, "packageMetadataResolver", MusicPackageMetadataResolver(
            MusicPackageBackend { "Player" }, runner, { it == generation.get() }
        ))
        MusicManager::class.java.getDeclaredMethod("publicarEstadoSinControlador", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(manager, generation.get())
        return runner
    }

    @Suppress("UNCHECKED_CAST")
    private fun publishTrack(title: String) {
        (field(manager, "_state") as MutableStateFlow<MusicManager.MusicState>).value =
            MusicManager.MusicState(titulo = title, reproduciendo = true)
    }

    private class ManualRunner : MusicPackageTaskRunner {
        private val background = mutableListOf<() -> Unit>()
        private val foreground = mutableListOf<() -> Unit>()
        override fun background(task: () -> Unit) { background += task }
        override fun foreground(task: () -> Unit) { foreground += task }
        fun drain() {
            while (background.isNotEmpty()) background.removeAt(0)()
            while (foreground.isNotEmpty()) foreground.removeAt(0)()
        }
    }

    private class RecordingTransport : MusicTransportController.Backend {
        override val shuffleMode: Int? = null
        override val repeatMode: Int? = null
        val seeks = mutableListOf<Boolean>()
        val positions = mutableListOf<Long>()
        var skips = 0
        override fun togglePlayPause(targetPlaying: () -> Boolean) = false
        override fun skipToNext() { skips++ }
        override fun skipToPrevious() { skips++ }
        override fun setShuffleMode(mode: Int) {}
        override fun setRepeatMode(mode: Int) {}
        override fun seekCommand(positionMs: Long): () -> Boolean = {
            positions += positionMs
            true
        }
        override fun seekNativeRadio(forward: Boolean) { seeks += forward }
        override fun requestRefresh() {}
    }

    private fun activateSession(connection: Any, controller: MediaController) {
        setField(connection, "activeController", controller)
        @Suppress("UNCHECKED_CAST")
        (field(connection, "warmedTokens") as MutableSet<MediaSession.Token>).add(controller.sessionToken)
        seedFixture(connection, controller)
    }

    private fun seedFixture(connection: Any, controller: MediaController) {
        setField(connection, "snapshot", MusicSessionSnapshot.read(controller, null))
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)
    private fun setField(owner: Any, name: String, value: Any?) = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.set(owner, value)
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}

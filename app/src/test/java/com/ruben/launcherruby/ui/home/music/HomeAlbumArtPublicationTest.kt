package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.music.MusicArtworkPublication
import com.ruben.launcherruby.features.music.MusicArtworkSource
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeAlbumArtPublicationTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private lateinit var manager: MusicManager
    private lateinit var controller: HomeAlbumArtController
    private lateinit var vinyl: HomeVinylController
    private lateinit var scope: LifecycleCoroutineScope
    private lateinit var views: HomeViews
    private lateinit var bitmap: Bitmap
    private lateinit var prefs: ProfilePrefsManager
    private lateinit var cache: HomePrefsCache
    private val appliedColors = mutableListOf<Int>()
    private val vinylPort = RecordingVinylPort()
    private var vinylNow = 0L

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        val context = RuntimeEnvironment.getApplication()
        prefs = ProfilePrefsManager(context)
        prefs.setActiveProfile("RUBEN")
        prefs.putString(Prefs.Key.MUSICA_PKG_PREF, "")
        prefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_OFF)
        cache = HomePrefsCache(prefs, context.getSharedPreferences("publication-test", Context.MODE_PRIVATE))
        scope = TestOwner().lifecycleScope
        views = HomeViews().apply { imgAlbum = ImageView(context) }
        manager = MusicManager(context, prefs)
        vinyl = HomeVinylController(vinylPort, { true },
            { MusicManager.MusicState(reproduciendo = true, duracion = 10_000L, playbackStatus = PlaybackStatus.PLAYING, playbackSpeed = 1f) },
            { true }, nowMs = { vinylNow })
        controller = HomeAlbumArtController(context, scope, cache, prefs, views, manager, vinyl,
            { false }, { false }, {}, {}, appliedColors::add, {}, { Color.WHITE },
            decorativeEffectsAllowed = { false }, backdropTransitionAllowed = { false })
        bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        controller.onResume()
        controller.onMusicPublication(publication("A", 1, PlaybackStatus.PLAYING, bitmap))
        assertSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)
    }

    @After fun tearDown() {
        controller.onDestroy()
        vinyl.onDestroy()
        manager.liberar()
        scope.coroutineContext[Job]?.cancel()
        bitmap.recycle()
        Dispatchers.resetMain()
    }

    @Test fun differentPausedTrackDoesNotKeepPreviousCoverIndefinitely() {
        controller.onMusicPublication(publication("B", 2, PlaybackStatus.PAUSED))
        scheduler.advanceTimeBy(8_001)
        scheduler.runCurrent()
        assertNotSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)
    }

    @Test fun pausingWhileWaitingForAnotherTrackDoesNotKeepPreviousCover() {
        controller.onMusicPublication(publication("B", 2, PlaybackStatus.PLAYING))
        scheduler.advanceTimeBy(500)
        controller.onMusicPublication(publication("B", 2, PlaybackStatus.PAUSED))
        scheduler.advanceTimeBy(8_001)
        scheduler.runCurrent()
        assertNotSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)
    }

    @Test fun samePausedTrackKeepsItsAcceptedCover() {
        controller.onMusicPublication(publication("A", 2, PlaybackStatus.PAUSED))
        scheduler.advanceTimeBy(10_000)
        scheduler.runCurrent()
        assertSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)
    }

    @Test fun hiddenAlbumSkipsCrossfadeAndArtworklessHandoffCancelsPendingBackdrop() {
        val context = RuntimeEnvironment.getApplication()
        val hiddenImg = io.mockk.mockk<ImageView>(relaxed = true)
        val drawables = mutableListOf<android.graphics.drawable.Drawable?>()
        io.mockk.every { hiddenImg.drawable } answers { drawables.lastOrNull() }
        io.mockk.every { hiddenImg.setImageBitmap(any()) } answers { drawables += BitmapDrawable(context.resources, firstArg<Bitmap>()) }
        io.mockk.every { hiddenImg.setImageDrawable(any()) } answers { drawables += firstArg<android.graphics.drawable.Drawable?>() }
        io.mockk.every { hiddenImg.isShown } returns false
        views.imgAlbum = hiddenImg
        val transitionController = HomeAlbumArtController(context, scope, cache, prefs, views, manager, vinyl,
            { false }, { false }, {}, {}, appliedColors::add, {}, { Color.WHITE },
            decorativeEffectsAllowed = { true }, backdropTransitionAllowed = { true })
        val second = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            transitionController.onResume()
            transitionController.onMusicPublication(publication("Track 1", 1, PlaybackStatus.PLAYING, bitmap))
            transitionController.onMusicPublication(publication("Track 2", 2, PlaybackStatus.PLAYING, second))
            assertTrue("Hidden imgAlbum must not start TransitionDrawable",
                drawables.none { it is android.graphics.drawable.TransitionDrawable })
            val backdrop = HomeAlbumArtController::class.java.getDeclaredField("backdropController")
                .apply { isAccessible = true }.get(transitionController) as HomeMusicBackdropController
            val pendingJob = kotlinx.coroutines.Job()
            HomeMusicBackdropController::class.java.getDeclaredField("backdropOperation")
                .apply { isAccessible = true }.set(backdrop, pendingJob)
            transitionController.onMusicPublication(publication("Track 3", 3, PlaybackStatus.PLAYING, null))
            assertTrue("Artworkless handoff must cancel pending backdrop job", pendingJob.isCancelled)
        } finally {
            transitionController.onDestroy()
            second.recycle()
        }
    }

    @Test fun replacementPausedContextDoesNotKeepPreviousCover() {
        val replacement = publication("A", 2, PlaybackStatus.PAUSED)
        controller.onMusicPublication(replacement.copy(source = replacement.source.copy(contextRevision = 1)))
        scheduler.advanceTimeBy(10_000)
        scheduler.runCurrent()
        assertNotSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)
    }

    @Test fun queuedPaletteIsRejectedWhenProfileChangesBeforeHomeRefresh() {
        queueCurrentPalette()
        prefs.setActiveProfile("PAPA")
        scheduler.runCurrent()
        assertEquals(emptyList<Int>(), appliedColors)
    }

    @Test fun queuedPaletteIsDeliveredForTheUnchangedTrack() {
        queueCurrentPalette()
        scheduler.runCurrent()
        assertEquals(listOf(Color.RED), appliedColors)
    }

    @Test fun sameBitmapAndLabelsWithDifferentTrustedIdsStartsNewHandoff() {
        val first = publication("A", 2, PlaybackStatus.PLAYING, bitmap)
        controller.onMusicPublication(first.copy(source = first.source.copy(mediaId = "one")))
        vinyl.onResume()
        vinylPort.frame!!()
        controller.onMusicPublication(first.copy(source = first.source.copy(mediaId = "two", revision = 3)))
        vinylNow += 300L
        vinylPort.frame!!()
        assertTrue(vinylPort.rotation > 2f)
    }

    @Test fun artworkRefreshOfSameTrackDoesNotTriggerAnotherVinylHandoff() {
        vinyl.onResume()
        vinylPort.frame!!()
        val updated = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            controller.onMusicPublication(publication("A", 2, PlaybackStatus.PLAYING, updated))
            vinylNow += 50L
            vinylPort.frame!!()
            assertEquals(1f, vinylPort.rotation, 0.001f)

            controller.onMusicPublication(publication("B", 3, PlaybackStatus.PLAYING, updated))
            vinylNow += 300L
            vinylPort.frame!!()
            assertTrue(vinylPort.rotation > 3f)
        } finally {
            controller.onDestroy()
            updated.recycle()
        }
    }

    @Test fun equivalentArtworkPublicationKeepsQueuedPaletteDelivery() {
        queueCurrentPalette()
        controller.onMusicPublication(publication("A", 2, PlaybackStatus.PAUSED, bitmap))
        scheduler.runCurrent()
        assertEquals(listOf(Color.RED), appliedColors)
    }

    @Test fun queuedPaletteIsRejectedWhenTrackChangesWithoutArtwork() {
        queueCurrentPalette()
        controller.onMusicPublication(publication("B", 2, PlaybackStatus.PLAYING))
        scheduler.runCurrent()
        assertEquals(emptyList<Int>(), appliedColors)
    }

    @Test fun queuedPaletteIsRejectedWhenProfileChangesWithoutArtwork() {
        queueCurrentPalette()
        prefs.setActiveProfile("PAPA")
        controller.onMusicPublication(publication("A", 2, PlaybackStatus.PLAYING))
        scheduler.runCurrent()
        assertEquals(emptyList<Int>(), appliedColors)
    }

    @Test fun musicCanvasRemainsActiveEvenWhenGlobalDynamicBackgroundIsTheme() {
        queueCurrentPalette()
        scheduler.runCurrent()
        prefs.putString(Prefs.Key.MUSIC_BACKGROUND_STYLE, "gradient")
        prefs.putString(Prefs.Key.MOTION_MODE, com.ruben.launcherruby.core.theme.MotionSettingsManager.MODE_HIGH)
        prefs.putBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, true)
        prefs.putBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, false)
        cache.refresh()
        assertTrue(controller.isMusicCanvasActivo())

        prefs.putBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, true)
        cache.refresh()
        assertTrue(controller.isMusicCanvasActivo())
    }

    @Test fun uiHiddenReleasesBackdropWhileKeepingCachedSongColorsForResume() {
        queueCurrentPalette()
        scheduler.runCurrent()
        assertEquals(listOf(Color.RED), appliedColors)
        appliedColors.clear()

        val backdropBitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val backdropView = ImageView(RuntimeEnvironment.getApplication()).apply {
            setImageBitmap(backdropBitmap)
            visibility = android.view.View.VISIBLE
        }
        views.musicAlbumBackdrop = backdropView
        try {
            controller.onPause()
            controller.onUiHidden()
            org.junit.Assert.assertNull(backdropView.drawable)
            assertEquals(android.view.View.GONE, backdropView.visibility)

            controller.onResume()
            val effects = field(controller, "visualEffectsController") as HomeAlbumArtVisualEffectsController
            val state = field(effects, "state") as HomeAlbumArtVisualEffectsState
            val identity = ArtworkIdentity(System.identityHashCode(bitmap), bitmap.generationId)
            assertTrue(state.beginPalette(identity) is HomeAlbumArtPaletteRequest.Cached)
            controller.reaplicarFondoMusicalActual()
            scheduler.runCurrent()
            assertEquals(listOf(Color.RED), appliedColors)

            controller.onTrimMemory()
            assertTrue(state.beginPalette(identity) is HomeAlbumArtPaletteRequest.Start)
            val palette = field(controller, "paletteController") as HomeArtworkPaletteController
            assertTrue(palette.dynamicMusicPaletteApplied)
        } finally {
            views.musicAlbumBackdrop = null
            if (!backdropBitmap.isRecycled) backdropBitmap.recycle()
        }
    }

    private fun queueCurrentPalette() {
        // Seed the existing cache so delivery can be held on Main without racing a real worker.
        val effects = field(controller, "visualEffectsController") as HomeAlbumArtVisualEffectsController
        effects.javaClass.getDeclaredField("deliveryDispatcher").apply {
            isAccessible = true
            set(effects, dispatcher)
        }
        val state = field(effects, "state") as HomeAlbumArtVisualEffectsState
        val identity = ArtworkIdentity(System.identityHashCode(bitmap), bitmap.generationId)
        val request = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start
        state.completePalette(request.ticket, HomePaletteExtractor.Result(Color.RED, Color.RED, null))
        prefs.putInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.BG_MODE_MUSIC)
        cache.refresh()
        controller.reaplicarFondoMusicalActual()
    }

    @Test fun retainedArtworkFromPreviousProfileIsClearedAndRejected() {
        val old = publication("A", 1, PlaybackStatus.PLAYING, bitmap)
        prefs.setActiveProfile("OTHER")
        controller.onActiveProfileChanged()
        controller.onMusicPublication(old)
        assertNotSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)
        prefs.setActiveProfile("RUBEN")
        controller.onActiveProfileChanged()
        controller.onMusicPublication(old)
        assertNotSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)
        controller.onMusicPublication(old.copy(source = old.source.copy(revision = 2, contextRevision = 1)))
        assertSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)
    }

    @Test fun sourceSwitchToArtworklessTrackClearsPreviousCoverImmediately() {
        val backdropBitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val backdropView = ImageView(RuntimeEnvironment.getApplication()).apply {
            setImageBitmap(backdropBitmap)
            visibility = android.view.View.VISIBLE
        }
        views.musicAlbumBackdrop = backdropView
        try {
            controller.onMusicPublication(
                MusicArtworkPublication(
                    source = MusicArtworkSource(
                        packageName = "com.spotify.music",
                        title = "Spotify Song",
                        revision = 2L,
                        profileId = "RUBEN"
                    ),
                    state = MusicManager.MusicState(
                        titulo = "Spotify Song",
                        playbackStatus = PlaybackStatus.PLAYING
                    ),
                    artwork = bitmap
                )
            )
            assertSame(bitmap, (views.imgAlbum!!.drawable as? BitmapDrawable)?.bitmap)

            controller.onMusicPublication(
                MusicArtworkPublication(
                    source = MusicArtworkSource(
                        packageName = "com.jancar.bluetooth",
                        title = "BT Track",
                        revision = 3L,
                        profileId = "RUBEN"
                    ),
                    state = MusicManager.MusicState(
                        titulo = "BT Track",
                        playbackStatus = PlaybackStatus.PLAYING
                    ),
                    artwork = null
                )
            )

            org.junit.Assert.assertNull(views.imgAlbum!!.drawable)
            assertEquals(HomeAlbumArtOwnership.NONE, field(controller, "visibleArtworkOwnership"))
            org.junit.Assert.assertNull(backdropView.drawable)
            assertEquals(android.view.View.GONE, backdropView.visibility)
        } finally {
            views.musicAlbumBackdrop = null
            if (!backdropBitmap.isRecycled) backdropBitmap.recycle()
        }
    }

    @Test fun radioToArtworklessMusicClearsVisibleRadioIconImmediately() {
        controller.onMusicPublication(
            MusicArtworkPublication(
                source = MusicArtworkSource(
                    packageName = "",
                    title = "FM 98.5",
                    revision = 2L,
                    profileId = "RUBEN"
                ),
                state = MusicManager.MusicState(
                    titulo = "FM 98.5",
                    esRadio = true,
                    playbackStatus = PlaybackStatus.PLAYING
                ),
                artwork = null
            )
        )
        org.junit.Assert.assertNotNull(views.imgAlbum!!.drawable)
        assertEquals(HomeAlbumArtOwnership.RADIO, field(controller, "visibleArtworkOwnership"))

        controller.onMusicPublication(
            MusicArtworkPublication(
                source = MusicArtworkSource(
                    packageName = "com.spotify.music",
                    title = "Spotify Song",
                    revision = 3L,
                    profileId = "RUBEN"
                ),
                state = MusicManager.MusicState(
                    titulo = "Spotify Song",
                    esRadio = false,
                    playbackStatus = PlaybackStatus.PLAYING
                ),
                artwork = null
            )
        )

        org.junit.Assert.assertNull(views.imgAlbum!!.drawable)
        assertEquals(HomeAlbumArtOwnership.NONE, field(controller, "visibleArtworkOwnership"))
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)

    private fun publication(title: String, revision: Long, status: PlaybackStatus, art: Bitmap? = null) =
        MusicArtworkPublication(
            source = MusicArtworkSource(title = title, revision = revision, profileId = "RUBEN"),
            state = MusicManager.MusicState(titulo = title, playbackStatus = status),
            artwork = art
        )

    private class TestOwner : LifecycleOwner {
        override val lifecycle: Lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
    }

    private class RecordingVinylPort : HomeVinylPort {
        var frame: (() -> Long?)? = null
        private val work = object : HomeVinylWork { override fun cancel() = Unit }
        val rotation get() = card.rotation
        private val card = object : HomeVinylCard {
            override val isRenderingVisible = true
            override fun setCircularRadius() = Unit
            override var rotation = 0f
            override fun setRectangularRadius() = Unit
        }
        override fun card() = card
        override fun observeRenderingVisibility(onChanged: (Boolean) -> Unit) = work
        override fun startSpin(onFrame: () -> Long?, onFinished: () -> Unit): HomeVinylWork {
            frame = onFrame
            return work
        }
    }
}

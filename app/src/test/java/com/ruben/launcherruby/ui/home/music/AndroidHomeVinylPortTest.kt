package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.view.ContextThemeWrapper
import android.widget.ImageView
import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AndroidHomeVinylPortTest {
    @Test fun vinylShapeTracksLayoutAfterArtworkArrivesBeforeMeasure() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val card = AlbumArtCardView(context).apply { radius = 16f }
        val artwork = ImageView(context)
        val port = AndroidHomeVinylPort({ card }, { artwork })
        val controller = HomeVinylController(port, { true }, { null }, { true })
        controller.onNewAlbumArt(true, true)
        card.layout(0, 0, 100, 100)
        assertEquals(50f, card.radius, 0.001f)
        artwork.rotation = 91f
        card.layout(0, 0, 240, 240)
        assertEquals(120f, card.radius, 0.001f)
        assertEquals(91f, artwork.rotation, 0f)
        port.card()!!.setRectangularRadius()
        card.layout(0, 0, 180, 180)
        assertEquals(16f, card.radius, 0.001f)
        controller.onDestroy()
    }

    @Test
    fun leavingVinylRestoresEachCardsOriginalRadiusAcrossRepeatedLookups() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val density = context.resources.displayMetrics.density
        for (radiusDp in listOf(20f, 16f, 12f)) {
            val card = AlbumArtCardView(context).apply { radius = radiusDp * density }
            val artwork = ImageView(context)
            val port = AndroidHomeVinylPort({ card }, { artwork })
            val target = port.card()!!

            target.setCircularRadius()
            assertSame(target, port.card())
            port.card()!!.setRectangularRadius()
            assertEquals(radiusDp * density, card.radius, 0.001f)

            target.setCircularRadius()
            port.card()!!.setRectangularRadius()
            assertEquals(radiusDp * density, card.radius, 0.001f)
        }
    }

    @Test fun startSpinFinishesImmediatelyWhenCardIsMissingOrDetached() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val detachedCard = AlbumArtCardView(context)
        val artwork = ImageView(context)
        var missingFinished = 0
        AndroidHomeVinylPort({ null }, { artwork }).startSpin({ 50L }, { missingFinished++ }).cancel()
        assertEquals(1, missingFinished)

        var detachedFinished = 0
        AndroidHomeVinylPort({ detachedCard }, { artwork }).startSpin({ 50L }, { detachedFinished++ }).cancel()
        assertEquals(1, detachedFinished)
    }
}

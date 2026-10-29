package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.view.ContextThemeWrapper
import android.widget.ImageView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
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
    @Test
    fun leavingVinylRestoresEachCardsOriginalRadiusAcrossRepeatedLookups() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        val density = context.resources.displayMetrics.density
        for (radiusDp in listOf(20f, 16f, 12f)) {
            val card = AlbumArtCardView(context).apply { radius = radiusDp * density }
            val artwork = ImageView(context)
            val port = AndroidHomeVinylPort(owner.lifecycleScope, { card }, { artwork })
            val target = port.card()!!

            target.radius = 100f
            assertSame(target, port.card())
            port.card()!!.setRectangularRadius()
            assertEquals(radiusDp * density, card.radius, 0.001f)

            target.radius = 100f
            port.card()!!.setRectangularRadius()
            assertEquals(radiusDp * density, card.radius, 0.001f)
        }
    }
}

package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViews
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeAlbumArtMotionRuntimeTest {
    @Test fun policyClosureDuringFadeSettlesBothSurfaces() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val owner = TestOwner()
            val prefs = ProfilePrefsManager(context)
            val cache = HomePrefsCache(prefs, context.getSharedPreferences("motion-test", Context.MODE_PRIVATE))
            val views = HomeViews().apply {
                imgAlbum = ImageView(context)
                musicAlbumBackdrop = ImageView(context)
            }
            val manager = MusicManager(context, prefs)
            var allowed = true
            val vinyl = HomeVinylController(owner.lifecycleScope, cache, { null }, { null }, { null }, { 0L }, { false })
            val controller = HomeAlbumArtController(context, owner.lifecycleScope, cache, prefs, views,
                manager, vinyl, { false }, { false }, {}, {}, {}, {}, { Color.WHITE },
                decorativeEffectsAllowed = { true }, backdropTransitionAllowed = { allowed })
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            try {
                @Suppress("UNCHECKED_CAST")
                val completion = field(controller, "albumTransition") as HomeAlbumArtTransitionCompletion<Drawable>
                val final = ColorDrawable(Color.BLUE)
                val transition = TransitionDrawable(arrayOf(ColorDrawable(Color.RED), final))
                views.imgAlbum!!.setImageDrawable(transition)
                completion.start(transition, final, 350L)
                val stale = field(completion, "completion") as Runnable
                val backdrop = field(controller, "backdropController") as HomeMusicBackdropController
                val show = backdrop.javaClass.getDeclaredMethod("showBackdrop", Bitmap::class.java, Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }
                show.invoke(backdrop, bitmap, false)
                show.invoke(backdrop, bitmap, true)
                assertTrue(views.musicAlbumBackdrop!!.drawable is TransitionDrawable)
                allowed = false
                controller.reevaluateBackdropTransition()
                stale.run()
                assertSame(final, views.imgAlbum!!.drawable)
                assertFalse(views.musicAlbumBackdrop!!.drawable is TransitionDrawable)
                show.invoke(backdrop, bitmap, true)
                assertFalse(views.musicAlbumBackdrop!!.drawable is TransitionDrawable)
            } finally {
                controller.onDestroy()
                vinyl.onDestroy()
                manager.liberar()
                owner.registry.currentState = Lifecycle.State.DESTROYED
                bitmap.recycle()
            }
        }
    }

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)
    private class TestOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
        override val lifecycle: Lifecycle get() = registry
    }
}

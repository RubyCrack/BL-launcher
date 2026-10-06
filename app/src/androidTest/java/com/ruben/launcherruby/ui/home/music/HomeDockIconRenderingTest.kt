package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeDockIconRenderingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @Suppress("UNCHECKED_CAST")
    private fun cache(): LruCache<String, Drawable> = AppIconCache::class.java.getDeclaredField("cache")
        .apply { isAccessible = true }.get(null) as LruCache<String, Drawable>

    @Test fun fullColorHighDensityLogosFitAndFallbackRestoresTintAcrossDashboards() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
            val inflater = LayoutInflater.from(context)
            val roots = listOf(ActivityHomeBinding.inflate(inflater).root,
                ActivityHomeCardBinding.inflate(inflater).root, ActivityHomePerformanceBinding.inflate(inflater).root)
            for (root in roots) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                val button = root.findViewById<ImageButton>(R.id.btnMusic)
                val header = ImageView(context)
                val views = HomeViews().apply { btnMusic = button; imgAppActual = header }
                val bitmap = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
                val initialTint = button.imageTintList
                val controller = HomeMusicAppIconController(scope, context, views) {}
                try {
                    AppIconCache.trim()
                    cache().put("test.large.brand", BitmapDrawable(context.resources, bitmap))
                    // Recover even when previous presentation left a center-crop or color filter.
                    button.scaleType = ImageView.ScaleType.CENTER_CROP
                    button.setColorFilter(Color.RED)
                    header.setColorFilter(Color.RED)
                    controller.render("test.large.brand")
                    assertEquals(ImageView.ScaleType.FIT_CENTER, button.scaleType)
                    assertEquals(ImageView.ScaleType.FIT_CENTER, header.scaleType)
                    assertNull(button.imageTintList)
                    assertNull(header.imageTintList)
                    assertNull(button.colorFilter)
                    assertNull(header.colorFilter)
                    assertNotSame(button.drawable, header.drawable)
                    button.measure(View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY))
                    button.layout(0, 0, 56, 56)
                    val drawable = button.drawable
                    val rect = RectF(drawable.bounds)
                    button.imageMatrix.mapRect(rect)
                    assertTrue(rect.left >= -0.1f && rect.top >= -0.1f)
                    assertTrue(rect.right <= button.width - button.paddingLeft - button.paddingRight + 0.1f)
                    assertTrue(rect.bottom <= button.height - button.paddingTop - button.paddingBottom + 0.1f)
                    val previousHeader = header.drawable
                    controller.render("")
                    assertNotSame(previousHeader, header.drawable)
                    assertNotNull(header.drawable)
                    assertNull(header.colorFilter)
                    assertEquals(initialTint, button.imageTintList)
                    assertEquals(ImageView.ScaleType.FIT_CENTER, button.scaleType)
                    assertNull(button.colorFilter)
                } finally {
                    controller.onDestroy()
                    scope.cancel()
                    button.setImageDrawable(null)
                    header.setImageDrawable(null)
                    AppIconCache.trim()
                    bitmap.recycle()
                }
            }
        }
    }

    @Test fun navigationAndUtilityGlyphsAlsoUseFitCenterWithoutShrinkingTheirTouchTargets() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
            val inflater = LayoutInflater.from(context)
            for (root in listOf(ActivityHomeBinding.inflate(inflater).root,
                ActivityHomeCardBinding.inflate(inflater).root, ActivityHomePerformanceBinding.inflate(inflater).root)) {
                for (id in listOf(R.id.btnNav, R.id.btnPhone, R.id.btnWeb, R.id.btnSettings, R.id.btnHome, R.id.btnApps)) {
                    assertEquals(ImageView.ScaleType.FIT_CENTER, root.findViewById<ImageView>(id).scaleType)
                }
            }
        }
    }

    @Test fun spotifyThemeResourceBypassesPackageCacheAndRefreshesSamePackageAcrossDashboards() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
            val inflater = LayoutInflater.from(context)
            val roots = listOf(
                ActivityHomeBinding.inflate(inflater).root,
                ActivityHomeCardBinding.inflate(inflater).root,
                ActivityHomePerformanceBinding.inflate(inflater).root
            )
            for (root in roots) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                val button = root.findViewById<ImageButton>(R.id.btnMusic)
                val header: ImageView? = root.findViewById(R.id.imgAppActual)
                var theme = "Dark"
                val controller = HomeMusicAppIconController(
                    scope,
                    context,
                    HomeViews().apply { btnMusic = button; imgAppActual = header },
                    currentTheme = { theme },
                    onDefaultIconRendered = {}
                )
                try {
                    AppIconCache.trim()
                    button.imageTintList = android.content.res.ColorStateList.valueOf(Color.RED)
                    button.setColorFilter(Color.RED)
                    header?.setColorFilter(Color.RED)
                    controller.render("com.spotify.music")

                    assertNull(AppIconCache["com.spotify.music"])
                    assertEquals(ImageView.ScaleType.FIT_CENTER, button.scaleType)
                    assertNull(button.imageTintList)
                    assertNull(button.colorFilter)
                    assertBitmapResource(context, button, R.drawable.ic_spotify_dark)
                    header?.let {
                        assertEquals(ImageView.ScaleType.FIT_CENTER, it.scaleType)
                        assertNull(it.imageTintList)
                        assertNull(it.colorFilter)
                        assertNotSame(button.drawable, it.drawable)
                        assertBitmapResource(context, it, R.drawable.ic_spotify_dark)
                    }

                    theme = "Light"
                    // Same package and no new music state: the theme hook repaints both targets.
                    button.imageTintList = android.content.res.ColorStateList.valueOf(Color.RED)
                    button.setColorFilter(Color.RED)
                    header?.setColorFilter(Color.RED)
                    controller.refreshTheme(theme)

                    assertNull(button.imageTintList)
                    assertNull(button.colorFilter)
                    assertBitmapResource(context, button, R.drawable.ic_spotify_light)
                    header?.let {
                        assertNull(it.imageTintList)
                        assertNull(it.colorFilter)
                        assertBitmapResource(context, it, R.drawable.ic_spotify_light)
                    }
                } finally {
                    controller.onDestroy()
                    scope.cancel()
                    button.setImageDrawable(null)
                    header?.setImageDrawable(null)
                    AppIconCache.trim()
                }
            }
        }
    }

    private fun assertBitmapResource(context: android.content.Context, view: ImageView, resourceId: Int) {
        val actual = (view.drawable as BitmapDrawable).bitmap
        val expected = BitmapFactory.decodeResource(context.resources, resourceId)
        assertTrue(actual.sameAs(expected))
        expected.recycle()
    }
}

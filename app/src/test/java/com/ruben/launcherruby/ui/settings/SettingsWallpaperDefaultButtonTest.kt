package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.databinding.TabFeaturesWallpaperBinding
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsWallpaperDefaultButtonTest {
    @Test fun defaultButtonInvalidatesPreviewAndRetiresPreparedWallpaper() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        try {
            val activity = host.get()
            val prefs = ProfilePrefsManager(activity)
            prefs.putString(Prefs.Key.WALLPAPER_PATH, "old-original")
            prefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, "old-prepared")
            val binding = TabFeaturesWallpaperBinding.inflate(activity.layoutInflater)
            activity.setContentView(binding.root)
            val picker = object : ActivityResultLauncher<Array<String>>() {
                override fun launch(input: Array<String>, options: ActivityOptionsCompat?) = Unit
                override fun unregister() = Unit
                override fun getContract(): ActivityResultContract<Array<String>, Uri?> = ActivityResultContracts.OpenDocument()
            }
            val styler = SettingsUiStyler(activity, prefs)
            lateinit var images: SettingsImageController
            images = SettingsImageController(activity, prefs, activity.lifecycleScope, Dispatchers.Unconfined,
                { activity.isDestroyed }, { images.bindWallpaper(binding, styler, picker) }, {})
            images.bindWallpaper(binding, styler, picker)
            assertEquals(View.VISIBLE, binding.dotWallpaperCustom.visibility)
            val staleRequest = Any()
            binding.imgWallpaperPreview.setTag(R.id.settings_image_request, staleRequest)
            binding.imgWallpaperPreview.setImageDrawable(ColorDrawable(Color.RED))
            binding.cardWallpaperDefault.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(binding.imgWallpaperPreview.getTag(R.id.settings_image_request))
            assertNull(binding.imgWallpaperPreview.drawable)
            assertEquals(View.VISIBLE, binding.dotWallpaperDefault.visibility)
            assertFalse(LauncherBackgrounds.isWallpaperActive(prefs))
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test fun loadImageAsyncDefersDecodeUntilAttachedAndAppliesBitmap() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        val activity = host.get()
        val imageFile = File(activity.cacheDir, "pre_attach_wallpaper_test.png")
        try {
            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            FileOutputStream(imageFile).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            bitmap.recycle()

            val prefs = ProfilePrefsManager(activity)
            val images = SettingsImageController(
                activity,
                prefs,
                activity.lifecycleScope,
                Dispatchers.Unconfined,
                { activity.isDestroyed },
                {},
                {},
                artworkDispatcher = Dispatchers.Unconfined
            )
            val preview = ImageView(activity)
            assertFalse(preview.isAttachedToWindow)

            images.loadImageAsync(imageFile.absolutePath, preview)
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(preview.drawable)

            activity.setContentView(preview)
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(preview.drawable)
        } finally {
            imageFile.delete()
            host.pause().stop().destroy()
        }
    }
}

package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Looper
import android.view.View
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
            lateinit var theme: SettingsThemeController
            val images = SettingsImageController(activity, prefs, activity.lifecycleScope, Dispatchers.Unconfined,
                { activity.isDestroyed }, { theme.bindWallpaper(binding) }, {})
            val picker = object : ActivityResultLauncher<Array<String>>() {
                override fun launch(input: Array<String>, options: ActivityOptionsCompat?) = Unit
                override fun unregister() = Unit
                override fun getContract(): ActivityResultContract<Array<String>, Uri?> = ActivityResultContracts.OpenDocument()
            }
            theme = SettingsThemeController(activity, prefs, SettingsUiStyler(activity, prefs), null,
                {}, { _, _ -> }, picker, images::restoreDefaultWallpaper)
            theme.bindWallpaper(binding)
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
}

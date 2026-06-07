package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.ImageView
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.core.common.FileUtils
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsImageController(
    private val context: Context,
    private val profilePrefs: ProfilePrefsManager,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val isActivityDestroyed: () -> Boolean,
    private val onWallpaperSaved: () -> Unit,
    private val onSplashSaved: () -> Unit
) {

    fun profileImageName(baseName: String): String =
        "${profilePrefs.activeProfile.lowercase()}_$baseName"

    fun processSelectedImage(uri: Uri, name: String, prefKey: String, isWallpaper: Boolean) {
        lifecycleScope.launch {
            val path = FileUtils.guardarImagenLocal(context, uri, name)
            if (path != null) {
                profilePrefs.putString(prefKey, path)
                if (isWallpaper) {
                    applyWallpaper(path)
                    AlertUtils.show(context, "Imagen guardada ✓")
                    onWallpaperSaved()
                } else {
                    AlertUtils.show(context, "Imagen guardada ✓")
                    onSplashSaved()
                }
            }
        }
    }

    fun loadImageAsync(path: String, imageView: ImageView?) {
        lifecycleScope.launch {
            val bitmap = decodeSampledBitmap(path)
            if (!isActivityDestroyed() && imageView != null) imageView.setImageBitmap(bitmap)
            else bitmap?.recycle()
        }
    }

    private fun applyWallpaper(path: String) {
        lifecycleScope.launch {
            val bitmap = decodeSampledBitmap(path)
            if (bitmap != null && !isActivityDestroyed()) {
                try {
                    WallpaperManager.getInstance(context).setBitmap(bitmap)
                } catch (e: Exception) {
                    android.util.Log.e("Settings", "Error aplicando wallpaper: ${e.message}")
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    private suspend fun decodeSampledBitmap(path: String): Bitmap? =
        withContext(ioDispatcher) {
            runCatching {
                val options = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                    BitmapFactory.decodeFile(path, this)
                    inSampleSize = maxOf(1, maxOf(outWidth, outHeight) / BITMAP_MAX_DIM)
                    inJustDecodeBounds = false
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeFile(path, options)
            }.onFailure { e ->
                android.util.Log.e("Settings", "Error decodificando imagen: ${e.message}")
            }.getOrNull()
        }

    private companion object {
        private const val BITMAP_MAX_DIM = 1024
    }
}

package com.ruben.launcherruby.ui.settings

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.ImageView
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.storage.FileUtils
import com.ruben.launcherruby.ui.common.image.ImageDecode
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.core.prefs.Prefs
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
    private val onWallpaperSaved: () -> Unit
) {

    fun profileImageName(baseName: String): String =
        "${profilePrefs.activeProfile.lowercase()}_$baseName"

    fun processSelectedWallpaper(uri: Uri, name: String) {
        lifecycleScope.launch {
            val path = FileUtils.guardarImagenLocal(context, uri, name) ?: return@launch
            profilePrefs.remove(Prefs.Key.WALLPAPER_PREPARED_PATH)
            profilePrefs.putString(Prefs.Key.WALLPAPER_PATH, path)
            LauncherBackgrounds.invalidateWallpaperCache()
            val prepared = withContext(ioDispatcher) {
                LauncherBackgrounds.prepareForFramebuffer(context, path)
            }
            if (prepared != null) profilePrefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, prepared)
            applyWallpaper(path)
            AlertUtils.show(context, "Imagen guardada ✓")
            onWallpaperSaved()
        }
    }

    fun loadImageAsync(path: String, imageView: ImageView?) {
        lifecycleScope.launch {
            val bitmap = decodeSampledBitmap(path)
            if (!isActivityDestroyed() && imageView != null && imageView.isAttachedToWindow) {
                imageView.setImageBitmap(bitmap)
            } else {
                bitmap?.recycle()
            }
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
                ImageDecode.aplicarOrientacionExif(path, BitmapFactory.decodeFile(path, options))
            }.onFailure { e ->
                android.util.Log.e("Settings", "Error decodificando imagen: ${e.message}")
            }.getOrNull()
        }

    private companion object {
        private const val BITMAP_MAX_DIM = 1024
    }
}

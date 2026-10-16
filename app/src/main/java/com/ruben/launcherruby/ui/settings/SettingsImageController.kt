package com.ruben.launcherruby.ui.settings

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.ImageView
import com.ruben.launcherruby.R
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.storage.FileUtils
import com.ruben.launcherruby.ui.common.image.ImageDecode
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val setSystemWallpaper: (Bitmap) -> Unit = {
        WallpaperManager.getInstance(context.applicationContext).setBitmap(it)
    }
) {

    fun profileImageName(baseName: String): String =
        "${profilePrefs.activeProfile.lowercase()}_$baseName"

    private var wallpaperJob: Job? = null

    fun processSelectedWallpaper(uri: Uri, name: String) {
        val profile = profilePrefs.activeProfile
        val previousPaths = listOfNotNull(
            profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH),
            profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH)
        )
        val request = ++wallpaperGeneration
        wallpaperJob?.cancel()
        wallpaperJob = lifecycleScope.launch {
            // Each selection owns its files until both paths can be published together.
            val stem = File(name).nameWithoutExtension
            val uniqueName = "${stem}_${UUID.randomUUID()}.jpg"
            var path: String? = null
            var prepared: String? = null
            var published = false
            try {
                wallpaperMutex.withLock {
                    if (request != wallpaperGeneration) return@withLock
                    path = FileUtils.guardarImagenLocal(context.applicationContext, uri, uniqueName) ?: return@withLock
                    withContext(ioDispatcher) {
                        prepared = LauncherBackgrounds.prepareForFramebuffer(context.applicationContext, path!!)
                    }
                    currentCoroutineContext().ensureActive()
                    if (request != wallpaperGeneration || isActivityDestroyed()) return@withLock
                    if (profilePrefs.activeProfile == profile) applyWallpaper(prepared ?: path!!)
                    currentCoroutineContext().ensureActive()
                    if (request != wallpaperGeneration || isActivityDestroyed()) return@withLock
                    profilePrefs.editProfile(profile) {
                        putString(Prefs.Key.WALLPAPER_PATH, path)
                        if (prepared == null) remove(Prefs.Key.WALLPAPER_PREPARED_PATH)
                        else putString(Prefs.Key.WALLPAPER_PREPARED_PATH, prepared)
                    }
                    published = true
                    LauncherBackgrounds.invalidateWallpaperCache()
                    // A profile switch during decoding must not apply the old profile to this screen.
                    if (profilePrefs.activeProfile == profile) {
                        AlertUtils.show(context, "Imagen guardada ✓")
                        onWallpaperSaved()
                    }
                }
            } finally {
                withContext(ioDispatcher + NonCancellable) {
                    val obsolete = if (published) previousPaths else listOf(
                        File(context.filesDir, uniqueName).absolutePath,
                        File(context.filesDir, "${File(uniqueName).nameWithoutExtension}_fb.jpg").absolutePath
                    )
                    obsolete.map(::File).filter {
                        it.parentFile == context.filesDir && it.name.startsWith("${stem}_") &&
                            (!published || (it.absolutePath != path && it.absolutePath != prepared))
                    }.forEach { it.delete() }
                }
            }
        }
    }

    fun loadImageAsync(path: String, imageView: ImageView?) {
        imageView ?: return
        val request = Any()
        imageView.setTag(R.id.settings_image_request, request)
        lifecycleScope.launch {
            val bitmap = decodeSampledBitmap(path)
            if (!isActivityDestroyed() && imageView.isAttachedToWindow &&
                imageView.getTag(R.id.settings_image_request) === request) {
                imageView.setImageBitmap(bitmap)
            } else {
                bitmap?.recycle()
            }
        }
    }

    private suspend fun applyWallpaper(path: String) {
        withContext(ioDispatcher) {
            val bitmap = decodeSampledBitmap(path) ?: return@withContext
            try {
                currentCoroutineContext().ensureActive()
                if (!isActivityDestroyed()) {
                    setSystemWallpaper(bitmap)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("Settings", "Error aplicando wallpaper: ${e.message}")
            } finally {
                bitmap.recycle()
            }
        }
    }

    private suspend fun decodeSampledBitmap(path: String): Bitmap? {
        var decoded: Bitmap? = null
        try {
            withContext(ioDispatcher) {
                decoded = runCatching {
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
            return decoded.also { decoded = null }
        } finally {
            decoded?.recycle()
        }
    }

    private companion object {
        private const val BITMAP_MAX_DIM = 1024
        private val wallpaperMutex = Mutex()
        private var wallpaperGeneration = 0L
    }
}

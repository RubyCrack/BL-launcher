package com.ruben.launcherruby.ui.settings

import androidx.activity.result.ActivityResultLauncher
import com.ruben.launcherruby.databinding.TabFeaturesWallpaperBinding
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import android.view.View
import android.widget.ImageView
import androidx.core.view.doOnLayout
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.storage.FileUtils
import com.ruben.launcherruby.ui.common.image.ImageDecode
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.OwnedImages
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.WeakHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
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
    },
    private val artworkDispatcher: CoroutineDispatcher = DispatcherProvider.artwork
) {

    fun bindWallpaper(
        binding: TabFeaturesWallpaperBinding,
        settingsUiStyler: SettingsUiStyler,
        pickWallpaper: ActivityResultLauncher<Array<String>>
    ) {
        binding.imgWallpaperPreview.setTag(R.id.settings_image_request, null)
        binding.imgWallpaperPreview.setImageDrawable(null)
        profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH)?.let {
            loadImageAsync(it, binding.imgWallpaperPreview)
        }
        actualizarSeleccionWallpaper(binding, settingsUiStyler)
        binding.cardWallpaperDefault.setOnClickListener {
            binding.imgWallpaperPreview.setTag(R.id.settings_image_request, null)
            restoreDefaultWallpaper()
        }
        binding.cardWallpaperCustom.setOnClickListener { pickWallpaper.launch(arrayOf("image/*")) }
        binding.btnBrowseWallpaper.setOnClickListener { binding.cardWallpaperCustom.performClick() }
    }

    private fun actualizarSeleccionWallpaper(binding: TabFeaturesWallpaperBinding, settingsUiStyler: SettingsUiStyler) {
        val hasCustom = profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH) != null
        settingsUiStyler.applyChoiceCardState(binding.cardWallpaperDefault, !hasCustom)
        settingsUiStyler.applyChoiceCardState(binding.cardWallpaperCustom, hasCustom)
        binding.dotWallpaperDefault.visibility = if (hasCustom) View.INVISIBLE else View.VISIBLE
        binding.dotWallpaperCustom.visibility = if (hasCustom) View.VISIBLE else View.INVISIBLE
    }

    fun profileImageName(baseName: String): String =
        "${profilePrefs.activeProfile.lowercase()}_$baseName"

    private var wallpaperJob: Job? = null

    suspend fun cancelWallpaperImport() {
        ++wallpaperGeneration
        val previous = wallpaperJob
        previous?.cancelAndJoin()
        if (wallpaperJob === previous) wallpaperJob = null
        // A previous Settings instance can still be finishing a guarded publication.
        wallpaperMutex.withLock { }
    }

    fun restoreDefaultWallpaper() {
        val profile = profilePrefs.activeProfile
        val request = ++wallpaperGeneration
        val previous = wallpaperJob
        previous?.cancel()
        wallpaperJob = lifecycleScope.launch {
            previous?.join()
            try {
                wallpaperMutex.withLock {
                    if (!isCurrentWallpaper(profile, request)) return@withLock
                    val toDelete = withContext(ioDispatcher) {
                        OwnedImages.synchronized {
                            // Empty profile values suppress legacy global wallpaper fallback.
                            profilePrefs.replaceProfileStringsSync(profile, mapOf(
                                Prefs.Key.WALLPAPER_PATH to "",
                                Prefs.Key.WALLPAPER_PREPARED_PATH to ""
                            ))?.let { replaced ->
                                OwnedImages.collectUnreferencedLocked(context.applicationContext,
                                    replaced.values.filterNotNull().map(::File))
                            }
                        }
                    } ?: throw IOException("No se pudo retirar el fondo")
                    withContext(ioDispatcher + NonCancellable) { OwnedImages.deleteFiles(toDelete) }
                    LauncherBackgrounds.invalidateWallpaperCache()
                    if (isCurrentWallpaper(profile, request)) onWallpaperSaved()
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("Settings", "No se pudo restaurar el fondo", error)
                if (!isActivityDestroyed()) AlertUtils.show(context, "No se pudo restaurar el fondo")
            }
        }
    }

    fun processSelectedWallpaper(uri: Uri, name: String) {
        val imageGeneration = OwnedImages.generation()
        val profile = profilePrefs.activeProfile
        val request = ++wallpaperGeneration
        wallpaperJob?.cancel()
        val stem = File(name).nameWithoutExtension
        val uniqueName = "${stem}_${UUID.randomUUID()}.jpg"
        wallpaperJob = lifecycleScope.launch {
            // Each selection owns its files until both paths can be published together.
            var reservation: OwnedImages.Reservation? = null
            var path: String? = null
            var prepared: String? = null
            var replaced: Map<String, String?>? = null
            var invalidated = false
            val targetFiles = listOf(
                File(context.filesDir, uniqueName),
                File(context.filesDir, "${File(uniqueName).nameWithoutExtension}_fb.jpg")
            )
            try {
                withContext(ioDispatcher) {
                    reservation = OwnedImages.reserve(targetFiles, imageGeneration)
                }
                if (reservation == null) return@launch
                var shouldApplyWallpaper: String? = null
                wallpaperMutex.withLock {
                    if (request != wallpaperGeneration) return@withLock
                    path = FileUtils.guardarImagenLocal(context.applicationContext, uri, uniqueName)
                        ?: throw IOException("No se pudo copiar la imagen")
                    withContext(artworkDispatcher) {
                        if (!ImageDecode.isValidImage(path!!)) throw IOException("Imagen no válida")
                        prepared = LauncherBackgrounds.prepareForFramebuffer(context.applicationContext, path!!)
                    }
                    currentCoroutineContext().ensureActive()
                    if (request != wallpaperGeneration || isActivityDestroyed()) return@withLock
                    withContext(ioDispatcher) {
                        OwnedImages.synchronized {
                            if (!OwnedImages.isCurrent(checkNotNull(reservation))) invalidated = true
                            else replaced = profilePrefs.replaceProfileStringsSync(profile, mapOf(
                                Prefs.Key.WALLPAPER_PATH to path,
                                Prefs.Key.WALLPAPER_PREPARED_PATH to prepared
                            ))
                        }
                    }
                    if (invalidated) return@withLock
                    if (replaced == null) throw IOException("No se pudo guardar la selección")
                    LauncherBackgrounds.invalidateWallpaperCache()
                    // A profile switch during decoding must not apply the old profile to this screen.
                    if (isCurrentWallpaper(profile, request)) {
                        shouldApplyWallpaper = prepared ?: path!!
                    }
                }
                // Run blocking WallpaperManager IPC outside wallpaperMutex so resets cannot deadlock.
                shouldApplyWallpaper?.let { targetPath ->
                    applyWallpaper(targetPath, profile, request)
                    if (isCurrentWallpaper(profile, request)) {
                        AlertUtils.show(context, "Imagen guardada ✓")
                        onWallpaperSaved()
                    }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("Settings", "No se pudo guardar el wallpaper", error)
                if (!isActivityDestroyed()) AlertUtils.show(context, "No se pudo guardar la imagen")
            } finally {
                withContext(ioDispatcher + NonCancellable) {
                    val retained = if (replaced != null) listOfNotNull(path, prepared) else emptyList()
                    val obsolete = (replaced?.values?.filterNotNull().orEmpty() + targetFiles.map(File::getAbsolutePath))
                        .distinct()
                        .filterNot { it in retained }
                    val toDelete = reservation?.let { reserved ->
                        OwnedImages.releaseAndCollect(
                            context.applicationContext,
                            reserved,
                            obsolete.map(::File)
                        )
                    }.orEmpty()
                    OwnedImages.deleteFiles(toDelete)
                }
            }
        }
    }

    private val pendingAttachListeners = WeakHashMap<ImageView, View.OnAttachStateChangeListener>()
    private val pendingDecodeJobs = WeakHashMap<ImageView, Job?>()

    fun clear() {
        pendingAttachListeners.entries.toList().forEach { (view, listener) ->
            view.removeOnAttachStateChangeListener(listener)
        }
        pendingAttachListeners.clear()
        pendingDecodeJobs.values.toList().forEach { it?.cancel() }
        pendingDecodeJobs.clear()
    }

    fun loadImageAsync(path: String, imageView: ImageView?) {
        imageView ?: return
        pendingAttachListeners.remove(imageView)?.let(imageView::removeOnAttachStateChangeListener)
        pendingDecodeJobs.remove(imageView)?.cancel()
        val request = Any()
        imageView.setTag(R.id.settings_image_request, request)
        val viewRef = java.lang.ref.WeakReference(imageView)
        fun launchDecode(cropSize: Size?) {
            val target = viewRef.get() ?: return
            if (!target.isAttachedToWindow || isActivityDestroyed() ||
                target.getTag(R.id.settings_image_request) !== request || target !in pendingDecodeJobs) return
            val job = lifecycleScope.launch {
                val bitmap = decodeSampledBitmap(path, cropSize)
                val currentView = viewRef.get()
                if (bitmap != null && currentView != null && !isActivityDestroyed() && currentView.isAttachedToWindow &&
                    currentView.getTag(R.id.settings_image_request) === request) {
                    // Keep caller's fallback icon/tint/padding intact when decode returns null.
                    currentView.imageTintList = null
                    currentView.setPadding(0, 0, 0, 0)
                    currentView.setImageBitmap(bitmap)
                } else {
                    bitmap?.recycle()
                }
            }
            pendingDecodeJobs[target] = job
            job.invokeOnCompletion {
                val view = viewRef.get() ?: return@invokeOnCompletion
                if (pendingDecodeJobs[view] === job) pendingDecodeJobs.remove(view)
            }
        }
        fun onAttached(target: ImageView) {
            pendingDecodeJobs[target] = null // Waiting for layout, still cancellable by clear().
            if (target.scaleType == ImageView.ScaleType.CENTER_CROP) {
                target.doOnLayout { launchDecode(Size(it.width, it.height)) }
            } else launchDecode(null)
        }
        if (imageView.isAttachedToWindow) {
            onAttached(imageView)
            return
        }
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                val currentView = viewRef.get() ?: return
                if (pendingAttachListeners[currentView] === this) {
                    pendingAttachListeners.remove(currentView)
                }
                if (!isActivityDestroyed() && currentView.getTag(R.id.settings_image_request) === request) {
                    onAttached(currentView)
                }
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        }
        pendingAttachListeners[imageView] = listener
        imageView.addOnAttachStateChangeListener(listener)
    }

    private fun isCurrentWallpaper(profile: String, request: Long): Boolean =
        request == wallpaperGeneration && profilePrefs.activeProfile == profile && !isActivityDestroyed()

    private suspend fun applyWallpaper(path: String, profile: String, request: Long) {
        withContext(ioDispatcher) {
            val bitmap = decodeSampledBitmap(path) ?: return@withContext
            try {
                currentCoroutineContext().ensureActive()
                if (isCurrentWallpaper(profile, request)) {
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

    private suspend fun decodeSampledBitmap(path: String, cropSize: Size? = null): Bitmap? {
        var decoded: Bitmap? = null
        try {
            withContext(artworkDispatcher) {
                if (File(path).isFile) {
                    decoded = ImageDecode.decodeForDisplay(path, BITMAP_MAX_DIM, Bitmap.Config.RGB_565, cropSize = cropSize)
                }
            }
            return decoded.also { decoded = null }
        } finally {
            decoded?.recycle()
        }
    }

    private companion object {
        private const val BITMAP_MAX_DIM = 1024
        private val wallpaperMutex = Mutex()
        @Volatile private var wallpaperGeneration = 0L
    }
}

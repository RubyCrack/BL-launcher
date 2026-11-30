package com.ruben.launcherruby.ui.main.profile

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.OwnedImages
import com.ruben.launcherruby.core.prefs.replaceStringsSync
import com.ruben.launcherruby.core.storage.FileUtils
import com.ruben.launcherruby.ui.common.image.ImageDecode
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

internal class ProfilePhotoSelectionController(
    context: Context,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val onSaved: (ProfilePhotoSlot, String) -> Unit,
    private val onFailure: () -> Unit = {},
    private val copyImage: suspend (Uri, String) -> String? = { uri, name ->
        FileUtils.guardarImagenLocal(context.applicationContext, uri, name)
    }
) {
    private val appContext = context.applicationContext
    private val generations = LongArray(ProfilePhotoSlot.values().size)
    private val jobs = arrayOfNulls<Job>(ProfilePhotoSlot.values().size)

    fun select(slot: ProfilePhotoSlot, uri: Uri) {
        val imageGeneration = OwnedImages.generation()
        val request = ++generations[slot.ordinal]
        jobs[slot.ordinal]?.cancel()
        val stem = "foto_${slot.name.lowercase()}_perfil"
        val destination = File(appContext.filesDir, "${stem}_${UUID.randomUUID()}.jpg")
        val key = if (slot == ProfilePhotoSlot.PAPA) Prefs.Key.FOTO_PAPA else Prefs.Key.FOTO_RUBEN
        jobs[slot.ordinal] = scope.launch {
            var reservation: OwnedImages.Reservation? = null
            var replaced: Map<String, String?>? = null
            var persistenceAttempted = false
            var invalidated = false
            try {
                withContext(DispatcherProvider.storage) {
                    reservation = OwnedImages.reserve(listOf(destination), imageGeneration)
                }
                if (reservation == null) return@launch
                val path = copyImage(uri, destination.name) ?: throw IOException("No se pudo copiar la imagen")
                val valid = withContext(DispatcherProvider.artwork) {
                    ImageDecode.decodeForDisplay(path, 128)?.let { it.recycle(); true } ?: false
                }
                if (!valid) throw IOException("Imagen no válida")
                currentCoroutineContext().ensureActive()
                publicationLocks[slot.ordinal].withLock {
                    currentCoroutineContext().ensureActive()
                    if (request != generations[slot.ordinal]) return@withLock
                    withContext(DispatcherProvider.storage) {
                        OwnedImages.synchronized {
                            if (!OwnedImages.isCurrent(checkNotNull(reservation))) invalidated = true
                            else {
                                persistenceAttempted = true
                                replaced = prefs.replaceStringsSync(mapOf(key to path))
                            }
                        }
                    }
                    if (invalidated) return@withLock
                    if (replaced == null) throw IOException("No se pudo guardar la selección")
                    if (request == generations[slot.ordinal]) onSaved(slot, path)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("ProfilePhotoSelection", "No se pudo guardar la imagen", error)
                onFailure()
            } finally {
                withContext(DispatcherProvider.storage + NonCancellable) {
                    val obsolete = replaced?.get(key)?.let(::File)
                        ?: destination.takeIf { !persistenceAttempted }
                    val candidates = obsolete?.takeUnless { it == destination && replaced != null }
                        ?.let(::listOf).orEmpty()
                    val toDelete = reservation?.let { reserved ->
                        OwnedImages.releaseAndCollect(appContext, reserved, candidates)
                    }.orEmpty()
                    OwnedImages.deleteFiles(toDelete)
                }
            }
        }
    }

    fun release() {
        ProfilePhotoSlot.values().forEach {
            generations[it.ordinal]++
            jobs[it.ordinal]?.cancel()
            jobs[it.ordinal] = null
        }
    }

    private companion object {
        val publicationLocks = Array(ProfilePhotoSlot.values().size) { Mutex() }
    }
}

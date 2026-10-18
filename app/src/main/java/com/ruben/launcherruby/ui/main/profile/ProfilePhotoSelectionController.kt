package com.ruben.launcherruby.ui.main.profile

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.storage.FileUtils
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ProfilePhotoSelectionController(
    context: Context,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val onSaved: (ProfilePhotoSlot, String) -> Unit,
    private val copyImage: suspend (Uri, String) -> String? = { uri, name ->
        FileUtils.guardarImagenLocal(context.applicationContext, uri, name)
    }
) {
    private val appContext = context.applicationContext
    private val generations = LongArray(ProfilePhotoSlot.values().size)
    private val jobs = arrayOfNulls<Job>(ProfilePhotoSlot.values().size)

    fun select(slot: ProfilePhotoSlot, uri: Uri) {
        val request = ++generations[slot.ordinal]
        jobs[slot.ordinal]?.cancel()
        val stem = "foto_${slot.name.lowercase()}_perfil"
        val destination = File(appContext.filesDir, "${stem}_${UUID.randomUUID()}.jpg")
        val key = if (slot == ProfilePhotoSlot.PAPA) Prefs.Key.FOTO_PAPA else Prefs.Key.FOTO_RUBEN
        jobs[slot.ordinal] = scope.launch {
            var published = false
            var previous: String? = null
            try {
                val path = copyImage(uri, destination.name) ?: return@launch
                currentCoroutineContext().ensureActive()
                if (request != generations[slot.ordinal]) return@launch
                previous = prefs.getString(key, null)
                prefs.edit().putString(key, path).apply()
                published = true
                onSaved(slot, path)
            } finally {
                withContext(DispatcherProvider.io + NonCancellable) {
                    val obsolete = if (published) previous?.let(::File) else destination
                    obsolete?.takeUnless { published && it == destination }
                        ?.takeIf {
                            it.parentFile == appContext.filesDir &&
                                (it.name == "$stem.jpg" || it.name.startsWith("${stem}_"))
                        }?.delete()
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
}

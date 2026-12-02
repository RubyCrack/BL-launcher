package com.ruben.launcherruby.core.prefs

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** Coordinates image publication and deletion within the app process. */
internal object OwnedImages {
    private val lock = Any()
    private val generation = AtomicLong()
    private val reservations = mutableMapOf<Any, Set<String>>()
    private val ownedName = Regex("(foto_(papa|ruben)_perfil|((papa|ruben)_)?wallpaper_custom)(_[0-9a-f-]+)?(_fb)?\\.jpg")
    private val orphanTempName = Regex("(image-[0-9a-f-]+|((papa|ruben)_)?wallpaper_custom(_[0-9a-f-]+)?_fb)\\.tmp")
    private val keys = listOf(Prefs.Key.FOTO_PAPA, Prefs.Key.FOTO_RUBEN,
        Prefs.Key.WALLPAPER_PATH, Prefs.Key.WALLPAPER_PREPARED_PATH)

    fun isImageKey(key: String): Boolean = key in keys

    internal class Reservation internal constructor(val generation: Long, val id: Any)

    fun generation(): Long = generation.get()

    fun reserve(files: Collection<File>, requestedGeneration: Long): Reservation? = synchronized(lock) {
        if (requestedGeneration != generation.get()) return@synchronized null
        val canonicalPaths = try {
            files.map { it.canonicalPath }.toSet()
        } catch (_: IOException) {
            return@synchronized null
        }
        val id = Any()
        reservations[id] = canonicalPaths
        Reservation(requestedGeneration, id)
    }

    fun <T> synchronized(block: () -> T): T = kotlin.synchronized(lock, block)

    fun invalidateImports() {
        kotlin.synchronized(lock) { generation.incrementAndGet() }
    }

    fun isCurrent(reservation: Reservation): Boolean = reservation.generation == generation.get()

    fun release(reservation: Reservation) = synchronized(lock) { reservations.remove(reservation.id) }

    /** Caller holds the lock; an unreadable reference prevents deletion. */
    fun collectUnreferencedLocked(
        context: Context,
        files: Collection<File>,
        includeTemps: Boolean = false
    ): List<File> {
        val stores = ProfilePrefsManager.PROFILES.map {
            context.getSharedPreferences("${Prefs.FILE}_profile_${it.lowercase()}", Context.MODE_PRIVATE)
        } + context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        return try {
            val references = stores.flatMap { store -> keys.mapNotNull { key ->
                store.getSafeString(key, "").takeIf(String::isNotBlank)?.let { File(it).canonicalPath }
            } }.toSet()
            val reserved = reservations.values.flatten().toSet()
            val directory = context.filesDir.canonicalFile
            files.mapNotNull { candidate ->
                val file = candidate.absoluteFile
                val managed = ownedName.matches(file.name) || (includeTemps && orphanTempName.matches(file.name))
                file.takeIf {
                    managed &&
                        it.canonicalPath !in reserved &&
                        it.parentFile?.canonicalFile == directory &&
                        it.canonicalFile == File(directory, it.name) &&
                        it.canonicalPath !in references
                }
            }
        } catch (error: IOException) {
            android.util.Log.w("OwnedImages", "No se pudo comprobar una imagen", error)
            emptyList()
        }
    }

    fun releaseAndCollect(context: Context, reservation: Reservation, candidates: Collection<File>): List<File> =
        synchronized {
            release(reservation)
            collectUnreferencedLocked(context, candidates)
        }

    fun deleteFiles(files: Collection<File>) {
        files.forEach { file ->
            if (file.isFile && !file.delete()) {
                android.util.Log.w("OwnedImages", "No se pudo eliminar la imagen: ${file.name}")
            }
        }
    }

    /** Caller holds the lock; an unreadable reference prevents deletion. */
    fun deleteUnreferenced(context: Context, files: Collection<File>) {
        deleteFiles(collectUnreferencedLocked(context, files))
    }
}

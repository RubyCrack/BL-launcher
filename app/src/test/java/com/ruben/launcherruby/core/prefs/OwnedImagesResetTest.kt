package com.ruben.launcherruby.core.prefs

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OwnedImagesResetTest {
    @Test fun resetPreservesImportsUntilTheyCanObserveInvalidation() {
        fixture { context, directory ->
            val photo = File(directory, "foto_papa_perfil_${UUID.randomUUID()}.jpg").apply { writeText("photo") }
            val wallpaper = File(directory, "papa_wallpaper_custom_${UUID.randomUUID()}.jpg").apply { writeText("wallpaper") }
            val prepared = File(directory, "${wallpaper.nameWithoutExtension}_fb.jpg").apply { writeText("prepared") }
            val photoReservation = checkNotNull(OwnedImages.reserve(listOf(photo), OwnedImages.generation()))
            val wallpaperReservation = checkNotNull(OwnedImages.reserve(listOf(wallpaper, prepared), OwnedImages.generation()))
            try {
                assertTrue(ProfilePrefsManager(context).clearAllSettings())
                assertTrue(photo.isFile && wallpaper.isFile && prepared.isFile)
                OwnedImages.synchronized {
                    assertFalse(OwnedImages.isCurrent(photoReservation))
                    assertFalse(OwnedImages.isCurrent(wallpaperReservation))
                    OwnedImages.release(photoReservation)
                    OwnedImages.release(wallpaperReservation)
                    OwnedImages.deleteUnreferenced(context, listOf(photo, wallpaper, prepared))
                }
                assertFalse(photo.exists() || wallpaper.exists() || prepared.exists())
            } finally {
                OwnedImages.release(photoReservation)
                OwnedImages.release(wallpaperReservation)
            }
        }
    }

    @Test fun resetRejectsAnImportThatHasNotReservedItsFilesYet() {
        fixture { context, directory ->
            val generation = OwnedImages.generation()
            assertTrue(ProfilePrefsManager(context).clearAllSettings())
            assertNull(OwnedImages.reserve(listOf(File(directory, "foto_papa_perfil_${UUID.randomUUID()}.jpg")), generation))
        }
    }

    @Test fun cleanupKeepsSharedReferencesAndDeletesOnlyUnreferencedOwnedFiles() {
        fixture { context, directory ->
            val shared = File(directory, "papa_wallpaper_custom_${UUID.randomUUID()}.jpg").apply { writeText("shared") }
            val unused = File(directory, "papa_wallpaper_custom_${UUID.randomUUID()}.jpg").apply { writeText("unused") }
            context.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE).edit()
                .putString(Prefs.Key.WALLPAPER_PATH, shared.path).commit()
            OwnedImages.synchronized { OwnedImages.deleteUnreferenced(context, listOf(shared, unused)) }
            assertTrue(shared.isFile)
            assertFalse(unused.exists())
        }
    }

    @Test fun reserveCanonicalizesNonCanonicalPathSoCleanupKeepsTarget() {
        fixture { context, directory ->
            val name = "papa_wallpaper_custom_${UUID.randomUUID()}.jpg"
            val target = File(directory, name).apply { writeText("reserved") }
            val nonCanonical = File(File(directory, "."), name)
            val reservation = OwnedImages.reserve(listOf(nonCanonical), OwnedImages.generation())
            assertTrue(reservation != null)
            try {
                OwnedImages.synchronized {
                    assertTrue(OwnedImages.collectUnreferencedLocked(context, listOf(target)).isEmpty())
                }
            } finally {
                reservation?.let(OwnedImages::release)
            }
        }
    }

    private fun fixture(block: (Context, File) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val prefix = "owned-images-${UUID.randomUUID()}-"
        val directory = File(app.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(prefix + name, mode)
        }
        try { block(context, directory) } finally {
            directory.deleteRecursively()
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")
                .forEach { app.deleteSharedPreferences(prefix + it) }
        }
    }
}

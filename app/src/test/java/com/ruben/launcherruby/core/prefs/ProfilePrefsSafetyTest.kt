package com.ruben.launcherruby.core.prefs

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ProfilePrefsSafetyTest {
    @Test
    fun startupFinishesAnInterruptedResetAndDoesNotRepeatIt() {
        val app = RuntimeEnvironment.getApplication()
        val global = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val ruben = app.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE)
        val photo = File(app.filesDir, "foto_papa_perfil_${UUID.randomUUID()}.jpg").apply { writeText("old") }
        // The first profile store was cleared before the process stopped.
        assertTrue(global.edit().putString("internal_reset_phase", "clearing").putString("global", "old").commit())
        assertTrue(ruben.edit().putString("profile", "old").commit())

        assertTrue(ProfilePrefsManager(app).resumePendingReset())
        assertTrue(global.all.isEmpty())
        assertTrue(ruben.all.isEmpty())
        assertFalse(photo.exists())

        assertTrue(global.edit().putString("global", "new").commit())
        assertTrue(ProfilePrefsManager(app).resumePendingReset())
        assertEquals("new", global.getString("global", null))
    }

    @Test
    fun resetWaitsForGuardedWriteAndRejectsOldGeneration() {
        val app = RuntimeEnvironment.getApplication()
        val manager = ProfilePrefsManager(app)
        val generation = ProfilePrefsManager.resetGeneration()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val resetStarted = CountDownLatch(1)
        val writer = thread {
            assertTrue(runBlocking { ProfilePrefsManager.runIfResetGenerationCurrent(generation) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
                    .putString("weather_race_test", "old").commit()
            } })
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val reset = thread {
            resetStarted.countDown()
            check(manager.clearAllSettings())
        }
        assertTrue(resetStarted.await(5, TimeUnit.SECONDS))
        release.countDown()
        writer.join(5000)
        reset.join(5000)
        assertFalse(writer.isAlive)
        assertFalse(reset.isAlive)
        assertFalse(app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).contains("weather_race_test"))
        assertFalse(runBlocking { ProfilePrefsManager.runIfResetGenerationCurrent(generation) {
            error("stale work must not run")
        } })
    }

    @Test
    fun concurrentGuardWaitsInsteadOfDroppingValidWork() {
        val generation = ProfilePrefsManager.resetGeneration()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val first = thread {
            runBlocking { ProfilePrefsManager.runIfResetGenerationCurrent(generation) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            } }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        runBlocking {
            val second = launch(start = CoroutineStart.UNDISPATCHED) {
                ProfilePrefsManager.runIfResetGenerationCurrent(generation) {
                completed.countDown()
                }
            }
            assertFalse(second.isCompleted)
            release.countDown()
            second.join()
        }
        first.join(5000)
        assertFalse(first.isAlive)
        assertEquals(0L, completed.count)
    }

    @Test
    fun coordinatePairCombinesProfileAndGlobalLegacyValuesPerAxis() {
        val app = RuntimeEnvironment.getApplication()
        val global = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val ruben = app.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE)
        global.edit().putString(Prefs.Key.LAT_DEFAULT_STR, "40.123456")
            .putFloat(Prefs.Key.LON_DEFAULT, -3.25f).apply()
        ruben.edit().putFloat(Prefs.Key.LAT_DEFAULT, 41.5f).apply()

        val manager = ProfilePrefsManager(app)
        assertEquals(40.123456 to -3.25, manager.getCoordinates())
        assertEquals(41.5 to -3.25, manager.getCoordinates(ProfilePrefsManager.PROFILE_RUBEN))
    }

    @Test
    fun safeReadersRecoverFromMistypedKeysAndBlankGlobalStrings() {
        val app = RuntimeEnvironment.getApplication()
        val prefix = "prefs-safety-${UUID.randomUUID()}-"
        val dir = File(app.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = dir
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(prefix + name, mode)
        }
        try {
            val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            global.edit()
                .putInt(Prefs.Key.PERFIL_ACTIVO, 123)
                .putString(Prefs.Key.GPS_ACTIVADO, "not-a-boolean")
                .putString(Prefs.Key.BRILLO_VALOR, "bad-int")
                .putString(Prefs.Key.SESION_BOOT_ID, "not-long")
                .putString(Prefs.Key.WALLPAPER_PATH, "")
                .putString(Prefs.Key.LAT_DEFAULT_STR, "NaN")
                .putFloat(Prefs.Key.LAT_DEFAULT, Float.POSITIVE_INFINITY)
                .commit()

            val manager = ProfilePrefsManager(context)
            assertEquals(ProfilePrefsManager.PROFILE_PAPA, manager.activeProfile)
            assertTrue(manager.getBoolean(Prefs.Key.GPS_ACTIVADO, true))
            assertEquals(200, manager.getInt(Prefs.Key.BRILLO_VALOR, 200))
            assertEquals(42L, manager.getLong(Prefs.Key.SESION_BOOT_ID, 42L))
            assertNull(manager.getNullableString(Prefs.Key.WALLPAPER_PATH))

            val (lat, lon) = manager.getCoordinates()
            assertEquals(Prefs.Default.LAT_DEFAULT.toDouble(), lat, 0.0001)
            assertEquals(Prefs.Default.LON_DEFAULT.toDouble(), lon, 0.0001)

            // Reject non-finite writes and persist finite coordinate pairs atomically.
            manager.putCoordinates(41.3874, 2.1686)
            manager.putCoordinates(Double.NaN, 0.0)
            assertEquals(41.3874 to 2.1686, manager.getCoordinates())

            // Mistyped key replacement via replaceStringsSync must not throw ClassCastException.
            assertNotNull(global.replaceStringsSync(mapOf(Prefs.Key.PERFIL_ACTIVO to ProfilePrefsManager.PROFILE_RUBEN)))
            assertEquals(ProfilePrefsManager.PROFILE_RUBEN, manager.activeProfile)

            // clearAllSettings deletes orphan .tmp files and increments resetGeneration.
            val orphanImport = File(dir, "image-${UUID.randomUUID()}.tmp").apply { writeText("partial") }
            val orphanFb = File(dir, "papa_wallpaper_custom_${UUID.randomUUID()}_fb.tmp").apply { writeText("fb") }
            val beforeGen = ProfilePrefsManager.resetGeneration()
            assertTrue(manager.clearAllSettings())
            assertFalse(orphanImport.exists())
            assertFalse(orphanFb.exists())
            assertEquals(beforeGen + 1L, ProfilePrefsManager.resetGeneration())
        } finally {
            dir.deleteRecursively()
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")
                .forEach { app.deleteSharedPreferences(prefix + it) }
        }
    }
}

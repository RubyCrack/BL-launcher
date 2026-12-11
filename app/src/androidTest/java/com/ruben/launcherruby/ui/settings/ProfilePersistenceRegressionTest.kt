package com.ruben.launcherruby.ui.settings

import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.os.Looper
import android.os.SystemClock
import android.view.LayoutInflater
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.home.profile.HomeProfileSwitchController
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchController
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.databinding.TabUserProfileBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ProfilePersistenceRegressionTest {
    @Test fun homeCommitsProfileAndSessionTogetherBeforeRecreating() = assertAtomicLaunch("home")

    @Test fun selectorCommitsProfileAndSessionTogetherBeforeOpeningHome() = assertAtomicLaunch("selector")

    private fun assertAtomicLaunch(origin: String) = Fixture().use { f ->
        f.prefs.edit().putString(Prefs.Key.PERFIL_ACTIVO, "PAPA")
            .putString(Prefs.Key.SESION_ACTIVA, "PAPA").putBoolean(Prefs.Key.SESION_CONFIRMADA, true)
            .putString(Prefs.Key.SESION_BOOT_ID, "previous-boot").commit()
        val committed = CountDownLatch(1)
        val selections = java.util.concurrent.CopyOnWriteArrayList<Pair<String?, String?>>()
        f.commit = { _, editor ->
            assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
            editor.commit().also {
                selections += f.prefs.getString(Prefs.Key.PERFIL_ACTIVO, null) to
                    f.prefs.getString(Prefs.Key.SESION_ACTIVA, null)
                committed.countDown()
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? =
                if (intent.component?.className == HomeActivity::class.java.name) Instrumentation.ActivityResult(0, null) else null
        }
        var home: HomeProfileSwitchController? = null
        instrumentation.addMonitor(monitor)
        try {
            f.main {
                if (origin == "home") {
                    home = HomeProfileSwitchController(f.activity, f.profiles, f.activity.lifecycleScope)
                    home!!.toggleProfile()
                } else {
                    MainProfileLaunchController(f.activity, f.prefs, f.profiles)
                        .launchProfile("RUBEN", activateSession = true)
                }
            }
            assertTrue(committed.await(2, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertEquals("Navigation must follow one complete durable selection",
                listOf("RUBEN" to "RUBEN"), selections.toList())
            assertTrue(f.prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false))
        } finally {
            instrumentation.runOnMainSync { home?.close() }
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun failedProfileCommitRestoresThePreviousSelection() = Fixture().use { f ->
        assertTrue(f.prefs.edit().putString(Prefs.Key.PERFIL_ACTIVO, "PAPA").commit())
        f.commit = { _, editor -> editor.commit(); false }
        assertFalse(f.profiles.setActiveProfile("RUBEN"))
        assertEquals("PAPA", f.profiles.activeProfile)
    }

    @Test fun bothSettingsProfileButtonsAreBlockedWhileMoving() = Fixture().use { f ->
        f.main {
            DrivingActionSignals.updateVehicle(50, SystemClock.elapsedRealtime())
            f.bind().apply {
                btnSwitchProfile.performClick()
                btnChooseProfile.performClick()
            }
        }
        assertFalse(f.navigated.await(500, TimeUnit.MILLISECONDS))
        assertEquals("PAPA", f.profiles.activeProfile)
        assertFalse(f.prefs.contains(Prefs.Key.SESION_ACTIVA))
    }

    @Test fun pausedSettingsDeliversItsCommittedSelectionOnlyAfterResuming() = Fixture().use { f ->
        f.prefs.edit().putString(Prefs.Key.PERFIL_ACTIVO, "PAPA").putString(Prefs.Key.SESION_ACTIVA, "PAPA").commit()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val commits = AtomicInteger()
        f.commit = { _, editor ->
            assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
            commits.incrementAndGet()
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            editor.commit().also { completed.countDown() }
        }
        try {
            f.main { f.bind().btnSwitchProfile.performClick() }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            f.scenario.moveToState(Lifecycle.State.CREATED)
            release.countDown()
            assertTrue(completed.await(2, TimeUnit.SECONDS))
            assertFalse(f.navigated.await(500, TimeUnit.MILLISECONDS))
            assertEquals(1, commits.get())
            assertEquals("RUBEN", f.profiles.activeProfile)
            assertEquals("RUBEN", f.prefs.getString(Prefs.Key.SESION_ACTIVA, null))
            assertTrue(f.prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false))
            f.scenario.moveToState(Lifecycle.State.RESUMED)
            assertTrue(f.navigated.await(2, TimeUnit.SECONDS))
        } finally { release.countDown() }
    }

    @Test fun failedProfileWriteCannotActivateSessionOrNavigate() = Fixture().use { f ->
        val completed = CountDownLatch(2) // failed write and rollback
        f.commit = { _, editor -> editor.commit(); completed.countDown(); false }
        f.main { f.bind().btnSwitchProfile.performClick() }
        assertTrue(completed.await(2, TimeUnit.SECONDS))
        assertFalse(f.navigated.await(500, TimeUnit.MILLISECONDS))
        assertEquals("PAPA", f.profiles.activeProfile)
        assertFalse(f.prefs.contains(Prefs.Key.SESION_ACTIVA))
    }

    @Test fun failedAtomicSelectionRestoresThePreviousProfileAndSession() = Fixture().use { f ->
        assertTrue(f.prefs.edit().putString(Prefs.Key.PERFIL_ACTIVO, "PAPA")
            .putString(Prefs.Key.SESION_ACTIVA, "PAPA").putBoolean(Prefs.Key.SESION_CONFIRMADA, true)
            .putString(Prefs.Key.SESION_BOOT_ID, "previous-boot").commit())
        val commits = AtomicInteger()
        val restored = CountDownLatch(1)
        f.commit = { _, editor ->
            editor.commit()
            when (commits.incrementAndGet()) {
                1 -> false
                2 -> { restored.countDown(); false }
                else -> true
            }
        }
        f.main { f.bind().btnSwitchProfile.performClick() }
        assertTrue(restored.await(2, TimeUnit.SECONDS))
        assertFalse(f.navigated.await(500, TimeUnit.MILLISECONDS))
        assertEquals("PAPA", f.profiles.activeProfile)
        assertEquals("PAPA", f.prefs.getString(Prefs.Key.SESION_ACTIVA, null))
        assertEquals("previous-boot", f.prefs.getString(Prefs.Key.SESION_BOOT_ID, null))
        assertTrue(f.prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false))
    }

    @Test fun selectorAndHomeStopOnFailedProfileOrFallbackPackageWrites() {
        for (origin in listOf("home", "selector", "recovery")) Fixture().use { f ->
            val recovery = origin == "recovery"
            if (recovery) f.prefs.edit().putString(Prefs.Key.PKG_RUBEN, "missing.profile.launcher").commit()
            val completed = CountDownLatch(if (recovery) 3 else 2)
            val commits = AtomicInteger()
            val attempted = CountDownLatch(1)
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val monitor = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (intent.component?.className != HomeActivity::class.java.name) return null
                    attempted.countDown()
                    return Instrumentation.ActivityResult(0, null)
                }
            }
            f.commit = { _, editor ->
                editor.commit()
                completed.countDown()
                recovery && commits.incrementAndGet() == 1
            }
            instrumentation.addMonitor(monitor)
            var homeController: HomeProfileSwitchController? = null
            try {
                f.main {
                    if (origin == "home") {
                        homeController = HomeProfileSwitchController(f.activity, f.profiles, f.activity.lifecycleScope)
                        homeController!!.toggleProfile()
                    } else {
                        MainProfileLaunchController(f.activity, f.prefs, f.profiles)
                            .launchProfile("RUBEN", activateSession = true)
                    }
                }
                assertTrue(completed.await(2, TimeUnit.SECONDS))
                assertFalse(attempted.await(500, TimeUnit.MILLISECONDS))
                assertEquals(if (recovery) "RUBEN" else "PAPA", f.profiles.activeProfile)
                if (recovery) assertEquals("missing.profile.launcher", f.prefs.getString(Prefs.Key.PKG_RUBEN, null))
                else assertFalse(f.prefs.contains(Prefs.Key.SESION_ACTIVA))
                val initialActivity = f.activity
                f.main { assertSame("Failed Home switch recreated the activity", initialActivity, f.activity) }
            } finally {
                f.main { homeController?.close() }
                instrumentation.removeMonitor(monitor)
            }
        }
    }

    @Test fun successfulSettingsSelectionAndReturnToSelectorKeepTheirSessionSemantics() {
        for (chooseSelector in listOf(false, true)) Fixture().use { f ->
            f.prefs.edit().putString(Prefs.Key.SESION_ACTIVA, "PAPA")
                .putBoolean(Prefs.Key.SESION_CONFIRMADA, true).commit()
            f.main {
                val binding = f.bind()
                if (chooseSelector) binding.btnChooseProfile.performClick()
                else binding.btnSwitchProfile.performClick()
            }
            assertTrue(f.navigated.await(2, TimeUnit.SECONDS))
            assertEquals(if (chooseSelector) "PAPA" else "RUBEN", f.profiles.activeProfile)
            assertEquals(if (chooseSelector) null else "RUBEN", f.prefs.getString(Prefs.Key.SESION_ACTIVA, null))
            assertEquals(!chooseSelector, f.prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false))
        }
    }

    @Test fun resetCommitsAllFilesOffMainAndIgnoresDuplicateRequests() = Fixture().use { f ->
        f.seedResetFiles()
        val commits = AtomicInteger()
        val success = CountDownLatch(1)
        f.commit = { _, editor ->
            assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
            commits.incrementAndGet()
            editor.commit()
        }
        f.main {
            val controller = SettingsResetController(f.activity, f.profiles,
                onSuccess = { success.countDown() }, onFailure = { fail("Reset failed") })
            controller.reset()
            controller.reset()
        }
        assertTrue(success.await(2, TimeUnit.SECONDS))
        assertEquals(5, commits.get())
        f.assertResetFilesEmpty()
    }

    @Test fun failedResetAtAnyFileCannotReportSuccessAndCanBeRetried() {
        for (failureAt in 1..3) Fixture().use { f ->
            f.seedResetFiles()
            val commits = AtomicInteger()
            val failures = CountDownLatch(1)
            val success = CountDownLatch(1)
            f.commit = { _, editor -> editor.commit() && commits.incrementAndGet() != failureAt + 1 }
            lateinit var controller: SettingsResetController
            f.main {
                controller = SettingsResetController(f.activity, f.profiles,
                    onSuccess = { success.countDown() }, onFailure = { failures.countDown() })
                controller.reset()
            }
            assertTrue(failures.await(2, TimeUnit.SECONDS))
            assertEquals(1L, success.count)
            assertEquals(failureAt + 1, commits.get())
            if (failureAt < 3) assertEquals("keep", f.prefs.getString("global", null))
            f.commit = { _, editor -> editor.commit() }
            f.main { controller.reset() }
            assertTrue(success.await(2, TimeUnit.SECONDS))
            f.assertResetFilesEmpty()
        }
    }

    @Test fun startupDoesNotClearSettingsAfterResetMarkerCreationFails() = Fixture().use { f ->
        f.seedResetFiles()
        val commits = AtomicInteger()
        // A failed commit can still publish its edit to the in-memory preferences.
        f.commit = { _, editor -> editor.commit() && commits.incrementAndGet() != 1 }
        assertFalse(f.profiles.clearAllSettings())
        f.commit = { _, editor -> editor.commit() }
        assertTrue(f.prefs.edit().putString("new", "saved").commit())

        assertTrue(ProfilePrefsManager(f.context).resumePendingReset())
        assertEquals(mapOf("global" to "keep", "new" to "saved"), f.prefs.all)
        val ruben = f.context.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE)
        assertEquals("keep", ruben.getString("profile", null))
    }

    @Test fun startupPreservesNewSettingsAfterResetMarkerRemovalFails() = Fixture().use { f ->
        f.seedResetFiles()
        val commits = AtomicInteger()
        f.commit = { _, editor -> commits.incrementAndGet() != 5 && editor.commit() }
        assertFalse(f.profiles.clearAllSettings())
        assertEquals(5, commits.get())
        assertNull(f.prefs.getString("global", null))
        f.commit = { _, editor -> editor.commit() }
        val ruben = f.context.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE)
        assertTrue(f.prefs.edit().putString("global", "new").commit())
        assertTrue(ruben.edit().putString("profile", "new").commit())

        assertTrue(ProfilePrefsManager(f.context).resumePendingReset())
        assertEquals(mapOf("global" to "new"), f.prefs.all)
        assertEquals(mapOf("profile" to "new"), ruben.all)
    }

    @Test fun pausedResetDeliversItsResultOnlyAfterResuming() = Fixture().use { f ->
        f.seedResetFiles()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completed = CountDownLatch(3)
        val callbacks = CountDownLatch(1)
        val first = AtomicBoolean(true)
        f.commit = { _, editor ->
            if (first.compareAndSet(true, false)) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            editor.commit().also { completed.countDown() }
        }
        try {
            f.main {
                SettingsResetController(f.activity, f.profiles,
                    onSuccess = { callbacks.countDown() }, onFailure = { callbacks.countDown() }).reset()
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            f.scenario.moveToState(Lifecycle.State.CREATED)
            release.countDown()
            assertTrue(completed.await(2, TimeUnit.SECONDS))
            assertFalse(callbacks.await(500, TimeUnit.MILLISECONDS))
            f.assertResetFilesEmpty()
            f.scenario.moveToState(Lifecycle.State.RESUMED)
            assertTrue(callbacks.await(2, TimeUnit.SECONDS))
        } finally { release.countDown() }
    }

    @Test fun successfulResetDeletesOwnedImagesAndPreservesOtherFiles() = Fixture().use { f ->
        val token = UUID.randomUUID().toString()
        val photo = java.io.File(f.files, "foto_papa_perfil_$token.jpg").apply { writeText("photo") }
        val wallpaper = java.io.File(f.files, "papa_wallpaper_custom_$token.jpg").apply { writeText("wallpaper") }
        val prepared = java.io.File(f.files, "papa_wallpaper_custom_${token}_fb.jpg").apply { writeText("prepared") }
        val unrelated = java.io.File(f.files, "keep.txt").apply { writeText("keep") }
        val outside = java.io.File(f.files.parentFile, "foto_ruben_perfil_$token.jpg").apply { writeText("outside") }
        val link = java.io.File(f.files, "foto_ruben_perfil_$token.jpg")
        try {
            android.system.Os.symlink(outside.path, link.path)
            f.prefs.edit().putString(Prefs.Key.FOTO_PAPA, photo.path)
                .putString(Prefs.Key.FOTO_RUBEN, outside.path).putString(Prefs.Key.WALLPAPER_PATH, unrelated.path).commit()
            f.context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE).edit()
                .putString(Prefs.Key.WALLPAPER_PATH, wallpaper.path)
                .putString(Prefs.Key.WALLPAPER_PREPARED_PATH, prepared.path).commit()
            // The same image can be referenced from multiple preference stores.
            f.context.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE).edit()
                .putString(Prefs.Key.WALLPAPER_PATH, wallpaper.path)
                .putString(Prefs.Key.FOTO_RUBEN, link.path).putInt(Prefs.Key.FOTO_PAPA, 42).commit()
            val success = CountDownLatch(1)
            f.main {
                SettingsResetController(f.activity, f.profiles,
                    onSuccess = { success.countDown() }, onFailure = { fail("Reset failed") }).reset()
            }
            assertTrue(success.await(2, TimeUnit.SECONDS))
            f.assertResetFilesEmpty()
            assertFalse(photo.exists())
            assertFalse(wallpaper.exists())
            assertFalse(prepared.exists())
            assertTrue(unrelated.isFile)
            assertTrue(outside.isFile)
            assertTrue(link.exists())
        } finally { outside.delete() }
    }

    @Test fun failedResetRetainsImagesUntilAllStoresConfirmTheClear() = Fixture().use { f ->
        val photo = java.io.File(f.files, "foto_papa_perfil_${UUID.randomUUID()}.jpg").apply { writeText("photo") }
        f.prefs.edit().putString(Prefs.Key.FOTO_PAPA, photo.path).commit()
        f.commit = { _, _ -> false }
        val failure = CountDownLatch(1)
        f.main {
            SettingsResetController(f.activity, f.profiles,
                onSuccess = { fail("Reset must fail") }, onFailure = { failure.countDown() }).reset()
        }
        assertTrue(failure.await(2, TimeUnit.SECONDS))
        assertTrue(photo.isFile)
    }

    @Test fun resetKeepsAnImageThatWasReferencedAgainBeforeCleanup() = Fixture().use { f ->
        val photo = java.io.File(f.files, "foto_papa_perfil_${UUID.randomUUID()}.jpg").apply { writeText("photo") }
        f.prefs.edit().putString(Prefs.Key.FOTO_PAPA, photo.path).commit()
        f.commit = { name, editor ->
            editor.commit().also {
                if (name == Prefs.FILE && f.prefs.getString(Prefs.Key.FOTO_PAPA, null) == null) {
                    f.commit = { _, next -> next.commit() }
                    f.prefs.edit().putString(Prefs.Key.FOTO_PAPA, photo.path).commit()
                }
            }
        }
        val success = CountDownLatch(1)
        f.main {
            SettingsResetController(f.activity, f.profiles,
                onSuccess = { success.countDown() }, onFailure = { fail("Reset failed") }).reset()
        }
        assertTrue(success.await(2, TimeUnit.SECONDS))
        assertEquals(photo.path, f.prefs.getString(Prefs.Key.FOTO_PAPA, null))
        assertTrue(photo.isFile)
    }

    private class Fixture : AutoCloseable {
        private val instrumentation = InstrumentationRegistry.getInstrumentation()
        private val target = instrumentation.targetContext
        private val prefix = "profile-regression-${UUID.randomUUID()}-"
        val files = java.io.File(target.cacheDir, prefix).apply { mkdirs() }
        private val stores = CopyOnWriteArraySet<String>()
        private val speedFields = listOf("vehicle", "gps").map { name ->
            DrivingActionSignals.javaClass.getDeclaredField(name).apply { isAccessible = true }
        }
        private val previousSpeeds = speedFields.map { it.get(DrivingActionSignals) }
        val scenario = ActivityScenario.launch(MapSettingsTestActivity::class.java)
        lateinit var activity: MapSettingsTestActivity
        lateinit var context: Context
        lateinit var prefs: SharedPreferences
        lateinit var profiles: ProfilePrefsManager
        private lateinit var guard: DrivingActionGuard
        val navigated = CountDownLatch(1)
        var commit: (String, SharedPreferences.Editor) -> Boolean = { _, editor -> editor.commit() }

        init {
            main {
                speedFields.forEach { it.set(DrivingActionSignals, null) }
                DrivingActionSignals.updateVehicle(0, SystemClock.elapsedRealtime())
                context = object : ContextWrapper(activity) {
                    override fun getApplicationContext(): Context = this
                    override fun getFilesDir() = files
                    override fun startActivity(intent: Intent) { navigated.countDown() }
                    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                        stores += prefix + name
                        val actual = target.getSharedPreferences(prefix + name, mode)
                        return object : SharedPreferences by actual {
                            override fun edit(): SharedPreferences.Editor {
                                val editor = actual.edit()
                                return object : SharedPreferences.Editor by editor {
                                    override fun clear(): SharedPreferences.Editor { editor.clear(); return this }
                                    override fun remove(key: String?): SharedPreferences.Editor {
                                        editor.remove(key); return this
                                    }
                                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                                        editor.putString(key, value); return this
                                    }
                                    override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                                        editor.putBoolean(key, value); return this
                                    }
                                    override fun commit() = commit(name, editor)
                                }
                            }
                        }
                    }
                }
                prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
                profiles = ProfilePrefsManager(context)
                guard = DrivingActionGuard(activity)
            }
        }

        fun main(block: () -> Unit) { scenario.onActivity { activity = it; block() } }
        fun bind(): TabUserProfileBinding {
            val binding = TabUserProfileBinding.inflate(LayoutInflater.from(activity))
            SettingsUserController(context, prefs, profiles, { _, _ -> }, { it }, activity.lifecycleScope,
                activity, guard, {}).bind(binding)
            return binding
        }
        fun seedResetFiles() {
            prefs.edit().putString("global", "keep").commit()
            for (profile in listOf("papa", "ruben")) {
                context.getSharedPreferences("${Prefs.FILE}_profile_$profile", Context.MODE_PRIVATE)
                    .edit().putString("profile", "keep").commit()
            }
        }
        fun assertResetFilesEmpty() {
            assertTrue(prefs.all.isEmpty())
            for (profile in listOf("papa", "ruben")) {
                assertTrue(context.getSharedPreferences("${Prefs.FILE}_profile_$profile", Context.MODE_PRIVATE).all.isEmpty())
            }
        }
        override fun close() {
            instrumentation.runOnMainSync { guard.close() }
            scenario.close()
            speedFields.forEachIndexed { index, field -> field.set(DrivingActionSignals, previousSpeeds[index]) }
            stores.forEach { target.deleteSharedPreferences(it) }
            files.deleteRecursively()
        }
    }
}

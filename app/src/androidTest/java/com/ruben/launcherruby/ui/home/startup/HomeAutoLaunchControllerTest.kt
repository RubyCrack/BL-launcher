package com.ruben.launcherruby.ui.home.startup

import android.content.Context
import android.content.Intent
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.ComponentName
import android.os.Looper
import android.os.ResultReceiver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayService
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class HomeAutoLaunchControllerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun alreadyPlayingConsumesBootWhileCommitIsPendingAndHomeIsDestroyed() {
        Fixture().use { f ->
            var completed = 0
            instrumentation.runOnMainSync {
                val callback: () -> Unit = { completed++; f.markCompleted() }
                runBlocking {
                    val sequence = StartupAppSequence(
                        { true }, { true }, { true }, { true }, { false }, { true },
                        { error("An already-playing app must not be opened") }
                    )
                    assertNull(sequence.run(listOf("com.example.player"), callback))
                }
                assertEquals(1, completed)
            }
            assertTrue(f.entered.await(5, TimeUnit.SECONDS))
            assertFalse(f.commitOnMain)
            instrumentation.runOnMainSync {
                f.controller.schedulePostStartup()
                assertNull(f.launchJob())
                f.markCompleted()
            }
            f.prefs.setActiveProfile(ProfilePrefsManager.PROFILE_RUBEN)
            instrumentation.runOnMainSync { f.controller.destroy(); f.job.cancel() }
            f.release.countDown()
            assertTrue(f.finished.await(5, TimeUnit.SECONDS))
            assertEquals(1, f.commits)
            assertNull(f.prefs.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID))
            f.prefs.setActiveProfile(ProfilePrefsManager.PROFILE_PAPA)
            assertFalse(f.prefs.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID).isNullOrBlank())
        }
    }

    @Test fun failedOrThrowingCommitDoesNotRearmTheSameProcess() {
        for (throws in listOf(false, true)) Fixture(failWrite = true, throwWrite = throws).use { f ->
            f.release.countDown()
            instrumentation.runOnMainSync { f.markCompleted() }
            assertTrue(f.finished.await(5, TimeUnit.SECONDS))
            assertNull(f.prefs.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID))
            instrumentation.runOnMainSync {
                f.controller.schedulePostStartup()
                assertNull(f.launchJob())
            }
        }
    }

    @Test fun explicitProfileWriteKeepsGlobalKeysInTheGlobalStore() {
        Fixture().use { f ->
            assertTrue(f.prefs.putStringSync(Prefs.Key.PERFIL_ACTIVO, "PAPA", "RUBEN"))
            assertEquals("PAPA", f.context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
                .getString(Prefs.Key.PERFIL_ACTIVO, null))
            assertFalse(f.context.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE)
                .contains(Prefs.Key.PERFIL_ACTIVO))
        }
    }

    @Test fun disablingAutolaunchDuringInitialDelayPreventsOpening() {
        Fixture().use { f ->
            f.alreadyPlaying = false
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            instrumentation.runOnMainSync { f.controller.schedulePostStartup() }
            f.prefs.putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false)
            android.os.SystemClock.sleep(4_800L)
            instrumentation.waitForIdleSync()
            assertEquals(0, f.opened)
            assertEquals(0, f.commits)
        }
    }

    @Test fun profileChangeDuringInitialDelayDoesNotLaunchUnderOldProfile() {
        Fixture().use { f ->
            f.alreadyPlaying = false
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            instrumentation.runOnMainSync { f.controller.schedulePostStartup() }
            f.prefs.setActiveProfile(ProfilePrefsManager.PROFILE_RUBEN)
            android.os.SystemClock.sleep(4_800L)
            instrumentation.waitForIdleSync()
            assertEquals(0, f.opened)
            assertEquals(0, f.commits)
        }
    }

    @Test fun knownForegroundChangeCancelsReturnButMissingUsageDoesNotLoseSingleAppReturn() {
        for (unchanged in listOf(false, null, true)) Fixture().use { f ->
            f.foreground = false
            f.stayedInApp = unchanged
            instrumentation.runOnMainSync { f.scheduleReturn() }
            android.os.SystemClock.sleep(300L)
            instrumentation.waitForIdleSync()
            assertEquals(if (unchanged == false) 0 else 1, f.opened)
        }
    }

    @Test fun homeResumeCancelsScheduledReturnAndLateSelectionReadiness() {
        Fixture().use { f ->
            f.foreground = false
            instrumentation.runOnMainSync {
                f.controller.onMusicAppOpening("player")
                f.scheduleReturn()
                f.controller.onHomeResumed()
                f.controller.scheduleReturnAfterAutoResume("player")
            }
            android.os.SystemClock.sleep(300L)
            instrumentation.waitForIdleSync()
            assertEquals(0, f.opened)
        }
    }

    @Test fun destroyCancelsStartupAndRejectsLateSchedulingWhileOwnerIsStillResumed() {
        Fixture().use { f ->
            f.alreadyPlaying = false
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                val pending = f.launchJob() as Job
                assertTrue(pending.isActive)
                f.controller.destroy()
                assertTrue(pending.isCancelled)
                assertTrue("Controller teardown must not rely on Activity scope cancellation", f.job.isActive)
                assertEquals(Lifecycle.State.RESUMED, f.lifecycleState())
                f.controller.schedulePostStartup()
                f.controller.onMusicAppOpening("player")
                f.controller.scheduleReturnAfterAutoResume("player")
                assertNull(f.launchJob())
                assertNull(f.controllerField("returnJob"))
                assertNull(f.controllerField("selectionTarget"))
            }
            assertEquals(0, f.opened)
            assertEquals(0, f.commits)
        }
    }

    @Test fun destroyCancelsReturnTimerWithoutDestroyingTheLiveOwner() {
        Fixture().use { f ->
            f.foreground = false
            instrumentation.runOnMainSync {
                f.resume()
                f.scheduleReturn()
                val pending = f.controllerField("returnJob") as Job
                assertTrue(pending.isActive)
                f.controller.destroy()
                assertTrue(pending.isCancelled)
                assertNull(f.controllerField("returnJob"))
                assertTrue(f.job.isActive)
                assertEquals(Lifecycle.State.RESUMED, f.lifecycleState())
                f.controller.onMusicAppOpening("player")
                f.controller.scheduleReturnAfterAutoResume("player")
                assertNull(f.controllerField("returnJob"))
            }
            android.os.SystemClock.sleep(300L)
            instrumentation.waitForIdleSync()
            assertEquals(0, f.opened)
        }
    }

    @Test fun destroyStopsOverlayAndIgnoresAnAlreadyDeliveredResult() {
        Fixture().use { f ->
            f.foreground = false
            lateinit var receiver: ResultReceiver
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.onMusicAppOpening("player")
                f.overlayController().start()
                assertEquals(1, f.overlayStarts)
                assertTrue(f.overlayController().isActive)
                receiver = requireNotNull(f.overlayReceiver)
                f.controller.destroy()
                assertFalse(f.overlayController().isActive)
                assertEquals(1, f.overlayStops)
                assertNull(f.controllerField("selectionTarget"))
                assertTrue(f.job.isActive)
                assertEquals(Lifecycle.State.RESUMED, f.lifecycleState())
            }
            receiver.send(AutoResumeOverlayReturnController.Event.RETURN.code, null)
            receiver.send(AutoResumeOverlayReturnController.Event.UNAVAILABLE.code, null)
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertNull(f.controllerField("returnJob"))
                assertFalse(f.overlayController().isActive)
                assertEquals(1, f.overlayStarts)
                assertEquals(1, f.overlayStops)
            }
            assertEquals(0, f.opened)
        }
    }

    private inner class Fixture(val failWrite: Boolean = false, val throwWrite: Boolean = false) : AutoCloseable {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        @Volatile var commitOnMain = false
        @Volatile var commits = 0
        @Volatile var opened = 0
        var overlayStarts = 0
        var overlayStops = 0
        var overlayReceiver: ResultReceiver? = null
        var alreadyPlaying = true
        var foreground = true
        var stayedInApp: Boolean? = null
        private val stores = ConcurrentHashMap<String, SharedPreferences>()
        private val prefix = "startup_regression_${UUID.randomUUID()}_"
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getApplicationContext(): Context = this
            override fun startActivity(intent: Intent) { opened++ }
            override fun startService(service: Intent): ComponentName? {
                overlayStarts++
                overlayReceiver = service.getParcelableExtra(AutoResumeOverlayService.EXTRA_CALLBACK)
                return service.component
            }
            override fun stopService(name: Intent): Boolean { overlayStops++; return true }
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val store = stores.getOrPut(name) { super.getSharedPreferences(prefix + name, mode) }
                return object : SharedPreferences by store {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = store.edit()
                        var bootMark = false
                        return object : SharedPreferences.Editor by editor {
                            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                                bootMark = key == Prefs.Key.AUTO_LAUNCH_BOOT_ID
                                editor.putString(key, value)
                                return this
                            }
                            override fun commit(): Boolean {
                                if (!bootMark) return editor.commit()
                                commitOnMain = Looper.myLooper() == Looper.getMainLooper()
                                entered.countDown()
                                try {
                                    check(release.await(5, TimeUnit.SECONDS))
                                    commits++
                                    if (throwWrite) error("simulated disk failure")
                                    return !failWrite && editor.commit()
                                } finally {
                                    finished.countDown()
                                }
                            }
                        }
                    }
                }
            }
        }
        val prefs = ProfilePrefsManager(context)
        private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        private val scope = owner.lifecycleScope
        val job = scope.coroutineContext[Job]!!
        val controller = HomeAutoLaunchController(context, prefs, scope,
            isActivityUnavailable = { false }, isPackagePlaybackActive = { true }, isAlreadyPlaying = { alreadyPlaying },
            isLauncherForeground = { foreground }, stayedInApp = { _, _ -> stayedInApp })
        @Suppress("UNCHECKED_CAST")
        private val executed = HomeAutoLaunchController::class.java.getDeclaredField("autoLaunchExecutedProfiles")
            .apply { isAccessible = true }.get(null) as MutableSet<String>
        private val previous = executed.toSet()
        init {
            instrumentation.runOnMainSync { owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE) }
            prefs.putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, true)
            executed.clear()
        }

        fun scheduleReturn() {
            HomeAutoLaunchController::class.java.declaredMethods.single { it.name == "scheduleReturnAfterDelay" }
                .apply { isAccessible = true }
                .invoke(controller, 30L, AutoLaunchTarget("player", System.currentTimeMillis()), "test", null)
        }

        fun markCompleted() {
            HomeAutoLaunchController::class.java.getDeclaredMethod("marcarLanzadoEnEsteArranque", String::class.java)
                .apply { isAccessible = true }.invoke(controller, ProfilePrefsManager.PROFILE_PAPA)
        }
        fun launchJob(): Any? = HomeAutoLaunchController::class.java.getDeclaredField("launchJob")
            .apply { isAccessible = true }.get(controller)

        fun controllerField(name: String): Any? = HomeAutoLaunchController::class.java.getDeclaredField(name)
            .apply { isAccessible = true }.get(controller)
        fun overlayController() = controllerField("overlayReturnController") as AutoResumeOverlayReturnController
        fun lifecycleState() = owner.lifecycle.currentState
        fun resume() {
            owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
            owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        override fun close() {
            release.countDown()
            instrumentation.runOnMainSync { controller.destroy(); job.cancel() }
            if (entered.count == 0L) assertTrue(finished.await(5, TimeUnit.SECONDS))
            executed.clear()
            executed.addAll(previous)
            stores.values.forEach { it.edit().clear().commit() }
        }
    }
}

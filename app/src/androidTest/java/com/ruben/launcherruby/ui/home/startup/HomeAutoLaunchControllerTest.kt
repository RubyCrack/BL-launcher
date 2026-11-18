package com.ruben.launcherruby.ui.home.startup

import android.content.Context
import android.content.Intent
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.ComponentName
import android.app.AppOpsManager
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
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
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

    @Test fun sleepRetiresCountdownWhileHomeIsStoppedAndWakeRearmsThroughReadiness() {
        Fixture().use { f ->
            lateinit var oldLaunch: Job
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                oldLaunch = f.launchJob() as Job
                f.pause()
                f.startupReady = false
                f.power.value = McuState(accActive = false, powerAwake = false, powerRevision = 1)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertTrue(oldLaunch.isCancelled)
                assertNull(f.launchJob())
                f.controller.schedulePostStartup()
                assertNull(f.launchJob())
                f.startupReady = true
                f.power.value = McuState(powerRevision = 1)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertTrue((f.launchJob() as Job).isActive)
                assertNotSame(oldLaunch, f.launchJob())
                val observer = f.controllerField("powerObserver") as Job
                f.controller.destroy()
                assertTrue(observer.isCancelled)
            }
        }
    }

    @Test fun conflatedOffOnRetiresTheCountdownBeforeItCanLaunch() {
        Fixture().use { f ->
            lateinit var oldLaunch: Job
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                oldLaunch = f.launchJob() as Job
                f.startupReady = false
                f.power.value = McuState(accActive = false, powerAwake = false, powerRevision = 1)
                f.power.value = McuState(powerRevision = 1)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertTrue(oldLaunch.isCancelled)
                assertNull(f.launchJob())
                assertEquals(0, f.opened)
            }
        }
    }

    @Test fun modalAttentionCancelsCountdownAndDismissalRearmsTheFullDelay() {
        Fixture().use { f ->
            f.alreadyPlaying = false
            f.release.countDown()
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            lateinit var cancelled: Job
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                cancelled = f.launchJob() as Job
                f.startupReady = false
                f.controller.onStartupFocusChanged(false)
                f.controller.schedulePostStartup()
                assertNull(f.launchJob())
            }
            runBlocking { cancelled.join(); delay(4_700L) }
            instrumentation.runOnMainSync {
                assertEquals(0, f.opened)
                assertNull(f.prefs.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID))
                f.startupReady = true
                f.controller.onStartupFocusChanged(true)
                assertEquals(0, f.opened)
            }
            lateinit var resumed: Job
            instrumentation.runOnMainSync { resumed = f.launchJob() as Job }
            runBlocking { withTimeout(8_000L) { resumed.join() } }
            instrumentation.runOnMainSync { assertEquals(1, f.opened) }
        }
    }

    @Test fun unknownUsageWithTwoAppsKeepsTheFirstAppsTimedReturn() = withOverlayPermission(false) {
        Fixture().use { f ->
            f.alreadyPlaying = false
            f.release.countDown()
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_2, instrumentation.targetContext.packageName)
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s")
            lateinit var launch: Job
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                launch = f.launchJob() as Job
            }
            runBlocking { withTimeout(20_000L) { launch.join() } }
            instrumentation.runOnMainSync {
                assertEquals(1, f.opened)
                assertEquals("com.android.settings", (f.controllerField("selectionTarget") as AutoLaunchTarget).packageName)
                assertTrue((f.controllerField("returnJob") as Job).isActive)
            }
        }
    }

    @Test fun startupShowsTheReturnOverlayAndStayWaitsForTheUsersReturnTap() = withOverlayPermission(true) {
        Fixture().use { f ->
            f.alreadyPlaying = false
            f.release.countDown()
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s")
            lateinit var launch: Job
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                launch = f.launchJob() as Job
            }
            runBlocking { withTimeout(8_000L) { launch.join() } }
            instrumentation.runOnMainSync {
                assertEquals("Startup return must show its cancelable overlay", 1, f.overlayStarts)
                assertEquals(30_000L, f.overlayDurationMs)
                assertTrue(f.overlayController().isActive)
                assertNull(f.controllerField("returnJob"))
            }
            requireNotNull(f.overlayReceiver).send(AutoResumeOverlayReturnController.Event.MANUAL.code, null)
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertTrue(f.overlayController().isManual)
                assertEquals(1, f.opened)
                assertNull(f.controllerField("returnJob"))
            }
            requireNotNull(f.overlayReceiver).send(AutoResumeOverlayReturnController.Event.RETURN.code, null)
            instrumentation.waitForIdleSync()
            assertEquals(2, f.opened)
        }
    }

    @Test fun startupModesAndChangedPreferencesKeepTheirReturnPolicy() = withOverlayPermission(true) {
        for (mode in listOf("1m", "never")) Fixture().use { f ->
            f.alreadyPlaying = false
            f.release.countDown()
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, mode)
            lateinit var launch: Job
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                launch = f.launchJob() as Job
            }
            runBlocking { withTimeout(8_000L) { launch.join() } }
            instrumentation.runOnMainSync {
                assertEquals(1, f.opened)
                assertEquals(if (mode == "never") 0 else 1, f.overlayStarts)
                assertNull(f.controllerField("returnJob"))
                if (mode == "1m") assertEquals(60_000L, f.overlayDurationMs)
            }
            if (mode == "1m") {
                f.prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "never")
                requireNotNull(f.overlayReceiver).send(AutoResumeOverlayReturnController.Event.RETURN.code, null)
                instrumentation.waitForIdleSync()
                var returning: Job? = null
                instrumentation.runOnMainSync { returning = f.controllerField("returnJob") as Job? }
                runBlocking { withTimeout(5_000L) { returning?.join() } }
                assertEquals("Changed settings must invalidate the overlay's automatic return", 1, f.opened)
            }
        }
    }

    @Test fun startupWithoutOverlayPermissionKeepsItsTimedReturn() = withOverlayPermission(false) {
        Fixture().use { f ->
            f.alreadyPlaying = false
            f.release.countDown()
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s")
            lateinit var launch: Job
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                launch = f.launchJob() as Job
            }
            runBlocking { withTimeout(8_000L) { launch.join() } }
            instrumentation.runOnMainSync {
                assertEquals(0, f.overlayStarts)
                assertTrue((f.controllerField("returnJob") as Job).isActive)
                assertEquals(1, f.opened)
            }
        }
    }

    @Test fun startupWaitsForSecondAppBeforeShowingItsReturnOverlay() = withOverlayPermission(true) {
        Fixture().use { f ->
            f.alreadyPlaying = false
            f.stayedInApp = true
            f.release.countDown()
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "com.android.settings")
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_2, instrumentation.targetContext.packageName)
            f.prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s")
            lateinit var launch: Job
            instrumentation.runOnMainSync {
                f.resume()
                f.controller.schedulePostStartup()
                launch = f.launchJob() as Job
            }
            val deadline = android.os.SystemClock.elapsedRealtime() + 8_000L
            while (f.opened == 0 && android.os.SystemClock.elapsedRealtime() < deadline) android.os.SystemClock.sleep(25L)
            instrumentation.runOnMainSync {
                assertEquals(1, f.opened)
                assertEquals("The first app must not start a premature countdown", 0, f.overlayStarts)
                assertTrue(launch.isActive)
                f.pause()
                assertEquals(Lifecycle.State.CREATED, f.lifecycleState())
            }
            runBlocking { withTimeout(15_000L) { launch.join() } }
            instrumentation.runOnMainSync {
                assertEquals(2, f.opened)
                assertEquals(1, f.overlayStarts)
                assertEquals(instrumentation.targetContext.packageName,
                    (f.controllerField("selectionTarget") as AutoLaunchTarget).packageName)
                assertEquals(30_000L, f.overlayDurationMs)
            }
        }
    }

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

    @Test fun timedReturnRequiresConfirmationOfTheOriginalForegroundApp() {
        for (unchanged in listOf(false, null, true)) Fixture().use { f ->
            f.foreground = false
            f.stayedInApp = unchanged
            instrumentation.runOnMainSync { f.scheduleReturn() }
            android.os.SystemClock.sleep(300L)
            instrumentation.waitForIdleSync()
            assertEquals(if (unchanged == true) 1 else 0, f.opened)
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
                f.overlayController().start { error("Destroyed Home must not schedule a fallback") }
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
        var overlayDurationMs = 0L
        var overlayReceiver: ResultReceiver? = null
        var alreadyPlaying = true
        var foreground = true
        var startupReady = true
        var stayedInApp: Boolean? = null
        val power = MutableStateFlow(McuState())
        private val stores = ConcurrentHashMap<String, SharedPreferences>()
        private val prefix = "startup_regression_${UUID.randomUUID()}_"
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getApplicationContext(): Context = this
            override fun startActivity(intent: Intent) {
                opened++
                foreground = false
                controller.onStartupFocusChanged(false)
            }
            override fun startService(service: Intent): ComponentName? {
                overlayStarts++
                overlayDurationMs = service.getLongExtra(AutoResumeOverlayService.EXTRA_DURATION_MS, -1L)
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
        val controller: HomeAutoLaunchController = HomeAutoLaunchController(context, prefs, scope,
            isActivityUnavailable = { false }, isPackagePlaybackActive = { true }, isAlreadyPlaying = { alreadyPlaying },
            isLauncherForeground = { foreground }, stayedInApp = { _, _ -> stayedInApp },
            isStartupUiReady = { startupReady }, powerState = power)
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

        fun pause() {
            foreground = false
            owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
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

    private fun withOverlayPermission(granted: Boolean, block: () -> Unit) {
        val context = instrumentation.targetContext
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val previous = appOps.checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
            android.os.Process.myUid(), context.packageName)
        fun setMode(mode: String) {
            instrumentation.uiAutomation.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW $mode")
                .use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        }
        try { setMode(if (granted) "allow" else "ignore"); block() }
        finally { setMode(when (previous) {
            AppOpsManager.MODE_ALLOWED -> "allow"
            AppOpsManager.MODE_IGNORED -> "ignore"
            AppOpsManager.MODE_ERRORED -> "deny"
            else -> "default"
        }) }
    }
}

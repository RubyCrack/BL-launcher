package com.ruben.launcherruby.ui.home.map

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeMapEnvironmentRuntimeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun samplingFailureCannotEscapeOrClearCurrentRuntimeEvidence() = Fixture(failRead = true).use { f ->
        val failures = ConcurrentLinkedQueue<Throwable>()
        f.main { home ->
            val original = home.homeScope
            val field = home.javaClass.getDeclaredField("presentationScope").apply { isAccessible = true }
            field.set(home, CoroutineScope(original.coroutineContext + CoroutineExceptionHandler { _, error -> failures.add(error) }))
            try { f.owner.refreshFallback() }
            finally { field.set(home, original) }
        }
        f.assertReadingInIo()
        val job = f.job()
        f.main {
            MapDiagnostics.markFatalError("SDK failure while diagnostic reader fails")
            f.owner.refreshFallback()
        }
        f.release.countDown()
        f.await(job)
        assertTrue("Diagnostic failure escaped the presentation scope: $failures", failures.isEmpty())
        f.main {
            assertTrue(f.state().lastErrorFatal)
            assertTrue(f.state().isEnvironmentPending)
            assertEquals(View.VISIBLE, f.banner.visibility)
        }
    }

    @Test fun environmentReadsAreOffMainAndCoalescedWhilePending() = Fixture().use { f ->
        f.main { repeat(20) { f.owner.refreshFallback() } }
        f.assertReadingInIo()
        val job = f.job()
        f.release.countDown()
        f.await(job)
        f.main {
            assertEquals(1, f.reads.get())
            assertTrue(f.state().isApiKeyMissing)
            assertEquals(View.VISIBLE, f.banner.visibility)
        }
    }

    @Test fun resumingDuringBlockedReadWaitsAndPublishesOnlyTheFreshSample() = Fixture().use { f ->
        f.main { f.owner.refreshFallback() }
        f.assertReadingInIo()
        val first = f.job()
        f.main {
            repeat(3) {
                f.owner.pauseTransientWork()
                f.owner.refreshFallback()
            }
        }
        val last = f.job()
        assertTrue(first.isCancelled)
        assertFalse("Overlapping Binder reads", f.secondRead.await(300, TimeUnit.MILLISECONDS))
        f.release.countDown()
        f.await(last)
        f.main {
            assertEquals(2, f.reads.get())
            assertFalse(f.state().isEnvironmentPending)
            assertFalse(f.state().isApiKeyMissing)
        }
    }

    @Test fun reverseSuppressesLateResultsAndNewReads() = rejectsBlockedRead {
        it.copy(reverseActive = true)
    }

    @Test fun powerOffSuppressesLateResultsAndNewReads() = rejectsBlockedRead {
        JancarMcuEventMonitor.applyPowerSignal(it, false)
    }

    @Test fun quickPowerCycleRetiresThePreviousReadEvenWhenAwakeAgain() = rejectsBlockedRead {
        val asleep = JancarMcuEventMonitor.applyPowerSignal(it, false)
        JancarMcuEventMonitor.applyPowerSignal(asleep, true)
    }

    private fun rejectsBlockedRead(transition: (McuState) -> McuState) = Fixture().use { f ->
        @Suppress("UNCHECKED_CAST")
        val mcu = JancarMcuEventMonitor.javaClass.getDeclaredField("_state").apply { isAccessible = true }
            .get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        val original = mcu.value
        try {
            f.main { f.owner.refreshFallback() }
            f.assertReadingInIo()
            val first = f.job()
            val next = transition(original)
            f.main { mcu.value = next }
            f.release.countDown()
            f.await(first)
            f.main {
                assertTrue(f.state().isEnvironmentPending)
                f.owner.refreshFallback()
            }
            if (next.powerAwake && !next.reverseActive) {
                f.await(f.job())
                f.main { assertFalse(f.state().isEnvironmentPending) }
            } else assertSame(first, f.job())
        } finally {
            f.main { mcu.value = original }
        }
    }

    @Test fun fatalEvidenceIsImmediateAndCannotBeOverwrittenByAnOlderRead() = Fixture().use { f ->
        f.main { f.owner.refreshFallback() }
        f.assertReadingInIo()
        val job = f.job()
        f.main {
            MapDiagnostics.markFatalError("SDK start failure during environment read")
            f.owner.refreshFallback()
            assertEquals(View.VISIBLE, f.banner.visibility)
            assertTrue(f.state().lastErrorFatal)
            assertTrue("Environment is still pending", f.state().isEnvironmentPending)
        }
        f.release.countDown()
        f.await(job)
        f.main {
            assertTrue(f.state().lastErrorFatal)
            assertEquals(View.VISIBLE, f.banner.visibility)
        }
    }

    @Test fun detachingCancelsTheReadAndCannotPublishToReleasedViews() = Fixture().use { f ->
        f.main { f.owner.refreshFallback() }
        f.assertReadingInIo()
        val job = f.job()
        f.main {
            f.owner.detach()
            f.banner.text = "released view"
        }
        f.release.countDown()
        f.await(job)
        assertTrue(job.isCancelled)
        f.main {
            assertFalse(f.owner.isBound)
            assertEquals("released view", f.banner.text.toString())
        }
    }

    private inner class Fixture(private val failRead: Boolean = false) : AutoCloseable {
        private val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        private val profile = context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE)
        private val savedGlobal = global.all
        private val savedProfile = profile.all
        val reads = AtomicInteger()
        private val readOnMain = AtomicBoolean()
        private val entered = CountDownLatch(1)
        val secondRead = CountDownLatch(1)
        val release = CountDownLatch(1)
        private val scenario: ActivityScenario<HomeActivity>
        lateinit var owner: HomeMapPresentationController
        lateinit var banner: TextView

        init {
            check(global.edit().clear().putString(Prefs.Key.PERFIL_ACTIVO, "PAPA")
                .putString(Prefs.Key.PERFIL_POR_DEFECTO, "PAPA")
                .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
                .putBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, true)
                .putBoolean("startup_permissions_prompted_v1", true)
                .putBoolean("startup_follow_up_allowed_v1", false)
                .putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false).commit())
            check(profile.edit().clear().putString(Prefs.Key.DASHBOARD_TIPO, "performance")
                .putBoolean(Prefs.Key.CARD_MAP_ENABLED, false)
                .putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false).commit())
            scenario = ActivityScenario.launch(Intent(context, HomeActivity::class.java)
                .setAction("com.ruben.launcherruby.test.MAP_ENVIRONMENT"))
            main { home ->
                MapDiagnostics.beginMapAttempt()
                owner = HomeMapPresentationController { input ->
                    val attempt = reads.incrementAndGet()
                    if (attempt > 1) secondRead.countDown()
                    val onMain = Looper.myLooper() == Looper.getMainLooper()
                    if (onMain) readOnMain.set(true)
                    entered.countDown()
                    if (!onMain) {
                        assertSame(input.applicationContext, input)
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    if (failRead) error("Simulated environment inspection failure")
                    MapDiagnostics.Environment(attempt > 1, true, "OK", true)
                }
                banner = TextView(home).apply { id = R.id.mapNetworkBanner }
                val root = FrameLayout(home).apply {
                    addView(banner)
                    addView(View(home).apply { id = R.id.mapFallbackContainer })
                    addView(TextView(home).apply { id = R.id.mapFallbackReason })
                    addView(TextView(home).apply { id = R.id.mapAutoCenterPausedBanner })
                }
                owner.attach(home, root, "card", true, inflateCardMap = { false },
                    onPanelBound = {}, onMapSubmitted = {}, onPhase = { _, _ -> },
                    onInitialized = {}, motionAllowed = { false }, thermalLevel = { ThermalLevel.NORMAL },
                    radarRecords = { emptyList() }, applyMotion = {})
                owner.bind(root, cardDashboard = true)
            }
        }

        fun main(action: (HomeActivity) -> Unit) { scenario.onActivity(action) }
        fun assertReadingInIo() {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            assertFalse("Environment inspection ran on Main", readOnMain.get())
        }
        fun job(): Job {
            var job: Job? = null
            main { job = field("environmentJob") as Job }
            return requireNotNull(job)
        }
        fun state() = field("latestMapState") as MapDiagnostics.State
        private fun field(name: String): Any? = owner.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.get(owner)
        fun await(job: Job) { runBlocking { withTimeout(3_000L) { job.join() } } }

        override fun close() {
            release.countDown()
            var pending: Job? = null
            main {
                pending = field("environmentJob") as? Job
                owner.detach()
            }
            pending?.let(::await)
            try { scenario.close() }
            finally {
                restore(profile, savedProfile)
                restore(global, savedGlobal)
            }
        }
    }

    private fun restore(prefs: SharedPreferences, saved: Map<String, *>) {
        val editor = prefs.edit().clear()
        saved.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
                else -> error("Unsupported preference $key")
            }
        }
        assertTrue(editor.commit())
    }
}

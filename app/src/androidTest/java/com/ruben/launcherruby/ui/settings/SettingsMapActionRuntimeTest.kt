package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Looper
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsMapActionRuntimeTest {
    @Test fun repeatedMapClicksShareThePendingOffMainInspection() = Fixture().use { f ->
        f.main { f.button.performClick() }
        f.assertReadingInIo()
        val first = f.job()
        f.main { repeat(3) { f.button.performClick() } }
        assertSame("An identical pending map action must be shared", first, f.job())
        assertFalse(first.isCancelled)
    }

    @Test fun leavingSettingsCancelsTheMapActionEvenIfResumedBeforeTheReadCompletes() = Fixture().use { f ->
        f.main { f.button.performClick() }
        f.assertReadingInIo()
        val pending = f.job()
        f.scenario.moveToState(Lifecycle.State.CREATED)
        f.scenario.moveToState(Lifecycle.State.RESUMED)
        assertTrue("An abandoned map action must not launch after resume", pending.isCancelled)
    }

    private class Fixture : AutoCloseable {
        val scenario = ActivityScenario.launch(MapSettingsTestActivity::class.java)
        private val baseField = ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }
        private lateinit var originalBase: Context
        private val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)
        private val readOnMain = AtomicBoolean()
        lateinit var button: TextView
        private lateinit var actions: SettingsHealthActionsController
        private lateinit var parentJob: Job

        init {
            main { activity ->
                originalBase = activity.baseContext
                parentJob = requireNotNull(activity.lifecycleScope.coroutineContext[Job])
                actions = SettingsHealthActionsController(activity, ProfilePrefsManager(originalBase))
                button = TextView(activity)
                actions.bindMap(button)
                baseField.set(activity, object : ContextWrapper(originalBase) {
                    override fun getApplicationContext(): Context = this
                    override fun getPackageManager(): PackageManager {
                        val onMain = Looper.myLooper() == Looper.getMainLooper()
                        if (onMain) readOnMain.set(true)
                        entered.countDown()
                        if (!onMain) check(release.await(5, TimeUnit.SECONDS))
                        return originalBase.packageManager
                    }
                })
            }
        }

        fun main(action: (MapSettingsTestActivity) -> Unit) { scenario.onActivity(action) }
        fun job(): Job {
            var job: Job? = null
            main { job = actions.javaClass.getDeclaredField("mapActionJob").apply { isAccessible = true }.get(actions) as Job }
            return requireNotNull(job)
        }
        fun assertReadingInIo() {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            assertFalse("Map action queried PackageManager from Main", readOnMain.get())
        }

        override fun close() {
            main { actions.dismissDialogs() }
            release.countDown()
            main { baseField.set(it, originalBase) }
            scenario.close()
            runBlocking { withTimeout(3_000L) { parentJob.join() } }
        }
    }
}

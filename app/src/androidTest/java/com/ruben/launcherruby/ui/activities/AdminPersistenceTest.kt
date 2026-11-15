package com.ruben.launcherruby.ui.activities

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.RadioButton
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class AdminPersistenceTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun blankNamesDoNotStartASave() = withPausedScan { scenario, _, stored ->
        scenario.onActivity { activity ->
            injectPrefs(activity, stored)
            for ((papa, ruben) in listOf("  " to "RUBEN", "PAPA" to "")) {
                activity.findViewById<EditText>(R.id.editNombrePapa).setText(papa)
                activity.findViewById<EditText>(R.id.editNombreRuben).setText(ruben)
                activity.findViewById<View>(R.id.btnGuardar).performClick()
                assertTrue(activity.findViewById<View>(R.id.btnGuardar).isEnabled)
                assertFalse(activity.isFinishing)
            }
        }
    }

    @Test fun delayedLauncherScanKeepsEditsAndDoesNotRewriteSavedChoices() = withPausedScan { scenario, release, stored ->
        stored.edit().putString(Prefs.Key.PKG_PAPA, "unavailable.launcher").commit()
        val loaded = CountDownLatch(1)
        val prefs = object : SharedPreferences by stored {
            override fun getString(key: String?, defaultValue: String?): String? {
                if (key == Prefs.Key.PKG_RUBEN) loaded.countDown()
                return stored.getString(key, defaultValue)
            }
        }
        scenario.onActivity { activity ->
            injectPrefs(activity, prefs)
            assertFalse(activity.findViewById<View>(R.id.framePapaAdmin).isEnabled)
            activity.findViewById<EditText>(R.id.editNombrePapa).setText("USER JUST TYPED THIS")
            activity.findViewById<RadioButton>(R.id.radioRubenDefault).performClick()
        }
        release.countDown()
        assertTrue(loaded.await(3, TimeUnit.SECONDS))
        scenario.onActivity { activity ->
            assertEquals("USER JUST TYPED THIS", activity.findViewById<EditText>(R.id.editNombrePapa).text.toString())
            assertTrue(activity.findViewById<RadioButton>(R.id.radioRubenDefault).isChecked)
            assertTrue(activity.findViewById<View>(R.id.framePapaAdmin).isEnabled)
        }
        assertEquals("unavailable.launcher", stored.getString(Prefs.Key.PKG_PAPA, null))
    }

    @Test fun failedSaveRestoresValuesAndAllowsOneRetryWithoutClosing() = withPausedScan { scenario, release, stored ->
        val allowCommit = AtomicBoolean(false)
        val commits = AtomicInteger()
        val prefs = object : SharedPreferences by stored {
            override fun edit(): SharedPreferences.Editor {
                val editor = stored.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun commit(): Boolean {
                        assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
                        commits.incrementAndGet()
                        editor.commit()
                        return allowCommit.get()
                    }
                    override fun apply() = fail("Profile saves must confirm persistence")
                }
            }
        }
        scenario.onActivity { activity ->
            injectPrefs(activity, prefs)
            names(activity)
            activity.findViewById<View>(R.id.btnGuardar).performClick()
            activity.findViewById<View>(R.id.btnGuardar).performClick()
            assertFalse(activity.findViewById<View>(R.id.btnGuardar).isEnabled)
            assertFalse(activity.isFinishing)
        }
        release.countDown()
        await {
            var enabled = false
            scenario.onActivity { enabled = it.findViewById<View>(R.id.btnGuardar).isEnabled }
            enabled
        }
        assertEquals(2, commits.get()) // Failed commit and rollback, without a duplicate save.
        assertEquals("STORED PAPA", stored.getString(Prefs.Key.NOMBRE_PAPA, null))
        assertEquals("STORED RUBEN", stored.getString(Prefs.Key.NOMBRE_RUBEN, null))
        allowCommit.set(true)
        scenario.onActivity { it.findViewById<View>(R.id.btnGuardar).performClick() }
        await { scenario.state == Lifecycle.State.DESTROYED }
        assertEquals("NEW PAPA", stored.getString(Prefs.Key.NOMBRE_PAPA, null))
        assertEquals("NEW RUBEN", stored.getString(Prefs.Key.NOMBRE_RUBEN, null))
        assertEquals(3, commits.get())
    }

    @Test fun successfulSaveWaitsForResumeBeforeClosing() = withPausedScan { scenario, releaseScan, stored ->
        val entered = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val prefs = object : SharedPreferences by stored {
            override fun edit(): SharedPreferences.Editor {
                val editor = stored.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun commit(): Boolean {
                        assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
                        entered.countDown()
                        check(releaseCommit.await(5, TimeUnit.SECONDS))
                        return editor.commit().also { completed.countDown() }
                    }
                    override fun apply() = fail("Profile saves must confirm persistence")
                }
            }
        }
        try {
            scenario.onActivity { activity ->
                injectPrefs(activity, prefs)
                names(activity)
                // Android restores checked state without invoking the click listener.
                activity.findViewById<RadioButton>(R.id.radioPapaDefault).isChecked = false
                activity.findViewById<RadioButton>(R.id.radioNoneDefault).isChecked = false
                activity.findViewById<RadioButton>(R.id.radioRubenDefault).isChecked = true
                activity.findViewById<View>(R.id.btnGuardar).performClick()
            }
            releaseScan.countDown()
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            scenario.moveToState(Lifecycle.State.CREATED)
            releaseCommit.countDown()
            assertTrue(completed.await(3, TimeUnit.SECONDS))
            scenario.onActivity { assertFalse(it.isFinishing) }
            assertEquals("NEW PAPA", stored.getString(Prefs.Key.NOMBRE_PAPA, null))
            assertEquals("RUBEN", stored.getString(Prefs.Key.PERFIL_POR_DEFECTO, null))
            scenario.moveToState(Lifecycle.State.RESUMED)
            await { scenario.state == Lifecycle.State.DESTROYED }
        } finally { releaseCommit.countDown() }
    }

    private fun names(activity: AdminActivity) {
        activity.findViewById<EditText>(R.id.editNombrePapa).setText("  NEW PAPA  ")
        activity.findViewById<EditText>(R.id.editNombreRuben).setText("NEW RUBEN")
    }

    private fun injectPrefs(activity: AdminActivity, prefs: SharedPreferences) {
        AdminActivity::class.java.getDeclaredField("prefs\$delegate").apply {
            isAccessible = true
            set(activity, lazyOf(prefs))
        }
    }

    private fun withPausedScan(block: (ActivityScenario<AdminActivity>, CountDownLatch, SharedPreferences) -> Unit) {
        val name = "admin-persistence-${UUID.randomUUID()}"
        val stored = target.getSharedPreferences(name, Context.MODE_PRIVATE)
        stored.edit().putString(Prefs.Key.NOMBRE_PAPA, "STORED PAPA")
            .putString(Prefs.Key.NOMBRE_RUBEN, "STORED RUBEN").commit()
        val executor = Executors.newSingleThreadExecutor()
        val release = CountDownLatch(1)
        executor.submit { check(release.await(5, TimeUnit.SECONDS)) }
        val dispatcher = executor.asCoroutineDispatcher()
        val field = DispatcherProvider.javaClass.getDeclaredField("telemetry").apply { isAccessible = true }
        val previous = field.get(null)
        try {
            field.set(null, dispatcher)
            ActivityScenario.launch(AdminActivity::class.java).use { scenario -> block(scenario, release, stored) }
        } finally {
            release.countDown()
            field.set(null, previous)
            dispatcher.close()
            target.deleteSharedPreferences(name)
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        fail("Admin operation did not finish")
    }
}

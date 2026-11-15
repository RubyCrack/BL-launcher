package com.ruben.launcherruby.ui.settings

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import io.mockk.every
import io.mockk.mockk
import java.lang.ref.WeakReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/**
 * Exercises the production cleanup methods with real controller classes.
 */
class SettingsInternalCleanupRegressionTest {
    @Test
    fun backgroundFailureStillReleasesAndRunsWave() {
        val background = newBackgroundController()
        val wave = newWaveController()
        val music = newMusicController()
        val backgroundDialog = ProbeDialog(throwOnDismiss = true)
        val waveDialog = ProbeDialog()
        val bindingSentinel = Any()

        setField(background, "activeDialog", backgroundDialog.dialog)
        setField(wave, "activeDialog", waveDialog.dialog)
        setField(wave, "waveBinding", WeakReference<Any>(bindingSentinel))
        setField(music, "backgroundController", background)
        setField(music, "waveController", wave)

        val failure = assertThrowsInjected { music.dismissDialogs() }

        assertSame(backgroundDialog.dialog, failure)
        assertEquals(1, backgroundDialog.dismissCalls)
        assertNull(getField(background, "activeDialog"))
        assertEquals(1, waveDialog.dismissCalls)
        assertNull(getField(wave, "activeDialog"))
        assertNull(getField(wave, "waveBinding"))
    }

    @Test
    fun generalFailureStillReleasesAndRunsMemoryOptimizer() {
        val general = newGeneralController()
        val optimizer = newMemoryOptimizerController()
        val primaryDialog = ProbeDialog(throwOnDismiss = true)
        val optimizerDialog = ProbeDialog()

        setField(general, "activeDialog", primaryDialog.dialog)
        setField(optimizer, "dialog", optimizerDialog.dialog)
        setField(general, "memoryOptimizerController", optimizer)

        val failure = assertThrowsInjected { general.dismissDialogs() }

        assertSame(primaryDialog.dialog, failure)
        assertEquals(1, primaryDialog.dismissCalls)
        assertNull(getField(general, "activeDialog"))
        assertEquals(1, optimizerDialog.dismissCalls)
        assertNull(getField(optimizer, "dialog"))
    }

    @Test
    fun waveFailureClearsDialogAndWeakBindingBeforeRethrowing() {
        val wave = newWaveController()
        val dialog = ProbeDialog(throwOnDismiss = true)
        val bindingSentinel = Any()
        setField(wave, "activeDialog", dialog.dialog)
        setField(wave, "waveBinding", WeakReference<Any>(bindingSentinel))

        val failure = assertThrowsInjected { wave.dismissDialogs() }

        assertSame(dialog.dialog, failure)
        assertEquals(1, dialog.dismissCalls)
        assertNull(getField(wave, "activeDialog"))
        assertNull(getField(wave, "waveBinding"))
    }

    @Test
    fun memoryOptimizerFailureClearsItsDialogBeforeRethrowing() {
        val optimizer = newMemoryOptimizerController()
        val dialog = ProbeDialog(throwOnDismiss = true)
        setField(optimizer, "dialog", dialog.dialog)

        val failure = assertThrowsInjected { optimizer.dismissDialogs() }

        assertSame(dialog.dialog, failure)
        assertEquals(1, dialog.dismissCalls)
        assertNull(getField(optimizer, "dialog"))
    }

    @Test
    fun bothMusicOwnersFailButFirstRuntimeFailureIsRethrownAfterBothAttempts() {
        val background = newBackgroundController()
        val wave = newWaveController()
        val music = newMusicController()
        val backgroundDialog = ProbeDialog(throwOnDismiss = true)
        val waveDialog = ProbeDialog(throwOnDismiss = true)

        setField(background, "activeDialog", backgroundDialog.dialog)
        setField(wave, "activeDialog", waveDialog.dialog)
        setField(wave, "waveBinding", WeakReference<Any>(Any()))
        setField(music, "backgroundController", background)
        setField(music, "waveController", wave)

        val failure = assertThrowsInjected { music.dismissDialogs() }

        assertSame(backgroundDialog.dialog, failure)
        assertEquals(1, backgroundDialog.dismissCalls)
        assertEquals(1, waveDialog.dismissCalls)
        assertNull(getField(background, "activeDialog"))
        assertNull(getField(wave, "activeDialog"))
        assertNull(getField(wave, "waveBinding"))
    }

    @Test
    fun repeatedCleanupAfterSuccessfulReleaseDoesNotDismissAgain() {
        val background = newBackgroundController()
        val wave = newWaveController()
        val music = newMusicController()
        val backgroundDialog = ProbeDialog()
        val waveDialog = ProbeDialog()

        setField(background, "activeDialog", backgroundDialog.dialog)
        setField(wave, "activeDialog", waveDialog.dialog)
        setField(wave, "waveBinding", WeakReference<Any>(Any()))
        setField(music, "backgroundController", background)
        setField(music, "waveController", wave)

        music.dismissDialogs()
        music.dismissDialogs()

        assertEquals(1, backgroundDialog.dismissCalls)
        assertEquals(1, waveDialog.dismissCalls)
        assertNull(getField(background, "activeDialog"))
        assertNull(getField(wave, "activeDialog"))
        assertNull(getField(wave, "waveBinding"))
    }

    @Test
    fun fatalErrorStopsFollowingMusicCleanup() {
        val background = newBackgroundController()
        val wave = newWaveController()
        val music = newMusicController()
        val fatal = AssertionError("fatal dismiss")
        val backgroundDialog = ProbeDialog(errorOnDismiss = fatal)
        val waveDialog = ProbeDialog()

        setField(background, "activeDialog", backgroundDialog.dialog)
        setField(wave, "activeDialog", waveDialog.dialog)
        setField(music, "backgroundController", background)
        setField(music, "waveController", wave)

        var observed: Throwable? = null
        try {
            music.dismissDialogs()
        } catch (error: Throwable) {
            observed = error
        }

        assertSame(fatal, observed)
        assertEquals(1, backgroundDialog.dismissCalls)
        assertEquals(0, waveDialog.dismissCalls)
        assertSame(waveDialog.dialog, getField(wave, "activeDialog"))
    }

    private fun newBackgroundController() = SettingsMusicBackgroundController(
        mockk<AppCompatActivity>(relaxed = true),
        mockk<ProfilePrefsManager>(relaxed = true)
    ) { _, _ -> }

    private fun newWaveController() = SettingsMusicWaveController(
        mockk<AppCompatActivity>(relaxed = true),
        mockk<ProfilePrefsManager>(relaxed = true)
    ) { _, _ -> }

    private fun newMusicController() = SettingsMusicController(
        mockk<AppCompatActivity>(relaxed = true),
        mockk<ProfilePrefsManager>(relaxed = true),
        { _, _ -> },
        { _, _ -> }
    )

    private fun newGeneralController() = SettingsGeneralController(
        mockk<AppCompatActivity>(relaxed = true),
        {},
        {},
        {},
        "1.0",
        mockk(relaxed = true),
        mockk(relaxed = true)
    )

    private fun newMemoryOptimizerController() = SettingsMemoryOptimizerController(
        mockk<AppCompatActivity>(relaxed = true),
        SettingsMemoryOptimizerState({ null }, {})
    )

    private fun assertThrowsInjected(block: () -> Unit): AlertDialog {
        try {
            block()
            fail("Expected injected dismiss failure")
            throw AssertionError("unreachable")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("injected dismiss"))
            return (expected as DismissFailure).dialog
        }
    }

    private class ProbeDialog(
        private val throwOnDismiss: Boolean = false,
        private val errorOnDismiss: Error? = null
    ) {
        var dismissCalls: Int = 0
        val dialog: AlertDialog = mockk(relaxed = true)

        init {
            every { dialog.dismiss() } answers {
                dismissCalls += 1
                errorOnDismiss?.let { throw it }
                if (throwOnDismiss) throw DismissFailure(dialog)
            }
        }
    }

    private class DismissFailure(val dialog: AlertDialog) : IllegalStateException("injected dismiss failure")

    private fun setField(target: Any, name: String, value: Any?) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }

    private fun getField(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
}

package com.ruben.launcherruby.ui.settings

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import sun.misc.Unsafe

/**
 * Exercises the production cleanup methods with real controller classes.
 * Android UI constructors are bypassed only for injected dialog/controller state.
 */
class SettingsInternalCleanupRegressionTest {
    @Test
    fun backgroundFailureStillReleasesAndRunsWave() {
        val background = allocate<SettingsMusicBackgroundController>()
        val wave = allocate<SettingsMusicWaveController>()
        val music = allocate<SettingsMusicController>()
        val backgroundDialog = allocate<ProbeDialog>().apply { throwOnDismiss = true }
        val waveDialog = allocate<ProbeDialog>()
        val bindingSentinel = Any()

        setField(background, "activeDialog", backgroundDialog)
        setField(wave, "activeDialog", waveDialog)
        setField(wave, "waveBinding", WeakReference<Any>(bindingSentinel))
        setField(music, "backgroundController", background)
        setField(music, "waveController", wave)

        val failure = assertThrowsInjected { music.dismissDialogs() }

        assertSame(backgroundDialog, failure)
        assertEquals(1, backgroundDialog.dismissCalls)
        assertNull(getField(background, "activeDialog"))
        assertEquals(1, waveDialog.dismissCalls)
        assertNull(getField(wave, "activeDialog"))
        assertNull(getField(wave, "waveBinding"))
    }

    @Test
    fun generalFailureStillReleasesAndRunsMemoryOptimizer() {
        val general = allocate<SettingsGeneralController>()
        val optimizer = allocate<SettingsMemoryOptimizerController>()
        val primaryDialog = allocate<ProbeDialog>().apply { throwOnDismiss = true }
        val optimizerDialog = allocate<ProbeDialog>()

        setField(general, "activeDialog", primaryDialog)
        setField(optimizer, "dialog", optimizerDialog)
        setField(general, "memoryOptimizerController", optimizer)

        val failure = assertThrowsInjected { general.dismissDialogs() }

        assertSame(primaryDialog, failure)
        assertEquals(1, primaryDialog.dismissCalls)
        assertNull(getField(general, "activeDialog"))
        assertEquals(1, optimizerDialog.dismissCalls)
        assertNull(getField(optimizer, "dialog"))
    }

    @Test
    fun waveFailureClearsDialogAndWeakBindingBeforeRethrowing() {
        val wave = allocate<SettingsMusicWaveController>()
        val dialog = allocate<ProbeDialog>().apply { throwOnDismiss = true }
        val bindingSentinel = Any()
        setField(wave, "activeDialog", dialog)
        setField(wave, "waveBinding", WeakReference<Any>(bindingSentinel))

        val failure = assertThrowsInjected { wave.dismissDialogs() }

        assertSame(dialog, failure)
        assertEquals(1, dialog.dismissCalls)
        assertNull(getField(wave, "activeDialog"))
        assertNull(getField(wave, "waveBinding"))
    }

    @Test
    fun memoryOptimizerFailureClearsItsDialogBeforeRethrowing() {
        val optimizer = allocate<SettingsMemoryOptimizerController>()
        val dialog = allocate<ProbeDialog>().apply { throwOnDismiss = true }
        setField(optimizer, "dialog", dialog)

        val failure = assertThrowsInjected { optimizer.dismissDialogs() }

        assertSame(dialog, failure)
        assertEquals(1, dialog.dismissCalls)
        assertNull(getField(optimizer, "dialog"))
    }

    @Test
    fun bothMusicOwnersFailButFirstRuntimeFailureIsRethrownAfterBothAttempts() {
        val background = allocate<SettingsMusicBackgroundController>()
        val wave = allocate<SettingsMusicWaveController>()
        val music = allocate<SettingsMusicController>()
        val backgroundDialog = allocate<ProbeDialog>().apply { throwOnDismiss = true }
        val waveDialog = allocate<ProbeDialog>().apply { throwOnDismiss = true }

        setField(background, "activeDialog", backgroundDialog)
        setField(wave, "activeDialog", waveDialog)
        setField(wave, "waveBinding", WeakReference<Any>(Any()))
        setField(music, "backgroundController", background)
        setField(music, "waveController", wave)

        val failure = assertThrowsInjected { music.dismissDialogs() }

        assertSame(backgroundDialog, failure)
        assertEquals(1, backgroundDialog.dismissCalls)
        assertEquals(1, waveDialog.dismissCalls)
        assertNull(getField(background, "activeDialog"))
        assertNull(getField(wave, "activeDialog"))
        assertNull(getField(wave, "waveBinding"))
    }

    @Test
    fun repeatedCleanupAfterSuccessfulReleaseDoesNotDismissAgain() {
        val background = allocate<SettingsMusicBackgroundController>()
        val wave = allocate<SettingsMusicWaveController>()
        val music = allocate<SettingsMusicController>()
        val backgroundDialog = allocate<ProbeDialog>()
        val waveDialog = allocate<ProbeDialog>()

        setField(background, "activeDialog", backgroundDialog)
        setField(wave, "activeDialog", waveDialog)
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
        val background = allocate<SettingsMusicBackgroundController>()
        val wave = allocate<SettingsMusicWaveController>()
        val music = allocate<SettingsMusicController>()
        val fatal = AssertionError("fatal dismiss")
        val backgroundDialog = allocate<ProbeDialog>().apply { errorOnDismiss = fatal }
        val waveDialog = allocate<ProbeDialog>()

        setField(background, "activeDialog", backgroundDialog)
        setField(wave, "activeDialog", waveDialog)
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
        assertSame(waveDialog, getField(wave, "activeDialog"))
    }

    private fun assertThrowsInjected(block: () -> Unit): ProbeDialog {
        try {
            block()
            fail("Expected injected dismiss failure")
            throw AssertionError("unreachable")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("injected dismiss"))
            return (expected as DismissFailure).dialog
        }
    }

    private class ProbeDialog : AlertDialog(AppCompatActivity()) {
        var dismissCalls: Int = 0
        var throwOnDismiss: Boolean = false
        var errorOnDismiss: Error? = null

        override fun dismiss() {
            dismissCalls += 1
            errorOnDismiss?.let { throw it }
            if (throwOnDismiss) throw DismissFailure(this)
        }
    }

    private class DismissFailure(val dialog: ProbeDialog) : IllegalStateException("injected dismiss failure")

    @Suppress("UNCHECKED_CAST")
    private fun <T> allocate(type: Class<T>): T = unsafe.allocateInstance(type) as T

    private inline fun <reified T : Any> allocate(): T = allocate(T::class.java)

    private fun setField(target: Any, name: String, value: Any?) {
        val field = target.javaClass.getDeclaredField(name).apply { isAccessible = true }
        unsafe.putObject(target, unsafe.objectFieldOffset(field), value)
    }

    private fun getField(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private companion object {
        private val unsafe: Unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").let { field: Field ->
            field.isAccessible = true
            field.get(null) as Unsafe
        }
    }
}

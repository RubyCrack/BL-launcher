package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.updater.*
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import io.mockk.*
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaInstallRequestLifecycleTest {
    class Host : AppCompatActivity() {
        val attempts = mutableListOf<Intent>()
        override fun onCreate(state: Bundle?) { setTheme(R.style.Theme_LauncherRuby); super.onCreate(state) }
        override fun startActivity(intent: Intent) { attempts += intent }
    }

    private enum class Exit { NONE, PAUSE, SWITCH_TAB, HIDE_VIEW, STALE_APK }

    @Test fun visibleRequestStillOpensInstaller() = verify(Exit.NONE)
    @Test fun pauseDiscardsLateVerificationWithoutReplayingOnResume() = verify(Exit.PAUSE)
    @Test fun tabSwitchDiscardsLateVerificationEvenAfterReturning() = verify(Exit.SWITCH_TAB)
    @Test fun hiddenUpdateViewCannotOpenInstaller() = verify(Exit.HIDE_VIEW)
    @Test fun staleVerifiedApkCannotOpenInstaller() = verify(Exit.STALE_APK)

    private fun verify(exit: Exit) {
        mockkObject(OtaUpdater)
        val owner = Robolectric.buildActivity(Host::class.java).setup()
        val activity = owner.get()
        val binding = TabGeneralUpdateBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        val release = OtaRelease(99999, "99.0.0", "", "https://example.invalid/update.apk", 100, "a".repeat(64), false)
        val state = MutableStateFlow(OtaState(OtaState.Phase.READY, release = release))
        every { OtaUpdater.state } returns state
        every { OtaUpdater.channel } returns OtaChannel.STABLE
        every { OtaUpdater.selectChannel(any()) } returns true
        val gate = CompletableDeferred<File?>()
        coEvery { OtaUpdater.verifiedApk(any()) } coAnswers {
            withContext(NonCancellable) { gate.await() }
        }
        every { OtaUpdater.isCurrentVerifiedApk(any()) } returns true
        every { OtaUpdater.canInstall(any()) } returns true
        every { OtaUpdater.installIntent(any(), any()) } returns Intent("audit.INSTALL_INTERCEPTED")
        val guard = mockk<DrivingActionGuard>(relaxUnitFun = true)
        every { guard.confirmStationaryAction(any(), any(), any()) } answers { thirdArg<() -> Unit>().invoke() }
        val controller = SettingsGeneralController(activity, {}, {}, {}, "test", guard,
            SettingsUiStyler(activity, ProfilePrefsManager(activity)))
        try {
            controller.bindUpdate(binding)
            binding.btnUpdateAction.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(activity.attempts.isEmpty())
            when (exit) {
                Exit.PAUSE -> {
                    owner.pause().stop()
                    controller.cancelInstallRequest()
                    owner.start().resume()
                }
                Exit.SWITCH_TAB -> {
                    controller.cancelInstallRequest()
                    activity.setContentView(FrameLayout(activity))
                    activity.setContentView(binding.root)
                }
                Exit.HIDE_VIEW -> activity.setContentView(FrameLayout(activity))
                Exit.STALE_APK -> every { OtaUpdater.isCurrentVerifiedApk(any()) } returns false
                Exit.NONE -> Unit
            }
            gate.complete(File(activity.cacheDir, "fake-verified-for-lifecycle-only.apk"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(if (exit == Exit.NONE) 1 else 0, activity.attempts.size)
            assertEquals(OtaState.Phase.READY, state.value.phase)
        } finally {
            controller.cancelInstallRequest()
            gate.complete(null)
            shadowOf(Looper.getMainLooper()).idle()
            owner.pause().stop().destroy()
            unmockkObject(OtaUpdater)
        }
    }
}

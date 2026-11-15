package com.ruben.launcherruby.ui.home.profile

import android.app.Activity
import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeProfileSwitchControllerContractTest {

    @Test
    fun bindsTapTargetSeparatelyWhileRenderingFallbackIntoAvatar() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val avatar = ImageView(activity)
        val tapTarget = FrameLayout(activity).apply { addView(avatar) }
        try {
            val controller = HomeProfileSwitchController(activity, ProfilePrefsManager(activity), scope)
            controller.bind(button = avatar, tapTarget = tapTarget)

            assertNotNull(avatar.drawable)
            assertTrue(tapTarget.hasOnClickListeners())
        } finally {
            scope.cancel()
        }
    }
}

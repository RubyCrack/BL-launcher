package com.ruben.launcherruby.ui.common

import android.app.Application
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AlertUtilsContractTest {

    @Test
    fun fallsBackToNativeToastWhenNoResumedActivityHostsInAppAlert() {
        val context = RuntimeEnvironment.getApplication()
        ShadowToast.reset()

        AlertUtils.show(context, "Mensaje sin UI visible")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("Mensaje sin UI visible", ShadowToast.getTextOfLatestToast())
    }
}

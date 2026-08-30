package com.ruben.launcherruby.ui.main.profile

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MainProfileLaunchControllerContractTest {
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchController.kt"
    ).readText()
    private val main = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt"
    ).readText()

    @Test
    fun validationPrecedesProfileMutation() {
        val guard = controller.indexOf(
            "if (!MainProfileLaunchPolicy.isSupportedProfile(profile)) return false"
        )
        val mutation = controller.indexOf("profilePrefs.setActiveProfile(profile)")
        assertTrue(guard >= 0)
        assertTrue(mutation > guard)
    }

    @Test
    fun invalidRequestedProfileReturnsToSelector() {
        assertTrue(
            main.contains(
                "if (!profileLaunchController.launchProfile(requestedProfile)) inflarUI()"
            )
        )
    }
}

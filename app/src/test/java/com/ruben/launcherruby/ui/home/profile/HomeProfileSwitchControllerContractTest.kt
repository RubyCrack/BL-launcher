package com.ruben.launcherruby.ui.home.profile

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeProfileSwitchControllerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/home/profile/HomeProfileSwitchController.kt"
    ).readText()

    @Test
    fun bindsTheFullProfileCellAsTheTapTargetWhileRenderingIntoTheAvatar() {
        assertTrue(source.contains("fun bind(button: ImageView, tapTarget: View = button)"))
        assertTrue(source.contains("tapTarget.setOnClickListener"))
    }
}

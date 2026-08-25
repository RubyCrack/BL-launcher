package com.ruben.launcherruby.ui.common

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertUtilsContractTest {
    private val source = File("src/main/java/com/ruben/launcherruby/ui/common/AlertUtils.kt").readText()

    @Test
    fun alertsDelegateToTheInAppManagerWithANativeFallback() {
        assertTrue(source.contains("InAppAlertManager.show("))
        assertTrue(source.contains("Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()"))
        assertFalse(source.contains("LayoutInflater"))
    }
}

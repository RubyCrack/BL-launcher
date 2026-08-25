package com.ruben.launcherruby.ui.common

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertUtilsContractTest {
    private val source = File("src/main/java/com/ruben/launcherruby/ui/common/AlertUtils.kt").readText()

    @Test
    fun alertsUseTheNativeToastWithoutInflatingViewsOnTheMainThread() {
        assertTrue(source.contains("Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()"))
        assertFalse(source.contains("LayoutInflater"))
        assertFalse(source.contains("Toast(appCtx)"))
    }
}

package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.ui.home.JavapBytecode
import org.junit.Assert.*
import org.junit.Test

class HomeMusicAppSelectorThreadContractTest {
    @Test fun activePackageIsCapturedBeforeIoDiscovery() {
        val name = "com.ruben.launcherruby.ui.home.music.HomeMusicAppSelectorController"
        val discovery = JavapBytecode.methodContainingInvocation(name, "getMusicApps(",
            JavapBytecode.invocation("PackageManager.queryIntentActivities"))
        assertFalse(discovery.contains("MusicManager.getPaqueteActivo:"))
        assertTrue(discovery.contains("getMusicApps(java.lang.String)"))
        val main = JavapBytecode.method(name + "\$showSelector\$1",
            "public final java.lang.Object invokeSuspend(java.lang.Object);")
        assertTrue(main.contains("MusicManager.getPaqueteActivo:"))
    }
}

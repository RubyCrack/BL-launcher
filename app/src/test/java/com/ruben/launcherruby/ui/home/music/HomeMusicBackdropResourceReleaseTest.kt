package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMusicBackdropResourceReleaseTest {
    @Test
    fun releaseCancelsEveryProducerBeforeReleasingBlurResourcesOnce() {
        val events = mutableListOf<String>()
        val release = HomeMusicBackdropResourceRelease(
            cancelBackdropWork = { events += "backdrop" },
            cancelAuraWork = { events += "aura" },
            cancelPaletteWork = { events += "palette" },
            releaseBlurResources = { events += "release" }
        )

        release.run()

        assertEquals(listOf("backdrop", "aura", "palette", "release"), events)
        assertEquals(1, events.count { it == "release" })
    }
}

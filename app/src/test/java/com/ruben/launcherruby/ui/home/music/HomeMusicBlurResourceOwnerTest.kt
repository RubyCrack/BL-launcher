package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBlurResourceOwnerTest {
    @Test
    fun foregroundLowMemory_cancelsProducersBeforeReleaseButKeepsTheDisplayedBackdrop() {
        val events = mutableListOf<String>()
        val backdrop = HomeMusicBackdropState()
        backdrop.complete(backdrop.begin(ArtworkIdentity(1, 1))!!)
        val pending = backdrop.begin(ArtworkIdentity(2, 1))!!
        val owner = HomeMusicBlurResourceOwner(
            cancelBackdropWork = {
                events += "backdrop"
                backdrop.trimMemory()
            },
            cancelAuraWork = { events += "aura" },
            cancelPaletteWork = { events += "palette" },
            requestBlurRelease = { events += "release" }
        )

        owner.onLowMemory()

        assertEquals(listOf("backdrop", "aura", "palette", "release"), events)
        assertFalse(backdrop.isPending(pending))
        assertTrue(backdrop.hasCurrent(ArtworkIdentity(1, 1)))
    }

    @Test
    fun uiHidden_cancelsProducersBeforeRequestingRelease() {
        val events = mutableListOf<String>()
        val owner = resourceOwner(events)

        owner.onUiHidden()

        assertEquals(listOf("backdrop", "aura", "palette", "release"), events)
    }

    private fun resourceOwner(events: MutableList<String>) = HomeMusicBlurResourceOwner(
        cancelBackdropWork = { events += "backdrop" },
        cancelAuraWork = { events += "aura" },
        cancelPaletteWork = { events += "palette" },
        requestBlurRelease = { events += "release" }
    )
}

package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBlurResourceOwnerTest {
    @Test
    fun foregroundLowMemory_cancelsVisualEffectsBeforeReleaseButKeepsTheDisplayedBackdrop() {
        val events = mutableListOf<String>()
        val backdrop = HomeMusicBackdropState()
        backdrop.complete(backdrop.begin(ArtworkIdentity(1, 1))!!)
        val pending = backdrop.begin(ArtworkIdentity(2, 1))!!
        val owner = HomeMusicBlurResourceOwner(
            cancelBackdropWork = {
                events += "backdrop"
                backdrop.trimMemory()
            },
            onVisualEffectsUiHidden = {},
            onVisualEffectsLowMemory = { events += "lowMemory" },
            onVisualEffectsDestroy = {},
            requestBlurRelease = { events += "release" }
        )

        owner.onLowMemory()

        assertEquals(listOf("backdrop", "lowMemory", "release"), events)
        assertFalse(backdrop.isPending(pending))
        assertTrue(backdrop.hasCurrent(ArtworkIdentity(1, 1)))
    }

    @Test
    fun lifecycleEventsCancelBackdropAndVisualEffectsBeforeSingleRelease() {
        listOf(
            "uiHidden" to HomeMusicBlurResourceOwner::onUiHidden,
            "lowMemory" to HomeMusicBlurResourceOwner::onLowMemory,
            "destroy" to HomeMusicBlurResourceOwner::onDestroy
        ).forEach { (event, invoke) ->
            val events = mutableListOf<String>()
            val owner = resourceOwner(events)

            invoke(owner)

            assertEquals(listOf("backdrop", event, "release"), events)
        }
    }

    @Test
    fun uiHidden_cancelsVisualEffectsBeforeRequestingRelease() {
        val events = mutableListOf<String>()
        val owner = resourceOwner(events)

        owner.onUiHidden()

        assertEquals(listOf("backdrop", "uiHidden", "release"), events)
    }

    private fun resourceOwner(events: MutableList<String>) = HomeMusicBlurResourceOwner(
        cancelBackdropWork = { events += "backdrop" },
        onVisualEffectsUiHidden = { events += "uiHidden" },
        onVisualEffectsLowMemory = { events += "lowMemory" },
        onVisualEffectsDestroy = { events += "destroy" },
        requestBlurRelease = { events += "release" }
    )
}

package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropRenderingPolicyTest {
    @Test
    fun outputStaysWithinPixelBudgetAndDoesNotUpscaleSmallPanels() {
        assertEquals(
            HomeMusicBackdropOutputSize(80, 40),
            HomeMusicBackdropRenderingPolicy.outputSize(80, 40)
        )
        assertEquals(
            HomeMusicBackdropOutputSize(384, 216),
            HomeMusicBackdropRenderingPolicy.outputSize(1920, 1080)
        )
        assertTrue(
            maxOf(
                HomeMusicBackdropRenderingPolicy.outputSize(1700, 1100).width,
                HomeMusicBackdropRenderingPolicy.outputSize(1700, 1100).height
            ) <= HomeMusicBackdropRenderingPolicy.MAX_EDGE_PX
        )
    }

    @Test
    fun cropPreservesAspectAndCentersTheRemovedEdges() {
        val wide = HomeMusicBackdropRenderingPolicy.centerCrop(1600, 900, 300, 300)
        assertEquals(0.21875f, wide.left, 0.0001f)
        assertEquals(0f, wide.top, 0.0001f)
        assertEquals(0.78125f, wide.right, 0.0001f)
        assertEquals(1f, wide.bottom, 0.0001f)

        val tall = HomeMusicBackdropRenderingPolicy.centerCrop(900, 1600, 300, 500)
        assertEquals(0f, tall.left, 0.0001f)
        assertEquals(0.03125f, tall.top, 0.0001f)
        assertEquals(1f, tall.right, 0.0001f)
        assertEquals(0.96875f, tall.bottom, 0.0001f)
    }

    @Test
    fun uniformScrimProtectsEveryProfileWithoutBrightBands() {
        val classic = HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CLASSIC, 500, 180)
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(classic, 0.35f, 0.25f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(classic, 0.516f, 0.25f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(classic, 0.10f, 0.612f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(classic, 0.516f, 0.612f))

        val card = HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CARD, 348, 340)
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(card, 0.50f, 50f / 340f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(card, 0.50f, 70f / 340f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(card, 0.50f, 102f / 340f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(card, 0.50f, 137f / 340f))

        val tallerCard = HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CARD, 348, 421)
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(tallerCard, 0.50f, 137f / 421f))
        assertTrue("viewport resize changes the render key geometry", card != tallerCard)

        val performance = HomeMusicBackdropGeometry(HomeMusicBackdropProfile.PERFORMANCE, 420, 132)
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(performance, 0.10f, 0.50f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(performance, 138f / 420f, 0.50f))
    }

    @Test
    fun tightCardUsesTheSameUniformProtection() {
        val tightCard = HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CARD, 200, 100)
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(tightCard, 0.5f, 0.5f))
    }

}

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
    fun measuredMasksProtectActualForegroundBoundariesAndKeepImageOnlyAreasBright() {
        val classic = HomeMusicBackdropRenderingPolicy.classicGeometry(
            width = 500,
            height = 180,
            earliestTextLeft = 260,
            earliestControlTop = 112,
            horizontalFadePx = 24,
            verticalFadePx = 26,
            safetyMarginPx = 2
        )
        assertEquals(0, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(classic, 0.35f, 0.25f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(classic, 0.516f, 0.25f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(classic, 0.10f, 0.612f))
        assertEquals(232, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(classic, 0.516f, 0.612f))

        val card = HomeMusicBackdropRenderingPolicy.cardGeometry(
            width = 348,
            height = 340,
            headerBottom = 58,
            earliestLowerContentTop = 137,
            headerFadePx = 8,
            lowerFadePx = 24,
            safetyMarginPx = 2
        )
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(card, 0.50f, 50f / 340f))
        assertEquals(0, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(card, 0.50f, 70f / 340f))
        assertEquals(0, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(card, 0.50f, 102f / 340f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(card, 0.50f, 137f / 340f))

        val tallerCard = HomeMusicBackdropRenderingPolicy.cardGeometry(
            width = 348,
            height = 421,
            headerBottom = 58,
            earliestLowerContentTop = 137,
            headerFadePx = 8,
            lowerFadePx = 24,
            safetyMarginPx = 2
        )
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(tallerCard, 0.50f, 137f / 421f))
        assertTrue("viewport resize changes the render key geometry", card != tallerCard)

        val performance = HomeMusicBackdropRenderingPolicy.performanceGeometry(
            width = 420,
            height = 132,
            earliestTextOrControlLeft = 140,
            horizontalFadePx = 24,
            safetyMarginPx = 2
        )
        assertEquals(0, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(performance, 0.10f, 0.50f))
        assertEquals(179, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(performance, 138f / 420f, 0.50f))
    }

    @Test
    fun overlappingCardScrimsUseCanvasSourceOverAlpha() {
        val tightCard = HomeMusicBackdropRenderingPolicy.cardGeometry(
            width = 200,
            height = 100,
            headerBottom = 50,
            earliestLowerContentTop = 52,
            headerFadePx = 8,
            lowerFadePx = 24,
            safetyMarginPx = 2
        )
        assertEquals(232, HomeMusicBackdropRenderingPolicy.scrimAlphaAt(tightCard, 0.5f, 0.5f))
    }

}

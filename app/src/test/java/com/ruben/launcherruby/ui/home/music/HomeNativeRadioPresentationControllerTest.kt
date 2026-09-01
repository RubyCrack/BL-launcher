package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNativeRadioPresentationControllerTest {

    @Test
    fun initialInactiveStateDoesNotRender() {
        val views = FakeViewPort()
        val controller = HomeNativeRadioPresentationController(views) { false }

        controller.render(state(active = false))

        assertFalse(controller.isActive)
        assertEquals(emptyList<RenderCall>(), views.renderCalls)
    }

    @Test
    fun enteringNativeRadioRendersOnceAndActivatesState() {
        val views = FakeViewPort()
        val controller = HomeNativeRadioPresentationController(views) { false }

        controller.render(state(active = true))

        assertTrue(controller.isActive)
        assertEquals(listOf(RenderCall(active = true, isCard = false)), views.renderCalls)
    }

    @Test
    fun repeatedNativeRadioStateDoesNotRenderAgain() {
        val views = FakeViewPort()
        val controller = HomeNativeRadioPresentationController(views) { false }

        controller.render(state(active = true))
        controller.render(state(active = true))

        assertEquals(listOf(RenderCall(active = true, isCard = false)), views.renderCalls)
    }

    @Test
    fun leavingNativeRadioRestoresPresentationAndDeactivatesState() {
        val views = FakeViewPort()
        val controller = HomeNativeRadioPresentationController(views) { true }

        controller.render(state(active = true))
        controller.render(state(active = false))

        assertFalse(controller.isActive)
        assertEquals(
            listOf(
                RenderCall(active = true, isCard = true),
                RenderCall(active = false, isCard = true)
            ),
            views.renderCalls
        )
    }

    private fun state(active: Boolean) = MusicManager.MusicState(
        esRadioNativaSinCaratula = active
    )

    private class FakeViewPort : HomeNativeRadioPresentationViewPort {
        val renderCalls = mutableListOf<RenderCall>()

        override fun cacheDefaults() = Unit

        override fun render(active: Boolean, isCard: Boolean) {
            renderCalls += RenderCall(active, isCard)
        }
    }

    private data class RenderCall(val active: Boolean, val isCard: Boolean)
}

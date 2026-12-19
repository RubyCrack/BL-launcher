package com.ruben.launcherruby.ui.home.music

import android.view.View
import android.view.ViewPropertyAnimator
import android.widget.TextView
import com.ruben.launcherruby.features.music.queue.NextTrack
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class HomeMusicTextControllerTest {
    private class Text {
        var value: CharSequence = ""
        val ends = mutableListOf<Runnable>()
        val view = mockk<TextView>(relaxed = true)
        init {
            val animator = mockk<ViewPropertyAnimator>(relaxed = true)
            every { view.text } answers { this@Text.value }
            every { view.text = any() } answers { this@Text.value = firstArg() }
            every { view.animate() } returns animator
            every { animator.translationX(any()) } returns animator
            every { animator.alpha(any()) } returns animator
            every { animator.setDuration(any()) } returns animator
            every { animator.withLayer() } returns animator
            every { animator.withEndAction(any()) } answers { ends += firstArg<Runnable>(); animator }
        }
    }
    @Test fun nextTrackWaitsForBothAnimatedFieldsAndStaleCompletionsCannotShowIt() {
        val title = Text(); val artist = Text(); val next = Text()
        val controller = HomeMusicTextController()
        controller.bindViews(title.view, artist.view, next.view)
        controller.render("A", "Artist A", true, true)
        controller.setNextTrack(NextTrack("B", "Artist B"))
        assertEquals("Siguiente · B — Artist B", next.value.toString())
        controller.render("B", "Artist B", true, true)
        controller.setNextTrack(NextTrack("C", "Artist C"))
        assertEquals("", next.value.toString())
        title.ends.last().run()
        assertEquals("", next.value.toString())
        artist.ends.last().run()
        assertEquals("Siguiente · C — Artist C", next.value.toString())
        controller.render("C", "Artist C", true, true)
        controller.setNextTrack(null)
        title.ends.first().run(); artist.ends.first().run()
        assertEquals("", next.value.toString())
        verify { next.view.visibility = View.GONE }
        controller.clear()
    }

    @Test fun hiddenAttachedAndDetachedViewsApplyImmediatelyWithoutAnimating() {
        for (attached in listOf(true, false)) {
            val title = Text(); val artist = Text(); val next = Text()
            every { title.view.isAttachedToWindow } returns attached
            every { artist.view.isAttachedToWindow } returns attached
            every { title.view.isShown } returns false
            every { artist.view.isShown } returns false
            every { title.view.visibility } returns if (attached) View.VISIBLE else View.GONE
            every { artist.view.visibility } returns if (attached) View.VISIBLE else View.GONE
            val controller = HomeMusicTextController()
            controller.bindViews(title.view, artist.view, next.view)
            controller.render("A", "Artist A", true, true)
            controller.render("B", "Artist B", true, true)
            controller.setNextTrack(NextTrack("C", "Artist C"))
            assertEquals("B", title.value.toString())
            assertEquals("Artist B", artist.value.toString())
            assertEquals("Siguiente · C — Artist C", next.value.toString())
            assertTrue(title.ends.isEmpty())
            assertTrue(artist.ends.isEmpty())
            verify(atLeast = 1) { title.view.alpha = 1f; title.view.translationX = 0f }
            verify(atLeast = 1) { artist.view.alpha = 1f; artist.view.translationX = 0f }
            controller.clear()
        }
    }
}

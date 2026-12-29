package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtTransitionCompletionTest {
    private class Presentation(val layers: List<Any> = emptyList())
    private class Host {
        var drawable: Presentation? = null
        val callbacks = mutableListOf<Runnable>()
        var renders = 0
        val owner = HomeAlbumArtTransitionCompletion<Presentation>(
            current = { drawable },
            render = { drawable = it; renders++ },
            schedule = { callback, _ -> callbacks.add(callback); true },
            unschedule = { callbacks.remove(it) }
        )
        fun complete() {
            callbacks.removeAt(0).run()
        }
    }

    @Test fun completionReplacesBothLayersWithOnlyTheFinalPresentation() {
        val host = Host()
        val old = Any()
        val fresh = Presentation(listOf(Any()))
        val transition = Presentation(listOf(old, fresh))
        host.drawable = transition
        host.owner.start(transition, fresh, 350L)

        host.complete()

        assertSame(fresh, host.drawable)
        assertTrue(host.callbacks.isEmpty())
        host.owner.settle()
        assertEquals(1, host.renders)
    }

    @Test fun completionCannotOverwriteAPlaceholderOrNewArtwork() {
        val host = Host()
        val transition = Presentation()
        val replacement = Presentation()
        host.drawable = transition
        host.owner.start(transition, Presentation(), 350L)
        host.drawable = replacement

        host.complete()

        assertSame(replacement, host.drawable)
        assertEquals(0, host.renders)
    }

    @Test fun pauseSettlesAndUnschedulesTheTransition() {
        val host = Host()
        val transition = Presentation()
        val fresh = Presentation()
        host.drawable = transition
        host.owner.start(transition, fresh, 350L)
        val stale = host.callbacks.single()

        host.owner.settle()
        stale.run()

        assertSame(fresh, host.drawable)
        assertTrue(host.callbacks.isEmpty())
        assertEquals(1, host.renders)
    }

    @Test fun cancelledOrReplacedCallbackCannotDeliver() {
        val host = Host()
        val first = Presentation()
        host.drawable = first
        host.owner.start(first, Presentation(), 350L)
        val stale = host.callbacks.single()
        val second = Presentation()
        val fresh = Presentation()
        host.drawable = second
        host.owner.start(second, fresh, 350L)
        stale.run()
        assertSame(second, host.drawable)

        host.owner.cancel()
        assertTrue(host.callbacks.isEmpty())
        host.owner.settle()
        assertEquals(0, host.renders)
    }

    @Test fun rejectedScheduleSettlesImmediatelyWithoutLeakingLayers() {
        val transition = Presentation(listOf(Any(), Any()))
        val fresh = Presentation(listOf(Any()))
        var current: Presentation? = transition
        var renders = 0
        val owner = HomeAlbumArtTransitionCompletion<Presentation>(
            current = { current },
            render = { current = it; renders++ },
            schedule = { _, _ -> false },
            unschedule = {}
        )
        owner.start(transition, fresh, 350L)
        assertSame(fresh, current)
        assertEquals(1, renders)
    }
}

package com.ruben.launcherruby.ui.home.music

import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBlurResourceOwnerTest {
    @Test
    fun foregroundTrim_cancelsVisualEffectsButKeepsTheDisplayedBackdrop() {
        val events = mutableListOf<String>()
        val backdrop = HomeMusicBackdropState()
        val shownArtwork = request(ArtworkIdentity(1, 1))
        backdrop.complete(backdrop.begin(shownArtwork)!!)
        val pending = backdrop.begin(request(ArtworkIdentity(2, 1)))!!
        val owner = HomeMusicBlurResourceOwner(
            cancelBackdropWork = {
                events += "backdrop"
                backdrop.trimMemory()
            },
            onVisualEffectsUiHidden = { events += "trim" },
            onVisualEffectsLowMemory = {},
            onVisualEffectsDestroy = {}
        )

        owner.onUiHidden()

        assertEquals(listOf("backdrop", "trim"), events)
        assertFalse(backdrop.isPending(pending))
        assertTrue(backdrop.hasCurrent(shownArtwork))
    }

    @Test
    fun lifecycleEventsCancelBackdropAndVisualEffects() {
        listOf(
            "uiHidden" to HomeMusicBlurResourceOwner::onUiHidden,
            "lowMemory" to HomeMusicBlurResourceOwner::onLowMemory,
            "destroy" to HomeMusicBlurResourceOwner::onDestroy
        ).forEach { (event, invoke) ->
            val events = mutableListOf<String>()
            val owner = resourceOwner(events)

            invoke(owner)

            assertEquals(listOf("backdrop", event), events)
        }
    }

    @Test
    fun uiHidden_cancelsBackdropAndVisualEffects() {
        val events = mutableListOf<String>()
        val owner = resourceOwner(events)

        owner.onUiHidden()

        assertEquals(listOf("backdrop", "uiHidden"), events)
    }

    @Test
    fun destroyReturnsImmediatelyWhileCancelledBlurFinishesWithoutPublishing() = runTest {
        val dispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val runningBackdrop = scope.launch {
            events += "backdrop-start"
            withContext(NonCancellable) {
                started.complete(Unit)
                finish.await()
                events += "backdrop-finish"
            }
        }
        dispatcher.runNext()
        started.await()
        val queuedAura = scope.launch {
            events += "queued-aura-mutation"
        }
        val owner = HomeMusicBlurResourceOwner(
            cancelBackdropWork = {
                events += "cancel-backdrop"
                runningBackdrop.cancel()
            },
            onVisualEffectsUiHidden = {},
            onVisualEffectsLowMemory = {},
            onVisualEffectsDestroy = {
                events += "cancel-effects"
                queuedAura.cancel()
            }
        )

        owner.onDestroy()

        assertEquals(
            listOf("backdrop-start", "cancel-backdrop", "cancel-effects"),
            events
        )

        finish.complete(Unit)
        dispatcher.runAll()
        scope.cancel()

        assertEquals(
            listOf(
                "backdrop-start",
                "cancel-backdrop",
                "cancel-effects",
                "backdrop-finish"
            ),
            events
        )
    }

    private fun resourceOwner(events: MutableList<String>) = HomeMusicBlurResourceOwner(
        cancelBackdropWork = { events += "backdrop" },
        onVisualEffectsUiHidden = { events += "uiHidden" },
        onVisualEffectsLowMemory = { events += "lowMemory" },
        onVisualEffectsDestroy = { events += "destroy" }
    )

    private fun request(artwork: ArtworkIdentity) = HomeMusicBackdropRequestKey(
        artwork = artwork,
        geometry = HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CLASSIC, 320, 180)
    )

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runNext() {
            tasks.removeFirst().run()
        }

        fun runAll() {
            while (tasks.isNotEmpty()) runNext()
        }
    }
}

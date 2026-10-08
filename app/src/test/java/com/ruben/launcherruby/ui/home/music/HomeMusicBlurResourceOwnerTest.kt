package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.ui.views.BlurOperationDispatcher
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBlurResourceOwnerTest {
    @Test
    fun foregroundLowMemory_cancelsVisualEffectsBeforeReleaseButKeepsTheDisplayedBackdrop() {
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
            onVisualEffectsUiHidden = {},
            onVisualEffectsLowMemory = { events += "lowMemory" },
            onVisualEffectsDestroy = {},
            requestBlurRelease = { events += "release" }
        )

        owner.onLowMemory()

        assertEquals(listOf("backdrop", "lowMemory", "release"), events)
        assertFalse(backdrop.isPending(pending))
        assertTrue(backdrop.hasCurrent(shownArtwork))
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

    @Test
    fun destroyReturnsImmediatelyWhileReleaseWaitsForRunningBlurCompletion() = runBlocking {
        val dispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val operations = BlurOperationDispatcher(dispatcher) { events += "release" }
        val runningBackdrop = operations.submit(onFailure = { throw it }) {
            events += "backdrop-start"
            withContext(NonCancellable) {
                started.complete(Unit)
                finish.await()
                events += "backdrop-finish"
            }
        }
        dispatcher.runNext()
        started.await()
        val queuedAura = operations.submit(onFailure = { throw it }) {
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
            },
            requestBlurRelease = operations::requestRelease
        )

        owner.onDestroy()

        assertEquals(
            listOf("backdrop-start", "cancel-backdrop", "cancel-effects"),
            events
        )

        finish.complete(Unit)
        dispatcher.runAll()

        assertEquals(
            listOf(
                "backdrop-start",
                "cancel-backdrop",
                "cancel-effects",
                "backdrop-finish",
                "release"
            ),
            events
        )
    }

    private fun resourceOwner(events: MutableList<String>) = HomeMusicBlurResourceOwner(
        cancelBackdropWork = { events += "backdrop" },
        onVisualEffectsUiHidden = { events += "uiHidden" },
        onVisualEffectsLowMemory = { events += "lowMemory" },
        onVisualEffectsDestroy = { events += "destroy" },
        requestBlurRelease = { events += "release" }
    )

    private fun request(artwork: ArtworkIdentity) = HomeMusicBackdropRequestKey(
        artwork = artwork,
        geometry = HomeMusicBackdropRenderingPolicy.classicGeometry(
            width = 320,
            height = 180,
            earliestTextLeft = 160,
            earliestControlTop = 120,
            horizontalFadePx = 24,
            verticalFadePx = 26,
            safetyMarginPx = 2
        )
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

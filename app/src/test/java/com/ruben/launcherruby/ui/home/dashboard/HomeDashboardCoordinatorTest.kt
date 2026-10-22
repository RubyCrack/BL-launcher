package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import sun.misc.Unsafe

class HomeDashboardCoordinatorTest {
    @Test fun attachIsLazyAndCannotReplaceOrReuseTheHost() {
        val home = home()
        val coordinator = HomeDashboardCoordinator()
        coordinator.attach(home)
        coordinator.attach(home)
        assertSame(home, field(coordinator, "activity"))
        assertSame(home.views, field(coordinator, "viewRefs"))
        controllerFields().forEach { assertNull(it, field(coordinator, it)) }
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home()) }
        coordinator.detach()
        assertDetached(coordinator)
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home) }
    }

    @Test fun detachInvokesTheRuntimeOwnerBeforeDroppingVisualReferences() {
        val coordinator = HomeDashboardCoordinator()
        val home = home()
        val parent = Job()
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob(parent))
        val observer = scope.launch { awaitCancellation() }
        var cleanupCalls = 0
        coordinator.attach(home, HomeDashboardCoordinator.Output(onDetach = {
            cleanupCalls++
            assertTrue(coordinator.destructionPrepared)
            assertSame(home, field(coordinator, "activity"))
            scope.cancel()
        }))
        coordinator.detach()
        assertTrue(observer.isCancelled)
        assertFalse(scope.isActive)
        assertTrue(parent.isActive)
        assertEquals(1, cleanupCalls)
        assertDetached(coordinator)
        coordinator.detach()
        assertEquals(1, cleanupCalls)
        parent.cancel()
    }

    @Test fun failingRuntimeCleanupStillReleasesEveryVisualReference() {
        val coordinator = HomeDashboardCoordinator()
        coordinator.attach(home(), HomeDashboardCoordinator.Output(onDetach = { error("Injected runtime cleanup failure") }))
        assertThrows(IllegalStateException::class.java) { coordinator.detach() }
        assertDetached(coordinator)
        coordinator.detach()
    }

    @Test fun detachOfUnboundPresentationIsIdempotentAndCreatesNoControllers() {
        val coordinator = HomeDashboardCoordinator()
        coordinator.detach()
        coordinator.detach()
        assertDetached(coordinator)
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home()) }
    }

    @Test fun preparingDestructionDoesNotCreateLazyControllersAndIsIdempotent() {
        val coordinator = HomeDashboardCoordinator()
        coordinator.attach(home())
        coordinator.prepareDestroy()
        coordinator.prepareDestroy()
        assertTrue(coordinator.destructionPrepared)
        assertTrue(coordinator.isAttached)
        controllerFields().forEach { assertNull(it, field(coordinator, it)) }
        coordinator.detach()
        assertDetached(coordinator)
    }

    private fun assertDetached(coordinator: HomeDashboardCoordinator) {
        (controllerFields() + listOf("activity", "viewRefs", "cruisePanel", "output", "activeDashboard")).forEach { assertNull(it, field(coordinator, it)) }
        assertTrue((field(coordinator, "accentViews") as List<*>).isEmpty())
        assertTrue(field(coordinator, "detached") as Boolean)
    }

    private fun controllerFields() = HomeDashboardCoordinator::class.java.declaredFields
        .filter { it.name.endsWith("Ref") && it.name != "viewRefs" }.map { it.name }

    private fun home(): HomeActivity = (unsafe.allocateInstance(HomeActivity::class.java) as HomeActivity).also {
        setField(it, "views", HomeViews())
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    private companion object {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").let {
            it.isAccessible = true
            it.get(null) as Unsafe
        }
    }
}

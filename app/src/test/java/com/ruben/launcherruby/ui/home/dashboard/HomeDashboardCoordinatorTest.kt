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
        assertNull(field(coordinator, "ui"))
        controllerFields().forEach { assertNull(it, field(coordinator, it)) }
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home()) }
        coordinator.detach()
        assertDetached(coordinator)
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home) }
    }

    @Test fun detachCancelsPresentationAndObserverJobsWithoutCancellingParent() {
        val coordinator = HomeDashboardCoordinator().apply { attach(home()) }
        val parent = Job()
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob(parent))
        val observer = scope.launch { awaitCancellation() }
        val recording = scope.launch { awaitCancellation() }
        setField(coordinator, "presentationScope", scope)
        setField(coordinator, "observersJob", observer)
        setField(coordinator, "recordingJob", recording)
        setField(coordinator, "mapInitializationPending", true)
        coordinator.detach()
        assertFalse(field(coordinator, "mapInitializationPending") as Boolean)
        assertTrue(observer.isCancelled)
        assertTrue(recording.isCancelled)
        assertFalse(scope.isActive)
        assertTrue(parent.isActive)
        assertDetached(coordinator)
        parent.cancel()
    }

    @Test fun destroyOfUnboundOrAlreadyDetachedPresentationIsIdempotent() {
        val coordinator = HomeDashboardCoordinator()
        coordinator.prepareDestroy()
        coordinator.destroy()
        coordinator.detach()
        coordinator.prepareDestroy()
        coordinator.destroy()
        coordinator.onStart()
        coordinator.onResume()
        coordinator.onPause()
        coordinator.afterPause()
        coordinator.onStop()
        coordinator.onLowMemory()
        coordinator.onTrimMemory(80)
        coordinator.onWindowFocusChanged(true)
        (field(coordinator, "mapInitializationRunnable") as Runnable).run()
        (field(coordinator, "postMapStartupRunnable") as Runnable).run()
        assertDetached(coordinator)
    }

    @Test fun destroyAfterAttachWithoutInflationReleasesHostWithoutCreatingControllers() {
        val coordinator = HomeDashboardCoordinator().apply { attach(home()) }
        coordinator.destroy()
        assertDetached(coordinator)
        coordinator.destroy()
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home()) }
    }

    private fun assertDetached(coordinator: HomeDashboardCoordinator) {
        (controllerFields() + listOf("activity", "viewRefs", "ui", "cruisePanel", "mapManager",
            "mapPreDraw", "backgroundPreDraw", "pendingMapSavedState", "observersJob", "recordingJob",
            "presentationScope", "activeDashboard")).forEach { assertNull(it, field(coordinator, it)) }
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

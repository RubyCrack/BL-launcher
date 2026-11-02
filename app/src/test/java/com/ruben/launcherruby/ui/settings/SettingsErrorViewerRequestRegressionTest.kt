package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.res.Resources
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.ruben.launcherruby.core.diagnostics.crash.AppErrorLog
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.rules.TemporaryFolder
import sun.misc.Unsafe

/** Exercises the real controller coroutine and lifecycle scope around the error viewer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class SettingsErrorViewerRequestRegressionTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun resumedRequestStillReachesDialogConstruction() {
        val result = probe()

        assertEquals(result.errors.joinToString { it.stackTraceToString() }, 1, result.dialogAttempts)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single() is DialogAttempt)
    }

    @Test
    fun pausedActivityDropsReadBeforeAnyDialogConstruction() {
        val result = probe {
            it.auditLifecycle.transition(it, Lifecycle.State.STARTED, Lifecycle.Event.ON_PAUSE)
        }

        assertEquals(0, result.dialogAttempts)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun stoppedActivityDropsErrorListingBeforeAnyDialogConstruction() {
        val result = probe(list = true) {
            it.auditLifecycle.transition(it, Lifecycle.State.CREATED, Lifecycle.Event.ON_STOP)
        }

        assertEquals(0, result.dialogAttempts)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun destroyedLifecycleCancelsPendingReadBeforeDialogConstruction() {
        val result = probe {
            it.destroyed = true
            it.auditLifecycle.transition(it, Lifecycle.State.DESTROYED, Lifecycle.Event.ON_DESTROY)
        }

        assertEquals(0, result.dialogAttempts)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun hiddenViewerCancelsItsQueuedRead() {
        val result = probe(beforeDrain = { harness ->
            invokeIfPresent(harness.controller, "onErrorViewerHidden")
        })

        assertEquals(0, result.dialogAttempts)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun generationMismatchSuppressesAReadEvenWhenItsJobWasNotCancelled() {
        val result = probe(beforeDrain = { harness ->
            incrementGenerationIfPresent(harness.controller)
        })

        assertEquals(0, result.dialogAttempts)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun pauseCancellationNeedsAnExplicitClickAfterResumeWithoutAutoReplay() {
        val result = probe(
            transition = {
                it.auditLifecycle.transition(it, Lifecycle.State.STARTED, Lifecycle.Event.ON_PAUSE)
            },
            beforeDrain = { harness ->
                invokeIfPresent(harness.controller, "cancelErrorRequests")
            },
            afterFirstDrain = { harness ->
                assertEquals(0, harness.activity.dialogAttempts)
                assertTrue(harness.errors.isEmpty())
                harness.auditResume()
                invokePrivate(
                    harness.controller,
                    "mostrarContenidoError",
                    AppErrorLog.Entry::class.java,
                    harness.entry
                )
            }
        )

        assertEquals(result.errors.joinToString { it.stackTraceToString() }, 1, result.dialogAttempts)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single() is DialogAttempt)
    }

    @Test
    fun cachedReturnRejectsOldGenerationUntilAnExplicitNewClick() {
        val result = probe(
            afterFirstDrain = { harness ->
                assertEquals(0, harness.activity.dialogAttempts)
                assertTrue(harness.errors.isEmpty())
                invokePrivate(
                    harness.controller,
                    "mostrarContenidoError",
                    AppErrorLog.Entry::class.java,
                    harness.entry
                )
            },
            beforeDrain = { harness ->
                invokeIfPresent(harness.controller, "onErrorViewerHidden")
                invokeIfPresent(harness.controller, "onErrorViewerShown")
            }
        )

        assertEquals(result.errors.joinToString { it.stackTraceToString() }, 1, result.dialogAttempts)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single() is DialogAttempt)
    }

    @Test
    fun newerRequestWinsWhenQueuedIoCompletionsAreReordered() {
        val result = probe(
            dispatcherMode = DispatcherMode.QUEUED,
            beforeDrain = { harness ->
                // Start the first request through the real lifecycle scope, then queue a newer
                // request before either UI continuation is allowed to run.
                harness.main.runFirst()
                harness.io.runFirst()
                invokePrivate(
                    harness.controller,
                    "mostrarContenidoError",
                    AppErrorLog.Entry::class.java,
                    harness.entry
                )
                harness.main.runLast()
                harness.io.runLast()
                harness.main.runLast()
            }
        )

        assertEquals(result.errors.joinToString { it.stackTraceToString() }, 1, result.dialogAttempts)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single() is DialogAttempt)
    }

    @Test
    fun tabJobOwnerCancellationRemainsIndependentFromErrorReadOwner() {
        val owner = SettingsTabJobOwner()
        val tabJob = Job()
        owner.replace(tabJob)

        val result = probe(beforeDrain = { harness ->
            owner.clear()
            assertTrue("Registered tab task is cancelled", tabJob.isCancelled)
        })

        assertEquals(result.errors.joinToString { it.stackTraceToString() }, 1, result.dialogAttempts)
        assertEquals(1, result.errors.size)
    }

    private enum class DispatcherMode { DIRECT, QUEUED }

    private data class ProbeResult(
        val dialogAttempts: Int,
        val errors: List<Throwable>
    )

    private data class Harness(
        val activity: AuditActivity,
        val controller: SettingsGeneralController,
        val lifecycle: AuditLifecycle,
        val io: QueueDispatcher,
        val main: QueueDispatcher,
        val entry: AppErrorLog.Entry,
        val errors: MutableList<Throwable>
    ) {
        fun auditResume() {
            lifecycle.transition(activity, Lifecycle.State.RESUMED, Lifecycle.Event.ON_RESUME)
        }
    }

    private fun probe(
        list: Boolean = false,
        dispatcherMode: DispatcherMode = DispatcherMode.DIRECT,
        beforeDrain: (Harness) -> Unit = {},
        afterFirstDrain: (Harness) -> Unit = {},
        transition: (AuditActivity) -> Unit = {}
    ): ProbeResult {
        val io = QueueDispatcher()
        val main = QueueDispatcher()
        val lifecycle = AuditLifecycle()
        val filesRoot = temporaryFolder.newFolder("error-viewer-files-${fixtureCounter++}")
        val activity = unsafe.allocateInstance(AuditActivity::class.java) as AuditActivity
        activity.auditLifecycle = lifecycle
        activity.filesRoot = filesRoot
        activity.dialogAttempts = 0
        activity.finishing = false
        activity.destroyed = false
        createErrorEntry(filesRoot)

        val errors = mutableListOf<Throwable>()
        val scopeDispatcher = if (dispatcherMode == DispatcherMode.QUEUED) main else DirectDispatcher()
        val context = SupervisorJob() + scopeDispatcher + CoroutineExceptionHandler { _, error ->
            errors += error
        }
        val scopeClass = Class.forName("androidx.lifecycle.LifecycleCoroutineScopeImpl")
        val scope = scopeClass.getDeclaredConstructor(Lifecycle::class.java, CoroutineContext::class.java)
            .apply { isAccessible = true }
            .newInstance(lifecycle, context)
        Lifecycle::class.java.getDeclaredField("internalScopeRef").apply { isAccessible = true }
            .set(lifecycle, AtomicReference<Any>(scope))
        lifecycle.addObserver(scope as LifecycleObserver)

        val controller = unsafe.allocateInstance(SettingsGeneralController::class.java)
            as SettingsGeneralController
        setField(controller, "activity", activity)
        val entry = AppErrorLog.list(activity).single()
        val harness = Harness(activity, controller, lifecycle, io, main, entry, errors)

        // DispatcherProvider.storage is initialized before replacement so the original value can be
        // restored even though the production field is a Kotlin val.
        val originalIo = DispatcherProvider.storage
        val ioField = DispatcherProvider::class.java.getDeclaredField("storage")
        val ioBase = unsafe.staticFieldBase(ioField)
        val ioOffset = unsafe.staticFieldOffset(ioField)
        unsafe.putObjectVolatile(ioBase, ioOffset, io)
        try {
            if (list) {
                val binding = unsafe.allocateInstance(TabGeneralAboutBinding::class.java)
                invokeIfPresent(controller, "onErrorViewerShown")
                invokePrivate(
                    controller,
                    "mostrarDialogoErrores",
                    TabGeneralAboutBinding::class.java,
                    binding
                )
            } else {
                invokeIfPresent(controller, "onErrorViewerShown")
                invokePrivate(
                    controller,
                    "mostrarContenidoError",
                    AppErrorLog.Entry::class.java,
                    entry
                )
            }
            if (dispatcherMode == DispatcherMode.DIRECT) {
                assertEquals("IO must remain pending before lifecycle/tab change", 1, io.size)
            } else {
                assertEquals("Lifecycle launch must remain pending before controlled dispatch", 1, main.size)
            }
            assertEquals(0, activity.dialogAttempts)
            transition(activity)
            beforeDrain(harness)
            if (dispatcherMode == DispatcherMode.QUEUED) {
                if (main.size > 0) main.runAll()
                if (io.size > 0) io.runAll()
                if (main.size > 0) main.runAll()
            } else {
                io.runAll()
            }
            afterFirstDrain(harness)
            if (io.size > 0) io.runAll()
            if (main.size > 0) main.runAll()
            return ProbeResult(activity.dialogAttempts, errors.toList())
        } finally {
            unsafe.putObjectVolatile(ioBase, ioOffset, originalIo)
            context[Job]?.cancel()
        }
    }

    private fun createErrorEntry(filesRoot: File) {
        File(filesRoot, "CrashLogs").apply {
            mkdirs()
            File(this, "crash_probe.txt").writeText("probe error content")
        }
    }

    private fun invokeIfPresent(target: Any, name: String) {
        val method = try {
            target.javaClass.getDeclaredMethod(name)
        } catch (_: NoSuchMethodException) {
            return
        }
        invokeMethod(method, target)
    }

    private fun incrementGenerationIfPresent(target: Any) {
        val field = try {
            target.javaClass.getDeclaredField("requestGeneration")
        } catch (_: NoSuchFieldException) {
            return
        }
        field.isAccessible = true
        field.setLong(target, field.getLong(target) + 1L)
    }

    private fun invokePrivate(target: Any, name: String, parameterType: Class<*>, argument: Any) {
        val method = target.javaClass.getDeclaredMethod(name, parameterType).apply { isAccessible = true }
        invokeMethod(method, target, argument)
    }

    private fun invokeMethod(method: java.lang.reflect.Method, target: Any, vararg arguments: Any?) {
        try {
            method.isAccessible = true
            method.invoke(target, *arguments)
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
    }

    private fun setField(target: Any, name: String, value: Any) {
        val field = target.javaClass.getDeclaredField(name).apply { isAccessible = true }
        unsafe.putObject(target, unsafe.objectFieldOffset(field), value)
    }

    private class DialogAttempt : RuntimeException("dialog construction reached")

    private class AuditActivity : AppCompatActivity() {
        lateinit var auditLifecycle: AuditLifecycle
        lateinit var filesRoot: File
        var dialogAttempts = 0
        var finishing = false
        var destroyed = false

        override val lifecycle: Lifecycle
            get() = auditLifecycle

        override fun getSystemService(name: String): Any? {
            dialogAttempts++
            throw DialogAttempt()
        }

        override fun getTheme(): Resources.Theme {
            dialogAttempts++
            throw DialogAttempt()
        }

        override fun getApplicationContext(): Context = this

        override fun getFilesDir(): File = filesRoot

        override fun isFinishing(): Boolean = finishing

        override fun isDestroyed(): Boolean = destroyed
    }

    private class AuditLifecycle : Lifecycle() {
        var state = State.RESUMED
        private val observers = mutableListOf<LifecycleObserver>()

        override val currentState: State
            get() = state

        override fun addObserver(observer: LifecycleObserver) {
            observers += observer
        }

        override fun removeObserver(observer: LifecycleObserver) {
            observers -= observer
        }

        fun transition(owner: LifecycleOwner, next: State, event: Event) {
            state = next
            observers.toList().forEach { (it as LifecycleEventObserver).onStateChanged(owner, event) }
        }
    }

    private class DirectDispatcher : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
    }

    private class QueueDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()

        val size: Int
            get() = tasks.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runFirst() {
            tasks.removeFirst().run()
        }

        fun runLast() {
            tasks.removeLast().run()
        }

        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    private companion object {
        private var fixtureCounter = 0
        private val unsafe: Unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").let { field: Field ->
            field.isAccessible = true
            field.get(null) as Unsafe
        }
    }
}

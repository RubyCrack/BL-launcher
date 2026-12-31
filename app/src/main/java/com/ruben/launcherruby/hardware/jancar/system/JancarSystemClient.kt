package com.ruben.launcherruby.hardware.jancar.system

import com.ruben.launcherruby.hardware.jancar.connection.BinderSession
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.connection.transactParcel
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cliente para com.jancar.services.system.ISystem.
 *
 * Dos capacidades, verificadas en los stubs decompilados del OEM:
 *
 *  - startPrintLogcat(path) (txn 7) / stopPrintLogcat (txn 8): vuelca el logcat del sistema
 *    a un fichero. Es el ÚNICO camino de logging en campo en una unidad SIN adb: capturar a
 *    un USB y leerlo (o abrirlo con ATCLOGGER).
 *  - getMemoryAppPackageName (txn 19): la app que el propio OEM va a "recordar"/resumir al
 *    arrancar. Sirve para que el auto-resume de música arbitre contra el OEM en vez de competir.
 *
 * Bind por acción + paquete (método del propio BaseManager OEM, no requiere el nombre de la
 * clase del servicio). Mismo proceso com.jancar.services al que ya se conecta JancarCarServiceClient.
 */
object JancarSystemClient {

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.oemSystemIpc)

    /** Paquete que el OEM resume al arrancar (getMemoryAppPackageName). null = sin leer aún. */
    private val _memoryAppPackage = MutableStateFlow<String?>(null)
    val memoryAppPackage: StateFlow<String?> = _memoryAppPackage.asStateFlow()

    @Volatile
    private var bound = false
    private val bindingLock = Any()
    private val binderSession = BinderSession(bindingLock)
    private val binder: IBinder? get() = binderSession.binder
    private val connectionGeneration: Long get() = binderSession.generation
    @Volatile private var initialReadCompleted = false
    internal val isStartupReady: Boolean get() = synchronized(bindingLock) { binder != null && initialReadCompleted }
    @Volatile private var powerAwake = true
    private var appContext: Context? = null
    private val reconnect: ServiceReconnectController = ServiceReconnectController.onMainThread {
        val context = synchronized(bindingLock) {
            if (!powerAwake) return@onMainThread
            val ctx = appContext ?: return@onMainThread
            if (bound) runCatching { ctx.unbindService(connection) }
            bound = false
            ctx
        }
        start(context)
    }


    internal fun retryIfExhausted() {
        if (!isStartupReady) reconnect.retryIfExhausted()
    }

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            CanBusDiagnosticLogger.log("ISYSTEM_SERVICE_CONNECTED component=$name")
            val (generation, prevDetached) = synchronized(bindingLock) {
                if (!powerAwake) return
                val detached = clearConnectionLocked()
                connectionGeneration to detached
            }
            binderSession.unlink(prevDetached)
            val identity = binderSession.attach(service) { onBinderDied() }
            if (identity == null) {
                val (detached, shouldReconnect) = synchronized(bindingLock) {
                    if (connectionGeneration == generation) clearConnectionLocked() to true
                    else null to false
                }
                binderSession.unlink(detached)
                if (shouldReconnect) reconnect.schedule()
                return
            }
            var invalidated: Pair<IBinder, IBinder.DeathRecipient>? = null
            synchronized(bindingLock) {
                if (!binderSession.isCurrent(identity)) return
                if (!powerAwake) {
                    invalidated = clearConnectionLocked()
                    return@synchronized
                }
                captureMemoryAppPackage {
                    // Completion tracked under bindingLock when readMemoryAppPackage succeeds.
                }
            }
            binderSession.unlink(invalidated)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            CanBusDiagnosticLogger.log("ISYSTEM_SERVICE_DISCONNECTED component=$name")
            clearConnection()
            reconnect.schedule()
        }

        override fun onBindingDied(name: ComponentName) {
            CanBusDiagnosticLogger.log("ISYSTEM_BINDING_DIED component=$name")
            clearConnection()
            val context = synchronized(bindingLock) {
                bound = false
                appContext
            }
            context?.let { runCatching { it.unbindService(this) } }
            reconnect.schedule()
        }

        override fun onNullBinding(name: ComponentName) {
            CanBusDiagnosticLogger.log("ISYSTEM_NULL_BINDING component=$name")
            clearConnection()
            val context = synchronized(bindingLock) {
                bound = false
                appContext
            }
            context?.let { runCatching { it.unbindService(this) } }
            reconnect.schedule()
        }
    }

    fun start(context: Context) {
        var detached: Pair<IBinder, IBinder.DeathRecipient>? = null
        synchronized(bindingLock) {
            val contextApp = context.applicationContext
            appContext = contextApp
            if (!powerAwake) return
            if (bound) {
                if (binder?.isBinderAlive != false) return
                detached = clearConnectionLocked()
                runCatching { contextApp.unbindService(connection) }
                bound = false
            }
            val intent = Intent(SERVICE_ACTION).setPackage(SERVICE_PACKAGE)
            bound = runCatching {
                contextApp.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }.onFailure { error ->
                CanBusDiagnosticLogger.log("ISYSTEM_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
            }.getOrDefault(false)
            CanBusDiagnosticLogger.log("ISYSTEM_BIND_REQUEST accepted=$bound action=$SERVICE_ACTION pkg=$SERVICE_PACKAGE")
            if (!bound) reconnect.schedule()
        }
        binderSession.unlink(detached)
    }

    internal fun setPowerAwake(context: Context, awake: Boolean) {
        var detached: Pair<IBinder, IBinder.DeathRecipient>? = null
        val shouldBind = synchronized(bindingLock) {
            if (powerAwake == awake) return
            powerAwake = awake
            reconnect.setEnabled(awake)
            if (awake) {
                reconnect.connected()
                appContext != null
            } else {
                detached = clearConnectionLocked()
                if (bound) runCatching { context.applicationContext.unbindService(connection) }
                bound = false
                false
            }
        }
        binderSession.unlink(detached)
        if (shouldBind) start(context)
    }

    /** Binder acceptance alone does not guarantee the OEM wrote a file. */
    internal suspend fun captureLogcat(
        durationMs: Long,
        preparePath: suspend () -> String,
        onStarted: () -> Unit = {},
        onStartAccepted: () -> Unit = {},
        onStartUncertain: () -> Unit = {},
        onLateStartRejected: suspend () -> Unit = {},
        afterLateStop: suspend (OemCaptureResult) -> Unit = {},
        afterStop: suspend (OemCaptureResult) -> Unit
    ): OemCaptureResult {
        var startedConnection: Pair<IBinder, Long>? = null
        return captureOemLogcatFor(scope, durationMs, startTimeoutMs = START_LOGCAT_QUEUE_TIMEOUT_MS, start = {
            val connection = synchronized(bindingLock) {
                binder?.takeIf { powerAwake }?.let { it to connectionGeneration }
            } ?: return@captureOemLogcatFor OemCaptureStartAttempt(CompletableDeferred(false))
            val (service, generation) = connection
            val path = preparePath()
            startedConnection = connection
            startLogcat(service, generation, path)
        }, stop = {
            val (service, generation) = checkNotNull(startedConnection)
            val stopped = transactString(service, generation, TRANSACTION_STOP_PRINT_LOGCAT, null)
            CanBusDiagnosticLogger.log("ISYSTEM_STOP_LOGCAT accepted=$stopped")
            when {
                !isCurrent(service, generation) -> OemCaptureResult.INTERRUPTED
                stopped -> OemCaptureResult.STOPPED
                else -> OemCaptureResult.STOP_FAILED
            }
        }, onStartAccepted = onStartAccepted, onStartUncertain = onStartUncertain,
            onLateStartRejected = onLateStartRejected, onStarted = onStarted,
            afterLateStop = afterLateStop, afterStop = afterStop)
    }

    private suspend fun startLogcat(service: IBinder, generation: Long, path: String): OemCaptureStartAttempt {
        val requester = currentCoroutineContext()
        val deadline = SystemClock.elapsedRealtime() + START_LOGCAT_QUEUE_TIMEOUT_MS
        val queued = AtomicBoolean(true)
        val starting = scope.async {
            val dispatched = isCurrent(service, generation) && requester.isActive &&
                SystemClock.elapsedRealtime() < deadline && queued.compareAndSet(true, false)
            if (!dispatched) false else {
                transactString(service, generation, TRANSACTION_START_PRINT_LOGCAT, path).also { accepted ->
                    CanBusDiagnosticLogger.log("ISYSTEM_START_LOGCAT path=$path accepted=$accepted")
                }
            }
        }
        return OemCaptureStartAttempt(starting) {
            queued.compareAndSet(true, false).also { cancelledBeforeDispatch ->
                if (cancelledBeforeDispatch) starting.cancel()
            }
        }
    }

    private fun isCurrent(service: IBinder, generation: Long): Boolean = synchronized(bindingLock) {
        powerAwake && binder === service && connectionGeneration == generation
    }

    private data class MemoryAppRead(val succeeded: Boolean, val packageName: String?)

    /** Lee getMemoryAppPackageName y lo publica en [memoryAppPackage]. */
    fun captureMemoryAppPackage(onResult: (String?) -> Unit = {}) {
        val (capturedBinder, generation) = synchronized(bindingLock) { binder to connectionGeneration }
        scope.launch {
            val read = readMemoryAppPackage(capturedBinder.takeIf { powerAwake }, generation)
            val currentPackage = synchronized(bindingLock) {
                if (binder === capturedBinder && connectionGeneration == generation) {
                    _memoryAppPackage.value = read.packageName
                    if (read.succeeded) {
                        initialReadCompleted = true
                        reconnect.connected()
                    } else if (capturedBinder != null && powerAwake) {
                        reconnect.schedule("memory app read failed")
                    }
                    read.packageName
                } else null
            }
            CanBusDiagnosticLogger.log("ISYSTEM_MEMORY_APP pkg=${currentPackage ?: "--"} ok=${read.succeeded}")
            deliverResult {
                val result = synchronized(bindingLock) {
                    currentPackage.takeIf { binder === capturedBinder && connectionGeneration == generation }
                }
                onResult(result)
            }
        }
    }

    private fun onBinderDied() {
        synchronized(bindingLock) {
            CanBusDiagnosticLogger.log("ISYSTEM_BINDER_DIED")
            clearConnectionLocked(invalidateSession = false)
            reconnect.schedule()
        }
    }

    private fun handleDeadBinder(deadBinder: IBinder, generation: Long) {
        val detached = synchronized(bindingLock) {
            if (!binderSession.isCurrent(deadBinder, generation)) return
            CanBusDiagnosticLogger.log("ISYSTEM_DEAD_OBJECT")
            clearConnectionLocked().also {
                reconnect.schedule()
            }
        }
        binderSession.unlink(detached)
    }

    private fun clearConnectionLocked(invalidateSession: Boolean = true): Pair<IBinder, IBinder.DeathRecipient>? {
        val detached = if (invalidateSession) binderSession.detachLocked(incrementGeneration = true) else null
        initialReadCompleted = false
        _memoryAppPackage.value = null
        return detached
    }

    private fun clearConnection(invalidateSession: Boolean = true) {
        val detached = synchronized(bindingLock) { clearConnectionLocked(invalidateSession) }
        binderSession.unlink(detached)
    }

    private suspend fun deliverResult(callback: () -> Unit) {
        withContext(DispatcherProvider.main) { callback() }
    }

    private fun transactString(currentBinder: IBinder, generation: Long, code: Int, arg: String?): Boolean =
        currentBinder.transactParcel(
            descriptor = SYSTEM_DESCRIPTOR,
            code = code,
            onDeadObject = { handleDeadBinder(currentBinder, generation) },
            onError = { error -> CanBusDiagnosticLogger.log("ISYSTEM_TRANSACT_ERROR code=$code ${error.javaClass.simpleName}:${error.message}") },
            write = { data -> if (arg != null) data.writeString(arg) },
            read = { true }
        ) == true

    private fun readMemoryAppPackage(currentBinder: IBinder?, generation: Long): MemoryAppRead {
        currentBinder ?: return MemoryAppRead(succeeded = false, packageName = null)
        var succeeded = false
        val pkg = currentBinder.transactParcel(
            descriptor = SYSTEM_DESCRIPTOR,
            code = TRANSACTION_GET_MEMORY_APP_PACKAGE_NAME,
            onDeadObject = { handleDeadBinder(currentBinder, generation) },
            onError = { error -> CanBusDiagnosticLogger.log("ISYSTEM_READ_MEMORY_APP_ERROR ${error.javaClass.simpleName}:${error.message}") },
            read = {
                val value = it.readString()
                succeeded = true
                value
            }
        )
        return MemoryAppRead(succeeded = succeeded, packageName = pkg)
    }

    private const val SERVICE_PACKAGE = "com.jancar.services"
    private const val SERVICE_ACTION = "com.jancar.services.action.system"
    private const val SYSTEM_DESCRIPTOR = "com.jancar.services.system.ISystem"

    // Transacciones ISystem (verificadas en el stub decompilado, MUSICA export).
    private const val START_LOGCAT_QUEUE_TIMEOUT_MS = 5_000L
    private const val TRANSACTION_START_PRINT_LOGCAT = 7
    private const val TRANSACTION_STOP_PRINT_LOGCAT = 8
    private const val TRANSACTION_GET_MEMORY_APP_PACKAGE_NAME = 19
}

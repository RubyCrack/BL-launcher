package com.ruben.launcherruby.hardware.jancar.system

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    @Volatile
    private var binder: IBinder? = null
    private val bindingLock = Any()
    private var connectionGeneration = 0L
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

    private var deathRecipient: IBinder.DeathRecipient? = null

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            CanBusDiagnosticLogger.log("ISYSTEM_SERVICE_CONNECTED component=$name")
            synchronized(bindingLock) {
                if (!powerAwake) return
                clearConnection()
                binder = service
                val generation = connectionGeneration
                val recipient = IBinder.DeathRecipient {
                    synchronized(bindingLock) {
                        if (connectionGeneration != generation || binder !== service) return@DeathRecipient
                        CanBusDiagnosticLogger.log("ISYSTEM_BINDER_DIED")
                        clearConnection()
                        reconnect.schedule()
                    }
                }
                deathRecipient = recipient
                if (runCatching { service.linkToDeath(recipient, 0) }.isFailure) {
                    clearConnection()
                    reconnect.schedule()
                    return
                }
                captureMemoryAppPackage {
                    // Completion tracked under bindingLock when readMemoryAppPackage succeeds.
                }
            }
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

    fun start(context: Context) = synchronized(bindingLock) {
        val contextApp = context.applicationContext
        appContext = contextApp
        if (!powerAwake) return@synchronized
        if (bound) {
            if (binder?.isBinderAlive != false) return@synchronized
            clearConnection()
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

    internal fun setPowerAwake(context: Context, awake: Boolean) {
        val shouldBind = synchronized(bindingLock) {
            if (powerAwake == awake) return
            powerAwake = awake
            reconnect.setEnabled(awake)
            if (awake) {
                reconnect.connected()
                appContext != null
            } else {
                clearConnection()
                if (bound) runCatching { context.applicationContext.unbindService(connection) }
                bound = false
                false
            }
        }
        if (shouldBind) start(context)
    }

    /** Binder acceptance alone does not guarantee the OEM wrote a file. */
    internal suspend fun captureLogcat(
        durationMs: Long,
        preparePath: suspend () -> String,
        onStarted: () -> Unit = {},
        afterStop: suspend (OemCaptureResult) -> Unit
    ): OemCaptureResult {
        var startedConnection: Pair<IBinder, Long>? = null
        return captureOemLogcatFor(scope, durationMs, start = {
            val connection = synchronized(bindingLock) {
                binder?.takeIf { powerAwake }?.let { it to connectionGeneration }
            } ?: return@captureOemLogcatFor false
            val (service, generation) = connection
            val path = preparePath()
            val accepted = startLogcat(service, generation, path)
            CanBusDiagnosticLogger.log("ISYSTEM_START_LOGCAT path=$path accepted=$accepted")
            if (accepted) startedConnection = connection
            accepted
        }, stop = {
            val (service, generation) = checkNotNull(startedConnection)
            val stopped = transactString(service, TRANSACTION_STOP_PRINT_LOGCAT, null)
            CanBusDiagnosticLogger.log("ISYSTEM_STOP_LOGCAT accepted=$stopped")
            when {
                !isCurrent(service, generation) -> OemCaptureResult.INTERRUPTED
                stopped -> OemCaptureResult.STOPPED
                else -> OemCaptureResult.STOP_FAILED
            }
        }, onStarted = onStarted, afterStop = afterStop)
    }

    private suspend fun startLogcat(service: IBinder, generation: Long, path: String): Boolean {
        val requester = currentCoroutineContext()
        val deadline = SystemClock.elapsedRealtime() + START_LOGCAT_QUEUE_TIMEOUT_MS
        val queued = AtomicBoolean(true)
        val starting = scope.async {
            isCurrent(service, generation) && requester.isActive && SystemClock.elapsedRealtime() < deadline &&
                queued.compareAndSet(true, false) &&
                transactString(service, TRANSACTION_START_PRINT_LOGCAT, path)
        }

        suspend fun settleStart(): Boolean {
            if (queued.compareAndSet(true, false)) {
                starting.cancel()
                return false
            }
            // Once sent to Binder, keep the reply so the capture owner can pair START with STOP.
            return withContext(NonCancellable) { starting.await() }
        }

        val reply = try {
            withTimeoutOrNull(START_LOGCAT_QUEUE_TIMEOUT_MS) { starting.await() }
        } catch (cancelled: CancellationException) {
            if (!settleStart()) throw cancelled
            true
        }
        return reply ?: settleStart()
    }

    private fun isCurrent(service: IBinder, generation: Long): Boolean = synchronized(bindingLock) {
        powerAwake && binder === service && connectionGeneration == generation
    }

    private data class MemoryAppRead(val succeeded: Boolean, val packageName: String?)

    /** Lee getMemoryAppPackageName y lo publica en [memoryAppPackage]. */
    fun captureMemoryAppPackage(onResult: (String?) -> Unit = {}) {
        val (capturedBinder, generation) = synchronized(bindingLock) { binder to connectionGeneration }
        scope.launch {
            val read = readMemoryAppPackage(capturedBinder.takeIf { powerAwake })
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

    private fun handleDeadBinder(deadBinder: IBinder) {
        synchronized(bindingLock) {
            if (binder !== deadBinder) return
            CanBusDiagnosticLogger.log("ISYSTEM_DEAD_OBJECT")
            clearConnection()
            reconnect.schedule()
        }
    }

    private fun clearConnection(): Unit = synchronized(bindingLock) {
        connectionGeneration++
        deathRecipient?.let { recipient -> runCatching { binder?.unlinkToDeath(recipient, 0) } }
        binder = null
        deathRecipient = null
        initialReadCompleted = false
        _memoryAppPackage.value = null
    }

    private suspend fun deliverResult(callback: () -> Unit) {
        withContext(DispatcherProvider.main) { callback() }
    }

    private fun transactString(currentBinder: IBinder, code: Int, arg: String?): Boolean =
        currentBinder.transactParcel(
            descriptor = SYSTEM_DESCRIPTOR,
            code = code,
            onDeadObject = { handleDeadBinder(currentBinder) },
            onError = { error -> CanBusDiagnosticLogger.log("ISYSTEM_TRANSACT_ERROR code=$code ${error.javaClass.simpleName}:${error.message}") },
            write = { data -> if (arg != null) data.writeString(arg) },
            read = { true }
        ) == true

    private fun readMemoryAppPackage(currentBinder: IBinder?): MemoryAppRead {
        currentBinder ?: return MemoryAppRead(succeeded = false, packageName = null)
        var succeeded = false
        val pkg = currentBinder.transactParcel(
            descriptor = SYSTEM_DESCRIPTOR,
            code = TRANSACTION_GET_MEMORY_APP_PACKAGE_NAME,
            onDeadObject = { handleDeadBinder(currentBinder) },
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

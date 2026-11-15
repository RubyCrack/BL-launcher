package com.ruben.launcherruby.hardware.jancar.system

import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.telemetry)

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
        appContext?.let { context ->
            if (bound) runCatching { context.unbindService(connection) }
            bound = false
            start(context)
        }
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
                reconnect.connected()
                captureMemoryAppPackage {
                    synchronized(bindingLock) {
                        if (connectionGeneration == generation && binder === service) initialReadCompleted = true
                    }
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
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            bound = false
            reconnect.schedule()
        }

        override fun onNullBinding(name: ComponentName) {
            CanBusDiagnosticLogger.log("ISYSTEM_NULL_BINDING component=$name")
            clearConnection()
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            bound = false
            reconnect.schedule()
        }
    }

    fun start(context: Context) {
        val contextApp = context.applicationContext
        appContext = contextApp
        if (!powerAwake) return
        if (bound) {
            if (binder?.isBinderAlive != false) return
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
        synchronized(bindingLock) {
            if (powerAwake == awake) return
            powerAwake = awake
        }
        reconnect.setEnabled(awake)
        if (awake) {
            if (appContext != null) start(context)
        } else {
            clearConnection()
            if (bound) runCatching { context.applicationContext.unbindService(connection) }
            bound = false
        }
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
            // Preserve an accepted START reply even when the caller closes during IPC.
            val accepted = withContext(NonCancellable) {
                scope.async {
                    isCurrent(service, generation) && transactString(service, TRANSACTION_START_PRINT_LOGCAT, path)
                }.await()
            }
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

    private fun isCurrent(service: IBinder, generation: Long): Boolean = synchronized(bindingLock) {
        powerAwake && binder === service && connectionGeneration == generation
    }

    /** Lee getMemoryAppPackageName y lo publica en [memoryAppPackage]. */
    fun captureMemoryAppPackage(onResult: (String?) -> Unit = {}) {
        val (capturedBinder, generation) = synchronized(bindingLock) { binder to connectionGeneration }
        scope.launch {
            val pkg = readMemoryAppPackage(capturedBinder.takeIf { powerAwake })
            val currentPackage = synchronized(bindingLock) {
                if (binder === capturedBinder && connectionGeneration == generation) {
                    _memoryAppPackage.value = pkg
                    pkg
                } else null
            }
            CanBusDiagnosticLogger.log("ISYSTEM_MEMORY_APP pkg=${currentPackage ?: "--"}")
            deliverResult {
                val result = synchronized(bindingLock) {
                    currentPackage.takeIf { binder === capturedBinder && connectionGeneration == generation }
                }
                onResult(result)
            }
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

    private fun transactString(currentBinder: IBinder, code: Int, arg: String?): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SYSTEM_DESCRIPTOR)
            if (arg != null) data.writeString(arg)
            if (!currentBinder.transact(code, data, reply, 0)) return false
            reply.readException()
            true
        } catch (error: Exception) {
            CanBusDiagnosticLogger.log("ISYSTEM_TRANSACT_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun readMemoryAppPackage(currentBinder: IBinder?): String? {
        currentBinder ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SYSTEM_DESCRIPTOR)
            if (!currentBinder.transact(TRANSACTION_GET_MEMORY_APP_PACKAGE_NAME, data, reply, 0)) return null
            reply.readException()
            reply.readString()
        } catch (error: Exception) {
            CanBusDiagnosticLogger.log("ISYSTEM_READ_MEMORY_APP_ERROR ${error.javaClass.simpleName}:${error.message}")
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private const val SERVICE_PACKAGE = "com.jancar.services"
    private const val SERVICE_ACTION = "com.jancar.services.action.system"
    private const val SYSTEM_DESCRIPTOR = "com.jancar.services.system.ISystem"

    // Transacciones ISystem (verificadas en el stub decompilado, MUSICA export).
    private const val TRANSACTION_START_PRINT_LOGCAT = 7
    private const val TRANSACTION_STOP_PRINT_LOGCAT = 8
    private const val TRANSACTION_GET_MEMORY_APP_PACKAGE_NAME = 19
}

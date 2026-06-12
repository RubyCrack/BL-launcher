package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Cliente pasivo para com.jancar.services.media.IMedia.
 *
 * Lee únicamente getActiveMedia() (transacción 7), que devuelve la fuente de audio
 * activa del stack IVI (IVIMedia.Source: RADIO=1, A2DP=7, MUSIC=0, AUX=5, ...). Es la
 * señal determinista para saber si lo que suena es la RADIO nativa aunque la sesión de
 * MediaSession la publique un paquete proxy (com.jancar.services / bluetooth / music).
 *
 * No escribe, no registra callbacks, no controla la reproducción.
 */
object JancarMediaSourceClient {

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)
    private val _source = MutableStateFlow(SOURCE_NONE)
    /** Última fuente de audio IVI conocida (IVIMedia.Source). SOURCE_NONE si se desconoce. */
    val source: StateFlow<Int> = _source.asStateFlow()

    /** true cuando la fuente de audio activa del head unit es la radio nativa. */
    val isRadioActive: Boolean
        get() = _source.value == SOURCE_RADIO

    @Volatile
    private var bound = false
    @Volatile
    private var binder: IBinder? = null
    private var appContext: Context? = null
    private var pollJob: Job? = null

    private val deathRecipient = IBinder.DeathRecipient {
        CanBusDiagnosticLogger.log("IMEDIA_BINDER_DIED")
        binder = null
        _source.value = SOURCE_NONE
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            CanBusDiagnosticLogger.log("IMEDIA_SERVICE_CONNECTED component=$name")
            binder = service
            runCatching { service.linkToDeath(deathRecipient, 0) }
            startPolling()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            CanBusDiagnosticLogger.log("IMEDIA_SERVICE_DISCONNECTED component=$name")
            binder = null
            _source.value = SOURCE_NONE
        }

        override fun onBindingDied(name: ComponentName) {
            CanBusDiagnosticLogger.log("IMEDIA_BINDING_DIED component=$name")
            binder = null
            _source.value = SOURCE_NONE
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            bound = false
            appContext?.let { start(it) }
        }

        override fun onNullBinding(name: ComponentName) {
            CanBusDiagnosticLogger.log("IMEDIA_NULL_BINDING component=$name")
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            bound = false
        }
    }

    fun start(context: Context) {
        if (bound) return
        val contextApp = context.applicationContext
        appContext = contextApp
        val intent = Intent(SERVICE_ACTION).setComponent(ComponentName(SERVICE_PACKAGE, SERVICE_CLASS))
        bound = runCatching {
            contextApp.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            CanBusDiagnosticLogger.log("IMEDIA_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        CanBusDiagnosticLogger.log("IMEDIA_BIND_REQUEST accepted=$bound component=$SERVICE_PACKAGE/$SERVICE_CLASS")
    }

    /** Fuerza una lectura inmediata (p.ej. al cambiar la sesión de música activa). */
    fun captureSnapshot() {
        scope.launch { readActiveMedia() }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                readActiveMedia()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun readActiveMedia() {
        val currentBinder = binder ?: return
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        val source = try {
            data.writeInterfaceToken(MEDIA_DESCRIPTOR)
            if (!currentBinder.transact(TRANSACTION_GET_ACTIVE_MEDIA, data, reply, 0)) {
                return
            }
            reply.readException()
            reply.readInt()
        } catch (error: Exception) {
            CanBusDiagnosticLogger.log("IMEDIA_READ_ERROR ${error.javaClass.simpleName}:${error.message}")
            return
        } finally {
            reply.recycle()
            data.recycle()
        }
        if (_source.value != source) {
            _source.value = source
            if (CanBusDiagnosticLogger.isAcceptingEvents) {
                CanBusDiagnosticLogger.log("IMEDIA_ACTIVE_SOURCE source=$source")
            }
        }
    }

    private const val SERVICE_PACKAGE = "com.jancar.services"
    private const val SERVICE_CLASS = "com.jancar.services.media.MediaService"
    private const val SERVICE_ACTION = "com.jancar.services.action.media"
    private const val MEDIA_DESCRIPTOR = "com.jancar.services.media.IMedia"

    private const val TRANSACTION_GET_ACTIVE_MEDIA = 7
    private const val POLL_INTERVAL_MS = 1_000L

    // IVIMedia.Source (subconjunto usado por el launcher).
    const val SOURCE_NONE = -1
    const val SOURCE_RADIO = 1
    const val SOURCE_A2DP = 7
}

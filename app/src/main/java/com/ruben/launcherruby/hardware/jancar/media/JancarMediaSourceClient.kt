package com.ruben.launcherruby.hardware.jancar.media

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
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
 * Lee la fuente de audio activa del head unit (IMedia.getActiveMedia(), transacción 7)
 * de forma determinista: RADIO=1, A2DP=7 (BT music), MUSIC=0, AUX=5, NONE=-1, etc.
 *
 * La radio FM nativa (com.jancar.radio) NO publica MediaSession propia; su audio se
 * surfacea por sesiones proxy (com.jancar.services "SecondaryJanCarMediaSession",
 * com.jancar.bluetooth, com.jancar.music), por lo que MediaSessionManager mostraba la
 * etiqueta del proxy ("JANCAR IVI Services" / "Bluetooth"). Esta señal del propio OEM
 * permite saber si lo que suena es realmente la radio, sin heurísticas de metadata.
 *
 * Solo lectura: no escribe, no registra callbacks, no controla reproducción.
 */
object JancarMediaSourceClient {

    data class MediaSourceSnapshot(
        val source: Int = SOURCE_NONE,
        val lastSampleAtMs: Long = 0L,
        val lastEvent: String = "idle"
    ) {
        fun toDiagnosticLines(nowMs: Long = android.os.SystemClock.elapsedRealtime()): List<String> = listOf(
            "source=$source",
            "sourceName=${sourceName(source)}",
            "radioActive=${source == SOURCE_RADIO}",
            "btMusicActive=${source == SOURCE_BT_MUSIC}",
            "lastSampleAgeMs=${if (lastSampleAtMs > 0L) nowMs - lastSampleAtMs else "--"}",
            "lastEvent=$lastEvent"
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)
    private val _source = MutableStateFlow(SOURCE_NONE)
    val source: StateFlow<Int> = _source.asStateFlow()
    private val _snapshot = MutableStateFlow(MediaSourceSnapshot())
    val snapshot: StateFlow<MediaSourceSnapshot> = _snapshot.asStateFlow()

    /** La fuente de audio activa del head unit es la radio FM. */
    val isRadioActive: Boolean
        get() = isRadioSource(_source.value)

    fun isRadioSource(source: Int): Boolean = source == SOURCE_RADIO

    fun isBluetoothMusicSource(source: Int): Boolean = source == SOURCE_BT_MUSIC

    fun isNoMediaSource(source: Int): Boolean = source == SOURCE_NONE

    @Volatile
    private var bound = false
    @Volatile
    private var binder: IBinder? = null
    private var appContext: Context? = null
    private var pollJob: Job? = null

    private val deathRecipient = IBinder.DeathRecipient {
        CanBusDiagnosticLogger.log("IMEDIA_BINDER_DIED")
        binder = null
        publishSource(SOURCE_NONE, "binder_died")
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
            publishSource(SOURCE_NONE, "service_disconnected")
        }

        override fun onBindingDied(name: ComponentName) {
            CanBusDiagnosticLogger.log("IMEDIA_BINDING_DIED component=$name")
            binder = null
            publishSource(SOURCE_NONE, "binding_died")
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

    fun captureSnapshot() {
        scope.launch { readSource() }
    }

    fun sourceName(source: Int): String = when (source) {
        SOURCE_NONE -> "NONE"
        SOURCE_MUSIC -> "MUSIC"
        SOURCE_RADIO -> "RADIO"
        SOURCE_DVD -> "DVD"
        SOURCE_AUX -> "AUX"
        SOURCE_BT_MUSIC -> "BT_MUSIC"
        else -> "UNKNOWN"
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                readSource()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun readSource() {
        val currentBinder = binder ?: return
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MEDIA_DESCRIPTOR)
            if (!currentBinder.transact(TRANSACTION_GET_ACTIVE_MEDIA, data, reply, 0)) return
            reply.readException()
            val next = reply.readInt()
            val previous = _source.value
            publishSource(next, "poll")
            if (previous != next && CanBusDiagnosticLogger.state.value.active) {
                CanBusDiagnosticLogger.log("IMEDIA_ACTIVE_SOURCE source=$next name=${sourceName(next)}")
            }
        } catch (error: Exception) {
            CanBusDiagnosticLogger.log("IMEDIA_READ_ERROR ${error.javaClass.simpleName}:${error.message}")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun publishSource(next: Int, event: String) {
        // Publicar _snapshot antes que _source. El flow reactivo es _source (tiene un
        // collector en MusicManager); escribir el snapshot primero evita que un consumidor
        // que reaccione a _source lea un _snapshot todavía obsoleto (lectura desgarrada).
        _snapshot.value = MediaSourceSnapshot(
            source = next,
            lastSampleAtMs = android.os.SystemClock.elapsedRealtime(),
            lastEvent = event
        )
        _source.value = next
    }

    private const val SERVICE_PACKAGE = "com.jancar.services"
    private const val SERVICE_CLASS = "com.jancar.services.media.MediaService"
    private const val SERVICE_ACTION = "com.jancar.services.action.media"
    private const val MEDIA_DESCRIPTOR = "com.jancar.services.media.IMedia"

    private const val TRANSACTION_GET_ACTIVE_MEDIA = 7

    // IVIMedia.Source (com.jancar.services.media)
    private const val SOURCE_NONE = -1
    private const val SOURCE_MUSIC = 0
    private const val SOURCE_RADIO = 1
    private const val SOURCE_DVD = 2
    private const val SOURCE_AUX = 5
    private const val SOURCE_BT_MUSIC = 7

    private const val POLL_INTERVAL_MS = 1_000L
}

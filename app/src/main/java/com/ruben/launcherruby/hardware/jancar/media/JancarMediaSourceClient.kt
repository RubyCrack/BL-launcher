package com.ruben.launcherruby.hardware.jancar.media

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
// Las constantes viven en MediaSourceCatalog (puro, testable en JVM). Se importan por
// miembro para que el cuerpo de este objeto las siga usando sin cualificar.
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.PLAY_STATE_PAUSED
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.PLAY_STATE_PLAYING
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.PLAY_STATE_STOPPED
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.PLAY_STATE_UNKNOWN
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_AUX
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_BT_MUSIC
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_DVD
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_MUSIC
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_NONE
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_RADIO
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
 * Además de leer la fuente activa, registra un callback pasivo de metadata
 * (IMediaInfoCallback): el propio OEM empuja nombre/info/carátula y estado de reproducción
 * (play/pause/posición/duración) de la fuente activa, sin heurísticas. La única escritura es
 * registrar ese callback; nunca controla el transporte (play/pause/next).
 */
object JancarMediaSourceClient {

    data class MediaSourceSnapshot(
        val source: Int = SOURCE_NONE,
        val lastSampleAtMs: Long = 0L,
        val lastEvent: String = "idle"
    ) {
        // MediaSourceCatalog, no sourceName() del objeto: llamar al singleton dispararía su
        // <clinit> (Binder.attachInterface) y esta función dejaría de ser testable en JVM.
        fun toDiagnosticLines(nowMs: Long = android.os.SystemClock.elapsedRealtime()): List<String> = listOf(
            "source=$source",
            "sourceName=${MediaSourceCatalog.sourceName(source)}",
            "radioActive=${source == SOURCE_RADIO}",
            "btMusicActive=${source == SOURCE_BT_MUSIC}",
            "lastSampleAgeMs=${if (lastSampleAtMs > 0L) nowMs - lastSampleAtMs else "--"}",
            "lastEvent=$lastEvent"
        )
    }

    /**
     * Metadata empujada por IMediaInfoCallback para la fuente activa. Fusiona actualizaciones
     * parciales: onMediaChange trae nombre/info/carátula/índice; onPlayStateChange trae
     * estado/posición/duración. [artPixels] es la carátula CRUDA (sin decodificar) de dimensiones
     * [artWidth]x[artHeight]; el consumidor la decodifica bajo demanda para no retener bitmaps ni
     * hacer trabajo pesado en el hilo binder.
     */
    data class MediaMetadataSnapshot(
        val mediaType: Int = SOURCE_NONE,
        val name: String = "",
        val info: String = "",
        val playState: Int = PLAY_STATE_UNKNOWN,
        val positionMs: Int = 0,
        val durationMs: Int = 0,
        val artWidth: Int = 0,
        val artHeight: Int = 0,
        val artPixels: ByteArray? = null,
        val index: Int = 0,
        val totalCount: Int = 0,
        val lastUpdateAtMs: Long = 0L,
        val lastEvent: String = "idle"
    ) {
        val isPlaying: Boolean get() = playState == PLAY_STATE_PLAYING
        val hasArt: Boolean get() = artPixels?.isNotEmpty() == true
    }

    private data class MediaChangeEvent(
        val mediaType: Int,
        val name: String,
        val info: String,
        val artWidth: Int,
        val artHeight: Int,
        val artPixels: ByteArray?,
        val index: Int,
        val totalCount: Int,
        val popup: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)
    private val _source = MutableStateFlow(SOURCE_NONE)
    val source: StateFlow<Int> = _source.asStateFlow()
    private val _snapshot = MutableStateFlow(MediaSourceSnapshot())
    val snapshot: StateFlow<MediaSourceSnapshot> = _snapshot.asStateFlow()
    private val _metadata = MutableStateFlow(MediaMetadataSnapshot())
    /** Metadata/estado de reproducción empujados por el OEM (IMediaInfoCallback). */
    val metadata: StateFlow<MediaMetadataSnapshot> = _metadata.asStateFlow()

    /** La fuente de audio activa del head unit es la radio FM. */
    val isRadioActive: Boolean
        get() = isRadioSource(_source.value)

    // Delegan en MediaSourceCatalog: los call sites existentes (MusicManager,
    // CanBusDiagnosticLogger) siguen igual, y la lógica se prueba sin cargar este objeto.
    fun isRadioSource(source: Int): Boolean = MediaSourceCatalog.isRadioSource(source)

    fun isBluetoothMusicSource(source: Int): Boolean = MediaSourceCatalog.isBluetoothMusicSource(source)

    fun isNoMediaSource(source: Int): Boolean = MediaSourceCatalog.isNoMediaSource(source)

    @Volatile
    private var bound = false
    @Volatile
    private var binder: IBinder? = null
    private var appContext: Context? = null
    private var pollJob: Job? = null

    // Stub binder que el servicio OEM invoca para empujar metadata/estado de la fuente activa.
    // Wire format verificado contra IMediaInfoCallback.Stub (MUSICA export): onMediaChange=1,
    // onPlayStateChange=2, onMediaZoneChanged=3, onCurrentShownMediaTypeChanged=4; cada uno
    // responde writeNoException. Corre en un hilo binder: solo copia datos a los StateFlow, sin
    // trabajo pesado (la carátula se entrega cruda, sin decodificar).
    private val infoCallback = object : Binder() {
        init {
            attachInterface(null, MEDIA_CALLBACK_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(MEDIA_CALLBACK_DESCRIPTOR)
                return true
            }
            if (code !in CALLBACK_FIRST_TRANSACTION..CALLBACK_LAST_TRANSACTION) {
                return super.onTransact(code, data, reply, flags)
            }
            return runCatching {
                data.enforceInterface(MEDIA_CALLBACK_DESCRIPTOR)
                when (code) {
                    CALLBACK_ON_MEDIA_CHANGE -> {
                        val mediaType = data.readInt()
                        val name = data.readString().orEmpty()
                        val info = data.readString().orEmpty()
                        val artWidth = data.readInt()
                        val artHeight = data.readInt()
                        val artPixels = data.createByteArray()
                        val index = data.readInt()
                        val totalCount = data.readInt()
                        val popup = data.readInt() != 0
                        onMediaChange(
                            MediaChangeEvent(
                                mediaType = mediaType,
                                name = name,
                                info = info,
                                artWidth = artWidth,
                                artHeight = artHeight,
                                artPixels = artPixels,
                                index = index,
                                totalCount = totalCount,
                                popup = popup
                            )
                        )
                    }
                    CALLBACK_ON_PLAY_STATE_CHANGE -> {
                        val mediaType = data.readInt()
                        val playState = data.readInt()
                        val position = data.readInt()
                        val duration = data.readInt()
                        onPlayStateChange(mediaType, playState, position, duration)
                    }
                    CALLBACK_ON_MEDIA_ZONE_CHANGED -> {
                        val mediaType = data.readInt()
                        val zone = data.readInt()
                        CanBusDiagnosticLogger.log("IMEDIA_CB_ZONE type=$mediaType zone=$zone")
                    }
                    CALLBACK_ON_SHOWN_TYPE_CHANGED -> {
                        val mediaType = data.readInt()
                        CanBusDiagnosticLogger.log("IMEDIA_CB_SHOWN type=$mediaType")
                    }
                }
                reply?.writeNoException()
                true
            }.getOrElse { error ->
                CanBusDiagnosticLogger.log("IMEDIA_CB_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
                reply?.writeNoException()
                true
            }
        }
    }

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
            // Registrar el callback fuera del hilo main (onServiceConnected corre en main y el
            // transact es IPC síncrono). Cada conexión es un servicio nuevo, así que registrar
            // fresco en cada onServiceConnected es correcto y no duplica.
            scope.launch { registerInfoCallback(service) }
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

    fun sourceName(source: Int): String = MediaSourceCatalog.sourceName(source)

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

    fun playStateName(state: Int): String = when (state) {
        PLAY_STATE_STOPPED -> "STOPPED"
        PLAY_STATE_PAUSED -> "PAUSED"
        PLAY_STATE_PLAYING -> "PLAYING"
        else -> "UNKNOWN"
    }

    private fun onMediaChange(event: MediaChangeEvent) {
        _metadata.update {
            it.copy(
                mediaType = event.mediaType,
                name = event.name,
                info = event.info,
                artWidth = event.artWidth,
                artHeight = event.artHeight,
                artPixels = event.artPixels,
                index = event.index,
                totalCount = event.totalCount,
                lastUpdateAtMs = android.os.SystemClock.elapsedRealtime(),
                lastEvent = "media_change"
            )
        }
        if (CanBusDiagnosticLogger.state.value.active) {
            CanBusDiagnosticLogger.log(
                "IMEDIA_CB_MEDIA type=${event.mediaType} name=${event.name.ifBlank { "--" }} " +
                    "info=${event.info.ifBlank { "--" }} art=${event.artPixels?.size ?: 0}B " +
                    "${event.artWidth}x${event.artHeight} idx=${event.index}/${event.totalCount} " +
                    "popup=${event.popup}"
            )
        }
    }

    private fun onPlayStateChange(mediaType: Int, playState: Int, position: Int, duration: Int) {
        _metadata.update {
            it.copy(
                mediaType = mediaType,
                playState = playState,
                positionMs = position,
                durationMs = duration,
                lastUpdateAtMs = android.os.SystemClock.elapsedRealtime(),
                lastEvent = "play_state"
            )
        }
        if (CanBusDiagnosticLogger.state.value.active) {
            CanBusDiagnosticLogger.log(
                "IMEDIA_CB_STATE type=$mediaType state=${playStateName(playState)} pos=$position dur=$duration"
            )
        }
    }

    private fun registerInfoCallback(currentBinder: IBinder) {
        val registered = transactRegister(currentBinder, TRANSACTION_REGISTER_MEDIA_INFO_CALLBACK) { data ->
            data.writeStrongBinder(infoCallback)
        }
        CanBusDiagnosticLogger.log("IMEDIA_INFO_CALLBACK_REGISTER accepted=$registered")
        if (registered) {
            // Pide al servicio que empuje YA la metadata/estado actuales, sin esperar a un cambio.
            val primed = transactRegister(currentBinder, TRANSACTION_REQUEST_MEDIA_INFO_AND_STATE) {}
            CanBusDiagnosticLogger.log("IMEDIA_REQUEST_INFO_STATE accepted=$primed")
        }
    }

    private fun transactRegister(binder: IBinder, code: Int, writeArgs: (Parcel) -> Unit): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(MEDIA_DESCRIPTOR)
            writeArgs(data)
            if (!binder.transact(code, data, reply, 0)) return false
            reply.readException()
            true
        } catch (error: Exception) {
            CanBusDiagnosticLogger.log("IMEDIA_REGISTER_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private const val SERVICE_PACKAGE = "com.jancar.services"
    private const val SERVICE_CLASS = "com.jancar.services.media.MediaService"
    private const val SERVICE_ACTION = "com.jancar.services.action.media"
    private const val MEDIA_DESCRIPTOR = "com.jancar.services.media.IMedia"
    private const val MEDIA_CALLBACK_DESCRIPTOR = "com.jancar.services.media.IMediaInfoCallback"

    private const val TRANSACTION_GET_ACTIVE_MEDIA = 7

    // Registro del callback de metadata. Verificado en IMedia.Stub (MUSICA export):
    // registerMediaInfoCallback=5, requestMediaInfoAndStateEvent=22 (unRegister=6, no usado).
    private const val TRANSACTION_REGISTER_MEDIA_INFO_CALLBACK = 5
    private const val TRANSACTION_REQUEST_MEDIA_INFO_AND_STATE = 22

    // Códigos de IMediaInfoCallback.Stub (los implementamos nosotros).
    private const val CALLBACK_ON_MEDIA_CHANGE = 1
    private const val CALLBACK_ON_PLAY_STATE_CHANGE = 2
    private const val CALLBACK_ON_MEDIA_ZONE_CHANGED = 3
    private const val CALLBACK_ON_SHOWN_TYPE_CHANGED = 4
    private const val CALLBACK_FIRST_TRANSACTION = 1
    private const val CALLBACK_LAST_TRANSACTION = 4

    // IVIMedia.MediaState (playState) e IVIMedia.Source viven ahora en MediaSourceCatalog,
    // importados por miembro arriba. Fuente única de verdad, y testables sin Binder.

    private const val POLL_INTERVAL_MS = 1_000L
}

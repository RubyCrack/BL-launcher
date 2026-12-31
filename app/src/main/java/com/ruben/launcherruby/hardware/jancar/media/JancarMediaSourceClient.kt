package com.ruben.launcherruby.hardware.jancar.media

import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.jancar.connection.transactParcel
// Las constantes viven en MediaSourceCatalog (puro, testable en JVM). Se importan por
// miembro para que el cuerpo de este objeto las siga usando sin cualificar.
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.PLAY_STATE_PAUSED
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.PLAY_STATE_PLAYING
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.PLAY_STATE_STOPPED
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.PLAY_STATE_UNKNOWN
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_AUX
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_BT_MUSIC
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_MUSIC
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_NONE
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_RADIO
import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
        val lastEvent: String = "idle",
        val powerRevision: Long? = null
    ) {
        internal fun isCurrentRadio(nowMs: Long, revision: Long): Boolean =
            MediaSourceCatalog.isRadioSource(source) && isCurrent(nowMs, revision)

        internal fun isCurrent(nowMs: Long, revision: Long): Boolean =
            powerRevision == revision &&
                lastSampleAtMs > 0L && nowMs - lastSampleAtMs in 0L..5_000L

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
        val positionUpdatedAtMs: Long = 0L,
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

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is MediaMetadataSnapshot) return false
            return mediaType == other.mediaType &&
                name == other.name &&
                info == other.info &&
                playState == other.playState &&
                positionMs == other.positionMs &&
                positionUpdatedAtMs == other.positionUpdatedAtMs &&
                durationMs == other.durationMs &&
                artWidth == other.artWidth &&
                artHeight == other.artHeight &&
                artPixels.contentEquals(other.artPixels) &&
                index == other.index &&
                totalCount == other.totalCount &&
                lastUpdateAtMs == other.lastUpdateAtMs &&
                lastEvent == other.lastEvent
        }

        override fun hashCode(): Int {
            var result = mediaType
            result = 31 * result + name.hashCode()
            result = 31 * result + info.hashCode()
            result = 31 * result + playState
            result = 31 * result + positionMs
            result = 31 * result + positionUpdatedAtMs.hashCode()
            result = 31 * result + durationMs
            result = 31 * result + artWidth
            result = 31 * result + artHeight
            result = 31 * result + (artPixels?.contentHashCode() ?: 0)
            result = 31 * result + index
            result = 31 * result + totalCount
            result = 31 * result + lastUpdateAtMs.hashCode()
            result = 31 * result + lastEvent.hashCode()
            return result
        }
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

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.oemMediaIpc)
    private val _source = MutableStateFlow(SOURCE_NONE)
    val source: StateFlow<Int> = _source.asStateFlow()
    private val _snapshot = MutableStateFlow(MediaSourceSnapshot())
    val snapshot: StateFlow<MediaSourceSnapshot> = _snapshot.asStateFlow()
    private val metadataLock = Any()
    private var callbackGeneration = 0L
    private var sourceReadGeneration = 0L
    private var registeredCallback: Pair<IBinder, IBinder>? = null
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

    // Stub binder que el servicio OEM invoca para empujar metadata/estado de la fuente activa.
    // Wire format verificado contra IMediaInfoCallback.Stub (MUSICA export): onMediaChange=1,
    // onPlayStateChange=2, onMediaZoneChanged=3, onCurrentShownMediaTypeChanged=4; cada uno
    // responde writeNoException. Corre en un hilo binder: solo copia datos a los StateFlow, sin
    // trabajo pesado (la carátula se entrega cruda, sin decodificar).
    private fun createInfoCallback(owner: IBinder, generation: Long, ownerGeneration: Long): IBinder = object : Binder() {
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
            if (!JancarMcuEventMonitor.state.value.powerAwake ||
                connectionController.generationFor(owner) != ownerGeneration) {
                reply?.writeNoException()
                return true
            }
            var diagLog: String? = null
            runCatching {
                data.enforceInterface(MEDIA_CALLBACK_DESCRIPTOR)
                when (code) {
                    CALLBACK_ON_MEDIA_CHANGE -> {
                        val mediaType = data.readInt()
                        val name = data.readString().orEmpty()
                        val info = data.readString().orEmpty()
                        val rawArtWidth = data.readInt()
                        val rawArtHeight = data.readInt()
                        val rawArtPixels = data.createByteArray()
                        val artAccepted = rawArtWidth > 0 && rawArtHeight > 0 &&
                            rawArtPixels != null && rawArtPixels.size in 1..MAX_ART_BYTES
                        val event = MediaChangeEvent(
                            mediaType = mediaType,
                            name = name,
                            info = info,
                            artWidth = if (artAccepted) rawArtWidth else 0,
                            artHeight = if (artAccepted) rawArtHeight else 0,
                            artPixels = if (artAccepted) rawArtPixels else null,
                            index = data.readInt(),
                            totalCount = data.readInt(),
                            popup = data.readInt() != 0
                        )
                        val applied = connectionController.withCurrentBinder(owner, ownerGeneration) {
                            synchronized(metadataLock) { callbackGeneration == generation && onMediaChange(event) }
                        } == true
                        if (applied && CanBusDiagnosticLogger.state.value.active) {
                            diagLog = "IMEDIA_CB_MEDIA type=${event.mediaType} name=${event.name.ifBlank { "--" }} " +
                                "info=${event.info.ifBlank { "--" }} art=${event.artPixels?.size ?: 0}B " +
                                "${event.artWidth}x${event.artHeight} idx=${event.index}/${event.totalCount} " +
                                "popup=${event.popup}"
                        }
                    }
                    CALLBACK_ON_PLAY_STATE_CHANGE -> {
                        val mediaType = data.readInt()
                        val playState = data.readInt()
                        val position = data.readInt()
                        val duration = data.readInt()
                        val applied = connectionController.withCurrentBinder(owner, ownerGeneration) {
                            synchronized(metadataLock) { callbackGeneration == generation && onPlayStateChange(mediaType, playState, position, duration) }
                        } == true
                        if (applied && CanBusDiagnosticLogger.state.value.active) {
                            diagLog = "IMEDIA_CB_STATE type=$mediaType state=${playStateName(playState)} pos=$position dur=$duration"
                        }
                    }
                    CALLBACK_ON_MEDIA_ZONE_CHANGED -> {
                        val mediaType = data.readInt()
                        val zone = data.readInt()
                        val current = synchronized(metadataLock) { callbackGeneration == generation }
                        if (current) diagLog = "IMEDIA_CB_ZONE type=$mediaType zone=$zone"
                    }
                    CALLBACK_ON_SHOWN_TYPE_CHANGED -> {
                        val mediaType = data.readInt()
                        val current = synchronized(metadataLock) { callbackGeneration == generation }
                        if (current) diagLog = "IMEDIA_CB_SHOWN type=$mediaType"
                    }
                }
            }.onFailure { error ->
                diagLog = "IMEDIA_CB_ERROR code=$code ${error.javaClass.simpleName}:${error.message}"
            }
            diagLog?.let(CanBusDiagnosticLogger::log)
            reply?.writeNoException()
            return true
        }
    }

    private val connectionController: JancarMediaConnectionController = JancarMediaConnectionController(
        scope = scope,
        onBinderReady = ::registerInfoCallback,
        onBinderLost = { event ->
            val old = synchronized(metadataLock) {
                callbackGeneration++
                registeredCallback.also {
                    registeredCallback = null
                    clearMedia(event)
                }
            }
            if (old != null && event != "binder_died" && event != "dead_object" && old.first.isBinderAlive) {
                scope.launch {
                    transactRegister(old.first, TRANSACTION_UNREGISTER_MEDIA_INFO_CALLBACK) {
                        it.writeStrongBinder(old.second)
                    }
                }
            }
        },
        onPoll = ::readSource,
        onDiagnostic = CanBusDiagnosticLogger::log,
        onPowerSuspended = { synchronized(metadataLock) { clearMedia("power_suspended") } }
    )

    private fun clearMedia(event: String) {
        _metadata.value = MediaMetadataSnapshot()
        publishSource(SOURCE_NONE, event)
    }

    internal val isStartupReady: Boolean get() = connectionController.isStartupReady()

    fun start(context: Context) = connectionController.start(context)

    internal fun setPowerAwake(context: Context, awake: Boolean) = connectionController.setPowerAwake(context, awake)

    internal fun retryIfExhausted() = connectionController.retryIfExhausted()

    fun captureSnapshot() {
        scope.launch {
            connectionController.activeBinder()?.let(::readSource)
        }
    }

    fun sourceName(source: Int): String = MediaSourceCatalog.sourceName(source)

    private fun readSource(currentBinder: IBinder) {
        val power = JancarMcuEventMonitor.state.value
        if (!power.powerAwake) return
        val generation = connectionController.generationFor(currentBinder) ?: return
        val readGeneration = synchronized(metadataLock) { ++sourceReadGeneration }
        val next = currentBinder.transactParcel(
            descriptor = MEDIA_DESCRIPTOR,
            code = TRANSACTION_GET_ACTIVE_MEDIA,
            onDeadObject = { connectionController.onDeadBinder(currentBinder, generation) },
            onError = { error -> CanBusDiagnosticLogger.log("IMEDIA_READ_ERROR ${error.javaClass.simpleName}:${error.message}") },
            read = { it.readInt() }
        ) ?: return
        val previous = connectionController.withCurrentBinder(currentBinder, generation) { synchronized(metadataLock) {
            val currentPower = JancarMcuEventMonitor.state.value
            if (!currentPower.powerAwake || currentPower.powerRevision != power.powerRevision ||
                sourceReadGeneration != readGeneration) return@synchronized null
            _source.value.also { publishSource(next, "poll", power.powerRevision) }
        } } ?: return
        if (previous != next) {
            transactRegister(currentBinder, TRANSACTION_REQUEST_MEDIA_INFO_AND_STATE, generation) {}
        }
        if (previous != next && CanBusDiagnosticLogger.state.value.active) {
            CanBusDiagnosticLogger.log("IMEDIA_ACTIVE_SOURCE source=$next name=${sourceName(next)}")
        }
    }

    private fun publishSource(next: Int, event: String, powerRevision: Long? = null) = synchronized(metadataLock) {
        if (_source.value != next && (_source.value != SOURCE_NONE || _metadata.value.mediaType != next)) {
            _metadata.value = MediaMetadataSnapshot()
        }
        // Publicar _snapshot antes que _source. El flow reactivo es _source (tiene un
        // collector en MusicManager); escribir el snapshot primero evita que un consumidor
        // que reaccione a _source lea un _snapshot todavía obsoleto (lectura desgarrada).
        _snapshot.value = MediaSourceSnapshot(
            source = next,
            lastSampleAtMs = android.os.SystemClock.elapsedRealtime(),
            lastEvent = event,
            powerRevision = powerRevision
        )
        _source.value = next
    }

    fun playStateName(state: Int): String = when (state) {
        PLAY_STATE_STOPPED -> "STOPPED"
        PLAY_STATE_PAUSED -> "PAUSED"
        PLAY_STATE_PLAYING -> "PLAYING"
        else -> "UNKNOWN"
    }

    private fun onMediaChange(event: MediaChangeEvent): Boolean {
        if (_source.value != SOURCE_NONE && event.mediaType != _source.value) return false
        _metadata.update { previous ->
            val base = previous.takeIf { it.mediaType == event.mediaType } ?: MediaMetadataSnapshot()
            val trackChanged = base.name != event.name || base.info != event.info || base.index != event.index
            base.copy(
                positionMs = if (trackChanged) 0 else base.positionMs,
                durationMs = if (trackChanged) 0 else base.durationMs,
                positionUpdatedAtMs = if (trackChanged) 0L else base.positionUpdatedAtMs,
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
        return true
    }

    private fun onPlayStateChange(mediaType: Int, playState: Int, position: Int, duration: Int): Boolean {
        if (_source.value != SOURCE_NONE && mediaType != _source.value) return false
        _metadata.update { previous ->
            val base = previous.takeIf { it.mediaType == mediaType } ?: MediaMetadataSnapshot()
            base.copy(
                mediaType = mediaType,
                playState = playState,
                positionMs = position.coerceAtLeast(0),
                positionUpdatedAtMs = android.os.SystemClock.elapsedRealtime(),
                durationMs = duration.coerceAtLeast(0),
                lastUpdateAtMs = android.os.SystemClock.elapsedRealtime(),
                lastEvent = "play_state"
            )
        }
        return true
    }

    private fun registerInfoCallback(currentBinder: IBinder): Boolean {
        val ownerGeneration = connectionController.generationFor(currentBinder) ?: return false
        val (generation, previous) = synchronized(metadataLock) {
            ++callbackGeneration to registeredCallback.also { registeredCallback = null }
        }
        val callback = createInfoCallback(currentBinder, generation, ownerGeneration)
        previous?.let { (binder, oldCallback) ->
            transactRegister(binder, TRANSACTION_UNREGISTER_MEDIA_INFO_CALLBACK) { it.writeStrongBinder(oldCallback) }
        }
        val registered = transactRegister(currentBinder, TRANSACTION_REGISTER_MEDIA_INFO_CALLBACK, ownerGeneration) { data ->
            data.writeStrongBinder(callback)
        }
        CanBusDiagnosticLogger.log("IMEDIA_INFO_CALLBACK_REGISTER accepted=$registered")
        val accepted = registered &&
            connectionController.generationFor(currentBinder) == ownerGeneration &&
            synchronized(metadataLock) {
                if (callbackGeneration != generation) false
                else { registeredCallback = currentBinder to callback; true }
            }
        if (accepted) {
            // Pide al servicio que empuje YA la metadata/estado actuales, sin esperar a un cambio.
            val primed = transactRegister(currentBinder, TRANSACTION_REQUEST_MEDIA_INFO_AND_STATE, ownerGeneration) {}
            CanBusDiagnosticLogger.log("IMEDIA_REQUEST_INFO_STATE accepted=$primed")
        } else {
            synchronized(metadataLock) {
                if (registeredCallback?.second === callback) registeredCallback = null
            }
            if (registered) {
                transactRegister(currentBinder, TRANSACTION_UNREGISTER_MEDIA_INFO_CALLBACK) { it.writeStrongBinder(callback) }
            }
        }
        return accepted
    }

    private fun transactRegister(
        binder: IBinder,
        code: Int,
        ownerGeneration: Long? = null,
        writeArgs: (Parcel) -> Unit
    ): Boolean {
        if (ownerGeneration != null && connectionController.generationFor(binder) != ownerGeneration) return false
        return binder.transactParcel(
            descriptor = MEDIA_DESCRIPTOR,
            code = code,
            onDeadObject = { ownerGeneration?.let { connectionController.onDeadBinder(binder, it) } },
            onError = { error -> CanBusDiagnosticLogger.log("IMEDIA_REGISTER_ERROR code=$code ${error.javaClass.simpleName}:${error.message}") },
            write = writeArgs,
            read = { true }
        ) == true
    }

    private const val MEDIA_DESCRIPTOR = "com.jancar.services.media.IMedia"
    private const val MAX_ART_BYTES = 2 * 1024 * 1024
    private const val MEDIA_CALLBACK_DESCRIPTOR = "com.jancar.services.media.IMediaInfoCallback"

    private const val TRANSACTION_GET_ACTIVE_MEDIA = 7

    // Registro del callback de metadata. Verificado en IMedia.Stub (MUSICA export):
    // registerMediaInfoCallback=5, unRegister=6, requestMediaInfoAndStateEvent=22.
    private const val TRANSACTION_REGISTER_MEDIA_INFO_CALLBACK = 5
    private const val TRANSACTION_UNREGISTER_MEDIA_INFO_CALLBACK = 6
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

}

package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.artwork.AlbumArtProcessor
import com.ruben.launcherruby.features.music.policy.ActionThrottleGate
import com.ruben.launcherruby.features.music.policy.AutoResumePolicy
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.NotificationAccessPolicy
import com.ruben.launcherruby.features.music.policy.OptimisticPlayPausePolicy
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.session.AutoResumeLaunchRequests
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.features.music.session.MusicSessionStateResolver
import com.ruben.launcherruby.features.music.session.NativeRadioAutoReturnGate
import com.ruben.launcherruby.features.music.session.NativeRadioContinuityProcess
import com.ruben.launcherruby.features.music.session.SessionSelector
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong

/**
 * MusicManager v4.3 — Thread-Safety Edition
 *
 * FIXES v4.3:
 *
 * FIX-SESSION-THREAD: OnActiveSessionsChangedListener se disparaba en cualquier
 *   hilo del pool de Binder — AOSP no garantiza Main thread, y las ROMs chinas
 *   AC8257 no lo hacen en absoluto. conectarSesion() escribe controladorActivo,
 *   perfilCache, ultimoEstadoRadioValido y múltiples caches sin lock de hilo;
 *   publicarEstado() los lee desde DispatcherProvider.default. El listener ahora
 *   despacha mediante scope.launch(DispatcherProvider.main), garantizando que
 *   todas las escrituras de sesión ocurran en Main thread.
 *
 * FIX-PKG-IO: getApplicationInfo() en publicarEstadoSinControlador() puede
 *   bloquear el PackageManager 50-200ms en eMMC lento del AC8257. Se mueve a
 *   DispatcherProvider.io; la publicación del estado resultante ocurre en Main.
 *   Mismo patrón que precargarNombreApp() ya usaba.
 *
 *
 * REVERT-WEAKREF: ultimaCaratulaRaw revertido de WeakReference<Bitmap> a referencia
 * fuerte Bitmap?. El bitmap de MediaMetadata permanece vivo mientras la sesión esté
 * activa — Android no lo recicla bajo nosotros. La WeakReference introducida en v4.1
 * permitía al GC limpiar la referencia de identidad (src === raw) justo cuando se
 * necesitaba como ancla de comparación, especialmente en álbumes donde varias canciones
 * comparten la misma carátula: el título cambia (caché primaria por título no matchea),
 * el fallback por identidad tiene la referencia recolectada, y se reprocesa el bitmap
 * innecesariamente. La referencia fuerte no introduce riesgo de leak porque el bitmap
 * pertenece a Android y se invalida con la sesión, no con nuestro código.
 *
 * FIXES v4.1:
 *
 * FIX-SCOPE: debounceRequestUpdate() creaba un CoroutineScope huérfano nuevo
 * en cada llamada a onMetadataChanged(). En streams de radio con alta frecuencia
 * de metadatos (Rock FM emite cada ~2s), esto acumulaba 10-20 scopes simultáneos
 * en el heap, cada uno con su propio Job y dispatcher thread. Ahora se lanza
 * dentro de `scope`, el scope de instancia ya existente con SupervisorJob.
 *
 * FIX-BITMAP: scaleBitmapIfNeeded() producía hasta 3 bitmaps vivos antes del GC
 * (scaled ARGB_8888 + copia intermedia + copia RGB_565). Reemplazado por un
 * Canvas.drawBitmap() directo sobre un Bitmap.createBitmap(RGB_565) que produce
 * solo 1 bitmap temporal. En 1GB RAM con el GC agresivo del AC8257, eliminar 2
 * bitmaps intermedios de 256×256 (~128KB cada uno) reduce la presión notablemente.
 *
 * FIX-PAINT: El Paint de escalado se precalcula una vez en companion en lugar de
 * crearse por cada carátula recibida.
 */
class MusicManager(
    context: Context,
    // FIX-C2: ProfilePrefsManager recibido por constructor en lugar de crear una
    // instancia propia. Antes: MusicManager, HomeActivity, HomeMusicAppSelectorController
    // y HomeAppFallbackController creían instancias separadas con locks y currentProfile
    // independientes — podían ver perfiles diferentes tras un cambio rápido.
    // Ahora la instancia única vive en HomeViewModel/HomeActivity y se comparte.
    private val profilePrefs: ProfilePrefsManager
) {

    // FIX-CTX-LEAK: NUNCA retener el Context entrante tal cual. MainActivity construía
    // MusicManager(this, …) pasando la Activity. iniciar() registra un listener en el
    // MediaSessionManager (servicio de proceso): ese listener captura MusicManager → context.
    // Si el context era la Activity, el servicio de proceso pinneaba la Activity (window,
    // ViewBinding, jerarquía de vistas, bitmaps) mientras estuviese parada o si liberar()
    // no llegaba a ejecutarse en onDestroy (excepción previa en una ROM AC8257).
    // applicationContext vive lo que vive el proceso y no puede leakear una Activity.
    // Todos los usos (getSystemService, sendBroadcast, contentResolver, packageManager,
    // JancarAppCatalog.launch con FLAG_ACTIVITY_NEW_TASK) son válidos con app context.
    private val context: Context = context.applicationContext

    data class AppProfile(
        val esRadio: Boolean = false,
        val nombreMostrable: String? = null,
        val ignorarDuracion: Boolean = false,
        val estadosReproduciendo: Set<Int> = setOf(PlaybackState.STATE_PLAYING),
        val usaSkipParaEmisora: Boolean = false,
        val esRadioNativa: Boolean = false
    )

    data class MusicState(
        val titulo: String = "",
        val artista: String = "",
        val album: String = "",
        val reproduciendo: Boolean = false,
        val paqueteApp: String = "",
        val appName: String = "",
        val duracion: Long = 0L,
        val posicion: Long = 0L,
        val playbackSpeed: Float = 0f,
        val positionUpdatedAtMs: Long = 0L,
        val esCaratulaParaPalette: Boolean = true,
        val esRadioNativaSinCaratula: Boolean = false,
        val frecuenciaRadio: String = "",
        val radioSeeking: Boolean = false,
        val playbackStatus: PlaybackStatus = PlaybackStatus.IDLE,
        val metadataOrigin: MetadataOrigin = MetadataOrigin.NONE,
        // Shuffle/Repeat (vía MediaSession; Spotify los soporta). soporta* = la sesión los expone.
        val shuffleOn: Boolean = false,
        val repeatMode: Int = android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_NONE,
        val soportaShuffle: Boolean = false,
        val soportaRepeat: Boolean = false,
        val soportaSeek: Boolean = false
    )

    companion object {
        private const val APP_PACKAGE = "com.ruben.launcherruby"
        // Margen sobre la ventana optimista para que la política ya haya vencido al re-resolver.
        private const val ROLLBACK_SLACK_MS = 50L
        private const val NOTIFICATION_RECEIVER_CLASS = "com.ruben.launcherruby.core.notifications.NotificationReceiver"
        // Deuda técnica V4: sesión 0 captura audio global en Android 9/10,
        // pero Android 11+ lo restringe. Mantener fallback futuro por sesión real.

        private val NOTIFICATION_LISTENER_COMPONENT = ComponentName(
            APP_PACKAGE,
            NOTIFICATION_RECEIVER_CLASS
        )

        // FIX-BITMAP: escalado/caché de carátula extraído a AlbumArtProcessor.

        private const val NOMBRE_FUENTE_RADIO = "Radio"

        // Cambio de emisora de la radio FM nativa OEM. Verificado en las APKs decompiladas
        // (com.jancar.radio.FmService.onStartCommand): el servicio es exported y solo reconoce
        // estas dos actions vía startService → seekStationAsync(freqActual, forward). NO escucha
        // el broadcast android.intent.action.FM_SEEK. La sesión MediaSession proxy tampoco enruta
        // skipToNext a la radio de forma fiable, por eso vamos directos al servicio.
        private const val PKG_RADIO_JANCAR = "com.jancar.radio"
        private const val FQN_FM_SERVICE_JANCAR = "com.jancar.radio.FmService"
        private const val ACTION_FM_SEEK_NEXT = "fmradio.seek.next"
        private const val ACTION_FM_SEEK_PREVIOUS = "fmradio.seek.previous"
        private const val AUTO_RESUME_LAUNCH_WINDOW_MS = 30_000L
        private const val MUSIC_DIAGNOSTIC_HEARTBEAT_MS = 60_000L
        private const val BLUETOOTH_METADATA_TTL_MS = 5_000L
        private const val MEDIA_ACTION_MIN_INTERVAL_MS = 600L

        private val RADIO_STATES = setOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING
        )

        private val GENERIC_RADIO_PROFILE = AppProfile(
            esRadio              = true,
            nombreMostrable      = null,
            ignorarDuracion      = true,
            estadosReproduciendo = RADIO_STATES,
            usaSkipParaEmisora   = true
        )

        // Radio FM nativa surfaceada por un proxy OEM (com.jancar.services / bluetooth / music).
        // El cambio de emisora se hace por skipToNext()/skipToPrevious() sobre la sesión proxy:
        // JancarMediaSession ("SecondaryJanCarMediaSession") enruta onSkipToNext → RadioService.next(),
        // que es lo que realmente sintoniza. (Verificado en las APKs NUEVOS: FmService NO escucha
        // android.intent.action.FM_SEEK, solo fmradio.seek.next/previous → por eso NO usamos FM_SEEK.)
        private val PROXY_RADIO_PROFILE = AppProfile(
            esRadio              = true,
            nombreMostrable      = NOMBRE_FUENTE_RADIO,
            ignorarDuracion      = true,
            estadosReproduciendo = RADIO_STATES,
            usaSkipParaEmisora   = true,
            esRadioNativa        = true
        )

        private fun radioApp(nombre: String, usaSkip: Boolean = true, nativa: Boolean = false) = AppProfile(
            esRadio              = true,
            nombreMostrable      = nombre,
            ignorarDuracion      = true,
            estadosReproduciendo = RADIO_STATES,
            usaSkipParaEmisora   = usaSkip,
            esRadioNativa        = nativa
        )

        // Perfiles estáticos: una sola instanciación para todas las recreaciones.
        private val PERFILES_FALLBACK: Map<String, AppProfile> = mapOf(
            "com.android.car.radio" to radioApp("Radio FM", usaSkip = false, nativa = true),
            "fm.rockfm.radio"       to radioApp("Rock FM"),
            "com.ivoox.app.android" to radioApp("iVoox"),
            "es.cope.android"       to radioApp("COPE"),
            "com.onda.android"      to radioApp("Onda Cero"),
            "es.cadenaser.android"  to radioApp("Cadena SER"),
            "com.mytuner.radio"     to radioApp("myTuner Radio"),
            "com.radio.fmradio"     to radioApp("FM Radio", usaSkip = false, nativa = true),
            "com.jancar.radio"      to radioApp("Radio", usaSkip = false, nativa = true),
            "com.xyauto.radio"      to radioApp("Radio", usaSkip = false, nativa = true),
        )

    }

    // ── Perfiles explícitos ───────────────────────────────────────────────

    private fun perfilPara(packageName: String): AppProfile? = PERFILES_FALLBACK[packageName]

    // ── Detección heurística de radio genérica ────────────────────────────
    // Extraída de este God-manager a RadioMetadataDetector (regex de frecuencia +
    // heurística esRadioGenerica + su caché). Pura, sin Context ni sesión.
    private val radioDetector = RadioMetadataDetector()

    // Resolución del estado/carátula extraída a un núcleo puro (comparte radioDetector).
    private val stateBuilder = MusicStateBuilder(radioDetector)
    private val sessionStateResolver = MusicSessionStateResolver(BLUETOOTH_METADATA_TTL_MS)

    private var perfilCache: AppProfile? = null

    private fun perfilEfectivo(
        packageName: String,
        meta: MediaMetadata?,
        playbackState: PlaybackState?
    ): AppProfile? {
        // Señal determinista: si el head unit reporta la radio nativa como fuente activa y la
        // sesión la publica un paquete proxy del OEM (services/bluetooth/music), es radio aunque
        // su metadata no parezca frecuencia. Evita mostrarla como "Bluetooth"/"JANCAR IVI Services".
        if (fuenteEsRadioNativa(packageName)) {
            return PROXY_RADIO_PROFILE
        }
        perfilPara(packageName)?.let { return it }
        return if (radioDetector.esRadioGenerica(meta, playbackState)) {
            GENERIC_RADIO_PROFILE
        } else null
    }

    private fun sourceInput(packageName: String?): MediaSourceResolver.Input = MediaSourceResolver.Input(
        radioSourceActive = JancarMediaSourceClient.isRadioActive,
        bluetoothSourceActive = JancarMediaSourceClient.isBluetoothMusicSource(
            JancarMediaSourceClient.source.value
        ),
        nativeRadioPackage = JancarAppCatalog.isNativeRadioPackage(packageName),
        nativeBluetoothPackage = JancarAppCatalog.isNativeBluetoothSourcePackage(packageName),
        oemProxyPackage = JancarAppCatalog.isOemProxySourcePackage(packageName)
    )

    private fun fuenteNativa(packageName: String?): MediaSourceResolver.Source =
        MediaSourceResolver.resolve(sourceInput(packageName))

    /** La fuente de audio nativa activa es la radio y la sesión la publica radio/proxy OEM. */
    private fun fuenteEsRadioNativa(packageName: String?): Boolean =
        fuenteNativa(packageName) == MediaSourceResolver.Source.NATIVE_RADIO

    /** Nombre de fuente a mostrar: nombre real de la emisora (RDS) o "Radio" para la radio nativa. */
    private fun nombreFuente(packageName: String): String =
        if (fuenteEsRadioNativa(packageName)) etiquetaRadioNativa() else obtenerNombreApp(packageName)

    /**
     * Etiqueta de la radio nativa con la señal AUTORITATIVA del head unit: el nombre RDS real de la
     * emisora que ya lee de forma pasiva [JancarRadioClient] (IRadio.getPSText, sin tomar el control
     * del tuner). Si aún no hay RDS, cae a "Radio". Sustituye a la heurística frágil de
     * RadioMetadataDetector para la radio nativa (council 2026-06-27, evidencia OEM IRadio).
     */
    private fun etiquetaRadioNativa(): String =
        JancarRadioClient.snapshot.value.stationName.trim().ifBlank { NOMBRE_FUENTE_RADIO }

    /**
     * Paquete a persistir como preferido para una sesión. Si la sesión es un proxy OEM pero la
     * fuente real es la radio nativa, normaliza al paquete de radio (no a "Bluetooth"/"services").
     * Para fuentes reales (BT music, apps de terceros) devuelve el paquete tal cual.
     */
    private fun paquetePersistibleParaSesion(ctrlPackage: String): String? =
        if (fuenteEsRadioNativa(ctrlPackage)) {
            paquetePreferido?.takeIf { JancarAppCatalog.isNativeRadioPackage(it) }
                ?: JancarAppCatalog.preferredNativeRadioPackage(context)
        } else {
            ctrlPackage
        }

    /**
     * Paquete que debe ver la UI. La radio FM puede llegar por MediaSession de
     * com.jancar.services/bluetooth/music, pero visualmente debe comportarse como la app Radio.
     */
    private fun paqueteVisualParaSesion(ctrlPackage: String): String =
        paquetePersistibleParaSesion(ctrlPackage) ?: ctrlPackage

    private fun perfilActual(): AppProfile? =
        perfilCache ?: controladorActivo?.let { ctrl ->
            perfilEfectivo(ctrl.packageName, ctrl.metadata, ctrl.playbackState)
                .also { perfilCache = it }
        }

    // ─────────────────────────────────────────────────────────────────────

    // FIX-CACHE: appLabelCache con límite LRU de 20 entradas.
    // HashMap sin cota nunca libera memoria — en una head unit con muchas apps
    // instaladas acumularía strings indefinidamente. 20 cubre todas las apps
    // de música reales con margen.
    private val appLabelCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 20
    }

    private val _state = MutableStateFlow(MusicState())
    // OPTIMISTIC-PLAYPAUSE: expectativa del toque + último estado real de la sesión.
    // Ambos se tocan solo bajo publicationLock (o Main en togglePlayPause).
    private val optimisticPlayPause = OptimisticPlayPausePolicy()
    private var reproduciendoReal = false
    val state: StateFlow<MusicState> = _state.asStateFlow()

    private val _caratula = MutableStateFlow<Bitmap?>(null)
    val caratulaFlow: StateFlow<Bitmap?> = _caratula.asStateFlow()

    private var scope = CoroutineScope(SupervisorJob() + DispatcherProvider.default)

    private val updateSignal = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    // FIX-SCOPE: metaDebounceJob ahora se lanza dentro de `scope` en lugar de
    // crear un CoroutineScope huérfano por cada callback de metadatos.
    private var metaDebounceJob: Job? = null
    private var debounceJob: Job?     = null

    private var mediaSessionManager: MediaSessionManager? = null
    private var controladorActivo: MediaController? = null
    private var sessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var escuchaActiva = false
    // FIX-C2: profilePrefs ahora es parámetro del constructor (ver firma de clase).
    private val publicationLock = Any()
    private val lifecycleGeneration = AtomicLong(0L)
    // Continuidad de radio y caché de regex viven ahora en stateBuilder.

    // AUDIT Codex música #1: registrar mediaCallback con un Handler de Main.
    // Sin Handler, MediaController.Callback puede llegar por Binder/otro hilo en
    // ROMs chinas AC8257, y onMetadataChanged/onPlaybackStateChanged escriben
    // perfilCache (documentado Main-thread). Mismo criterio que FIX-SESSION-THREAD.
    private val mainHandler = Handler(Looper.getMainLooper())

    // FIX-BITMAP: escalado/caché de carátula extraído de este God-manager.
    private val albumArt = AlbumArtProcessor()

    private var paquetePreferidoCached: String? =
        profilePrefs.getNullableString(Prefs.Key.MUSICA_PKG_PREF)
    private val autoResumeLaunchRequests = AutoResumeLaunchRequests(AUTO_RESUME_LAUNCH_WINDOW_MS)
    private val nativeRadioAutoReturnGate = NativeRadioAutoReturnGate(AUTO_RESUME_LAUNCH_WINDOW_MS)
    private val autoResumeLogGate = ChangedOrHeartbeatGate(MUSIC_DIAGNOSTIC_HEARTBEAT_MS)
    private val mediaActionGate = ActionThrottleGate(MEDIA_ACTION_MIN_INTERVAL_MS)
    private var lastMetadataDiagnostic: String? = null
    private var homeForeground = false
    var onAutoResumeReady: ((String) -> Unit)? = null

    var paquetePreferido: String?
        get() = paquetePreferidoCached
        set(value) {
            val normalized = value?.takeIf { it.isNotBlank() }
            paquetePreferidoCached = normalized
            if (normalized == null) {
                profilePrefs.remove(Prefs.Key.MUSICA_PKG_PREF)
            } else {
                profilePrefs.putString(Prefs.Key.MUSICA_PKG_PREF, normalized)
            }
        }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            perfilCache = null
            intentarAutoResume(controladorActivo)
            debounceRequestUpdate()
        }
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            perfilCache = null  // FIX-CACHE: perfilEfectivo() depende de playbackState vía esRadioGenerica()
            intentarAutoResume(controladorActivo)
            requestUpdate()
        }
    }

    // Shuffle/Repeat solo existen en la capa Compat (la API nativa MediaController no los expone).
    // Envolvemos el token nativo en un MediaControllerCompat para leer/escribir esos modos y
    // reaccionar a sus cambios. Si la sesión real (p. ej. Spotify) no los soporta, las acciones
    // no aparecen en playbackState.actions y los botones quedan ocultos (degradado limpio).
    private var compatController: android.support.v4.media.session.MediaControllerCompat? = null
    private val compatCallback = object : android.support.v4.media.session.MediaControllerCompat.Callback() {
        override fun onShuffleModeChanged(shuffleMode: Int) { requestUpdate() }
        override fun onRepeatModeChanged(repeatMode: Int) { requestUpdate() }
    }

    /**
     * FIX-SCOPE v4.1: Antes creaba un CoroutineScope nuevo en cada llamada
     * (cada onMetadataChanged). En radio con metadatos frecuentes acumulaba
     * 10-20 scopes huérfanos simultáneos en el heap del AC8257.
     *
     * Ahora usa `scope.launch(DispatcherProvider.main)` — el scope de instancia
     * ya existente con SupervisorJob. El Job anterior se cancela correctamente
     * con `metaDebounceJob?.cancel()` antes de lanzar el nuevo.
     */
    private fun debounceRequestUpdate() {
        metaDebounceJob?.cancel()
        metaDebounceJob = scope.launch(DispatcherProvider.main) {
            delay(500L) // Anti-spam RockFM
            requestUpdate()
        }
    }

    fun iniciar() {
        if (escuchaActiva) return
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + DispatcherProvider.default)
        val generation = lifecycleGeneration.incrementAndGet()

        mediaSessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager

        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            // FIX-SESSION-THREAD: OnActiveSessionsChangedListener puede dispararse en cualquier
            // hilo del pool de Binder — AOSP no garantiza Main thread, y las ROMs chinas AC8257
            // no lo hacen en absoluto. conectarSesion() escribe controladorActivo, perfilCache,
            // ultimoEstadoRadioValido y múltiples caches sin lock de hilo. Forzar ejecución
            // en Main thread garantiza coherencia con publicarEstado() (que lee esos campos
            // desde DispatcherProvider.default vía updateSignal.sample.collect).
            scope.launch(DispatcherProvider.main) {
                conectarSesion(controllers ?: emptyList())
            }
        }
        sessionListener = listener

        try {
            mediaSessionManager?.addOnActiveSessionsChangedListener(
                listener,
                NOTIFICATION_LISTENER_COMPONENT
            )
            val sessions = mediaSessionManager?.getActiveSessions(NOTIFICATION_LISTENER_COMPONENT) ?: emptyList()



            conectarSesion(sessions)
            escuchaActiva = true
            iniciarDebounce(generation)
            observarFuenteNativa(generation)
            observarRadioNativaLista(generation)
            observarBluetoothNativo(generation)
        } catch (e: SecurityException) {
            // Grant de notification-listener ausente o apuntando a un componente viejo
            // (se concede por pkg/clase; renombrar la clase lo invalida — regresión 3.6.8).
            // Visible en el log CAN para diagnosticar en campo sin adb.
            Log.e("MusicManager", "Sin permiso: ${e.message}")
            CanBusDiagnosticLogger.log(
                "MUSIC_LISTENER_DENIED component=$NOTIFICATION_RECEIVER_CLASS " +
                    "grantOk=${tienePermisoNotificaciones()} msg=${e.message}"
            )
        }
    }

    fun liberar() {
        lifecycleGeneration.incrementAndGet()
        metaDebounceJob?.cancel()
        metaDebounceJob = null
        debounceJob?.cancel()
        debounceJob = null
        nativeRadioAutoReturnGate.clear()
        homeForeground = false

        controladorActivo?.unregisterCallback(mediaCallback)
        compatController?.unregisterCallback(compatCallback)
        compatController = null
        sessionListener?.let { mediaSessionManager?.removeOnActiveSessionsChangedListener(it) }
        escuchaActiva = false

        // Cerrar el canal antes de cancelar el scope para evitar
        // que consumeAsFlow() lance ClosedReceiveChannelException internamente.
        // No es necesario cerrar un SharedFlow.
        scope.cancel()

        synchronized(publicationLock) {
            _state.value    = MusicState()
            _caratula.value = null
            stateBuilder.reset()
            sessionStateResolver.reset()
            optimisticPlayPause.reset()
            reproduciendoReal = false
            lastMetadataDiagnostic = null
            albumArt.reset()
            perfilCache               = null
            radioDetector.reset()
        }
    }

    fun togglePlayPause() {
        val ctrl = controladorActivo
        if (ctrl != null) {
            // OPTIMISTIC-PLAYPAUSE: el icono cambia al instante con la expectativa del toque;
            // la sesión la confirma (o se revierte sola al vencer la ventana). Ver
            // OptimisticPlayPausePolicy y spec 2026-07-05-optimistic-play-pause-design.md.
            val ahora = SystemClock.elapsedRealtime()
            optimisticPlayPause.onToggleRequested(_state.value.reproduciendo, ahora)
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) ctrl.transportControls.pause()
            else ctrl.transportControls.play()
            synchronized(publicationLock) {
                reemitirConOptimismo(ahora)
            }
            programarRollbackOptimista()
        } else {
            paquetePreferido?.let { pkg ->
                seleccionarApp(pkg)
            }
        }
    }

    /**
     * Overlay optimista sobre una emisión REAL: recuerda el último `reproduciendo` de la
     * sesión (base de confirmación/rollback) y muestra la expectativa mientras esté viva.
     */
    private fun conOptimismoPlayPause(state: MusicState): MusicState {
        reproduciendoReal = state.reproduciendo
        val mostrado = optimisticPlayPause.resolveDisplayedPlaying(
            state.reproduciendo, SystemClock.elapsedRealtime()
        )
        return if (mostrado == state.reproduciendo) state else state.copy(reproduciendo = mostrado)
    }

    /** Re-emite el estado actual con el overlay re-resuelto. Llamar bajo publicationLock. */
    private fun reemitirConOptimismo(nowMs: Long) {
        val mostrado = optimisticPlayPause.resolveDisplayedPlaying(reproduciendoReal, nowMs)
        if (_state.value.reproduciendo != mostrado) {
            _state.value = _state.value.copy(reproduciendo = mostrado)
        }
    }

    /**
     * Rollback silencioso: si la sesión nunca confirma, no llega emisión nueva y el icono
     * quedaría mintiendo. Pasada la ventana se re-resuelve (la política ya habrá vencido).
     */
    private fun programarRollbackOptimista() {
        val generation = lifecycleGeneration.get()
        scope.launch {
            kotlinx.coroutines.delay(OptimisticPlayPausePolicy.WINDOW_MS + ROLLBACK_SLACK_MS)
            synchronized(publicationLock) {
                if (generation != lifecycleGeneration.get()) return@launch
                reemitirConOptimismo(SystemClock.elapsedRealtime())
            }
        }
    }

    /** Alterna shuffle on/off vía MediaControllerCompat. El estado real lo confirma el callback. */
    fun toggleShuffle() {
        val c = compatController ?: return
        val activado = c.shuffleMode == android.support.v4.media.session.PlaybackStateCompat.SHUFFLE_MODE_ALL ||
                c.shuffleMode == android.support.v4.media.session.PlaybackStateCompat.SHUFFLE_MODE_GROUP
        c.transportControls.setShuffleMode(
            if (activado) android.support.v4.media.session.PlaybackStateCompat.SHUFFLE_MODE_NONE
            else android.support.v4.media.session.PlaybackStateCompat.SHUFFLE_MODE_ALL
        )
    }

    /** Cicla repeat: ninguno → todas las pistas → una pista → ninguno. Confirmado por el callback. */
    fun cicloRepeat() {
        val c = compatController ?: return
        val siguiente = when (c.repeatMode) {
            android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_NONE ->
                android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ALL
            android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ALL,
            android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_GROUP ->
                android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ONE
            else -> android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_NONE
        }
        c.transportControls.setRepeatMode(siguiente)
    }

    /** Avanza/retrocede dentro de la pista si la sesión anuncia ACTION_SEEK_TO. */
    fun seekTo(positionMs: Long): Boolean {
        val c = compatController ?: return false
        val acciones = c.playbackState?.actions ?: 0L
        if (acciones and android.support.v4.media.session.PlaybackStateCompat.ACTION_SEEK_TO == 0L) return false

        val duracion = _state.value.duracion
        if (duracion <= 0L || perfilActual()?.ignorarDuracion == true) return false

        c.transportControls.seekTo(positionMs.coerceIn(0L, duracion))
        requestUpdate()
        return true
    }

    // ── Controles de emisora ──────────────────────────────────────────────

    /**
     * Distingue la radio FM NATIVA del head unit chino del resto.
     *
     * - `true`  → radio FM nativa OEM (com.jancar.radio / com.xyauto.radio / car.radio, o la
     *   fuente RADIO surfaceada por el proxy del IVI). NO es una app MediaSession normal: el
     *   cambio de emisora va por `startService` a su `FmService` (ver [seekRadioNativa]).
     * - `false` → radios/podcasts de terceros (RockFM, Podofo, iVoox, COPE, myTuner…) y cualquier
     *   app de música: son apps MediaSession corrientes y cambian de emisora/pista con el skip
     *   estándar. Aquí NUNCA se toca el FmService de la china.
     */
    private fun esRadioFmNativaOem(): Boolean = perfilActual()?.esRadioNativa == true

    fun siguienteEmisora() {
        if (!mediaActionGate.tryAcquire(SystemClock.elapsedRealtime())) return
        when {
            esRadioFmNativaOem() -> seekRadioNativa(siguiente = true)
            perfilActual()?.usaSkipParaEmisora == true ->
                controladorActivo?.transportControls?.skipToNext()
        }
    }

    fun emisoraAnterior() {
        if (!mediaActionGate.tryAcquire(SystemClock.elapsedRealtime())) return
        when {
            esRadioFmNativaOem() -> seekRadioNativa(siguiente = false)
            perfilActual()?.usaSkipParaEmisora == true ->
                controladorActivo?.transportControls?.skipToPrevious()
        }
    }

    /**
     * Busca la emisora siguiente/anterior en la radio FM nativa OEM.
     *
     * Vía confirmada en las APKs decompiladas (com.jancar.radio.FmService): arranca el servicio
     * de radio —ya en ejecución mientras suena— con la action de seek. El servicio usa su propia
     * frecuencia actual y sintoniza la siguiente/anterior emisora válida. Si la radio jancar no
     * está instalada (otro OEM), recurre al skip de la sesión proxy como último recurso.
     */
    private fun seekRadioNativa(siguiente: Boolean) {
        JancarRadioClient.beginSeekFeedback()
        if (JancarRadioClient.requestSeek(siguiente) {
                mainHandler.post { seekRadioNativaFallback(siguiente) }
            }
        ) return
        seekRadioNativaFallback(siguiente)
    }

    private fun seekRadioNativaFallback(siguiente: Boolean) {
        val action = if (siguiente) ACTION_FM_SEEK_NEXT else ACTION_FM_SEEK_PREVIOUS
        val intent = Intent(action).setClassName(PKG_RADIO_JANCAR, FQN_FM_SERVICE_JANCAR)
        val lanzado = runCatching { context.startService(intent) != null }.getOrDefault(false)
        if (!lanzado) {
            controladorActivo?.transportControls?.apply {
                if (siguiente) skipToNext() else skipToPrevious()
            }
        }
    }

    fun siguiente() {
        if (esRadioActiva()) {
            siguienteEmisora()
        } else if (mediaActionGate.tryAcquire(SystemClock.elapsedRealtime())) {
            controladorActivo?.transportControls?.skipToNext()
        }
    }

    fun anterior() {
        if (esRadioActiva()) {
            emisoraAnterior()
        } else if (mediaActionGate.tryAcquire(SystemClock.elapsedRealtime())) {
            controladorActivo?.transportControls?.skipToPrevious()
        }
    }

    fun seleccionarApp(paquete: String): Boolean {
        paquetePreferido = paquete
        precargarNombreApp(paquete)
        val launched = JancarAppCatalog.launch(context, paquete, Intent.FLAG_ACTIVITY_NEW_TASK)
        if (launched) {
            markAutoResumeLaunch(paquete)
        }
        return launched
    }

    fun markAutoResumeLaunch(packageName: String) {
        val nowMs = SystemClock.elapsedRealtime()
        autoResumeLaunchRequests.mark(packageName, nowMs)
        armNativeRadioContinuity(packageName, nowMs)
        intentarAutoResume(controladorActivo)
    }

    fun markStartupAutoLaunch(packageName: String) {
        val nowMs = SystemClock.elapsedRealtime()
        autoResumeLaunchRequests.mark(packageName, nowMs)
        armNativeRadioContinuity(packageName, nowMs)
        val nativeRadioArmed = nativeRadioAutoReturnGate.arm(
            packageName = packageName,
            isNativeRadio = JancarAppCatalog.isNativeRadioPackage(packageName),
            nowMs = nowMs
        )
        if (nativeRadioArmed) {
            CanBusDiagnosticLogger.log(
                "RADIO_AUTO_RETURN_ARMED package=$packageName elapsedMs=$nowMs"
            )
            intentarRetornoRadioNativa()
        } else {
            intentarAutoResume(controladorActivo)
        }
    }

    fun onHomeForegroundChanged(foreground: Boolean) {
        homeForeground = foreground
        if (foreground) intentarContinuidadRadio(JancarMediaSourceClient.source.value)
    }

    private fun armNativeRadioContinuity(packageName: String, nowMs: Long) {
        if (!NativeRadioContinuityProcess.recordLaunch(
                packageName = packageName,
                launched = true,
                route = "music_manager",
                nowMs = nowMs
            )
        ) return
        intentarContinuidadRadio(JancarMediaSourceClient.source.value)
    }

    fun getPaqueteActivo(): String? {
        val preferred = paquetePreferido
        val active = controladorActivo?.packageName
        if (JancarAppCatalog.isNativeRadioPackage(preferred) &&
            JancarAppCatalog.isNativeBluetoothSourcePackage(active)
        ) {
            return preferred
        }
        // Radio nativa surfaceada por un proxy OEM: el tile/dock debe resolver a la app de radio.
        if (fuenteEsRadioNativa(active)) {
            return preferred?.takeIf { JancarAppCatalog.isNativeRadioPackage(it) }
                ?: JancarAppCatalog.preferredNativeRadioPackage(context)
                ?: active ?: preferred
        }
        return active ?: preferred
    }

    fun estaReproduciendo(): Boolean {
        val ctrl   = controladorActivo ?: return false
        val estado = ctrl.playbackState?.state ?: return false
        val perfil = perfilActual()
        return perfil?.estadosReproduciendo?.contains(estado) ?: (estado == PlaybackState.STATE_PLAYING)
    }

    fun esRadioActiva(): Boolean {
        val preferred = paquetePreferido
        if (JancarAppCatalog.isNativeRadioPackage(preferred) &&
            JancarAppCatalog.isNativeBluetoothSourcePackage(controladorActivo?.packageName)
        ) {
            return true
        }
        if (fuenteEsRadioNativa(controladorActivo?.packageName)) return true
        controladorActivo ?: return false
        return perfilActual()?.esRadio == true
    }

    fun radioUsaSkip(): Boolean {
        controladorActivo ?: return false
        return esRadioFmNativaOem() || perfilActual()?.usaSkipParaEmisora == true
    }

    /**
     * Snapshot compacto de la fuente activa para diagnóstico de bugs de música/radio.
     * Solo se serializa cuando hay sesión de log CAN activa (el caller lo pasa a
     * CanBusDiagnosticLogger.log, que no-opera sin sesión), así que no tiene coste en uso normal.
     * Mantiene encapsulados controladorActivo/paquetePreferido.
     */
    fun diagnosticoFuente(): String {
        val activo = controladorActivo
        return "pref=${paquetePreferido ?: "--"} activo=${activo?.packageName ?: "--"} " +
            "pbState=${activo?.playbackState?.state ?: -99} " +
            "esRadio=${esRadioActiva()} usaSkip=${radioUsaSkip()} " +
            "perfilEsRadio=${perfilActual()?.esRadio == true} " +
            "status=${_state.value.playbackStatus} metadata=${_state.value.metadataOrigin}"
    }

    fun tienePermisoNotificaciones(): Boolean =
        // Chequeo EXACTO por componente (no contains(pkg)): un grant apuntando a una clase
        // renombrada (regresión 3.6.8, core.common → core.notifications) daba falso positivo,
        // getActiveSessions fallaba con SecurityException y el widget quedaba mudo en
        // "Sin reproducción" sin mostrar la guía de acceso. Ver NotificationAccessPolicy.
        NotificationAccessPolicy.isComponentEnabled(
            android.provider.Settings.Secure.getString(
                context.contentResolver, "enabled_notification_listeners"
            ),
            context.packageName,
            NOTIFICATION_RECEIVER_CLASS
        )

    // sessionId = 0 captura el mix global de AudioFlinger.
    // Sin reflexión sobre mSessionId para máxima compatibilidad con ROMs chinas.
    fun getAudioSessionId(): Int = 0

    @OptIn(FlowPreview::class)
    private fun iniciarDebounce(generation: Long) {
        debounceJob?.cancel() // FIX-DOUBLE-INIT: evita job huérfano si iniciar() se llama dos veces
        // FIX-THREAD-CONFINEMENT: publicarEstado() se ejecuta en Main, igual que conectarSesion(),
        // mediaCallback y los getters que invoca la UI. Así el estado mutable compartido entero
        // (controladorActivo, perfilCache, ultimo*Radio*, lastRegex*, albumArt, radioDetector)
        // se toca desde un único hilo → se elimina la carrera de datos que existía cuando esto
        // corría en Default. El escalado de bitmap es CPU barata y está cache-gated (identidad
        // del bitmap), así que no produce jank perceptible en el AC8257.
        debounceJob = scope.launch(DispatcherProvider.main) {
            // FIX-DEBOUNCE-FREEZE: sample(100L) asegura actualización fluida bajo bombardeo RDS.
            // SharedFlow no se cierra nunca, evitando bugs de reconexión.
            updateSignal.sample(100L).collect { publicarEstado(generation) }
        }
    }

    private fun requestUpdate() { updateSignal.tryEmit(Unit) }

    // La fuente de audio nativa (radio/BT) puede cambiar sin que cambie la sesión proxy de
    // MediaSession. Reaccionamos a IMedia.getActiveMedia() para reetiquetar el widget en caliente.
    private fun observarFuenteNativa(generation: Long) {
        scope.launch(DispatcherProvider.main) {
            JancarMediaSourceClient.source.collect { source ->
                if (generation != lifecycleGeneration.get()) return@collect
                perfilCache = null
                intentarContinuidadRadio(source)
                requestUpdate()
            }
        }
    }

    private fun intentarContinuidadRadio(source: Int) {
        val nowMs = SystemClock.elapsedRealtime()
        val recovery = NativeRadioContinuityProcess.evaluate(
            homeForeground = homeForeground,
            radioActive = JancarMediaSourceClient.isRadioSource(source),
            noMediaActive = JancarMediaSourceClient.isNoMediaSource(source),
            nowMs = nowMs
        ) ?: return
        val frequency = JancarRadioClient.snapshot.value.freqRaw
        CanBusDiagnosticLogger.log(
            "IRADIO_CONTINUITY_TRIGGER package=${recovery.packageName} freq=$frequency " +
                "ageMs=${recovery.ageMs} elapsedMs=$nowMs"
        )
        scope.launch {
            val reopened = JancarRadioClient.reopenForContinuity(recovery.packageName, frequency)
            CanBusDiagnosticLogger.log(
                "IRADIO_CONTINUITY_RESULT package=${recovery.packageName} reopened=$reopened"
            )
            if (reopened) requestUpdate()
        }
    }

    private data class NativeRadioReadinessSignal(
        val source: Int,
        val freqRaw: Int,
        val band: Int,
        val stationName: String,
        val frequencyKnown: Boolean,
        val seeking: Boolean
    )

    private data class BluetoothMusicSignal(
        val connected: Boolean?,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long
    )

    private fun observarRadioNativaLista(generation: Long) {
        scope.launch(DispatcherProvider.main) {
            combine(JancarMediaSourceClient.source, JancarRadioClient.snapshot) { source, radio ->
                NativeRadioReadinessSignal(
                    source = source,
                    freqRaw = radio.freqRaw,
                    band = radio.band,
                    stationName = radio.stationName,
                    frequencyKnown = radio.hasKnownFrequency,
                    seeking = radio.seeking
                )
            }.distinctUntilChanged().collect { signal ->
                if (generation != lifecycleGeneration.get()) return@collect
                intentarRetornoRadioNativa(signal)
                if (JancarMediaSourceClient.isRadioSource(signal.source)) requestUpdate()
            }
        }
    }

    private fun intentarRetornoRadioNativa(
        signal: NativeRadioReadinessSignal = currentNativeRadioSignal()
    ) {
        val nowMs = SystemClock.elapsedRealtime()
        val ready = nativeRadioAutoReturnGate.consumeIfReady(
            radioSourceActive = JancarMediaSourceClient.isRadioSource(signal.source),
            frequencyKnown = signal.frequencyKnown,
            nowMs = nowMs
        ) ?: return

        autoResumeLaunchRequests.consume(ready.packageName, nowMs)
        CanBusDiagnosticLogger.log(
            "RADIO_READY package=${ready.packageName} source=RADIO freqRaw=${signal.freqRaw} " +
                "band=${signal.band} station=${signal.stationName.ifBlank { "--" }} " +
                "pendingAgeMs=${ready.ageMs} elapsedMs=$nowMs"
        )
        onAutoResumeReady?.invoke(ready.packageName)
    }

    private fun currentNativeRadioSignal(): NativeRadioReadinessSignal {
        val radio = JancarRadioClient.snapshot.value
        return NativeRadioReadinessSignal(
            source = JancarMediaSourceClient.source.value,
            freqRaw = radio.freqRaw,
            band = radio.band,
            stationName = radio.stationName,
            frequencyKnown = radio.hasKnownFrequency,
            seeking = radio.seeking
        )
    }

    private fun observarBluetoothNativo(generation: Long) {
        scope.launch(DispatcherProvider.main) {
            JancarBluetoothClient.snapshot
                .map { snapshot ->
                    BluetoothMusicSignal(
                        connected = snapshot.a2dpConnected,
                        title = snapshot.musicTitle,
                        artist = snapshot.musicArtist,
                        album = snapshot.musicAlbum,
                        durationMs = snapshot.musicDurationMs
                    )
                }
                .distinctUntilChanged()
                .collect {
                    if (generation != lifecycleGeneration.get()) return@collect
                    if (JancarMediaSourceClient.isBluetoothMusicSource(JancarMediaSourceClient.source.value)) {
                        requestUpdate()
                    }
                }
        }
    }

    private fun conectarSesion(controllers: List<MediaController>) {
        val nuevo = seleccionarSesionActiva(controllers)

        if (nuevo?.sessionToken == controladorActivo?.sessionToken) {
            return
        }

        controladorActivo?.unregisterCallback(mediaCallback)
        controladorActivo          = nuevo
        perfilCache                = null
        stateBuilder.reset()
        sessionStateResolver.reset()
        radioDetector.reset()
        albumArt.invalidateTitleKey()
        controladorActivo?.registerCallback(mediaCallback, mainHandler)

        // Reconstruir el MediaControllerCompat (shuffle/repeat) para la nueva sesión.
        compatController?.unregisterCallback(compatCallback)
        compatController = nuevo?.sessionToken?.let { token ->
            runCatching {
                android.support.v4.media.session.MediaControllerCompat(
                    context,
                    android.support.v4.media.session.MediaSessionCompat.Token.fromToken(token)
                )
            }.getOrNull()
        }?.also { it.registerCallback(compatCallback, mainHandler) }

        // FIX-PKG-PREF: si la nueva sesión activa es de una app distinta al paquete
        // preferido Y está reproduciendo/buffering activamente, actualizamos el preferido.
        // Esto corrige el caso en que el usuario abre Deezer o RockFM directamente
        // sin pasar por seleccionarApp(): el paquete preferido quedaba apuntando a la
        // última app guardada (p.ej. Spotify) y el icono del dock no se actualizaba.
        nuevo?.let { ctrl ->
            val estado = ctrl.playbackState?.state
            val activo = estado == PlaybackState.STATE_PLAYING ||
                    estado == PlaybackState.STATE_BUFFERING
            if (activo) {
                // No persistir un paquete proxy del OEM como preferido cuando lo que suena es la
                // radio nativa: si no, al parar la radio el dock/estado mostraría "Bluetooth".
                paquetePersistibleParaSesion(ctrl.packageName)?.let { persistible ->
                    if (persistible != paquetePreferido) paquetePreferido = persistible
                }
            }
        }
        intentarAutoResume(nuevo)

        nuevo?.packageName?.let {
            precargarNombreApp(it)
            precargarNombreApp(paqueteVisualParaSesion(it))
        }
        JancarMediaSourceClient.captureSnapshot()
        requestUpdate()
    }

    private fun intentarAutoResume(ctrl: MediaController?) {
        ctrl ?: return
        val nowMs = SystemClock.elapsedRealtime()
        val launchRequested = autoResumeLaunchRequests.isPending(ctrl.packageName, nowMs)
        val isPlayingOrBuffering = isSesionActiva(ctrl)
        if (AutoResumePolicy.shouldClearLaunchRequest(launchRequested, isPlayingOrBuffering)) {
            autoResumeLaunchRequests.consume(ctrl.packageName, nowMs)
            return
        }

        val shouldResume = AutoResumePolicy.shouldResume(
            autoResumeEnabled = profilePrefs.getBoolean(Prefs.Key.AUTO_RESUME, Prefs.Default.AUTO_RESUME),
            launchRequested = launchRequested,
            packageName = ctrl.packageName,
            isPlayingOrBuffering = isPlayingOrBuffering,
            isNativeRadio = fuenteEsRadioNativa(ctrl.packageName) ||
                JancarAppCatalog.isNativeRadioPackage(ctrl.packageName)
        )
        // INSTRUMENTACIÓN BUG #2 (radio se para al volver a Home): registra cada decisión de
        // auto-resume. Si la radio se detiene al volver, esperamos ver aquí un play()/pause()
        // emitido contra la sesión proxy del IVI. No-op sin sesión de log activa.
        val diagnostic = "pkg=${ctrl.packageName} shouldResume=$shouldResume " +
            "launchRequested=$launchRequested isPlayingOrBuffering=$isPlayingOrBuffering " +
            "esRadioActiva=${esRadioActiva()}"
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val signature = "${CanBusDiagnosticLogger.activeSessionToken}|$diagnostic"
            val decision = autoResumeLogGate.evaluate(signature, nowMs)
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "MUSIC_AUTORESUME $diagnostic suppressed=${decision.suppressed}"
                )
            }
        }
        if (shouldResume) {
            runCatching { ctrl.transportControls.play() }
                .onSuccess {
                    autoResumeLaunchRequests.consume(ctrl.packageName, SystemClock.elapsedRealtime())
                    onAutoResumeReady?.invoke(ctrl.packageName)
                }
        }
    }

    private fun precargarNombreApp(packageName: String) {
        synchronized(appLabelCache) {
            if (appLabelCache.containsKey(packageName)) return
        }
        val generation = lifecycleGeneration.get()
        scope.launch(DispatcherProvider.io) {
            val label = runCatching {
                val info = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(packageName)
            if (generation != lifecycleGeneration.get()) return@launch
            synchronized(appLabelCache) {
                appLabelCache[packageName] = label
            }
            requestUpdate()
        }
    }

    private fun isSesionActiva(controller: MediaController): Boolean {
        val estado = controller.playbackState?.state
        return estado == PlaybackState.STATE_PLAYING || estado == PlaybackState.STATE_BUFFERING
    }

    private fun seleccionarSesionActiva(controllers: List<MediaController>): MediaController? {
        // Política extraída a SessionSelector (pura, testeable). Aquí solo clasificamos cada
        // MediaController con lo que sabe MusicManager (Android + catálogo OEM + IMedia).
        val candidatos = controllers.map { ctrl ->
            SessionSelector.Candidate(
                payload = ctrl,
                packageName = ctrl.packageName,
                isActive = isSesionActiva(ctrl),
                isNativeBluetoothSource = JancarAppCatalog.isNativeBluetoothSourcePackage(ctrl.packageName),
                isOemProxySource = JancarAppCatalog.isOemProxySourcePackage(ctrl.packageName),
                isNativeRadioSource = JancarAppCatalog.isNativeRadioPackage(ctrl.packageName)
            )
        }
        return SessionSelector.select(
            candidates = candidatos,
            preferredPackage = paquetePreferido,
            preferredIsNativeRadio = JancarAppCatalog.isNativeRadioPackage(paquetePreferido),
            radioActiveNative = JancarMediaSourceClient.isRadioActive
        )
    }

    private fun publicarEstado(generation: Long) {
        if (generation != lifecycleGeneration.get()) return
        val ctrl = controladorActivo
        if (ctrl == null) {
            publicarEstadoSinControlador(generation)
            return
        }

        val meta          = ctrl.metadata
        val playbackState = ctrl.playbackState
        val perfil        = perfilActual()
        val estadoInt     = playbackState?.state ?: PlaybackState.STATE_NONE

        // OPT: leer los strings de MediaMetadata una sola vez. Antes TITLE se releía hasta 4×
        // y ARTIST 2× por publicación, repartidos entre los helpers — cada getString es un
        // lookup de Bundle. Se leen aquí y se pasan hacia abajo.
        val tituloRaw      = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val albumRaw       = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val artistRaw      = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        val albumArtistRaw = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        val btSnapshot = JancarBluetoothClient.snapshot.value
        val resolvedSession = sessionStateResolver.resolve(
            MusicSessionStateResolver.Input(
                sourceInput = sourceInput(ctrl.packageName),
                hasController = true,
                playbackState = estadoInt,
                bluetoothConnected = btSnapshot.a2dpConnected,
                mediaSessionMetadata = TrackMetadata(
                title = tituloRaw,
                artist = artistRaw ?: albumArtistRaw.orEmpty(),
                album = albumRaw,
                durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                ),
                oemBluetoothMetadata = btSnapshot.toTrackMetadata(),
                nowMs = SystemClock.elapsedRealtime()
            )
        )
        val track = resolvedSession.metadata
        val artista = track.artist.ifBlank {
            obtenerNombreArtista(ctrl.packageName, artistRaw, albumArtistRaw, perfil)
        }
        val playbackStatus = resolvedSession.playbackStatus
        val reproduciendo = playbackStatus == PlaybackStatus.PLAYING ||
            playbackStatus == PlaybackStatus.BUFFERING
        val textos = Textos(
            titulo = track.title,
            album = track.album,
            artistRaw = track.artist.ifBlank { artistRaw },
            artista = artista,
            duracionRaw = track.durationMs,
            metadataOrigin = resolvedSession.metadataOrigin
        )
        val caratulaRaw = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        synchronized(publicationLock) {
            if (generation != lifecycleGeneration.get()) return
            publicarEstadoControlador(
                ctrl, playbackState, perfil, textos, reproduciendo, playbackStatus, caratulaRaw
            )
        }
    }

    /** Textos de MediaMetadata leídos una sola vez por publicación (ver publicarEstado). */
    private data class Textos(
        val titulo: String,
        val album: String,
        val artistRaw: String?,
        val artista: String,
        val duracionRaw: Long,
        val metadataOrigin: MetadataOrigin
    )

    private fun publicarEstadoSinControlador(generation: Long) {
        val btSnapshot = JancarBluetoothClient.snapshot.value
        val bluetoothSourceActive = JancarMediaSourceClient.isBluetoothMusicSource(
            JancarMediaSourceClient.source.value
        )
        val bluetoothPreferred = JancarAppCatalog.isNativeBluetoothSourcePackage(paquetePreferido)
        if (bluetoothSourceActive || (bluetoothPreferred && btSnapshot.a2dpConnected == false)) {
            val resolvedSession = sessionStateResolver.resolve(
                MusicSessionStateResolver.Input(
                    sourceInput = MediaSourceResolver.Input(
                        radioSourceActive = false,
                        bluetoothSourceActive = bluetoothSourceActive,
                        nativeRadioPackage = false,
                        nativeBluetoothPackage = true,
                        oemProxyPackage = false
                    ),
                    hasController = false,
                    playbackState = PlaybackState.STATE_NONE,
                    bluetoothConnected = btSnapshot.a2dpConnected,
                    mediaSessionMetadata = TrackMetadata(),
                    oemBluetoothMetadata = btSnapshot.toTrackMetadata(),
                    nowMs = SystemClock.elapsedRealtime()
                )
            )
            val track = resolvedSession.metadata
            val status = resolvedSession.playbackStatus
            synchronized(publicationLock) {
                if (generation != lifecycleGeneration.get()) return
                _state.value = conOptimismoPlayPause(MusicState(
                    titulo = track.title,
                    artista = track.artist,
                    album = track.album,
                    reproduciendo = status == PlaybackStatus.PLAYING,
                    paqueteApp = paquetePreferido.orEmpty(),
                    appName = btSnapshot.connDeviceName.ifBlank { "Bluetooth" },
                    duracion = track.durationMs.coerceAtLeast(0L),
                    playbackStatus = status,
                    metadataOrigin = resolvedSession.metadataOrigin
                ))
                _caratula.value = null
                logMetadataTransition(
                    packageName = paquetePreferido.orEmpty(),
                    origin = resolvedSession.metadataOrigin,
                    status = status
                )
            }
            return
        }
        sessionStateResolver.reset()
        // FIX-PKG-IO: getApplicationInfo() puede bloquear el PackageManager 50-200ms en
        // eMMC lento del AC8257. Se mueve a DispatcherProvider.io; la publicación del
        // estado resultante ocurre en Main. Mismo patrón que precargarNombreApp().
        scope.launch(DispatcherProvider.io) {
            val packageName = paquetePreferido?.takeIf { pkg ->
                pkg.isNotBlank() && runCatching {
                    context.packageManager.getApplicationInfo(pkg, 0)
                    true
                }.getOrDefault(false)
            } ?: ""
            // Cambiar a Main para escribir en _state y publicar al UI
            withContext(DispatcherProvider.main) {
                synchronized(publicationLock) {
                    if (generation == lifecycleGeneration.get()) {
                        _state.value = MusicState(
                            paqueteApp = packageName,
                            appName = packageName.takeIf { it.isNotBlank() }?.let(::obtenerNombreApp).orEmpty()
                        )
                    }
                }
            }
        }
    }

    private fun publicarEstadoControlador(
        ctrl: MediaController,
        playbackState: PlaybackState?,
        perfil: AppProfile?,
        textos: Textos,
        reproduciendo: Boolean,
        playbackStatus: PlaybackStatus,
        caratulaRaw: Bitmap?
    ) {
        // Datos dependientes de Android/OEM resueltos aquí; la combinación pura la hace stateBuilder.
        val caratulaProcesada = albumArt.scale(caratulaRaw, textos.titulo, textos.artista, textos.album)
        val pkg = ctrl.packageName
        val c = compatController
        val acciones = c?.playbackState?.actions ?: 0L
        val shuffleMode = c?.shuffleMode
        val nativeRadio = JancarRadioClient.snapshot.value.takeIf { fuenteEsRadioNativa(pkg) }

        val result = stateBuilder.build(
            MusicStateBuilder.Inputs(
                titulo = textos.titulo,
                album = textos.album,
                artistRaw = textos.artistRaw,
                artista = textos.artista,
                perfil = perfil,
                packageName = pkg,
                reproduciendo = reproduciendo,
                caratulaProcesada = caratulaProcesada,
                appName = nombreFuente(pkg),
                paqueteVisual = paqueteVisualParaSesion(pkg),
                duracionRaw = textos.duracionRaw,
                posicion = playbackState?.position ?: 0L,
                playbackSpeed = playbackState?.playbackSpeed ?: 0f,
                positionUpdatedAtMs = playbackState?.lastPositionUpdateTime ?: 0L,
                perfilFallbackEsRadioNativa = perfilPara(pkg)?.esRadioNativa == true,
                nativeRadioStationName = nativeRadio?.stationName.orEmpty(),
                nativeRadioFrequency = nativeRadio?.fmFrequencyLabel.orEmpty(),
                nativeRadioSeeking = nativeRadio?.seeking == true,
                playbackStatus = playbackStatus,
                metadataOrigin = textos.metadataOrigin,
                shuffleOn = shuffleMode == android.support.v4.media.session.PlaybackStateCompat.SHUFFLE_MODE_ALL ||
                    shuffleMode == android.support.v4.media.session.PlaybackStateCompat.SHUFFLE_MODE_GROUP,
                repeatMode = c?.repeatMode ?: android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_NONE,
                soportaShuffle = acciones and android.support.v4.media.session.PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE != 0L,
                soportaRepeat = acciones and android.support.v4.media.session.PlaybackStateCompat.ACTION_SET_REPEAT_MODE != 0L,
                soportaSeek = acciones and android.support.v4.media.session.PlaybackStateCompat.ACTION_SEEK_TO != 0L
            )
        )

        // Publicar _state ANTES que _caratula. Los consumidores reaccionan al flow de
        // carátula (HomeActivity -> onAlbumArtReceived, HomeAlbumArtController) y leen
        // state.value dentro; escribir el estado primero garantiza que la emisión de la
        // carátula nueva coincida con un estado coherente y evita la lectura desgarrada
        // entre los dos StateFlow. StateFlow deduplica por equals.
        _state.value = conOptimismoPlayPause(result.state)
        _caratula.value = result.caratula
        logMetadataTransition(pkg, result.state.metadataOrigin, result.state.playbackStatus)
    }

    private fun logMetadataTransition(
        packageName: String,
        origin: MetadataOrigin,
        status: PlaybackStatus
    ) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val diagnostic = "pkg=${packageName.ifBlank { "--" }} origin=$origin status=$status"
        if (diagnostic == lastMetadataDiagnostic) return
        lastMetadataDiagnostic = diagnostic
        CanBusDiagnosticLogger.log("MUSIC_METADATA $diagnostic")
    }

    private fun JancarBluetoothClient.BtSnapshot.toTrackMetadata() = TrackMetadata(
        title = musicTitle,
        artist = musicArtist,
        album = musicAlbum,
        durationMs = musicDurationMs.coerceAtLeast(0L)
    )

    private fun obtenerNombreArtista(
        packageName: String,
        artistRaw: String?,
        albumArtistRaw: String?,
        perfil: AppProfile?
    ): String {
        var artista = artistRaw ?: albumArtistRaw ?: ""
        if (artista.isEmpty()) {
            artista = perfil?.nombreMostrable ?: run {
                if (perfil?.esRadio == true) {
                    obtenerNombreApp(packageName)
                } else ""
            }
        }
        return artista
    }

    private fun obtenerNombreApp(packageName: String): String =
        synchronized(appLabelCache) { appLabelCache[packageName] } ?: packageName
}

package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.artwork.AlbumArtProcessor
import com.ruben.launcherruby.features.music.artwork.OemAlbumArtProcessor
import com.ruben.launcherruby.features.music.packageinfo.AndroidMusicPackageBackend
import com.ruben.launcherruby.features.music.packageinfo.AndroidMusicPackageTaskRunner
import com.ruben.launcherruby.features.music.packageinfo.MusicPackageMetadataResolver
import com.ruben.launcherruby.features.music.policy.AutoResumePolicy
import com.ruben.launcherruby.features.music.policy.BackgroundMusicResumePolicy
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.NotificationAccessPolicy
import com.ruben.launcherruby.features.music.policy.OptimisticPlayPausePolicy
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.SmartLaunchDecision
import com.ruben.launcherruby.features.music.policy.SmartMusicLaunchPolicy
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.queue.CurrentTrack
import com.ruben.launcherruby.features.music.queue.MusicNextTrackPublicationCache
import com.ruben.launcherruby.features.music.queue.NextTrack
import com.ruben.launcherruby.features.music.queue.QueueTrack
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.features.music.session.MusicAutoResumeController
import com.ruben.launcherruby.features.music.session.MusicAutoResumeWaitController
import com.ruben.launcherruby.features.music.session.MusicAutoResumeCoordinator
import com.ruben.launcherruby.features.music.session.MusicAutoResumeSession
import com.ruben.launcherruby.features.music.session.MusicSessionConnectionController
import com.ruben.launcherruby.features.music.session.MusicSessionStartGuard
import com.ruben.launcherruby.features.music.session.MusicSessionStartResult
import com.ruben.launcherruby.features.music.session.MusicNativeSourceCoordinator
import com.ruben.launcherruby.features.music.session.SessionSelector
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import android.content.ComponentName
import android.content.Context
import com.ruben.launcherruby.features.music.policy.playbackIdentity
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong

/**
 * MusicManager v4.3 — Thread-Safety Edition
 *
 * FIXES v4.3:
 *
 * FIX-SESSION-THREAD: OnActiveSessionsChangedListener se disparaba en cualquier
 *   hilo del pool de Binder — AOSP no garantiza Main thread, y las ROMs chinas
 *   AC8257 no lo hacen en absoluto. MusicSessionConnectionController despacha los
 *   cambios mediante mainHandler, garantizando que las escrituras de sesión ocurran
 *   en Main thread.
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
        val soportaSeek: Boolean = false,
        val esRadio: Boolean = false,
        val radioUsesSkip: Boolean = false,
        val playbackContextRevision: Long = 0L,
        val mediaId: String = ""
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

        private const val AUTO_RESUME_LAUNCH_WINDOW_MS = 30_000L
        private const val AUTO_RESUME_RETRY_INTERVAL_MS = 3_000L
        private const val AUTO_RESUME_MAX_ATTEMPTS = 5
        private const val MUSIC_DIAGNOSTIC_HEARTBEAT_MS = 60_000L
        private const val BLUETOOTH_METADATA_TTL_MS = 5_000L
        private const val MEDIA_ACTION_MIN_INTERVAL_MS = 600L

    }

    // ── Perfiles explícitos ───────────────────────────────────────────────

    private val sourceProfileResolver = MusicSourceProfileResolver()
    private val activeProfileLookup: () -> MusicAppProfile? = ::resolveActiveProfile

    private fun perfilPara(packageName: String): MusicAppProfile? =
        sourceProfileResolver.fallbackProfile(packageName)

    // ── Detección heurística de radio genérica ────────────────────────────
    // Extraída de este God-manager a RadioMetadataDetector (regex de frecuencia +
    // heurística esRadioGenerica + su caché). Pura, sin Context ni sesión.
    private val radioDetector = RadioMetadataDetector()

    // Resolución del estado/carátula extraída a un núcleo puro (comparte radioDetector).
    private val stateBuilder = MusicStateBuilder(radioDetector)
    private val playbackSnapshotResolver = MusicPlaybackSnapshotResolver(BLUETOOTH_METADATA_TTL_MS)

    private fun perfilEfectivo(
        packageName: String,
        meta: MediaMetadata?,
        playbackState: PlaybackState?
    ): MusicAppProfile? = sourceProfileResolver.profile(
        packageName = packageName,
        source = fuenteNativa(packageName),
        genericRadioDetected = { radioDetector.esRadioGenerica(meta, playbackState) }
    )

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
        sourceProfileResolver.source(sourceInput(packageName))

    /** La fuente de audio nativa activa es la radio y la sesión la publica radio/proxy OEM. */
    private fun fuenteEsRadioNativa(packageName: String?): Boolean =
        fuenteNativa(packageName) == MediaSourceResolver.Source.NATIVE_RADIO

    private fun nombreFuente(packageName: String): String = sourceProfileResolver.sourceName(
        source = fuenteNativa(packageName),
        stationName = { JancarRadioClient.snapshot.value.stationName },
        applicationName = { obtenerNombreApp(packageName) }
    )

    /**
     * Paquete a persistir como preferido para una sesión. Si la sesión es un proxy OEM pero la
     * fuente real es la radio nativa, normaliza al paquete de radio (no a "Bluetooth"/"services").
     * Para fuentes reales (BT music, apps de terceros) devuelve el paquete tal cual.
     */
    private fun resolveSessionPackages(ctrlPackage: String): MusicSessionPackageResolution {
        val source = fuenteNativa(ctrlPackage)
        val preferredPackage = paquetePreferido
        val nativeRadio = source == MediaSourceResolver.Source.NATIVE_RADIO
        return sourceProfileResolver.resolvePackages(
            controllerPackage = ctrlPackage,
            source = source,
            preferredPackage = preferredPackage,
            preferredPackageIsNativeRadio = nativeRadio && preferredPackage != null &&
                JancarAppCatalog.isNativeRadioPackage(preferredPackage),
            preferredNativeRadioPackage = {
                JancarAppCatalog.preferredNativeRadioPackage(context)
            }
        )
    }

    private fun paquetePersistibleParaSesion(ctrlPackage: String): String? =
        resolveSessionPackages(ctrlPackage).persistentPackage

    /**
     * Paquete que debe ver la UI. La radio FM puede llegar por MediaSession de
     * com.jancar.services/bluetooth/music, pero visualmente debe comportarse como la app Radio.
     */
    private fun paqueteVisualParaSesion(ctrlPackage: String): String =
        resolveSessionPackages(ctrlPackage).visualPackage

    private fun perfilActual(): MusicAppProfile? = sourceProfileResolver.currentProfile(
        hasSession = controladorActivo != null,
        resolve = activeProfileLookup
    )

    private fun resolveActiveProfile(): MusicAppProfile? {
        val controller = controladorActivo ?: return null
        return perfilEfectivo(controller.packageName, controller.metadata, controller.playbackState)
    }

    private fun invalidatePerfilCache() = sourceProfileResolver.invalidateProfileCache()

    // ─────────────────────────────────────────────────────────────────────

    private val packageMetadataResolver = MusicPackageMetadataResolver(
        backend = AndroidMusicPackageBackend(context),
        taskRunner = AndroidMusicPackageTaskRunner { scope },
        isCurrentGeneration = { it == lifecycleGeneration.get() }
    )

    private val _state = MutableStateFlow(MusicState())
    // OPTIMISTIC-PLAYPAUSE: expectativa del toque + último estado real de la sesión.
    // Ambos se tocan solo bajo publicationLock (o Main en togglePlayPause).
    private val optimisticPlayPause = OptimisticPlayPausePolicy()
    private var reproduciendoReal = false
    val state: StateFlow<MusicState> = _state.asStateFlow()

    private val _artworkPublication = MutableStateFlow(MusicArtworkPublication())
    val artworkPublicationFlow: StateFlow<MusicArtworkPublication> =
        _artworkPublication.asStateFlow()

    private val _nextTrack = MutableStateFlow<NextTrack?>(null)
    val nextTrack: StateFlow<NextTrack?> = _nextTrack.asStateFlow()
    private val nextTrackPublicationCache = MusicNextTrackPublicationCache()

    private var scope = CoroutineScope(SupervisorJob() + DispatcherProvider.default)

    private val updateSignal = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    // FIX-SCOPE: metaDebounceJob ahora se lanza dentro de `scope` en lugar de
    // crear un CoroutineScope huérfano por cada callback de metadatos.
    private var metaDebounceJob: Job? = null
    private var debounceJob: Job?     = null
    private var optimisticRollbackJob: Job? = null

    // FIX-C2: profilePrefs ahora es parámetro del constructor (ver firma de clase).
    private val publicationLock = Any()
    private val lifecycleGeneration = AtomicLong(0L)
    private var playbackContextRevision = 0L
    private var playbackProfileId = profilePrefs.activeProfile
    private var playbackMediaSource = JancarMediaSourceClient.source.value
    private val statePublisher = MusicStatePublicationController(
        publicationLock = publicationLock,
        currentGeneration = { lifecycleGeneration.get() },
        stateSink = _state,
        publicationSink = _artworkPublication,
        applyOptimism = ::conOptimismoPlayPause,
        logMetadataTransition = ::logMetadataTransition
    )
    // Continuidad de radio y caché de regex viven ahora en stateBuilder.

    // El controller de sesión registra callbacks con Handler de Main: en ROMs AC8257
    // pueden llegar por Binder, pero MusicManager mantiene el resolver de perfiles y state en Main.
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionConnectionController by lazy {
        MusicSessionConnectionController(
            context = context,
            notificationListenerComponent = NOTIFICATION_LISTENER_COMPONENT,
            mainHandler = mainHandler,
            selectController = ::seleccionarSesionActiva,
            onControllerChanged = ::onSessionControllerChanged,
            onMetadataChanged = { controller ->
                invalidatePerfilCache()
                autoResumeController.evaluate(autoResumeSession(controller))
                publishNextTrack(controller)
                debounceRequestUpdate()
            },
            onPlaybackChanged = { controller ->
                invalidatePerfilCache()
                autoResumeController.evaluate(autoResumeSession(controller))
                publishNextTrack(controller)
                requestUpdate()
            },
            onQueueChanged = { controller -> publishNextTrack(controller, queueChanged = true) },
            onShuffleChanged = ::requestUpdate,
            onRepeatChanged = ::requestUpdate
        )
    }

    private val controladorActivo: MediaController?
        get() = sessionConnectionController.activeController

    private val compatController: android.support.v4.media.session.MediaControllerCompat?
        get() = sessionConnectionController.compatController

    private val transportController = MusicTransportController(
        backend = AndroidMusicTransportBackend(
            context = context,
            mainHandler = mainHandler,
            activeController = { controladorActivo },
            compatController = { compatController },
            onRefreshRequested = ::requestUpdate,
            currentLifecycleGeneration = { lifecycleGeneration.get() },
            currentMediaSource = { JancarMediaSourceClient.source.value },
            currentSessionToken = { controladorActivo?.sessionToken },
            // ProfilePrefsManager is already synchronized by the profile switch flow; this
            // getter is intentionally sampled only when a native-radio seek is dispatched or
            // its Main fallback is executed.
            currentProfileId = { profilePrefs.activeProfile }
        ),
        actionMinIntervalMs = MEDIA_ACTION_MIN_INTERVAL_MS,
        nowMs = SystemClock::elapsedRealtime
    )

    // FIX-BITMAP: escalado/caché de carátula extraído de este God-manager.
    private val albumArt = AlbumArtProcessor()
    private val oemAlbumArt = OemAlbumArtProcessor(::requestUpdate)

    private val paquetePreferidoCache = MusicPreferredPackageCache(
        readStored = { profilePrefs.getNullableString(Prefs.Key.MUSICA_PKG_PREF) },
        writeStored = { packageName ->
            if (packageName == null) {
                profilePrefs.remove(Prefs.Key.MUSICA_PKG_PREF)
            } else {
                profilePrefs.putString(Prefs.Key.MUSICA_PKG_PREF, packageName)
            }
        }
    )
    var onAutoResumeReady: ((String) -> Unit)? = null
    private val autoResumeController = MusicAutoResumeController(
        coordinator = MusicAutoResumeCoordinator(
            windowMs = AUTO_RESUME_LAUNCH_WINDOW_MS,
            retryIntervalMs = AUTO_RESUME_RETRY_INTERVAL_MS,
            maxAttempts = AUTO_RESUME_MAX_ATTEMPTS
        ),
        nowMs = SystemClock::elapsedRealtime,
        diagnosticSessionToken = {
            if (CanBusDiagnosticLogger.isAcceptingEvents) {
                CanBusDiagnosticLogger.activeSessionToken
            } else {
                null
            }
        },
        onReady = { packageName -> onAutoResumeReady?.invoke(packageName) },
        onDiagnostic = CanBusDiagnosticLogger::log,
        diagnosticHeartbeatMs = MUSIC_DIAGNOSTIC_HEARTBEAT_MS
    )
    private val autoResumeWaitController = MusicAutoResumeWaitController(
        controller = autoResumeController,
        scopeProvider = { scope },
        currentSession = { autoResumeSession(controladorActivo) }
    )
    private var lastMetadataDiagnostic: String? = null
    private val nativeSourceCoordinator = MusicNativeSourceCoordinator(
        scopeProvider = { scope },
        isCurrentGeneration = { it == lifecycleGeneration.get() },
        isNativeRadioPackage = JancarAppCatalog::isNativeRadioPackage,
        onSourceChanged = {
            synchronizePlaybackContext()
            invalidatePerfilCache()
            sessionConnectionController.refreshSelection()
            publishNextTrack(controladorActivo)
        },
        onStateRefreshRequested = {
            invalidatePerfilCache()
            requestUpdate()
        },
        onNativeRadioReady = { packageName ->
            autoResumeWaitController.discard(packageName)
            onAutoResumeReady?.invoke(packageName)
        },
        onNativeRadioContinuityRequired = JancarRadioClient::reopenForContinuity,
        onDiagnostic = CanBusDiagnosticLogger::log
    )
    private val appLaunchCoordinator = MusicAppLaunchCoordinator(
        selectPackage = { packageName ->
            paquetePreferido = packageName
            precargarNombreApp(packageName)
            sessionConnectionController.refreshSelection()
        },
        launchPackage = { packageName ->
            JancarAppCatalog.launch(context, packageName, Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        armAutoResume = ::markAutoResumeLaunch,
        cancelAutoResume = { packageName ->
            autoResumeWaitController.cancel(packageName, "manual_cancel")
            nativeSourceCoordinator.cancelNativeRadioAutoReturn()
        }
    )

    var paquetePreferido: String?
        get() = paquetePreferidoCache.value
        set(value) { paquetePreferidoCache.value = value }

    /** Reloads profile-backed music state after another Activity changes the active profile. */
    fun synchronizeActiveProfile() {
        val contextChanged = synchronizePlaybackContext()
        if (!paquetePreferidoCache.reload() && !contextChanged) return
        packageMetadataResolver.clear()
        invalidatePerfilCache()
        sessionConnectionController.refreshSelection()
        requestUpdate()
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
        if (sessionConnectionController.isStarted) return
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + DispatcherProvider.default)
        val generation = lifecycleGeneration.incrementAndGet()

        val result = MusicSessionStartGuard.run(sessionConnectionController::start)
        // Las fuentes OEM son pasivas e independientes del permiso MediaSession.
        // Mantener sus snapshots y el publicador activos también sin Notification Listener.
        iniciarDebounce(generation)
        nativeSourceCoordinator.start(generation)
        when (result) {
            MusicSessionStartResult.Started -> Unit
            is MusicSessionStartResult.PermissionDenied -> {
                // Grant de notification-listener ausente o apuntando a un componente viejo.
                Log.e("MusicManager", "Sin permiso: ${result.message}")
                CanBusDiagnosticLogger.log(
                    "MUSIC_LISTENER_DENIED component=$NOTIFICATION_RECEIVER_CLASS " +
                        "grantOk=${tienePermisoNotificaciones()} msg=${result.message}"
                )
            }
            is MusicSessionStartResult.Unavailable -> {
                Log.e("MusicManager", "Servicio multimedia no disponible: ${result.failureType}")
                CanBusDiagnosticLogger.log(
                    "MUSIC_SESSION_UNAVAILABLE type=${result.failureType}"
                )
            }
        }
    }

    fun liberar() {
        lifecycleGeneration.incrementAndGet()
        playbackContextRevision++
        metaDebounceJob?.cancel()
        metaDebounceJob = null
        debounceJob?.cancel()
        debounceJob = null
        optimisticRollbackJob?.cancel()
        optimisticRollbackJob = null
        autoResumeWaitController.clear()
        packageMetadataResolver.clear()
        nativeSourceCoordinator.stop()
        onAutoResumeReady = null
        nextTrackPublicationCache.clear()
        _nextTrack.value = null

        sessionConnectionController.stop()

        scope.cancel()

        synchronized(publicationLock) {
            statePublisher.clear()
            stateBuilder.reset()
            playbackSnapshotResolver.reset()
            optimisticPlayPause.reset()
            reproduciendoReal = false
            lastMetadataDiagnostic = null
            albumArt.reset()
            oemAlbumArt.reset()
            invalidatePerfilCache()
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
            val dispatched = runCatching {
                transportController.togglePlayPause {
                    synchronized(publicationLock) {
                        val displayed = _state.value.reproduciendo
                        optimisticPlayPause.onToggleRequested(displayed, ahora)
                        !displayed
                    }
                }
            }.getOrDefault(false)
            if (!dispatched) {
                synchronized(publicationLock) {
                    optimisticPlayPause.reset()
                    reemitirConOptimismo(ahora)
                }
                return
            }
            synchronized(publicationLock) {
                reemitirConOptimismo(ahora)
            }
            programarRollbackOptimista()
        } else {
            val packageToOpen = if (_state.value.metadataOrigin == MetadataOrigin.OEM_LOCAL)
                OemLocalMusic.PACKAGE_NAME else paquetePreferido
            packageToOpen?.let { pkg ->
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
        if (mostrado == state.reproduciendo) {
            optimisticRollbackJob?.cancel()
            optimisticRollbackJob = null
        }
        return if (mostrado == state.reproduciendo) state else state.copy(reproduciendo = mostrado)
    }

    /** Re-emite el estado actual con el overlay re-resuelto. Llamar bajo publicationLock. */
    private fun reemitirConOptimismo(nowMs: Long) {
        val mostrado = optimisticPlayPause.resolveDisplayedPlaying(reproduciendoReal, nowMs)
        if (_state.value.reproduciendo != mostrado) {
            _state.update { it.copy(reproduciendo = mostrado) }
        }
    }

    /**
     * Rollback silencioso: si la sesión nunca confirma, no llega emisión nueva y el icono
     * quedaría mintiendo. Pasada la ventana se re-resuelve (la política ya habrá vencido).
     */
    private fun programarRollbackOptimista() {
        optimisticRollbackJob?.cancel()
        val generation = lifecycleGeneration.get()
        optimisticRollbackJob = scope.launch {
            kotlinx.coroutines.delay(OptimisticPlayPausePolicy.WINDOW_MS + ROLLBACK_SLACK_MS)
            synchronized(publicationLock) {
                if (generation != lifecycleGeneration.get()) return@launch
                reemitirConOptimismo(SystemClock.elapsedRealtime())
            }
        }
    }

    /** Alterna shuffle on/off vía MediaControllerCompat. El estado real lo confirma el callback. */
    fun toggleShuffle() {
        transportController.toggleShuffle()
    }

    /** Cicla repeat: ninguno → todas las pistas → una pista → ninguno. Confirmado por el callback. */
    fun cicloRepeat() {
        transportController.cycleRepeat()
    }

    /** Avanza/retrocede dentro de la pista si la sesión anuncia ACTION_SEEK_TO. */
    fun seekTo(positionMs: Long): Boolean {
        return transportController.seekTo(
            positionMs = positionMs,
            durationMs = _state.value.duracion,
            ignoreDuration = perfilActual()?.ignorarDuracion == true
        )
    }

    // ── Controles de emisora ──────────────────────────────────────────────

    /**
     * Distingue la radio FM NATIVA del head unit chino del resto.
     *
     * - `true`  → radio FM nativa OEM (com.jancar.radio / com.xyauto.radio / car.radio, o la
     *   fuente RADIO surfaceada por el proxy del IVI). NO es una app MediaSession normal: el
     *   cambio de emisora se delega al backend OEM, que intenta Binder y luego `FmService`.
     * - `false` → radios/podcasts de terceros (RockFM, Podofo, iVoox, COPE, myTuner…) y cualquier
     *   app de música: son apps MediaSession corrientes y cambian de emisora/pista con el skip
     *   estándar. Aquí NUNCA se toca el FmService de la china.
     */
    private fun esRadioFmNativaOem(): Boolean =
        if (controladorActivo == null) JancarMediaSourceClient.isRadioActive
        else perfilActual()?.esRadioNativa == true

    fun siguiente() {
        transportController.next(
            isRadioActive = esRadioActiva(),
            isNativeRadio = esRadioFmNativaOem(),
            radioUsesSkip = perfilActual()?.usaSkipParaEmisora == true
        )
    }

    fun anterior() {
        transportController.previous(
            isRadioActive = esRadioActiva(),
            isNativeRadio = esRadioFmNativaOem(),
            radioUsesSkip = perfilActual()?.usaSkipParaEmisora == true
        )
    }

    fun seleccionarApp(paquete: String): Boolean {
        return appLaunchCoordinator.launch(paquete, MusicAppLaunchMode.AUTO_RESUME)
    }

    fun abrirAppManualmente(paquete: String): Boolean {
        return appLaunchCoordinator.launch(paquete, MusicAppLaunchMode.MANUAL_OPEN)
    }

    fun markAutoResumeLaunch(packageName: String) {
        val nowMs = SystemClock.elapsedRealtime()
        autoResumeController.mark(packageName)
        nativeSourceCoordinator.recordNativeRadioLaunch(packageName, nowMs)
        autoResumeWaitController.ensureRunning()
        autoResumeController.evaluate(autoResumeSession(controladorActivo))
    }

    fun markStartupAutoLaunch(packageName: String) {
        val nowMs = SystemClock.elapsedRealtime()
        nativeSourceCoordinator.recordNativeRadioLaunch(packageName, nowMs)
        val nativeRadioArmed = nativeSourceCoordinator.armNativeRadioAutoReturn(packageName, nowMs)
        if (!nativeRadioArmed) {
            autoResumeController.mark(packageName)
            autoResumeWaitController.ensureRunning()
            autoResumeController.evaluate(autoResumeSession(controladorActivo))
        }
    }

    fun tryResumePackageInBackground(packageName: String): Boolean {
        val ctrl = controladorActivo ?: return false
        if (ctrl.packageName != packageName) return false
        if (isSesionActiva(ctrl)) return true
        val actions = ctrl.playbackState?.actions ?: return false
        if (!BackgroundMusicResumePolicy.allowsPlayAction(actions)) return false
        return runCatching {
            ctrl.transportControls.play()
            // play() no confirma reproducción; Home comprueba la sesión tras un plazo breve.
            true
        }.getOrDefault(false)
    }

    fun isPackagePlaybackActive(packageName: String): Boolean =
        controladorActivo?.let { it.packageName == packageName && isSesionActiva(it) } == true

    fun isPackagePlayingOrActive(packageName: String, isAudioActive: Boolean): Boolean {
        val s = _state.value
        val ctrl = controladorActivo
        val isCtrlPlaying = ctrl?.playbackState?.state == PlaybackState.STATE_PLAYING
        val isNativeRadio = JancarAppCatalog.isNativeRadioPackage(packageName)
        val decision = SmartMusicLaunchPolicy.evaluate(
            targetPackage = packageName,
            isAudioActive = isAudioActive,
            isStatePlaying = s.reproduciendo,
            activePackage = s.paqueteApp.takeIf { it.isNotBlank() } ?: ctrl?.packageName,
            hasActiveController = (ctrl != null),
            isControllerPlaying = isCtrlPlaying,
            isNativeRadio = isNativeRadio
        )
        return decision == SmartLaunchDecision.ALREADY_PLAYING_DO_NOTHING
    }

    fun onHomeForegroundChanged(foreground: Boolean) {
        nativeSourceCoordinator.onHomeForegroundChanged(foreground)
    }

    fun getPaqueteActivo(): String? {
        if (OemLocalMusic.applies(JancarMediaSourceClient.source.value, controladorActivo?.packageName))
            return OemLocalMusic.PACKAGE_NAME
        val preferred = paquetePreferido
        val active = controladorActivo?.packageName
        if (isBluetoothSourceActive() && active == null) return paqueteBluetoothSinControlador()
        if (JancarAppCatalog.isNativeRadioPackage(preferred) &&
            JancarAppCatalog.isNativeBluetoothSourcePackage(active) && !isBluetoothSourceActive()
        ) {
            return preferred
        }
        // Radio nativa surfaceada por un proxy OEM: el tile/dock debe resolver a la app de radio.
        if (esRadioFmNativaOem()) {
            return preferred?.takeIf { JancarAppCatalog.isNativeRadioPackage(it) }
                ?: JancarAppCatalog.preferredNativeRadioPackage(context)
                ?: active ?: preferred
        }
        return active ?: preferred
    }

    fun estaReproduciendo(): Boolean {
        if (_state.value.metadataOrigin == MetadataOrigin.OEM_LOCAL) return _state.value.reproduciendo
        val ctrl   = controladorActivo ?: return false
        val estado = ctrl.playbackState?.state ?: return false
        val perfil = perfilActual()
        return perfil?.estadosReproduciendo?.contains(estado) ?: (estado == PlaybackState.STATE_PLAYING)
    }

    fun esRadioActiva(): Boolean {
        if (OemLocalMusic.applies(JancarMediaSourceClient.source.value, controladorActivo?.packageName)) return false
        val preferred = paquetePreferido
        if (JancarAppCatalog.isNativeRadioPackage(preferred) &&
            JancarAppCatalog.isNativeBluetoothSourcePackage(controladorActivo?.packageName) && !isBluetoothSourceActive()
        ) {
            return true
        }
        if (esRadioFmNativaOem()) return true
        controladorActivo ?: return false
        return perfilActual()?.esRadio == true
    }

    private fun isBluetoothSourceActive(): Boolean =
        JancarMediaSourceClient.isBluetoothMusicSource(JancarMediaSourceClient.source.value)

    private fun paqueteBluetoothSinControlador(): String =
        paquetePreferido?.takeIf(JancarAppCatalog::isNativeBluetoothSourcePackage) ?: "com.jancar.bluetooth"

    private fun radioUsaSkip(): Boolean {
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
        // FIX-THREAD-CONFINEMENT: publicarEstado() se ejecuta en Main, igual que los callbacks
        // de MusicSessionConnectionController y los getters que invoca la UI. Así el estado mutable
        // compartido entero (controladorActivo, sourceProfileResolver, ultimo*Radio*, lastRegex*, albumArt, radioDetector)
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

    private fun onSessionControllerChanged(nuevo: MediaController?) {
        synchronized(publicationLock) {
            playbackContextRevision++
            optimisticPlayPause.reset()
            optimisticRollbackJob?.cancel()
            optimisticRollbackJob = null
            albumArt.reset()
        }
        nextTrackPublicationCache.clear()
        _nextTrack.value = null
        invalidatePerfilCache()
        stateBuilder.reset()
        playbackSnapshotResolver.reset()
        radioDetector.reset()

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
        autoResumeController.evaluate(autoResumeSession(nuevo))

        nuevo?.packageName?.let {
            precargarNombreApp(it)
            precargarNombreApp(paqueteVisualParaSesion(it))
        }
        JancarMediaSourceClient.captureSnapshot()
        requestUpdate()
    }

    private fun publishNextTrack(controller: MediaController?, queueChanged: Boolean = false) {
        if (controller == null) {
            nextTrackPublicationCache.clear()
            _nextTrack.value = null
            return
        }
        if (esRadioActiva()) {
            nextTrackPublicationCache.clear()
            _nextTrack.value = null
            return
        }

        val metadata = controller.metadata
        val playbackState = controller.playbackState
        val current = CurrentTrack(
            activeQueueItemId = playbackState?.activeQueueItemId?.takeIf { it >= 0L },
            mediaId = metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty(),
            title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        )
        _nextTrack.value = nextTrackPublicationCache.resolve(
            sessionToken = controller.sessionToken,
            current = current,
            queueChanged = queueChanged
        ) {
            controller.queue.orEmpty().map { item ->
                QueueTrack(
                    queueId = item.queueId,
                    mediaId = item.description.mediaId.orEmpty(),
                    title = item.description.title?.toString().orEmpty(),
                    artist = item.description.subtitle?.toString().orEmpty()
                )
            }
        }
    }

    private fun autoResumeSession(ctrl: MediaController?): MusicAutoResumeSession? {
        ctrl ?: return null
        val isPlayingOrBuffering = isSesionActiva(ctrl)
        val isNativeRadio = fuenteEsRadioNativa(ctrl.packageName) ||
            JancarAppCatalog.isNativeRadioPackage(ctrl.packageName)
        val playAllowed = AutoResumePolicy.shouldResume(
            autoResumeEnabled = profilePrefs.getBoolean(Prefs.Key.AUTO_RESUME, Prefs.Default.AUTO_RESUME),
            launchRequested = true,
            packageName = ctrl.packageName,
            isPlayingOrBuffering = isPlayingOrBuffering,
            isNativeRadio = isNativeRadio
        )
        return MusicAutoResumeSession(
            packageName = ctrl.packageName,
            playingOrBuffering = isPlayingOrBuffering,
            playAllowed = playAllowed,
            radioActive = esRadioActiva(),
            requestPlay = { ctrl.transportControls.play() }
        )
    }

    private fun precargarNombreApp(packageName: String) {
        if (!scope.isActive) return
        val generation = lifecycleGeneration.get()
        packageMetadataResolver.preload(packageName, generation) {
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
            radioActiveNative = JancarMediaSourceClient.isRadioActive,
            bluetoothActiveNative = isBluetoothSourceActive()
        )
    }

    private fun localOemMetadata(controllerPackage: String?): JancarMediaSourceClient.MediaMetadataSnapshot? =
        JancarMediaSourceClient.metadata.value.takeIf {
            OemLocalMusic.applies(JancarMediaSourceClient.source.value, controllerPackage) &&
                it.mediaType == MediaSourceCatalog.SOURCE_MUSIC
        }

    private fun publicarEstado(generation: Long) {
        if (generation != lifecycleGeneration.get()) return
        synchronizePlaybackContext()
        val ctrl = controladorActivo
        val localMetadata = localOemMetadata(ctrl?.packageName)
        if (localMetadata != null) {
            playbackSnapshotResolver.reset()
            albumArt.reset()
            statePublisher.publishWithoutController(generation,
                OemLocalMusic.state(localMetadata, playbackContextRevision), OemLocalMusic.PACKAGE_NAME,
                oemAlbumArt.artwork(localMetadata, scope))
            return
        }
        oemAlbumArt.reset()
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
        val c = compatController
        val actions = c?.playbackState?.actions ?: playbackState?.actions ?: 0L
        val snapshot = playbackSnapshotResolver.resolve(
            MusicPlaybackSnapshotResolver.Input(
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
                originalArtistRaw = artistRaw,
                fallbackArtist = obtenerNombreArtista(
                    ctrl.packageName, artistRaw, albumArtistRaw, perfil
                ),
                position = playbackState?.position ?: 0L,
                playbackSpeed = playbackState?.playbackSpeed ?: 0f,
                positionUpdatedAtMs = playbackState?.lastPositionUpdateTime ?: 0L,
                transportActions = actions,
                shuffleMode = c?.shuffleMode,
                repeatMode = c?.repeatMode,
                nowMs = SystemClock.elapsedRealtime()
            )
        )
        val caratulaRaw = runCatching {
            meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        }.getOrNull()
        synchronized(publicationLock) {
            if (generation != lifecycleGeneration.get()) return
            publicarEstadoControlador(generation, ctrl, perfil, snapshot, caratulaRaw,
                meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty())
        }
    }

    private fun publicarEstadoSinControlador(generation: Long) {
        synchronized(publicationLock) { albumArt.reset() }
        val btSnapshot = JancarBluetoothClient.snapshot.value
        val bluetoothSourceActive = JancarMediaSourceClient.isBluetoothMusicSource(
            JancarMediaSourceClient.source.value
        )
        val bluetoothPreferred = JancarAppCatalog.isNativeBluetoothSourcePackage(paquetePreferido)
        if (bluetoothSourceActive || (bluetoothPreferred && btSnapshot.a2dpConnected == false)) {
            val bluetoothPackage = paqueteBluetoothSinControlador()
            val snapshot = playbackSnapshotResolver.resolve(
                MusicPlaybackSnapshotResolver.Input(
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
                    originalArtistRaw = null,
                    fallbackArtist = "",
                    position = 0L,
                    playbackSpeed = 0f,
                    positionUpdatedAtMs = 0L,
                    transportActions = 0L,
                    shuffleMode = null,
                    repeatMode = null,
                    nowMs = SystemClock.elapsedRealtime()
                )
            )
            val track = snapshot.metadata
            val status = snapshot.playbackStatus
            statePublisher.publishWithoutController(
                generation = generation,
                state = MusicState(
                    playbackContextRevision = playbackContextRevision,
                    titulo = track.title,
                    artista = track.artist,
                    album = track.album,
                    reproduciendo = status == PlaybackStatus.PLAYING,
                    paqueteApp = bluetoothPackage,
                    appName = btSnapshot.connDeviceName.ifBlank { "Bluetooth" },
                    duracion = track.durationMs.coerceAtLeast(0L),
                    playbackStatus = status,
                    metadataOrigin = snapshot.metadataOrigin
                ),
                packageName = bluetoothPackage
            )
            return
        }
        playbackSnapshotResolver.reset()
        val requestedPackage = paquetePreferido.orEmpty()
        val requestedSource = JancarMediaSourceClient.source.value
        val requestedContextRevision = playbackContextRevision
        packageMetadataResolver.resolveFallback(
            requestedPackage = requestedPackage,
            generation = generation
        ) { presentation ->
            if (controladorActivo != null || requestedPackage != paquetePreferido.orEmpty() ||
                requestedSource != JancarMediaSourceClient.source.value ||
                requestedContextRevision != playbackContextRevision ||
                playbackProfileId != profilePrefs.activeProfile || localOemMetadata(null) != null
            ) return@resolveFallback
            val nativeRadioActive = esRadioFmNativaOem()
            statePublisher.publishNoControllerFallback(
                generation = generation,
                state = MusicState(
                    playbackContextRevision = requestedContextRevision,
                    paqueteApp = presentation.packageName,
                    appName = presentation.appName,
                    esRadio = nativeRadioActive,
                    radioUsesSkip = nativeRadioActive
                )
            )
        }
    }

    private fun publicarEstadoControlador(
        generation: Long,
        ctrl: MediaController,
        perfil: MusicAppProfile?,
        snapshot: MusicPlaybackSnapshotResolver.Snapshot,
        caratulaRaw: Bitmap?,
        mediaId: String
    ) {
        // Datos dependientes de Android/OEM resueltos aquí; la combinación pura la hace stateBuilder.
        val track = snapshot.metadata
        val caratulaProcesada = albumArt.scale(caratulaRaw)
        val pkg = ctrl.packageName
        val nativeRadio = JancarRadioClient.snapshot.value.takeIf { fuenteEsRadioNativa(pkg) }

        val result = stateBuilder.build(
            MusicStateBuilder.Inputs(
                titulo = track.title,
                album = track.album,
                artistRaw = snapshot.artistRaw,
                artista = snapshot.artist,
                perfil = perfil,
                packageName = pkg,
                reproduciendo = snapshot.playing,
                caratulaProcesada = caratulaProcesada,
                appName = nombreFuente(pkg),
                paqueteVisual = paqueteVisualParaSesion(pkg),
                duracionRaw = track.durationMs,
                posicion = snapshot.position,
                playbackSpeed = snapshot.playbackSpeed,
                positionUpdatedAtMs = snapshot.positionUpdatedAtMs,
                perfilFallbackEsRadioNativa = perfilPara(pkg)?.esRadioNativa == true,
                nativeRadioStationName = nativeRadio?.stationName.orEmpty(),
                nativeRadioFrequency = nativeRadio?.fmFrequencyLabel.orEmpty(),
                nativeRadioSeeking = nativeRadio?.seeking == true,
                playbackStatus = snapshot.playbackStatus,
                metadataOrigin = snapshot.metadataOrigin,
                shuffleOn = snapshot.shuffleOn,
                repeatMode = snapshot.repeatMode,
                soportaShuffle = snapshot.supportsShuffle,
                soportaRepeat = snapshot.supportsRepeat,
                soportaSeek = snapshot.supportsSeek
            )
        )

        statePublisher.publishController(generation = generation, packageName = pkg, result = result.copy(
            state = result.state.copy(playbackContextRevision = playbackContextRevision,
                mediaId = mediaId.takeIf { snapshot.metadataOrigin == MetadataOrigin.MEDIA_SESSION }.orEmpty())
        ))
    }

    private fun synchronizePlaybackContext(): Boolean {
        val profileId = profilePrefs.activeProfile
        val source = JancarMediaSourceClient.source.value
        if (profileId == playbackProfileId && source == playbackMediaSource) return false
        playbackProfileId = profileId
        playbackMediaSource = source
        playbackContextRevision++
        invalidatePerfilCache()
        return true
    }

    internal fun seekTo(positionMs: Long, expectedState: MusicState): Boolean {
        synchronizePlaybackContext()
        if (expectedState.playbackContextRevision != playbackContextRevision) return false
        // Publication is sampled; validate the live track before dispatching to a replaced session.
        publicarEstado(lifecycleGeneration.get())
        if (expectedState.playbackIdentity() != _state.value.playbackIdentity()) return false
        return seekTo(positionMs)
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
        perfil: MusicAppProfile?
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
        packageMetadataResolver.labelFor(packageName)
}

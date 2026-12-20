package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.artwork.AlbumArtProcessor
import com.ruben.launcherruby.features.music.artwork.OemAlbumArtProcessor
import com.ruben.launcherruby.features.music.artwork.SessionArtworkLoader
import com.ruben.launcherruby.features.music.packageinfo.AndroidMusicPackageBackend
import com.ruben.launcherruby.features.music.packageinfo.AndroidMusicPackageTaskRunner
import com.ruben.launcherruby.features.music.packageinfo.MusicPackageMetadataResolver
import com.ruben.launcherruby.core.notifications.NotificationReceiver
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.playback.MusicOptimisticPlaybackCoordinator
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.SmartLaunchDecision
import com.ruben.launcherruby.features.music.policy.SmartMusicLaunchPolicy
import com.ruben.launcherruby.features.music.queue.MusicNextTrackPublicationCache
import com.ruben.launcherruby.features.music.queue.NextTrack
import com.ruben.launcherruby.features.music.queue.QueueTrack
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.features.music.session.MusicAutoResumeController
import com.ruben.launcherruby.features.music.session.MusicAutoResumeWaitController
import com.ruben.launcherruby.features.music.session.MusicAutoResumeSession
import com.ruben.launcherruby.features.music.session.MusicSessionConnectionController
import com.ruben.launcherruby.features.music.session.MusicSessionSnapshot
import com.ruben.launcherruby.features.music.session.seekAction
import com.ruben.launcherruby.features.music.session.MusicNativeSourceCoordinator
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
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
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong

class MusicManager(
    context: Context,
    // Se comparte el almacén de perfiles para mantener coherencia al cambiar de usuario.
    private val profilePrefs: ProfilePrefsManager
) {

    // Los listeners de proceso nunca deben retener el Context de una Activity.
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
        val shuffleOn: Boolean = false,
        val repeatMode: Int = android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_NONE,
        val soportaShuffle: Boolean = false,
        val soportaRepeat: Boolean = false,
        val soportaSeek: Boolean = false,
        val esRadio: Boolean = false,
        val radioUsesSkip: Boolean = false,
        val playbackContextRevision: Long = 0L,
        val mediaId: String = "",
        val nextTrack: NextTrack? = null
    )

    companion object {
        private const val APP_PACKAGE = "com.ruben.launcherruby"
        private const val NOTIFICATION_RECEIVER_CLASS = "com.ruben.launcherruby.core.notifications.NotificationReceiver"

        private val NOTIFICATION_LISTENER_COMPONENT = ComponentName(
            APP_PACKAGE,
            NOTIFICATION_RECEIVER_CLASS
        )

        private const val AUTO_RESUME_LAUNCH_WINDOW_MS = 30_000L
        private const val AUTO_RESUME_RETRY_INTERVAL_MS = 3_000L
        private const val AUTO_RESUME_MAX_ATTEMPTS = 5
        private const val MUSIC_DIAGNOSTIC_HEARTBEAT_MS = 60_000L
        private const val BLUETOOTH_METADATA_TTL_MS = 5_000L
        private const val MEDIA_ACTION_MIN_INTERVAL_MS = 600L

    }

    private val sourceProfileResolver = MusicSourceProfileResolver()
    private val activeProfileLookup: () -> MusicAppProfile? = ::resolveActiveProfile

    private fun perfilPara(packageName: String): MusicAppProfile? =
        sourceProfileResolver.fallbackProfile(packageName)

    private val radioDetector = RadioMetadataDetector()

    private val stateBuilder = MusicStateBuilder(radioDetector)
    private val stateAssembler = MusicStateAssembler()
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

    private fun sourceInput(packageName: String?, mediaSource: Int = JancarMediaSourceClient.source.value): MediaSourceResolver.Input =
        MediaSourceResolver.input(mediaSource, packageName)

    private fun fuenteNativa(packageName: String?, mediaSource: Int = JancarMediaSourceClient.source.value): MediaSourceResolver.Source =
        sourceProfileResolver.source(sourceInput(packageName, mediaSource))

    private fun fuenteEsRadioNativa(packageName: String?, mediaSource: Int = JancarMediaSourceClient.source.value): Boolean =
        fuenteNativa(packageName, mediaSource) == MediaSourceResolver.Source.NATIVE_RADIO

    private fun nombreFuente(packageName: String, mediaSource: Int = JancarMediaSourceClient.source.value): String = sourceProfileResolver.sourceName(
        source = fuenteNativa(packageName, mediaSource),
        stationName = { JancarRadioClient.snapshot.value.stationName },
        applicationName = { packageMetadataResolver.labelFor(packageName) }
    )

    private fun resolveSessionPackages(ctrlPackage: String, mediaSource: Int = JancarMediaSourceClient.source.value): MusicSessionPackageResolution =
        sourceProfileResolver.resolvePackages(
            controllerPackage = ctrlPackage,
            source = fuenteNativa(ctrlPackage, mediaSource),
            preferredPackage = paquetePreferido,
            preferredNativeRadioPackage = { JancarAppCatalog.preferredNativeRadioPackage(context) }
        )

    private fun paquetePersistibleParaSesion(ctrlPackage: String): String? =
        resolveSessionPackages(ctrlPackage).persistentPackage

    private fun paqueteVisualParaSesion(ctrlPackage: String, mediaSource: Int = JancarMediaSourceClient.source.value): String =
        resolveSessionPackages(ctrlPackage, mediaSource).visualPackage

    private fun perfilActual(): MusicAppProfile? = sourceProfileResolver.currentProfile(
        hasSession = controladorActivo != null,
        resolve = activeProfileLookup
    )

    private fun resolveActiveProfile(): MusicAppProfile? {
        val controller = controladorActivo ?: return null
        val session = sessionConnectionController.snapshot
        return perfilEfectivo(controller.packageName, session.metadata, session.playback)
    }

    private fun invalidatePerfilCache() = sourceProfileResolver.invalidateProfileCache()

    private val packageMetadataResolver = MusicPackageMetadataResolver(
        backend = AndroidMusicPackageBackend(context),
        taskRunner = AndroidMusicPackageTaskRunner { scope },
        isCurrentGeneration = { it == lifecycleGeneration.get() }
    )

    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    private val _artworkPublication = MutableStateFlow(MusicArtworkPublication())
    val artworkPublicationFlow: StateFlow<MusicArtworkPublication> =
        _artworkPublication.asStateFlow()

    private val nextTrackPublicationCache = MusicNextTrackPublicationCache()

    private var scope = CoroutineScope(SupervisorJob() + DispatcherProvider.computation)

    private val updateCoalescer = MusicUpdateCoalescer()

    // Los metadatos RDS frecuentes comparten el scope cancelable de la instancia.
    private var publicationJob: Job? = null

    private val publicationLock = Any()
    private val lifecycleGeneration = AtomicLong(0L)
    @Volatile private var playbackContextRevision = 0L
    @Volatile private var playbackProfileId = profilePrefs.activeProfile
    @Volatile private var playbackMediaSource = JancarMediaSourceClient.source.value
    private val optimisticPlaybackCoordinator = MusicOptimisticPlaybackCoordinator(
        publicationLock = publicationLock,
        scopeProvider = { scope },
        currentGeneration = { lifecycleGeneration.get() },
        nowMs = SystemClock::elapsedRealtime,
        displayedPlaying = { _state.value.reproduciendo },
        emitPlaying = { playing -> _state.update { it.copy(reproduciendo = playing) } }
    )
    private val metadataDiagnostics = MusicMetadataDiagnostics()
    private val statePublisher = MusicStatePublicationController(
        publicationLock = publicationLock,
        currentGeneration = { lifecycleGeneration.get() },
        stateSink = _state,
        publicationSink = _artworkPublication,
        applyOptimism = { state ->
            val displayed = optimisticPlaybackCoordinator.applyOptimism(state.reproduciendo)
            if (displayed == state.reproduciendo) state else state.copy(reproduciendo = displayed)
        },
        currentProfile = { playbackProfileId }, isCurrentContext = { it.playbackContextRevision == playbackContextRevision && playbackProfileId == profilePrefs.activeProfile },
        logMetadataTransition = { packageName, state, revision ->
            if (CanBusDiagnosticLogger.isAcceptingEvents) {
                val token = CanBusDiagnosticLogger.activeSessionToken
                metadataDiagnostics.event(token, packageName, state, revision)?.let {
                    CanBusDiagnosticLogger.log("MUSIC_METADATA elapsedMs=${SystemClock.elapsedRealtime()} $it")
                }
            }
        }
    )

    // El controlador serializa los callbacks Binder en Main.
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
                requestUpdate()
            },
            onPlaybackChanged = { controller ->
                if (nativeSourceCoordinator.automaticPlaybackBlocked()) pauseStandardSession(controller)
                controller?.let(::rememberConfirmedNativeSession)
                invalidatePerfilCache()
                autoResumeController.evaluate(autoResumeSession(controller))
                requestUpdate()
            },
            onQueueChanged = { nextTrackPublicationCache.clear(); requestUpdate() },
            onShuffleChanged = ::requestUpdate,
            onRepeatChanged = ::requestUpdate,
            onSnapshotSeeded = { controller ->
                rememberActiveSession(controller)
                if (nativeSourceCoordinator.automaticPlaybackBlocked()) pauseStandardSession(controller)
                invalidatePerfilCache()
                nextTrackPublicationCache.clear()
                autoResumeController.evaluate(autoResumeSession(controller))
                requestUpdate()
            }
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
            sessionSnapshot = { sessionConnectionController.snapshot },
            onRefreshRequested = ::requestUpdate,
            currentLifecycleGeneration = { lifecycleGeneration.get() },
            currentMediaSource = { JancarMediaSourceClient.source.value },
            currentSessionToken = { controladorActivo?.sessionToken },
            // Sample the live profile when native-radio seek or its Main fallback runs.
            currentProfileId = { profilePrefs.activeProfile }
        ),
        actionMinIntervalMs = MEDIA_ACTION_MIN_INTERVAL_MS,
        nowMs = SystemClock::elapsedRealtime
    )

    private val albumArt = AlbumArtProcessor(onReady = ::requestUpdate)
    private val sessionArtworkLoader by lazy { SessionArtworkLoader(context) }

    private val oemAlbumArt = OemAlbumArtProcessor(::requestUpdate)

    @Volatile private var pendingProfileSelectionRefresh = false
    private var preferredPackageProfileId = profilePrefs.activeProfile
    private var selectionProfileId: String? = null
    private val paquetePreferidoCache = MusicPreferredPackageCache(
        readStored = { profilePrefs.getNullableString(Prefs.Key.MUSICA_PKG_PREF, preferredPackageProfileId) },
        writeStored = { packageName ->
            profilePrefs.putString(Prefs.Key.MUSICA_PKG_PREF, packageName, preferredPackageProfileId)
        }
    )
    var onAutoResumeReady: ((String) -> Unit)? = null
    var onMusicAppOpening: ((String) -> Unit)? = null
    private var pendingAutoResumeReturnPackage: String? = null
    private val autoResumeController = MusicAutoResumeController(
        windowMs = AUTO_RESUME_LAUNCH_WINDOW_MS,
        retryIntervalMs = AUTO_RESUME_RETRY_INTERVAL_MS,
        maxAttempts = AUTO_RESUME_MAX_ATTEMPTS,
        nowMs = SystemClock::elapsedRealtime,
        diagnosticSessionToken = {
            if (CanBusDiagnosticLogger.isAcceptingEvents) {
                CanBusDiagnosticLogger.activeSessionToken
            } else {
                null
            }
        },
        onReady = ::consumeAutoResumeReturn,
        onDiagnostic = CanBusDiagnosticLogger::log,
        diagnosticHeartbeatMs = MUSIC_DIAGNOSTIC_HEARTBEAT_MS,
        onPlayError = { pkg, error ->
            Log.w("MusicManager", "Auto-resume play() failed for $pkg", error)
            if (CanBusDiagnosticLogger.isAcceptingEvents) {
                CanBusDiagnosticLogger.log(
                    "MUSIC_AUTORESUME_PLAY_ERROR pkg=$pkg type=${error.javaClass.simpleName}"
                )
            }
        }
    )
    private val autoResumeWaitController = MusicAutoResumeWaitController(
        controller = autoResumeController,
        scopeProvider = { scope },
        currentSession = { autoResumeSession(controladorActivo) }
    )
    private val nativeSourceCoordinator: MusicNativeSourceCoordinator = MusicNativeSourceCoordinator(
        scopeProvider = { scope },
        isCurrentGeneration = { it == lifecycleGeneration.get() },
        isNativeRadioPackage = JancarAppCatalog::isNativeRadioPackage,
        onSourceChanged = { source ->
            if (JancarMediaSourceClient.isRadioSource(source)) {
                autoResumeWaitController.clear()
                if (!JancarAppCatalog.isNativeRadioPackage(pendingAutoResumeReturnPackage)) cancelAutoResumeReturn()
                pauseStandardSession()
            }
            synchronized(publicationLock) {
                synchronizePlaybackContext()
                pendingProfileSelectionRefresh = false
            }
            invalidatePerfilCache()
            sessionConnectionController.refreshSelection()
            nextTrackPublicationCache.clear()
            requestUpdate()
        },
        onStateRefreshRequested = {
            invalidatePerfilCache()
            requestUpdate()
        },
        onNativeRadioReady = { packageName ->
            autoResumeWaitController.discard(packageName)
            consumeAutoResumeReturn(packageName)
        },
        onNativeRadioContinuityRequired = JancarRadioClient::reopenForContinuity,
        onDiagnostic = CanBusDiagnosticLogger::log,
        onCallActive = {
            cancelPendingAutoResume()
            pauseStandardSession()
        },
        onPowerSessionInvalidated = {
            autoResumeWaitController.clear()
            pendingAutoResumeReturnPackage = null
        }
    )
    private val appLaunchCoordinator = MusicAppLaunchCoordinator(
        selectPackage = { packageName ->
            cancelAutoResumeReturn()
            onMusicAppOpening?.invoke(packageName)
            synchronizePlaybackContext()
            paquetePreferido = packageName
            precargarNombreApp(packageName)
            sessionConnectionController.refreshSelection()
        },
        launchPackage = { packageName ->
            JancarAppCatalog.launch(context, packageName, Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        armAutoResume = ::markAutoResumeLaunch,
        cancelAutoResume = ::cancelPendingAutoResume
    )

    var paquetePreferido: String?
        get() = paquetePreferidoCache.value
        set(value) = synchronized(publicationLock) {
            if (preferredPackageProfileId == profilePrefs.activeProfile) paquetePreferidoCache.value = value
        }

    fun synchronizeActiveProfile() {
        synchronized(publicationLock) {
            val contextChanged = synchronizePlaybackContext()
            val pendingRefresh = pendingProfileSelectionRefresh
            pendingProfileSelectionRefresh = false
            if (!paquetePreferidoCache.reload() && !contextChanged && !pendingRefresh) return
        }
        packageMetadataResolver.clear()
        invalidatePerfilCache()
        sessionConnectionController.refreshSelection()
        requestUpdate()
    }

    fun iniciar() {
        if (sessionConnectionController.isStarted && publicationJob?.isActive == true) return
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + DispatcherProvider.computation)
        val startObservers = publicationJob?.isActive != true
        val generation = if (startObservers) lifecycleGeneration.incrementAndGet() else lifecycleGeneration.get()

        val startFailure = try {
            sessionConnectionController.start()
            null
        } catch (failure: RuntimeException) {
            failure
        }
        // Las fuentes OEM son pasivas e independientes del permiso MediaSession.
        // Mantener sus snapshots y el publicador activos también sin Notification Listener.
        if (startObservers) {
            startPublication(generation)
            nativeSourceCoordinator.start(generation)
        }
        when (startFailure) {
            null -> Unit
            is SecurityException -> {
                // Grant de notification-listener ausente o apuntando a un componente viejo.
                Log.e("MusicManager", "Sin permiso: ${startFailure.message}")
                CanBusDiagnosticLogger.log(
                    "MUSIC_LISTENER_DENIED component=$NOTIFICATION_RECEIVER_CLASS " +
                        "grantOk=${tienePermisoNotificaciones()} msg=${startFailure.message}"
                )
            }
            else -> {
                val failureType = startFailure.javaClass.simpleName.ifBlank { "RuntimeException" }
                Log.e("MusicManager", "Servicio multimedia no disponible: $failureType")
                CanBusDiagnosticLogger.log(
                    "MUSIC_SESSION_UNAVAILABLE type=$failureType"
                )
            }
        }
    }

    fun liberar() {
        lifecycleGeneration.incrementAndGet()
        synchronized(publicationLock) { playbackContextRevision++ }
        publicationJob?.cancel()
        publicationJob = null
        updateCoalescer.clear()
        optimisticPlaybackCoordinator.cancelRollback()
        autoResumeWaitController.clear()
        packageMetadataResolver.clear()
        nativeSourceCoordinator.stop()
        onAutoResumeReady = null
        onMusicAppOpening = null
        pendingAutoResumeReturnPackage = null
        nextTrackPublicationCache.clear()

        sessionConnectionController.stop()

        scope.cancel()

        synchronized(publicationLock) {
            statePublisher.clear()
            stateBuilder.reset()
            playbackSnapshotResolver.reset()
            optimisticPlaybackCoordinator.reset()
            metadataDiagnostics.clearLastEvent()
            albumArt.reset()
            oemAlbumArt.reset()
            invalidatePerfilCache()
            radioDetector.reset()
        }
    }

    fun togglePlayPause() {
        val ctrl = controladorActivo
        if (ctrl != null) {
            optimisticPlaybackCoordinator.togglePlayPause(transportController::togglePlayPause)
        } else {
            getPaqueteActivo()?.let { pkg ->
                seleccionarApp(pkg)
            }
        }
    }

    fun toggleShuffle() = transportController.toggleShuffle()

    fun cicloRepeat() = transportController.cycleRepeat()

    // Solo la FM OEM usa Binder/FmService; las radios de terceros mantienen MediaSession.
    private fun esRadioFmNativaOem(): Boolean = activeSource().nativeRadio

    private fun activeSource(): MusicSourceProfileResolver.ActiveSource = sourceProfileResolver.activeSource(
        mediaSource = JancarMediaSourceClient.source.value,
        controllerPackage = controladorActivo?.packageName,
        preferredPackage = paquetePreferido,
        profile = perfilActual(),
        preferredNativeRadioPackage = { JancarAppCatalog.preferredNativeRadioPackage(context) }
    )

    fun siguiente() = transportController.next(
        isRadioActive = esRadioActiva(),
        isNativeRadio = esRadioFmNativaOem(),
        radioUsesSkip = perfilActual()?.usaSkipParaEmisora == true
    )

    fun anterior() = transportController.previous(
        isRadioActive = esRadioActiva(),
        isNativeRadio = esRadioFmNativaOem(),
        radioUsesSkip = perfilActual()?.usaSkipParaEmisora == true
    )

    fun seleccionarApp(paquete: String): Boolean =
        appLaunchCoordinator.launch(paquete, MusicAppLaunchMode.AUTO_RESUME)

    fun abrirAppManualmente(paquete: String): Boolean =
        appLaunchCoordinator.launch(paquete, MusicAppLaunchMode.MANUAL_OPEN)

    private fun startAutoResumeIfAllowed(packageName: String, armAutoReturn: Boolean) {
        if (nativeSourceCoordinator.automaticPlaybackBlocked(JancarAppCatalog.isNativeRadioPackage(packageName))) {
            cancelPendingAutoResume()
            return
        }
        if (nativeSourceCoordinator.powerSessionRevision() == null) return
        if (armAutoReturn) {
            cancelAutoResumeReturn()
            pendingAutoResumeReturnPackage = packageName
        }
        val nowMs = SystemClock.elapsedRealtime()
        nativeSourceCoordinator.recordNativeRadioLaunch(packageName, nowMs)
        val handledByRadioReturn = armAutoReturn && nativeSourceCoordinator.armNativeRadioAutoReturn(packageName, nowMs)
        if (!handledByRadioReturn && (armAutoReturn || !JancarAppCatalog.isNativeRadioPackage(packageName))) {
            val autoResumeEnabled = profilePrefs.getBoolean(Prefs.Key.AUTO_RESUME, Prefs.Default.AUTO_RESUME)
            if (!armAutoReturn && !autoResumeEnabled) return
            autoResumeController.mark(packageName)
            autoResumeWaitController.ensureRunning()
            autoResumeController.evaluate(autoResumeSession(controladorActivo))
        }
    }

    fun markAutoResumeLaunch(packageName: String) =
        startAutoResumeIfAllowed(packageName, armAutoReturn = true)

    fun cancelAutoResumeReturn() {
        pendingAutoResumeReturnPackage = null
        nativeSourceCoordinator.cancelNativeRadioAutoReturn()
    }

    fun cancelPendingAutoResume() {
        autoResumeWaitController.clear()
        cancelAutoResumeReturn()
    }

    private fun consumeAutoResumeReturn(packageName: String) {
        if (pendingAutoResumeReturnPackage != packageName) return
        pendingAutoResumeReturnPackage = null
        onAutoResumeReady?.invoke(packageName)
    }

    // Startup owns its return mode and second app; playback readiness must not return early.
    fun markStartupAutoLaunch(packageName: String) =
        startAutoResumeIfAllowed(packageName, armAutoReturn = false)

    fun tryResumePackageInBackground(packageName: String): Boolean {
        if (nativeSourceCoordinator.automaticPlaybackBlocked()) return false
        val powerRevision = nativeSourceCoordinator.powerSessionRevision() ?: return false
        val ctrl = controladorActivo ?: return false
        if (ctrl.packageName != packageName) return false
        if (isSesionActiva(ctrl)) return true
        val actions = sessionConnectionController.snapshot.playback?.actions ?: return false
        if (actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) == 0L) return false
        return runCatching {
            if (nativeSourceCoordinator.automaticPlaybackBlocked() || nativeSourceCoordinator.powerSessionRevision() != powerRevision) return false
            ctrl.transportControls.play()
            // play() no confirma reproducción; Home comprueba la sesión tras un plazo breve.
            true
        }.getOrDefault(false)
    }

    fun isPackagePlaybackActive(packageName: String): Boolean =
        controladorActivo?.let { it.packageName == packageName && isSesionActiva(it) } == true

    fun isPackagePlayingOrActive(packageName: String, isAudioActive: Boolean): Boolean {
        if (JancarAppCatalog.isNativeRadioPackage(packageName)) {
            val power = JancarMcuEventMonitor.state.value
            if (power.powerAwake && JancarMediaSourceClient.snapshot.value.isCurrentRadio(
                    SystemClock.elapsedRealtime(), power.powerRevision
                )
            ) return true
        }
        val s = _state.value
        val ctrl = controladorActivo
        val isCtrlPlaying = sessionConnectionController.snapshot.playback?.state == PlaybackState.STATE_PLAYING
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

    fun getPaqueteActivo(): String? = activeSource().packageName

    fun estaReproduciendo(): Boolean {
        if (_state.value.metadataOrigin == MetadataOrigin.OEM_LOCAL) return _state.value.reproduciendo
        val ctrl = controladorActivo ?: return _state.value.reproduciendo || esRadioFmNativaOem()
        val estado = sessionConnectionController.playbackFor(ctrl)?.state ?: return esRadioFmNativaOem()
        val perfil = perfilActual()
        return estado == PlaybackState.STATE_BUFFERING ||
            (perfil?.estadosReproduciendo?.contains(estado) ?: (estado == PlaybackState.STATE_PLAYING))
    }

    fun esRadioActiva(): Boolean = activeSource().radio

    private fun isBluetoothSourceActive(): Boolean =
        JancarMediaSourceClient.isBluetoothMusicSource(JancarMediaSourceClient.source.value)

    private fun radioUsaSkip(): Boolean {
        return esRadioFmNativaOem() || perfilActual()?.usaSkipParaEmisora == true
    }

    fun diagnosticoFuente(): String {
        val activo = controladorActivo
        return "pref=${paquetePreferido ?: "--"} activo=${activo?.packageName ?: "--"} " +
            "pbState=${sessionConnectionController.snapshot.playback?.state ?: -99} " +
            "esRadio=${esRadioActiva()} usaSkip=${radioUsaSkip()} " +
            "perfilEsRadio=${perfilActual()?.esRadio == true} " +
            "status=${_state.value.playbackStatus} metadata=${_state.value.metadataOrigin}"
    }

    fun tienePermisoNotificaciones(): Boolean =
        // Un grant al paquete con una clase antigua no autoriza el componente actual.
        NotificationReceiver.isAccessGranted(context)

    // shortcut: sesión global 0 en Android 9/10; usar sesión real al soportar Android 11+.
    fun getAudioSessionId(): Int = 0

    private fun startPublication(generation: Long) {
        publicationJob?.cancel()
        // Resolve on Main with session callbacks; continuous RDS still publishes every window.
        publicationJob = scope.launch(DispatcherProvider.main) {
            updateCoalescer.collect { publicarEstado(generation) }
        }
    }

    private fun requestUpdate() { updateCoalescer.request() }

    private fun onSessionControllerChanged(nuevo: MediaController?) {
        synchronized(publicationLock) {
            playbackContextRevision++
            optimisticPlaybackCoordinator.onContextChanged()
            albumArt.reset()
        }
        nextTrackPublicationCache.clear()
        invalidatePerfilCache()
        stateBuilder.reset()
        playbackSnapshotResolver.reset()
        radioDetector.reset()

        nuevo?.let(::rememberActiveSession)
        if (nativeSourceCoordinator.automaticPlaybackBlocked()) pauseStandardSession(nuevo)
        autoResumeController.evaluate(autoResumeSession(nuevo))

        nuevo?.packageName?.let {
            precargarNombreApp(it)
            precargarNombreApp(paqueteVisualParaSesion(it))
        }
        JancarMediaSourceClient.captureSnapshot()
        requestUpdate()
    }

    private fun rememberActiveSession(controller: MediaController) {
        if (!isSesionActiva(controller)) return
        if (JancarMediaSourceClient.isRadioActive && !fuenteEsRadioNativa(controller.packageName)) return
        synchronized(publicationLock) {
            synchronizePlaybackContext()
            val resolved = paquetePersistibleParaSesion(controller.packageName) ?: return
            if (selectionProfileId == preferredPackageProfileId && resolved != paquetePreferido) {
                paquetePreferido = resolved
            }
        }
    }

    private fun rememberConfirmedNativeSession(controller: MediaController) {
        when (fuenteNativa(controller.packageName)) {
            MediaSourceResolver.Source.NATIVE_RADIO, MediaSourceResolver.Source.NATIVE_BLUETOOTH ->
                rememberActiveSession(controller)
            else -> Unit
        }
    }

    private fun resolveNextTrack(
        controller: MediaController, metadata: MediaMetadata?, playbackState: PlaybackState?,
        queue: List<QueueTrack>
    ): NextTrack? {
        if (esRadioActiva()) {
            nextTrackPublicationCache.clear()
            return null
        }
        return nextTrackPublicationCache.resolve(
            controller.sessionToken,
            stateAssembler.currentTrack(metadata, playbackState)
        ) { queue }
    }

    private fun pauseStandardSession(controller: MediaController? = controladorActivo) {
        controller?.takeIf { sourceProfileResolver.isStandardSessionPackage(it.packageName) }?.let { ctrl ->
            runCatching {
                val state = sessionConnectionController.playbackFor(ctrl)?.state
                if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                    ctrl.transportControls.pause()
                }
            }
        }
    }

    private fun autoResumeSession(ctrl: MediaController?): MusicAutoResumeSession? {
        if (nativeSourceCoordinator.automaticPlaybackBlocked()) return null
        ctrl ?: return null
        val powerRevision = nativeSourceCoordinator.powerSessionRevision() ?: return null
        val isPlayingOrBuffering = isSesionActiva(ctrl)
        val isNativeRadio = fuenteEsRadioNativa(ctrl.packageName) ||
            JancarAppCatalog.isNativeRadioPackage(ctrl.packageName)
        val autoResumeEnabled = profilePrefs.getBoolean(Prefs.Key.AUTO_RESUME, Prefs.Default.AUTO_RESUME)
        val playAllowed = autoResumeEnabled && !isPlayingOrBuffering && !isNativeRadio &&
            ctrl.packageName.isNotBlank()
        return MusicAutoResumeSession(
            packageName = ctrl.packageName,
            playingOrBuffering = isPlayingOrBuffering,
            playAllowed = playAllowed,
            radioActive = esRadioActiva(),
            requestPlay = {
                if (!nativeSourceCoordinator.automaticPlaybackBlocked() && nativeSourceCoordinator.powerSessionRevision() == powerRevision) ctrl.transportControls.play()
            }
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
        val estado = sessionConnectionController.playbackFor(controller)?.state
        return estado == PlaybackState.STATE_PLAYING || estado == PlaybackState.STATE_BUFFERING
    }

    private fun seleccionarSesionActiva(controllers: List<MediaController>): MediaController? =
        synchronized(publicationLock) {
            selectionProfileId = preferredPackageProfileId
            sourceProfileResolver.selectSession(
                controllers = controllers,
                preferredPackage = paquetePreferido,
                radioActiveNative = JancarMediaSourceClient.isRadioActive,
                bluetoothActiveNative = isBluetoothSourceActive(),
                isActive = ::isSesionActiva
            )
        }

    private fun localOemMetadata(controllerPackage: String?): JancarMediaSourceClient.MediaMetadataSnapshot? =
        JancarMediaSourceClient.metadata.value.takeIf {
            fuenteNativa(controllerPackage) == MediaSourceResolver.Source.NATIVE_LOCAL &&
                it.mediaType == MediaSourceCatalog.SOURCE_MUSIC
        }

    private fun publicarEstado(generation: Long) = publicarEstado(generation, sessionConnectionController.snapshot)

    private fun publicarEstado(generation: Long, session: MusicSessionSnapshot) {
        if (generation != lifecycleGeneration.get()) return
        val refreshProfileSelection = synchronized(publicationLock) {
            synchronizePlaybackContext()
            val pending = pendingProfileSelectionRefresh
            if (pending) pendingProfileSelectionRefresh = false
            pending
        }
        val previousController = controladorActivo
        if (refreshProfileSelection) {
            sessionConnectionController.refreshSelection()
            if (controladorActivo !== previousController) return
        }
        val ctrl = controladorActivo
        val localMetadata = localOemMetadata(ctrl?.packageName)
        if (localMetadata != null) {
            playbackSnapshotResolver.reset()
            albumArt.reset()
            statePublisher.publish(generation,
                OemLocalMusic.state(localMetadata, playbackContextRevision), OemLocalMusic.PACKAGE_NAME,
                oemAlbumArt.artwork(localMetadata, scope))
            return
        }
        oemAlbumArt.reset()
        if (ctrl == null) {
            publicarEstadoSinControlador(generation)
            return
        }

        val meta          = session.metadata
        val playbackState = session.playback
        val perfil        = if (session === sessionConnectionController.snapshot) {
            perfilActual()
        } else {
            invalidatePerfilCache()
            perfilEfectivo(ctrl.packageName, meta, playbackState)
        }
        val sampledSource = JancarMediaSourceClient.source.value
        val btSnapshot = JancarBluetoothClient.snapshot.value
        val snapshot = playbackSnapshotResolver.resolve(stateAssembler.sessionInput(
            metadata = meta,
            playback = playbackState,
            source = MediaSourceResolver.input(sampledSource, ctrl.packageName),
            bluetooth = btSnapshot,
            profile = perfil,
            applicationName = { packageMetadataResolver.labelFor(ctrl.packageName) },
            transportActions = session.actions ?: 0L,
            shuffleMode = session.shuffle,
            repeatMode = session.repeat,
            nowMs = SystemClock.elapsedRealtime()
        ))
        synchronized(publicationLock) {
            if (generation != lifecycleGeneration.get() ||
                sampledSource != playbackMediaSource ||
                sampledSource != JancarMediaSourceClient.source.value
            ) return
            publicarEstadoControlador(generation, ctrl, perfil, snapshot,
                meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty(),
                if (snapshot.metadataOrigin == MetadataOrigin.MEDIA_SESSION) resolveNextTrack(ctrl, meta, playbackState, session.queue) else null,
                meta,
                sampledSource)
        }
    }

    private fun publicarEstadoSinControlador(generation: Long) {
        synchronized(publicationLock) { albumArt.reset() }
        val active = activeSource()
        if (active.nativeRadio) {
            playbackSnapshotResolver.reset()
            statePublisher.publishNoControllerFallback(
                generation = generation,
                state = stateAssembler.nativeRadioFallbackState(
                    JancarRadioClient.snapshot.value,
                    active.packageName,
                    playbackContextRevision
                )
            )
            return
        }
        val btSnapshot = JancarBluetoothClient.snapshot.value
        val bluetoothSourceActive = isBluetoothSourceActive()
        val bluetoothPreferred = JancarAppCatalog.isNativeBluetoothSourcePackage(paquetePreferido)
        if (bluetoothSourceActive || (bluetoothPreferred && btSnapshot.a2dpConnected == false)) {
            val bluetoothPackage = sourceProfileResolver.bluetoothPackage(paquetePreferido)
            val snapshot = playbackSnapshotResolver.resolve(stateAssembler.bluetoothInput(
                sourceActive = bluetoothSourceActive,
                bluetooth = btSnapshot,
                nowMs = SystemClock.elapsedRealtime()
            ))
            statePublisher.publish(
                generation = generation,
                state = stateAssembler.bluetoothFallbackState(snapshot, btSnapshot, bluetoothPackage, playbackContextRevision),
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
            statePublisher.publishNoControllerFallback(
                generation = generation,
                state = MusicState(
                    playbackContextRevision = requestedContextRevision,
                    paqueteApp = presentation.packageName,
                    appName = presentation.appName
                )
            )
        }
    }

    private fun publicarEstadoControlador(
        generation: Long,
        ctrl: MediaController,
        perfil: MusicAppProfile?,
        snapshot: MusicPlaybackSnapshotResolver.Snapshot,
        mediaId: String,
        nextTrack: NextTrack?,
        sampledMetadata: MediaMetadata?,
        sampledSource: Int
    ) {
        val profileId = profilePrefs.activeProfile
        val revision = playbackContextRevision
        val caratulaProcesada = albumArt.sessionArtwork(
            metadata = sampledMetadata.takeUnless {
                snapshot.metadataOrigin == MetadataOrigin.OEM_BLUETOOTH ||
                    snapshot.metadataOrigin == MetadataOrigin.CACHE ||
                    (snapshot.metadataOrigin == MetadataOrigin.NONE &&
                        JancarMediaSourceClient.isBluetoothMusicSource(sampledSource))
            },
            scope = scope,
            allowUriFallback = snapshot.metadataOrigin == MetadataOrigin.MEDIA_SESSION
        ) { candidates ->
            sessionArtworkLoader.load(profileId, revision, candidates)
        }
        val pkg = ctrl.packageName
        val nativeRadio = JancarRadioClient.snapshot.value.takeIf { fuenteEsRadioNativa(pkg, sampledSource) }
        val result = stateBuilder.build(stateAssembler.stateInputs(
            snapshot = snapshot,
            profile = perfil,
            packageName = pkg,
            artwork = caratulaProcesada,
            appName = nombreFuente(pkg, sampledSource),
            visualPackage = paqueteVisualParaSesion(pkg, sampledSource),
            fallbackNativeRadio = perfilPara(pkg)?.esRadioNativa == true,
            nativeRadio = nativeRadio
        ))

        statePublisher.publish(
            generation = generation,
            packageName = pkg,
            state = result.state.copy(playbackContextRevision = revision,
                mediaId = mediaId.takeIf { snapshot.metadataOrigin == MetadataOrigin.MEDIA_SESSION }.orEmpty(), nextTrack = nextTrack),
            artwork = result.caratula
        )
    }

    private fun synchronizePlaybackContext(): Boolean = synchronized(publicationLock) {
        val profileId = profilePrefs.activeProfile
        val source = JancarMediaSourceClient.source.value
        val profileChanged = profileId != playbackProfileId
        if (!profileChanged && source == playbackMediaSource) return@synchronized false
        playbackProfileId = profileId
        playbackMediaSource = source
        if (profileChanged) {
            preferredPackageProfileId = profileId
            paquetePreferidoCache.reload()
            packageMetadataResolver.clear()
            pendingProfileSelectionRefresh = true
        }
        playbackContextRevision++
        optimisticPlaybackCoordinator.onContextChanged()
        stateBuilder.reset()
        invalidatePerfilCache()
        albumArt.reset()
        true
    }

    private suspend inline fun <T> onMainThread(crossinline block: () -> T): T =
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else withContext(DispatcherProvider.mainImmediate) { block() }

    private class SeekPreflight(
        val ctrl: MediaController,
        val contextRevision: Long,
        val powerRevision: Long,
        val generation: Long,
        val profile: String,
        val source: Int,
        @Volatile var sessionRevision: Long,
        val callbackSequence: Long
    )

    internal suspend fun seekTo(positionMs: Long, expectedState: MusicState): Boolean {
        val connection = sessionConnectionController
        val preflight = onMainThread {
            synchronizePlaybackContext()
            val contextRevision = expectedState.playbackContextRevision
            if (contextRevision != playbackContextRevision) return@onMainThread null
            val ctrl = controladorActivo ?: return@onMainThread null
            val power = JancarMcuEventMonitor.state.value
            if (!power.powerAwake) return@onMainThread null
            SeekPreflight(
                ctrl = ctrl, contextRevision = contextRevision, powerRevision = power.powerRevision,
                generation = lifecycleGeneration.get(), profile = playbackProfileId, source = playbackMediaSource,
                sessionRevision = connection.seekRevision, callbackSequence = connection.currentCallbackSequence()
            )
        } ?: return false
        fun isCurrent(): Boolean {
            val livePower = JancarMcuEventMonitor.state.value
            return preflight.generation == lifecycleGeneration.get() &&
                preflight.sessionRevision == connection.seekRevision &&
                preflight.ctrl === connection.activeController &&
                preflight.contextRevision == playbackContextRevision &&
                profilePrefs.activeProfile == preflight.profile &&
                JancarMediaSourceClient.source.value == preflight.source &&
                livePower.powerAwake && livePower.powerRevision == preflight.powerRevision
        }

        // Publication is sampled; query the live track before sending to the captured controller.
        val live = connection.read { preflight.ctrl.metadata to preflight.ctrl.playbackState } ?: return false
        val command = onMainThread {
            if (!isCurrent()) return@onMainThread null
            val updatedRevision = connection.applyLiveSeekSnapshot(
                preflight.ctrl, preflight.sessionRevision, preflight.callbackSequence, live.first, live.second
            ) ?: return@onMainThread null
            if (updatedRevision != preflight.sessionRevision) {
                preflight.sessionRevision = updatedRevision
                invalidatePerfilCache()
            }
            publicarEstado(preflight.generation)
            val state = _state.value
            if (!isCurrent() || !state.soportaSeek || expectedState.playbackIdentity() != state.playbackIdentity()) {
                return@onMainThread null
            }
            // Capture the validated session's controls in the same Main turn as state.soportaSeek check.
            transportController.prepareSeek(positionMs, state.duracion)
        } ?: return false
        val job = currentCoroutineContext()[Job]
        return transportController.dispatchSeek(command) { send ->
            connection.read {
                job?.isActive != false && isCurrent() && preflight.ctrl.playbackState.seekAction() != 0L && send()
            } == true
        }
    }
}

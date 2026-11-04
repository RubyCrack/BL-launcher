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
import com.ruben.launcherruby.features.music.policy.AutoResumePolicy
import com.ruben.launcherruby.features.music.policy.BackgroundMusicResumePolicy
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.NotificationAccessPolicy
import com.ruben.launcherruby.features.music.playback.MusicOptimisticPlaybackCoordinator
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.SmartLaunchDecision
import com.ruben.launcherruby.features.music.policy.SmartMusicLaunchPolicy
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

    private fun sourceInput(packageName: String?): MediaSourceResolver.Input =
        MediaSourceResolver.input(JancarMediaSourceClient.source.value, packageName)

    private fun fuenteNativa(packageName: String?): MediaSourceResolver.Source =
        sourceProfileResolver.source(sourceInput(packageName))

    private fun fuenteEsRadioNativa(packageName: String?): Boolean =
        fuenteNativa(packageName) == MediaSourceResolver.Source.NATIVE_RADIO

    private fun nombreFuente(packageName: String): String = sourceProfileResolver.sourceName(
        source = fuenteNativa(packageName),
        stationName = { JancarRadioClient.snapshot.value.stationName },
        applicationName = { obtenerNombreApp(packageName) }
    )

    /** Normaliza el proxy OEM al paquete de radio antes de persistirlo. */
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
    private var playbackContextRevision = 0L
    private var playbackProfileId = profilePrefs.activeProfile
    private var playbackMediaSource = JancarMediaSourceClient.source.value
    private val optimisticPlaybackCoordinator = MusicOptimisticPlaybackCoordinator(
        publicationLock = publicationLock,
        scopeProvider = { scope },
        currentGeneration = { lifecycleGeneration.get() },
        nowMs = SystemClock::elapsedRealtime,
        displayedPlaying = { _state.value.reproduciendo },
        emitPlaying = { playing -> _state.update { it.copy(reproduciendo = playing) } }
    )
    private val statePublisher = MusicStatePublicationController(
        publicationLock = publicationLock,
        currentGeneration = { lifecycleGeneration.get() },
        stateSink = _state,
        publicationSink = _artworkPublication,
        applyOptimism = { state ->
            val displayed = optimisticPlaybackCoordinator.applyOptimism(state.reproduciendo)
            if (displayed == state.reproduciendo) state else state.copy(reproduciendo = displayed)
        },
        logMetadataTransition = ::logMetadataTransition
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
                resetSessionArtwork()
                invalidatePerfilCache()
                autoResumeController.evaluate(autoResumeSession(controller))
                requestUpdate()
            },
            onPlaybackChanged = { controller ->
                if (nativeSourceCoordinator.automaticPlaybackBlocked()) pauseStandardSession(controller)
                invalidatePerfilCache()
                autoResumeController.evaluate(autoResumeSession(controller))
                requestUpdate()
            },
            onQueueChanged = { nextTrackPublicationCache.clear(); requestUpdate() },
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
            // Sample the live profile when native-radio seek or its Main fallback runs.
            currentProfileId = { profilePrefs.activeProfile }
        ),
        actionMinIntervalMs = MEDIA_ACTION_MIN_INTERVAL_MS,
        nowMs = SystemClock::elapsedRealtime
    )

    private val albumArt = AlbumArtProcessor(onReady = ::requestUpdate)
    private val sessionArtworkLoader by lazy { SessionArtworkLoader(context) }
    private var albumArtMetadata: MediaMetadata? = null

    private fun resetSessionArtwork() {
        albumArtMetadata = null
        albumArt.reset()
    }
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
    var onMusicAppOpening: ((String) -> Unit)? = null
    private var pendingAutoResumeReturnPackage: String? = null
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
        onReady = ::consumeAutoResumeReturn,
        onDiagnostic = CanBusDiagnosticLogger::log,
        diagnosticHeartbeatMs = MUSIC_DIAGNOSTIC_HEARTBEAT_MS
    )
    private val autoResumeWaitController = MusicAutoResumeWaitController(
        controller = autoResumeController,
        scopeProvider = { scope },
        currentSession = { autoResumeSession(controladorActivo) }
    )
    private var lastMetadataDiagnostic: String? = null
    private var metadataDiagnosticToken = -1L
    private var metadataDiagnosticEvents = 0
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
            synchronizePlaybackContext()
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
        set(value) { paquetePreferidoCache.value = value }

    fun synchronizeActiveProfile() {
        val contextChanged = synchronizePlaybackContext()
        if (!paquetePreferidoCache.reload() && !contextChanged) return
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

        val result = MusicSessionStartGuard.run(sessionConnectionController::start)
        // Las fuentes OEM son pasivas e independientes del permiso MediaSession.
        // Mantener sus snapshots y el publicador activos también sin Notification Listener.
        if (startObservers) {
            startPublication(generation)
            nativeSourceCoordinator.start(generation)
        }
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
            lastMetadataDiagnostic = null
            resetSessionArtwork()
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

    fun toggleShuffle() {
        transportController.toggleShuffle()
    }

    fun cicloRepeat() {
        transportController.cycleRepeat()
    }

    fun seekTo(positionMs: Long): Boolean {
        return transportController.seekTo(
            positionMs = positionMs,
            durationMs = _state.value.duracion,
            ignoreDuration = perfilActual()?.ignorarDuracion == true
        )
    }

    // Solo la FM OEM usa Binder/FmService; las radios de terceros mantienen MediaSession.
    private fun esRadioFmNativaOem(): Boolean = activeSource().nativeRadio

    private fun activeSource(): MusicSourceProfileResolver.ActiveSource = sourceProfileResolver.activeSource(
        mediaSource = JancarMediaSourceClient.source.value,
        controllerPackage = controladorActivo?.packageName,
        preferredPackage = paquetePreferido,
        profile = perfilActual(),
        preferredNativeRadioPackage = { JancarAppCatalog.preferredNativeRadioPackage(context) }
    )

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
        if (nativeSourceCoordinator.automaticPlaybackBlocked(JancarAppCatalog.isNativeRadioPackage(packageName))) { cancelPendingAutoResume(); return }
        if (nativeSourceCoordinator.powerSessionRevision() == null) return
        cancelAutoResumeReturn()
        pendingAutoResumeReturnPackage = packageName
        val nowMs = SystemClock.elapsedRealtime()
        nativeSourceCoordinator.recordNativeRadioLaunch(packageName, nowMs)
        if (!nativeSourceCoordinator.armNativeRadioAutoReturn(packageName, nowMs)) {
            autoResumeController.mark(packageName)
            autoResumeWaitController.ensureRunning()
            autoResumeController.evaluate(autoResumeSession(controladorActivo))
        }
    }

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

    fun markStartupAutoLaunch(packageName: String) {
        if (nativeSourceCoordinator.automaticPlaybackBlocked(JancarAppCatalog.isNativeRadioPackage(packageName))) { cancelPendingAutoResume(); return }
        if (nativeSourceCoordinator.powerSessionRevision() == null) return
        val nowMs = SystemClock.elapsedRealtime()
        nativeSourceCoordinator.recordNativeRadioLaunch(packageName, nowMs)
        // Startup owns its return mode and second app; playback readiness must not return early.
        if (!JancarAppCatalog.isNativeRadioPackage(packageName)) {
            autoResumeController.mark(packageName)
            autoResumeWaitController.ensureRunning()
            autoResumeController.evaluate(autoResumeSession(controladorActivo))
        }
    }

    fun tryResumePackageInBackground(packageName: String): Boolean {
        if (nativeSourceCoordinator.automaticPlaybackBlocked()) return false
        val powerRevision = nativeSourceCoordinator.powerSessionRevision() ?: return false
        val ctrl = controladorActivo ?: return false
        if (ctrl.packageName != packageName) return false
        if (isSesionActiva(ctrl)) return true
        val actions = ctrl.playbackState?.actions ?: return false
        if (!BackgroundMusicResumePolicy.allowsPlayAction(actions)) return false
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

    fun getPaqueteActivo(): String? = activeSource().packageName

    fun estaReproduciendo(): Boolean {
        if (_state.value.metadataOrigin == MetadataOrigin.OEM_LOCAL) return _state.value.reproduciendo
        val ctrl   = controladorActivo ?: return esRadioFmNativaOem()
        val estado = ctrl.playbackState?.state ?: return false
        val perfil = perfilActual()
        return perfil?.estadosReproduciendo?.contains(estado) ?: (estado == PlaybackState.STATE_PLAYING)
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
            "pbState=${activo?.playbackState?.state ?: -99} " +
            "esRadio=${esRadioActiva()} usaSkip=${radioUsaSkip()} " +
            "perfilEsRadio=${perfilActual()?.esRadio == true} " +
            "status=${_state.value.playbackStatus} metadata=${_state.value.metadataOrigin}"
    }

    fun tienePermisoNotificaciones(): Boolean =
        // Un grant al paquete con una clase antigua no autoriza el componente actual.
        NotificationAccessPolicy.isComponentEnabled(
            android.provider.Settings.Secure.getString(
                context.contentResolver, "enabled_notification_listeners"
            ),
            context.packageName,
            NOTIFICATION_RECEIVER_CLASS
        )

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
            resetSessionArtwork()
        }
        nextTrackPublicationCache.clear()
        invalidatePerfilCache()
        stateBuilder.reset()
        playbackSnapshotResolver.reset()
        radioDetector.reset()

        // Una sesión activa abierta fuera del launcher también debe actualizar el dock.
        nuevo?.let { ctrl ->
            val estado = ctrl.playbackState?.state
            val activo = estado == PlaybackState.STATE_PLAYING ||
                    estado == PlaybackState.STATE_BUFFERING
            if (activo && (!JancarMediaSourceClient.isRadioActive || fuenteEsRadioNativa(ctrl.packageName))) {
                // Persistir el proxy OEM haría aparecer Bluetooth al detener la radio nativa.
                paquetePersistibleParaSesion(ctrl.packageName)?.let { persistible ->
                    if (persistible != paquetePreferido) paquetePreferido = persistible
                }
            }
        }
        if (nativeSourceCoordinator.automaticPlaybackBlocked()) pauseStandardSession(nuevo)
        autoResumeController.evaluate(autoResumeSession(nuevo))

        nuevo?.packageName?.let {
            precargarNombreApp(it)
            precargarNombreApp(paqueteVisualParaSesion(it))
        }
        JancarMediaSourceClient.captureSnapshot()
        requestUpdate()
    }

    private fun resolveNextTrack(controller: MediaController, metadata: MediaMetadata?, playbackState: PlaybackState?): NextTrack? {
        if (esRadioActiva()) {
            nextTrackPublicationCache.clear()
            return null
        }

        val current = CurrentTrack(
            activeQueueItemId = playbackState?.activeQueueItemId?.takeIf { it >= 0L },
            mediaId = metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty(),
            title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        )
        return nextTrackPublicationCache.resolve(
            sessionToken = controller.sessionToken,
            current = current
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

    private fun pauseStandardSession(controller: MediaController? = controladorActivo) {
        controller?.takeUnless {
            JancarAppCatalog.isNativeRadioPackage(it.packageName) ||
                JancarAppCatalog.isNativeBluetoothSourcePackage(it.packageName) ||
                JancarAppCatalog.isOemProxySourcePackage(it.packageName)
        }?.let { ctrl -> runCatching {
            val state = ctrl.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) ctrl.transportControls.pause()
        } }
    }

    private fun autoResumeSession(ctrl: MediaController?): MusicAutoResumeSession? {
        if (nativeSourceCoordinator.automaticPlaybackBlocked()) return null
        ctrl ?: return null
        val powerRevision = nativeSourceCoordinator.powerSessionRevision() ?: return null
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
        val estado = controller.playbackState?.state
        return estado == PlaybackState.STATE_PLAYING || estado == PlaybackState.STATE_BUFFERING
    }

    private fun seleccionarSesionActiva(controllers: List<MediaController>): MediaController? {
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
            fuenteNativa(controllerPackage) == MediaSourceResolver.Source.NATIVE_LOCAL &&
                it.mediaType == MediaSourceCatalog.SOURCE_MUSIC
        }

    private fun publicarEstado(generation: Long) {
        if (generation != lifecycleGeneration.get()) return
        synchronizePlaybackContext()
        val ctrl = controladorActivo
        val localMetadata = localOemMetadata(ctrl?.packageName)
        if (localMetadata != null) {
            playbackSnapshotResolver.reset()
            resetSessionArtwork()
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

        val meta          = ctrl.metadata
        val playbackState = ctrl.playbackState
        val perfil        = perfilActual()
        val btSnapshot = JancarBluetoothClient.snapshot.value
        val c = compatController
        val actions = c?.playbackState?.actions ?: playbackState?.actions ?: 0L
        val snapshot = playbackSnapshotResolver.resolve(stateAssembler.sessionInput(
            metadata = meta,
            playback = playbackState,
            source = sourceInput(ctrl.packageName),
            bluetooth = btSnapshot,
            profile = perfil,
            applicationName = { obtenerNombreApp(ctrl.packageName) },
            transportActions = actions,
            shuffleMode = c?.shuffleMode,
            repeatMode = c?.repeatMode,
            nowMs = SystemClock.elapsedRealtime()
        ))
        // Binder can return a new Bitmap on every read; retain artwork until metadata changes.
        val artworkMetadata = albumArtMetadata ?: meta.also { albumArtMetadata = it }
        val caratulaRaw = runCatching {
            artworkMetadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: artworkMetadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        }.getOrNull()
        synchronized(publicationLock) {
            if (generation != lifecycleGeneration.get()) return
            publicarEstadoControlador(generation, ctrl, perfil, snapshot, caratulaRaw,
                meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty(),
                if (snapshot.metadataOrigin == MetadataOrigin.MEDIA_SESSION) resolveNextTrack(ctrl, meta, playbackState) else null)
        }
    }

    private fun publicarEstadoSinControlador(generation: Long) {
        synchronized(publicationLock) { resetSessionArtwork() }
        val active = activeSource()
        if (active.nativeRadio) {
            playbackSnapshotResolver.reset()
            val radio = JancarRadioClient.snapshot.value
            val station = radio.stationName.trim()
            val frequency = radio.fmFrequencyLabel
            statePublisher.publishNoControllerFallback(
                generation = generation,
                state = MusicState(
                    playbackContextRevision = playbackContextRevision,
                    paqueteApp = active.packageName.orEmpty(),
                    appName = "Radio FM",
                    reproduciendo = true,
                    playbackStatus = PlaybackStatus.PLAYING,
                    titulo = station.ifBlank { frequency.ifBlank { "Radio FM" } },
                    artista = if (station.isNotBlank()) frequency else "",
                    esRadio = true,
                    esRadioNativaSinCaratula = true,
                    esCaratulaParaPalette = false,
                    frecuenciaRadio = frequency,
                    radioSeeking = radio.seeking,
                    radioUsesSkip = true
                )
            )
            return
        }
        val btSnapshot = JancarBluetoothClient.snapshot.value
        val bluetoothSourceActive = JancarMediaSourceClient.isBluetoothMusicSource(
            JancarMediaSourceClient.source.value
        )
        val bluetoothPreferred = JancarAppCatalog.isNativeBluetoothSourcePackage(paquetePreferido)
        if (bluetoothSourceActive || (bluetoothPreferred && btSnapshot.a2dpConnected == false)) {
            val bluetoothPackage = sourceProfileResolver.bluetoothPackage(paquetePreferido)
            val snapshot = playbackSnapshotResolver.resolve(stateAssembler.bluetoothInput(
                sourceActive = bluetoothSourceActive,
                bluetooth = btSnapshot,
                nowMs = SystemClock.elapsedRealtime()
            ))
            val track = snapshot.metadata
            val status = snapshot.playbackStatus
            statePublisher.publish(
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
        caratulaRaw: Bitmap?,
        mediaId: String,
        nextTrack: NextTrack?
    ) {
        val profileId = profilePrefs.activeProfile
        val revision = playbackContextRevision
        val uris = if (snapshot.metadataOrigin == MetadataOrigin.MEDIA_SESSION && caratulaRaw == null)
            SessionArtworkLoader.uris(albumArtMetadata) else emptyList()
        val caratulaProcesada = albumArt.artwork(caratulaRaw, scope, uris) { candidates ->
            sessionArtworkLoader.load(profileId, revision, candidates)
        }
        val pkg = ctrl.packageName
        val nativeRadio = JancarRadioClient.snapshot.value.takeIf { fuenteEsRadioNativa(pkg) }
        val result = stateBuilder.build(stateAssembler.stateInputs(
            snapshot = snapshot,
            profile = perfil,
            packageName = pkg,
            artwork = caratulaProcesada,
            appName = nombreFuente(pkg),
            visualPackage = paqueteVisualParaSesion(pkg),
            fallbackNativeRadio = perfilPara(pkg)?.esRadioNativa == true,
            nativeRadio = nativeRadio
        ))

        statePublisher.publish(
            generation = generation,
            packageName = pkg,
            state = result.state.copy(playbackContextRevision = playbackContextRevision,
                mediaId = mediaId.takeIf { snapshot.metadataOrigin == MetadataOrigin.MEDIA_SESSION }.orEmpty(), nextTrack = nextTrack),
            artwork = result.caratula
        )
    }

    private fun synchronizePlaybackContext(): Boolean = synchronized(publicationLock) {
        val profileId = profilePrefs.activeProfile
        val source = JancarMediaSourceClient.source.value
        if (profileId == playbackProfileId && source == playbackMediaSource) return@synchronized false
        playbackProfileId = profileId
        playbackMediaSource = source
        playbackContextRevision++
        optimisticPlaybackCoordinator.onContextChanged()
        invalidatePerfilCache()
        resetSessionArtwork()
        true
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
        if (metadataDiagnosticToken != CanBusDiagnosticLogger.activeSessionToken) {
            metadataDiagnosticToken = CanBusDiagnosticLogger.activeSessionToken
            metadataDiagnosticEvents = 0
            lastMetadataDiagnostic = null
        }
        if (metadataDiagnosticEvents >= 120) return
        val state = _state.value
        val diagnostic = "pkg=${packageName.ifBlank { "--" }} origin=$origin status=$status " +
            "revision=${_artworkPublication.value.source.revision} titlePresent=${state.titulo.isNotBlank()} " +
            "artistPresent=${state.artista.isNotBlank()} nextKnown=${state.nextTrack != null}"
        if (diagnostic == lastMetadataDiagnostic) return
        lastMetadataDiagnostic = diagnostic
        metadataDiagnosticEvents++
        CanBusDiagnosticLogger.log("MUSIC_METADATA elapsedMs=${SystemClock.elapsedRealtime()} $diagnostic")
    }

    private fun obtenerNombreApp(packageName: String): String =
        packageMetadataResolver.labelFor(packageName)
}

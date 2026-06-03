package com.ruben.launcherruby.utils

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

/**
 * MusicManager v4.1 — BlackBird Launcher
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
class MusicManager(private val context: Context) {

    data class AppProfile(
        val esRadio: Boolean = false,
        val nombreMostrable: String? = null,
        val ignorarDuracion: Boolean = false,
        val estadosReproduciendo: Set<Int> = setOf(PlaybackState.STATE_PLAYING),
        val usaSkipParaEmisora: Boolean = false
    )

    data class MusicState(
        val titulo: String = "",
        val artista: String = "",
        val album: String = "",
        val reproduciendo: Boolean = false,
        val paqueteApp: String = "",
        val duracion: Long = 0L,
        val posicion: Long = 0L,
        val esCaratulaParaPalette: Boolean = true
    )

    companion object {
        private const val APP_PACKAGE = "com.ruben.launcherruby"
        private const val NOTIFICATION_RECEIVER_CLASS = "com.ruben.launcherruby.utils.NotificationReceiver"
        private const val MAX_CARATULA_PX = 256
        // Deuda técnica V4: sesión 0 captura audio global en Android 9/10,
        // pero Android 11+ lo restringe. Mantener fallback futuro por sesión real.

        private val NOTIFICATION_LISTENER_COMPONENT = ComponentName(
            APP_PACKAGE,
            NOTIFICATION_RECEIVER_CLASS
        )

        // FIX-BITMAP: Paint precalculado una vez — cero allocations en scaleBitmapIfNeeded().
        // FILTER_BITMAP_FLAG activa el filtro bilineal durante el escalado,
        // equivalente al `filter = true` de createScaledBitmap pero sin la
        // copia intermedia ARGB_8888.
        private val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

        // RectF reutilizable para el drawBitmap de escalado.
        // Acceso exclusivo desde el hilo Default del scope: sin contención.
        private val SCALE_DST_RECT = RectF()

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

        private fun radioApp(nombre: String, usaSkip: Boolean = true) = AppProfile(
            esRadio              = true,
            nombreMostrable      = nombre,
            ignorarDuracion      = true,
            estadosReproduciendo = RADIO_STATES,
            usaSkipParaEmisora   = usaSkip
        )

        // Perfiles estáticos: una sola instanciación para todas las recreaciones.
        private val PERFILES_FALLBACK: Map<String, AppProfile> = mapOf(
            "com.android.car.radio" to radioApp("Radio FM", usaSkip = false),
            "fm.rockfm.radio"       to radioApp("Rock FM"),
            "com.ivoox.app.android" to radioApp("iVoox"),
            "es.cope.android"       to radioApp("COPE"),
            "com.onda.android"      to radioApp("Onda Cero"),
            "es.cadenaser.android"  to radioApp("Cadena SER"),
            "com.mytuner.radio"     to radioApp("myTuner Radio"),
            "com.radio.fmradio"     to radioApp("FM Radio", usaSkip = false),
            "com.jancar.radio"      to radioApp("Radio", usaSkip = false),
            "com.xyauto.radio"      to radioApp("Radio", usaSkip = false),
        )
    }

    // ── Perfiles explícitos ───────────────────────────────────────────────

    private fun perfilPara(packageName: String): AppProfile? = PERFILES_FALLBACK[packageName]

    // ── Detección heurística de radio genérica ────────────────────────────

    private val regexFrecuencia = Regex(
        """^\d{2,3}[.,]\d\s*(FM|AM|MHz|KHz)""",
        RegexOption.IGNORE_CASE
    )

    private fun esRadioGenerica(meta: MediaMetadata?, playbackState: PlaybackState?): Boolean {
        val duracion = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L
        if (duracion > 0L) return false

        val estado = playbackState?.state ?: return false
        if (estado != PlaybackState.STATE_PLAYING &&
            estado != PlaybackState.STATE_BUFFERING) return false

        val titulo  = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""

        if (titulo.contains(regexFrecuencia)) return true
        if (artista.contains(" - ") || titulo.contains(" - ")) return true
        if (titulo.isEmpty() && artista.isEmpty() && duracion <= 0L) return true

        return false
    }

    private var perfilCache: AppProfile? = null

    private fun perfilEfectivo(
        packageName: String,
        meta: MediaMetadata?,
        playbackState: PlaybackState?
    ): AppProfile? {
        perfilPara(packageName)?.let { return it }
        return if (esRadioGenerica(meta, playbackState)) {
            GENERIC_RADIO_PROFILE
        } else null
    }

    private fun perfilActual(): AppProfile? =
        perfilCache ?: controladorActivo?.let { ctrl ->
            perfilEfectivo(ctrl.packageName, ctrl.metadata, ctrl.playbackState)
                .also { perfilCache = it }
        }

    // ─────────────────────────────────────────────────────────────────────

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    }
    private val audioManager: AudioManager by lazy {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    private val _caratula = MutableStateFlow<Bitmap?>(null)
    val caratulaFlow: StateFlow<Bitmap?> = _caratula.asStateFlow()

    private var scope = CoroutineScope(SupervisorJob() + DispatcherProvider.default)

    private val updateSignal = Channel<Unit>(Channel.CONFLATED)

    // FIX-SCOPE: metaDebounceJob ahora se lanza dentro de `scope` en lugar de
    // crear un CoroutineScope huérfano por cada callback de metadatos.
    private var metaDebounceJob: Job? = null
    private var debounceJob: Job?     = null

    private var mediaSessionManager: MediaSessionManager? = null
    private var controladorActivo: MediaController? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var sessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var escuchaActiva = false
    private val profilePrefs = ProfilePrefsManager(context)

    private var ultimoEstadoRadioValido: MusicState? = null
    private var ultimaCaratulaRadioValida: Bitmap? = null
    private var ultimaCaratulaRaw: Bitmap? = null
    private var ultimaCaratulaProcesada: Bitmap? = null
    private var ultimaCaratulaGeneration = -1
    private var ultimaCaratulaWidth = -1
    private var ultimaCaratulaHeight = -1
    private val appLabelCache = HashMap<String, String>()

    var paquetePreferido: String?
        get() = profilePrefs.getNullableString(Prefs.Key.MUSICA_PKG_PREF)
        set(value) {
            if (value.isNullOrBlank()) {
                profilePrefs.remove(Prefs.Key.MUSICA_PKG_PREF)
            } else {
                profilePrefs.putString(Prefs.Key.MUSICA_PKG_PREF, value)
            }
        }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            perfilCache = null
            debounceRequestUpdate()
        }
        override fun onPlaybackStateChanged(state: PlaybackState?) { requestUpdate() }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> pausarPorPerdidaAudioFocus()
            AudioManager.AUDIOFOCUS_GAIN -> Unit
        }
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

        mediaSessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager

        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            conectarSesion(controllers ?: emptyList())
        }
        sessionListener = listener

        try {
            mediaSessionManager?.addOnActiveSessionsChangedListener(
                listener,
                NOTIFICATION_LISTENER_COMPONENT
            )
            conectarSesion(
                mediaSessionManager?.getActiveSessions(NOTIFICATION_LISTENER_COMPONENT) ?: emptyList()
            )
            escuchaActiva = true
            iniciarDebounce()
        } catch (e: SecurityException) {
            Log.e("MusicManager", "Sin permiso: ${e.message}")
        }
    }

    fun liberar() {
        metaDebounceJob?.cancel()
        metaDebounceJob = null
        debounceJob?.cancel()
        debounceJob = null

        abandonarAudioFocus()
        controladorActivo?.unregisterCallback(mediaCallback)
        sessionListener?.let { mediaSessionManager?.removeOnActiveSessionsChangedListener(it) }
        escuchaActiva = false

        // Cerrar el canal antes de cancelar el scope para evitar
        // que consumeAsFlow() lance ClosedReceiveChannelException internamente.
        runCatching { updateSignal.close() }
        scope.cancel()

        _state.value    = MusicState()
        _caratula.value = null
        ultimoEstadoRadioValido   = null
        ultimaCaratulaRadioValida = null
        ultimaCaratulaRaw         = null
        ultimaCaratulaProcesada   = null
        perfilCache               = null
    }

    fun togglePlayPause() {
        val ctrl = controladorActivo
        if (ctrl != null) {
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) ctrl.transportControls.pause()
            else if (solicitarAudioFocus()) ctrl.transportControls.play()
        } else {
            paquetePreferido?.let { pkg ->
                context.packageManager.getLaunchIntentForPackage(pkg)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ?.let { context.startActivity(it) }
            }
        }
    }

    private fun solicitarAudioFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
                .also { audioFocusRequest = it }
            audioManager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonarAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    private fun pausarPorPerdidaAudioFocus() {
        controladorActivo?.transportControls?.pause()
        if (_state.value.reproduciendo) {
            _state.value = _state.value.copy(reproduciendo = false)
        }
    }

    // ── Controles de emisora ──────────────────────────────────────────────

    fun siguienteEmisora() {
        val ctrl   = controladorActivo ?: return
        val perfil = perfilActual()
        if (perfil?.usaSkipParaEmisora == true) {
            ctrl.transportControls.skipToNext()
        } else {
            val intent = Intent("android.intent.action.FM_SEEK").putExtra("direction", 1)
            context.sendBroadcast(intent, "android.permission.MODIFY_AUDIO_SETTINGS")
        }
    }

    fun emisoraAnterior() {
        val ctrl   = controladorActivo ?: return
        val perfil = perfilActual()
        if (perfil?.usaSkipParaEmisora == true) {
            ctrl.transportControls.skipToPrevious()
        } else {
            val intent = Intent("android.intent.action.FM_SEEK").putExtra("direction", -1)
            context.sendBroadcast(intent, "android.permission.MODIFY_AUDIO_SETTINGS")
        }
    }

    fun siguiente() {
        if (esRadioActiva()) siguienteEmisora() else controladorActivo?.transportControls?.skipToNext()
    }

    fun anterior() {
        if (esRadioActiva()) emisoraAnterior() else controladorActivo?.transportControls?.skipToPrevious()
    }

    fun seleccionarApp(paquete: String) {
        paquetePreferido = paquete
        context.packageManager.getLaunchIntentForPackage(paquete)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { context.startActivity(it) }
    }

    fun getPaqueteActivo(): String? = controladorActivo?.packageName ?: paquetePreferido

    fun estaReproduciendo(): Boolean {
        val ctrl   = controladorActivo ?: return false
        val estado = ctrl.playbackState?.state ?: return false
        val perfil = perfilActual()
        return perfil?.estadosReproduciendo?.contains(estado) ?: (estado == PlaybackState.STATE_PLAYING)
    }

    fun esRadioActiva(): Boolean {
        controladorActivo ?: return false
        return perfilActual()?.esRadio == true
    }

    fun radioUsaSkip(): Boolean {
        controladorActivo ?: return false
        return perfilActual()?.usaSkipParaEmisora == true
    }

    fun tienePermisoNotificaciones(): Boolean =
        android.provider.Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        )?.contains(context.packageName) == true

    // sessionId = 0 captura el mix global de AudioFlinger.
    // Sin reflexión sobre mSessionId para máxima compatibilidad con ROMs chinas.
    fun getAudioSessionId(): Int = 0

    @OptIn(FlowPreview::class)
    private fun iniciarDebounce() {
        debounceJob = scope.launch {
            updateSignal.consumeAsFlow().debounce(100L).collect { publicarEstado() }
        }
    }

    private fun requestUpdate() { updateSignal.trySend(Unit) }

    /**
     * FIX-BITMAP v4.1: de 3 bitmaps intermedios a 1.
     *
     * Versión anterior cuando src no cabía en MAX_CARATULA_PX:
     *   1. createScaledBitmap(src) → `scaled` en ARGB_8888  (~256KB)
     *   2. createBitmap(scaled)    → copia intermedia (~256KB)
     *   3. .copy(RGB_565)          → bitmap final (~128KB)
     *   = 3 bitmaps vivos antes del primer GC
     *
     * Versión actual:
     *   1. createBitmap(w, h, RGB_565) → bitmap final (~128KB) directo
     *   2. Canvas.drawBitmap con FILTER_BITMAP_FLAG → escala con filtro bilineal
     *   = 0 bitmaps intermedios, mismo resultado visual
     *
     * SCALE_PAINT y SCALE_DST_RECT son companion objects: cero allocations
     * en hot path. Acceso seguro: publicarEstado() corre exclusivamente en
     * el scope Default del manager, sin concurrencia.
     */
    private fun scaleBitmapIfNeeded(src: Bitmap?): Bitmap? {
        src ?: return null
        val max = MAX_CARATULA_PX
        val generation = src.generationId
        if (src === ultimaCaratulaRaw &&
            generation == ultimaCaratulaGeneration &&
            src.width == ultimaCaratulaWidth &&
            src.height == ultimaCaratulaHeight
        ) {
            return ultimaCaratulaProcesada
        }

        val processed = if (src.width > max || src.height > max) {
            val ratio = max.toFloat() / maxOf(src.width, src.height)
            val w = (src.width  * ratio).toInt().coerceAtLeast(1)
            val h = (src.height * ratio).toInt().coerceAtLeast(1)

            val dst = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
            SCALE_DST_RECT.set(0f, 0f, w.toFloat(), h.toFloat())
            Canvas(dst).drawBitmap(src, null, SCALE_DST_RECT, SCALE_PAINT)
            dst
        } else {
            // Copia defensiva en RGB_565: no devolvemos la referencia original
            // porque el sistema puede reciclar el bitmap de MediaMetadata entre callbacks.
            src.copy(Bitmap.Config.RGB_565, false)
        }

        ultimaCaratulaRaw = src
        ultimaCaratulaProcesada = processed
        ultimaCaratulaGeneration = generation
        ultimaCaratulaWidth = src.width
        ultimaCaratulaHeight = src.height
        return processed
    }

    private fun conectarSesion(controllers: List<MediaController>) {
        val nuevo = seleccionarSesionActiva(controllers)

        controladorActivo?.unregisterCallback(mediaCallback)

        if (nuevo?.sessionToken == controladorActivo?.sessionToken) {
            controladorActivo?.registerCallback(mediaCallback)
            return
        }

        controladorActivo          = nuevo
        perfilCache                = null
        ultimoEstadoRadioValido    = null
        ultimaCaratulaRadioValida  = null
        controladorActivo?.registerCallback(mediaCallback)
        requestUpdate()
    }

    private fun seleccionarSesionActiva(controllers: List<MediaController>): MediaController? {
        var primera: MediaController? = null
        var preferida: MediaController? = null
        var reproduciendo: MediaController? = null
        val paqueteObjetivo = paquetePreferido

        for (controller in controllers) {
            if (primera == null) primera = controller
            if (preferida == null && controller.packageName == paqueteObjetivo) preferida = controller
            if (reproduciendo == null &&
                controller.playbackState?.state == PlaybackState.STATE_PLAYING
            ) {
                reproduciendo = controller
            }
            if (reproduciendo != null && (paqueteObjetivo == null || preferida != null)) break
        }

        return reproduciendo ?: preferida ?: primera
    }

    private fun publicarEstado() {
        val ctrl = controladorActivo ?: run {
            _state.value = MusicState(paqueteApp = paquetePreferido ?: "")
            return
        }

        val meta          = ctrl.metadata
        val playbackState = ctrl.playbackState
        val perfil        = perfilActual()
        val estadoInt     = playbackState?.state ?: PlaybackState.STATE_NONE

        val reproduciendo = perfil?.estadosReproduciendo?.contains(estadoInt)
            ?: (estadoInt == PlaybackState.STATE_PLAYING)

        val artista = obtenerNombreArtista(ctrl, meta, perfil)
        val caratulaRaw = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val caratulaProcesada = scaleBitmapIfNeeded(caratulaRaw)

        val esRadio         = perfil?.esRadio == true
        val tieneCancionReal = esRadio && artista.contains(" - ")

        // FIX ROCKFM-FLICKER: carátula fijada al detectar canción real.
        if (tieneCancionReal) {
            ultimaCaratulaRadioValida = caratulaProcesada
        }

        val caratulaFinal = if (esRadio && !tieneCancionReal && ultimoEstadoRadioValido != null) {
            ultimaCaratulaRadioValida ?: caratulaProcesada
        } else {
            caratulaProcesada
        }

        val esGenerica = esCaratulaGenerica(meta, perfil)

        _caratula.value = caratulaFinal

        if (perfil != null && perfil.esRadio) {
            publicarEstadoRadio(artista, reproduciendo, ctrl.packageName, perfil, esGenerica)
        } else {
            val params = MusicaParams(meta, artista, reproduciendo, ctrl.packageName, perfil, playbackState, esGenerica)
            publicarEstadoMusica(params)
        }
    }

    private fun obtenerNombreArtista(
        ctrl: MediaController,
        meta: MediaMetadata?,
        perfil: AppProfile?
    ): String {
        var artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        if (artista.isEmpty()) {
            artista = perfil?.nombreMostrable ?: run {
                if (perfil?.esRadio == true) {
                    obtenerNombreApp(ctrl.packageName)
                } else ""
            }
        }
        return artista
    }

    private fun obtenerNombreApp(packageName: String): String =
        appLabelCache.getOrPut(packageName) {
            runCatching {
                val info = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(packageName)
        }

    private data class MusicaParams(
        val meta: MediaMetadata?,
        val artista: String,
        val reproduciendo: Boolean,
        val packageName: String,
        val perfil: AppProfile?,
        val playbackState: PlaybackState?,
        val esGenerica: Boolean
    )

    private fun publicarEstadoMusica(p: MusicaParams) {
        val nuevo = MusicState(
            titulo                = p.meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            artista               = p.artista,
            album                 = p.meta?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "",
            reproduciendo         = p.reproduciendo,
            paqueteApp            = p.packageName,
            duracion              = if (p.perfil?.ignorarDuracion == true) 0L
            else p.meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            posicion              = p.playbackState?.position ?: 0L,
            esCaratulaParaPalette = !p.esGenerica
        )
        _state.value = nuevo
    }

    private fun publicarEstadoRadio(
        artista: String,
        reproduciendo: Boolean,
        packageName: String,
        perfil: AppProfile,
        esGenerica: Boolean
    ) {
        val tieneCancionReal = artista.contains(" - ")
        val nuevo = if (tieneCancionReal) {
            MusicState(
                titulo                = artista.substringAfter(" - ").trim(),
                artista               = artista.substringBefore(" - ").trim(),
                reproduciendo         = reproduciendo,
                paqueteApp            = packageName,
                esCaratulaParaPalette = !esGenerica
            ).also { ultimoEstadoRadioValido = it }
        } else {
            ultimoEstadoRadioValido?.copy(reproduciendo = reproduciendo)
                ?: MusicState(
                    titulo                = perfil.nombreMostrable ?: "",
                    reproduciendo         = reproduciendo,
                    paqueteApp            = packageName,
                    esCaratulaParaPalette = false
                )
        }
        if (_state.value != nuevo) _state.value = nuevo
    }

    private fun esCaratulaGenerica(
        meta: MediaMetadata?,
        perfil: AppProfile?
    ): Boolean {
        if (perfil?.esRadio != true) return false
        return !(meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "").contains(" - ")
    }
}

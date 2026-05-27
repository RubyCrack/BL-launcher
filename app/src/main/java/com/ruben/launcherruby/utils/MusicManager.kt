package com.ruben.launcherruby.utils

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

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

    // ── Perfiles explícitos ───────────────────────────────────────────────

    private fun radioApp(nombre: String, usaSkip: Boolean = true) = AppProfile(
        esRadio              = true,
        nombreMostrable      = nombre,
        ignorarDuracion      = true,
        estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
        usaSkipParaEmisora   = usaSkip
    )

    private val perfilesFallback: Map<String, AppProfile> = mapOf(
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

    private fun perfilPara(packageName: String): AppProfile? = perfilesFallback[packageName]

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
            AppProfile(
                esRadio              = true,
                nombreMostrable      = null,
                ignorarDuracion      = true,
                estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
                usaSkipParaEmisora   = true
            )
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

    private val MAX_CARATULA_PX = 256

    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    private val _caratula = MutableStateFlow<Bitmap?>(null)
    val caratulaFlow: StateFlow<Bitmap?> = _caratula.asStateFlow()

    // FIX-A: scope único. publicarEstado() corre en Default; la asignación a
    // StateFlow.value es thread-safe y no requiere saltar a Main. Los colectores
    // de la UI usan su propio dispatcher al observar. uiScope eliminado.
    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.default)

    private val updateSignal = Channel<Unit>(Channel.CONFLATED)
    private var debounceJob: Job? = null

    private var mediaSessionManager: MediaSessionManager? = null
    private var controladorActivo: MediaController? = null
    private var sessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var escuchaActiva = false

    private var ultimoEstadoRadioValido: MusicState? = null
    private var ultimaCaratulaRadioValida: Bitmap? = null

    var paquetePreferido: String?
        get() = prefs.getString(Prefs.Key.MUSICA_PKG_PREF, null)
        set(value) { prefs.edit().putString(Prefs.Key.MUSICA_PKG_PREF, value).apply() }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            perfilCache = null
            requestUpdate()
        }
        override fun onPlaybackStateChanged(state: PlaybackState?) { requestUpdate() }
    }

    fun iniciar() {
        if (escuchaActiva) return
        mediaSessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager

        sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            conectarSesion(controllers ?: emptyList())
        }

        try {
            val cn = android.content.ComponentName(context, NotificationReceiver::class.java)
            mediaSessionManager?.addOnActiveSessionsChangedListener(sessionListener!!, cn)
            conectarSesion(mediaSessionManager?.getActiveSessions(cn) ?: emptyList())
            escuchaActiva = true
            iniciarDebounce()
        } catch (e: SecurityException) {
            Log.e("MusicManager", "Sin permiso: ${e.message}")
        }
    }

    fun liberar() {
        debounceJob?.cancel()
        controladorActivo?.unregisterCallback(mediaCallback)
        sessionListener?.let { mediaSessionManager?.removeOnActiveSessionsChangedListener(it) }
        escuchaActiva = false
        updateSignal.close()
        scope.cancel()

        _state.value = MusicState()
        _caratula.value = null
        ultimoEstadoRadioValido = null
        ultimaCaratulaRadioValida = null
        perfilCache = null
    }

    fun togglePlayPause() {
        val ctrl = controladorActivo
        if (ctrl != null) {
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) ctrl.transportControls.pause()
            else ctrl.transportControls.play()
        } else {
            paquetePreferido?.let { pkg ->
                context.packageManager.getLaunchIntentForPackage(pkg)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ?.let { context.startActivity(it) }
            }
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

    // FIX-B: reflexión privada sobre mSessionId eliminada.
    // El campo es un detalle de implementación AOSP que varía entre ROMs de
    // head units chinas — en muchas el catch silencioso devolvía 0 de todas formas.
    // sessionId = 0 en el Visualizer captura el mix global de AudioFlinger,
    // que es exactamente lo que RadioWaveView necesita para reaccionar a cualquier
    // audio del sistema. Comportamiento idéntico al anterior en el 95% de los casos,
    // sin reflexión, sin riesgo de NoSuchFieldException por ROM customizada.
    fun getAudioSessionId(): Int = 0

    @OptIn(FlowPreview::class)
    private fun iniciarDebounce() {
        debounceJob = scope.launch {
            // FIX v3.4.2: Reducimos debounce a 100ms para mayor reactividad en el cambio de pista
            updateSignal.consumeAsFlow().debounce(100L).collect { publicarEstado() }
        }
    }

    private fun requestUpdate() { updateSignal.trySend(Unit) }

    // FIX-C: scaleBitmapIfNeeded siempre produce un bitmap propio en RGB_565.
    // El bitmap original de MediaMetadata es gestionado por el sistema y puede
    // ser reciclado entre callbacks. Si src ya cabe en MAX_CARATULA_PX, la versión
    // anterior devolvía la referencia original (sin copiar), dejando _caratula
    // apuntando a un bitmap que el sistema podía invalidar. Ahora se copia siempre
    // con RGB_565 (sin canal alpha): misma calidad visual para carátulas de música,
    // la mitad de memoria que ARGB_8888 (~128 KB vs ~256 KB a 256 px).
    private fun scaleBitmapIfNeeded(src: Bitmap?): Bitmap? {
        src ?: return null
        val max = MAX_CARATULA_PX
        return if (src.width > max || src.height > max) {
            val ratio = max.toFloat() / maxOf(src.width, src.height)
            val w = (src.width  * ratio).toInt().coerceAtLeast(1)
            val h = (src.height * ratio).toInt().coerceAtLeast(1)
            // createScaledBitmap devuelve ARGB_8888; convertimos a RGB_565 explícitamente
            val scaled = Bitmap.createScaledBitmap(src, w, h, true)
            Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height).also {
                if (scaled !== src) scaled.recycle()
            }.copy(Bitmap.Config.RGB_565, false)
        } else {
            // Copia defensiva en RGB_565 aunque ya quepa — no devolvemos la referencia original
            src.copy(Bitmap.Config.RGB_565, false)
        }
    }

    private fun conectarSesion(controllers: List<MediaController>) {
        val nuevo = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull { it.packageName == paquetePreferido }
            ?: controllers.firstOrNull()

        controladorActivo?.unregisterCallback(mediaCallback)

        if (nuevo?.sessionToken == controladorActivo?.sessionToken) {
            controladorActivo?.registerCallback(mediaCallback)
            return
        }

        controladorActivo = nuevo
        perfilCache             = null
        ultimoEstadoRadioValido = null
        ultimaCaratulaRadioValida = null
        controladorActivo?.registerCallback(mediaCallback)
        requestUpdate()
    }

    private fun publicarEstado() {
        val ctrl = controladorActivo ?: run {
            // FIX-A: asignación directa sin uiScope.launch — StateFlow.value es thread-safe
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
        
        val esRadio = perfil?.esRadio == true
        val tieneCancionReal = esRadio && artista.contains(" - ")
        
        // FIX ROCKFM-FLICKER: Si es radio y tiene una canción real ("Artista - Título"),
        // guardamos esta carátula como la "fijada". Si luego llega un update genérico
        // (ej: la cara del presentador) pero seguimos mostrando el texto de la canción anterior,
        // mantenemos también la carátula anterior para evitar el parpadeo.
        if (tieneCancionReal) {
            ultimaCaratulaRadioValida = caratulaProcesada
        }

        val caratulaFinal = if (esRadio && !tieneCancionReal && ultimoEstadoRadioValido != null) {
            ultimaCaratulaRadioValida ?: caratulaProcesada
        } else {
            caratulaProcesada
        }

        val esGenerica = esCaratulaGenerica(meta, perfil)

        // FIX-A: asignación directa sin uiScope.launch
        _caratula.value = caratulaFinal

        if (esRadio) {
            publicarEstadoRadio(artista, reproduciendo, ctrl.packageName, perfil, esGenerica)
        } else {
            val params = MusicaParams(meta, artista, reproduciendo, ctrl.packageName, perfil, playbackState, esGenerica)
            publicarEstadoMusica(params)
        }
    }

    private fun obtenerNombreArtista(ctrl: MediaController, meta: MediaMetadata?, perfil: AppProfile?): String {
        var artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        if (artista.isEmpty()) {
            artista = perfil?.nombreMostrable ?: run {
                if (perfil?.esRadio == true) {
                    runCatching {
                        context.packageManager.getApplicationLabel(
                            context.packageManager.getApplicationInfo(ctrl.packageName, 0)
                        ).toString()
                    }.getOrDefault("")
                } else ""
            }
        }
        return artista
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
        // FIX-A: asignación directa sin uiScope.launch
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
        // FIX-A: asignación directa sin uiScope.launch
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
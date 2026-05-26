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
        val caratula: Bitmap? = null,
        val reproduciendo: Boolean = false,
        val paqueteApp: String = "",
        val duracion: Long = 0L,
        val posicion: Long = 0L,
        val esCaratulaParaPalette: Boolean = true
    )

    // ── Perfiles explícitos ───────────────────────────────────────────────

    // FIX v2.1 — Helper que elimina las 7 entradas casi idénticas del mapa,
    // reduciendo el riesgo de inconsistencias al añadir nuevas radios.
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

    // FIX v2.1 — perfilEfectivo() ya NO se llama múltiples veces por ciclo.
    // Se cachea en perfilCache, que se invalida solo al cambiar de sesión.
    // Antes se llamaba en publicarEstado(), estaReproduciendo(), esRadioActiva(),
    // radioUsaSkip(), siguienteEmisora() y emisoraAnterior() — con el Regex
    // compilándose de nuevo en cada una de esas llamadas.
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

    /** Devuelve el perfil cacheado del controlador activo; lo calcula si es null. */
    private fun perfilActual(): AppProfile? =
        perfilCache ?: controladorActivo?.let { ctrl ->
            perfilEfectivo(ctrl.packageName, ctrl.metadata, ctrl.playbackState)
                .also { perfilCache = it }
        }

    // ─────────────────────────────────────────────────────────────────────

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    // FIX: Scope único con SupervisorJob para evitar fugas y simplificar gestión
    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.default)

    // FIX: DispatcherProvider.mainImmediate para evitar saltos de hilo innecesarios en la UI
    private val uiScope = CoroutineScope(SupervisorJob() + DispatcherProvider.mainImmediate)

    private val updateSignal = Channel<Unit>(Channel.CONFLATED)
    private var debounceJob: Job? = null

    private var mediaSessionManager: MediaSessionManager? = null
    private var controladorActivo: MediaController? = null
    private var sessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var escuchaActiva = false

    private var ultimoEstadoRadioValido: MusicState? = null

    // FIX #9: Caché para evitar la reflexión constante
    private var cachedAudioSessionId: Int? = null

    var paquetePreferido: String?
        get() = prefs.getString(Prefs.Key.MUSICA_PKG_PREF, null)
        set(value) { prefs.edit().putString(Prefs.Key.MUSICA_PKG_PREF, value).apply() }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            // El perfil puede cambiar si los metadatos cambian (ej. radio genérica que pone duración)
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

    // FIX v2.1 — Orden correcto en liberar(): cancelar el debounceJob antes
    // de cerrar el Channel y cancelar el scope, evitando CancellationException
    // silenciadas por SupervisorJob al intentar enviar al Channel ya cerrado.
    fun liberar() {
        debounceJob?.cancel()
        controladorActivo?.unregisterCallback(mediaCallback)
        sessionListener?.let { mediaSessionManager?.removeOnActiveSessionsChangedListener(it) }
        escuchaActiva = false
        updateSignal.close()
        scope.cancel()
        uiScope.cancel()
        
        // Limpiar el estado final para evitar retener bitmaps en memoria
        _state.value = MusicState()
        ultimoEstadoRadioValido = null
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
            // S5320: Broadcasting intents with permission for security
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
            // S5320: Broadcasting intents with permission for security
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

    // FIX #9: Lectura con caché de reflexión
    fun getAudioSessionId(): Int {
        cachedAudioSessionId?.let { return it }
        val id = try {
            controladorActivo?.sessionToken?.let { token ->
                val field = token.javaClass.getDeclaredField("mSessionId")
                field.isAccessible = true
                field.getInt(token)
            } ?: 0
        } catch (_: Exception) { 0 }
        cachedAudioSessionId = id
        return id
    }

    @OptIn(FlowPreview::class)
    private fun iniciarDebounce() {
        debounceJob = scope.launch {
            updateSignal.consumeAsFlow().debounce(150L).collect { publicarEstado() }
        }
    }

    private fun requestUpdate() { updateSignal.trySend(Unit) }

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
        // Invalida ambas cachés al cambiar de sesión
        cachedAudioSessionId = null
        perfilCache          = null
        ultimoEstadoRadioValido = null
        controladorActivo?.registerCallback(mediaCallback)
        requestUpdate()
    }

    private fun publicarEstado() {
        val ctrl = controladorActivo ?: run {
            uiScope.launch { _state.value = MusicState(paqueteApp = paquetePreferido ?: "") }
            return
        }

        val meta          = ctrl.metadata
        val playbackState = ctrl.playbackState
        val perfil        = perfilActual()
        val estadoInt     = playbackState?.state ?: PlaybackState.STATE_NONE

        val reproduciendo = perfil?.estadosReproduciendo?.contains(estadoInt)
            ?: (estadoInt == PlaybackState.STATE_PLAYING)

        val artista = obtenerNombreArtista(ctrl, meta, perfil)
        val caratula = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val esGenerica = esCaratulaGenerica(meta, perfil)

        if (perfil?.esRadio == true) {
            publicarEstadoRadio(artista, caratula, reproduciendo, ctrl.packageName, perfil, esGenerica)
        } else {
            val params = MusicaParams(meta, artista, caratula, reproduciendo, ctrl.packageName, perfil, playbackState, esGenerica)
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
        val caratula: Bitmap?,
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
            caratula              = p.caratula,
            reproduciendo         = p.reproduciendo,
            paqueteApp            = p.packageName,
            duracion              = if (p.perfil?.ignorarDuracion == true) 0L
            else p.meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            posicion              = p.playbackState?.position ?: 0L,
            esCaratulaParaPalette = !p.esGenerica
        )
        uiScope.launch { _state.value = nuevo }
    }

    private fun publicarEstadoRadio(
        artista: String,
        caratula: Bitmap?,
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
                caratula              = caratula,
                reproduciendo         = reproduciendo,
                paqueteApp            = packageName,
                esCaratulaParaPalette = !esGenerica
            ).also { ultimoEstadoRadioValido = it }
        } else {
            ultimoEstadoRadioValido?.copy(reproduciendo = reproduciendo)
                ?: MusicState(
                    titulo                = perfil.nombreMostrable ?: "",
                    caratula              = caratula,
                    reproduciendo         = reproduciendo,
                    paqueteApp            = packageName,
                    esCaratulaParaPalette = false
                )
        }
        uiScope.launch {
            if (_state.value != nuevo) _state.value = nuevo
        }
    }

    private fun esCaratulaGenerica(
        meta: MediaMetadata?,
        perfil: AppProfile?
    ): Boolean {
        if (perfil?.esRadio != true) return false
        return !(meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "").contains(" - ")
    }
}
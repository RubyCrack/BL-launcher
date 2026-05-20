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
        // Si true, los controles next/prev se envían como skipToNext/skipToPrevious
        // en vez de como ACTION_FM_SEEK — para apps de radio genéricas que gestionan
        // sus propias emisoras con la sesión de medios estándar.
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
    // Para apps conocidas con comportamiento especial.
    // Las apps genéricas de radio sin perfil explícito se detectan
    // automáticamente en esRadioGenerica().
    private val perfilesFallback: Map<String, AppProfile> = mapOf(
        // Radio FM de sistema (radios nativas de Android Automotive / head-units)
        "com.android.car.radio" to AppProfile(
            esRadio           = true,
            nombreMostrable   = "Radio FM",
            ignorarDuracion   = true,
            estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
            usaSkipParaEmisora = false  // usa ACTION_FM_SEEK vía skipToNext broadcast
        ),
        // RockFM
        "fm.rockfm.radio" to AppProfile(
            esRadio           = true,
            nombreMostrable   = "Rock FM",
            ignorarDuracion   = true,
            estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
            usaSkipParaEmisora = true
        ),
        // Otras radios conocidas — añade aquí las que instale el usuario
        "com.ivoox.app.android" to AppProfile(
            esRadio           = true,
            nombreMostrable   = "iVoox",
            ignorarDuracion   = true,
            estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
            usaSkipParaEmisora = true
        ),
        "es.cope.android" to AppProfile(
            esRadio           = true,
            nombreMostrable   = "COPE",
            ignorarDuracion   = true,
            estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
            usaSkipParaEmisora = true
        ),
        "com.onda.android" to AppProfile(
            esRadio           = true,
            nombreMostrable   = "Onda Cero",
            ignorarDuracion   = true,
            estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
            usaSkipParaEmisora = true
        ),
        "es.cadenaser.android" to AppProfile(
            esRadio           = true,
            nombreMostrable   = "Cadena SER",
            ignorarDuracion   = true,
            estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
            usaSkipParaEmisora = true
        ),
        "com.mytuner.radio" to AppProfile(
            esRadio           = true,
            nombreMostrable   = "myTuner Radio",
            ignorarDuracion   = true,
            estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
            usaSkipParaEmisora = true
        ),
        "com.radio.fmradio" to AppProfile(
            esRadio           = true,
            nombreMostrable   = "FM Radio",
            ignorarDuracion   = true,
            estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
            usaSkipParaEmisora = false
        )
    )

    private fun perfilPara(packageName: String): AppProfile? = perfilesFallback[packageName]

    // ── Detección heurística de radio genérica ────────────────────────────
    // Activa cuando una app NO tiene perfil explícito pero sus metadatos
    // indican que es una radio en streaming: sin duración conocida y los
    // datos del artista contienen separador " - " (formato típico "Emisora - Canción")
    // o el título es una frecuencia (ej. "98.3 FM").
    private fun esRadioGenerica(meta: MediaMetadata?, playbackState: PlaybackState?): Boolean {
        // Si ya tiene un perfil explícito, no aplicamos la heurística
        val duracion = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L
        if (duracion > 0L) return false  // tiene duración → es música, no radio en streaming

        val estado = playbackState?.state ?: return false
        if (estado != PlaybackState.STATE_PLAYING &&
            estado != PlaybackState.STATE_BUFFERING) return false

        val titulo  = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""

        // Heurística 1: el título contiene frecuencia FM/AM
        if (titulo.contains(Regex("""^\d{2,3}[.,]\d\s*(FM|AM|MHz|KHz)""", RegexOption.IGNORE_CASE))) return true

        // Heurística 2: formato "Emisora - Canción" en artista o título
        if (artista.contains(" - ") || titulo.contains(" - ")) return true

        // Heurística 3: título vacío pero hay algo reproduciéndose sin duración
        // (muchas apps de radio dejan el título vacío mientras cargan la emisora)
        if (titulo.isEmpty() && artista.isEmpty() && duracion <= 0L) return true

        return false
    }

    // ── Perfil efectivo para un paquete + metadatos (combina explícito + heurístico)
    private fun perfilEfectivo(packageName: String, meta: MediaMetadata?, playbackState: PlaybackState?): AppProfile? {
        perfilPara(packageName)?.let { return it }
        return if (esRadioGenerica(meta, playbackState)) {
            AppProfile(
                esRadio              = true,
                nombreMostrable      = null,  // se mostrará el nombre de la app
                ignorarDuracion      = true,
                estadosReproduciendo = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING),
                usaSkipParaEmisora   = true   // las apps de radio genéricas usan skip estándar
            )
        } else null
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    // FIX #8: Scope en Default para no bloquear el Main Thread al sacar carátulas
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        override fun onMetadataChanged(metadata: MediaMetadata?) { señalarCambio() }
        override fun onPlaybackStateChanged(state: PlaybackState?) { señalarCambio() }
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
        controladorActivo?.unregisterCallback(mediaCallback)
        sessionListener?.let { mediaSessionManager?.removeOnActiveSessionsChangedListener(it) }
        escuchaActiva = false
        updateSignal.close()
        scope.cancel()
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
    // Para radios con perfil usaSkipParaEmisora = true (apps genéricas de radio)
    // se usa el skipToNext/skipToPrevious estándar de MediaSession.
    // Para la radio de sistema (com.android.car.radio) se envía un broadcast
    // ACTION_FM_SEEK que el driver de la radio FM nativa interpreta directamente.

    fun siguienteEmisora() {
        val ctrl   = controladorActivo ?: return
        val perfil = perfilEfectivo(ctrl.packageName, ctrl.metadata, ctrl.playbackState)
        if (perfil?.usaSkipParaEmisora == true) {
            ctrl.transportControls.skipToNext()
        } else {
            // Radio FM nativa: broadcast seek hacia arriba
            context.sendBroadcast(
                Intent("android.intent.action.FM_SEEK")
                    .putExtra("direction", 1)  // 1 = hacia arriba en frecuencia
            )
        }
    }

    fun emisoraAnterior() {
        val ctrl   = controladorActivo ?: return
        val perfil = perfilEfectivo(ctrl.packageName, ctrl.metadata, ctrl.playbackState)
        if (perfil?.usaSkipParaEmisora == true) {
            ctrl.transportControls.skipToPrevious()
        } else {
            context.sendBroadcast(
                Intent("android.intent.action.FM_SEEK")
                    .putExtra("direction", -1)  // -1 = hacia abajo en frecuencia
            )
        }
    }

    // Retrocompatibilidad: si no es radio, next/prev se comportan como siempre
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
        val perfil = perfilEfectivo(ctrl.packageName, ctrl.metadata, ctrl.playbackState)
        return perfil?.estadosReproduciendo?.contains(estado) ?: (estado == PlaybackState.STATE_PLAYING)
    }

    // Devuelve true tanto para radios con perfil explícito como para radios genéricas detectadas
    fun esRadioActiva(): Boolean {
        val ctrl = controladorActivo ?: return false
        return perfilEfectivo(ctrl.packageName, ctrl.metadata, ctrl.playbackState)?.esRadio == true
    }

    // Indica si la radio activa usa skip estándar (para que HomeActivity
    // muestre los botones next/prev con el icono correcto de emisora)
    fun radioUsaSkip(): Boolean {
        val ctrl = controladorActivo ?: return false
        return perfilEfectivo(ctrl.packageName, ctrl.metadata, ctrl.playbackState)?.usaSkipParaEmisora == true
    }

    fun tienePermisoNotificaciones(): Boolean =
        android.provider.Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        )?.contains(context.packageName) == true

    // FIX #9: Lectura con caché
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
            updateSignal.consumeAsFlow().debounce(300L).collect { publicarEstado() }
        }
    }

    private fun señalarCambio() { updateSignal.trySend(Unit) }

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
        cachedAudioSessionId = null // Invalida la caché al cambiar de sesión
        controladorActivo?.registerCallback(mediaCallback)
        señalarCambio()
    }

    private fun publicarEstado() {
        val ctrl = controladorActivo ?: run {
            scope.launch(Dispatchers.Main) {
                _state.value = MusicState(paqueteApp = paquetePreferido ?: "")
            }
            return
        }

        val meta          = ctrl.metadata
        val playbackState = ctrl.playbackState
        val perfil        = perfilEfectivo(ctrl.packageName, meta, playbackState)
        val estadoInt     = playbackState?.state ?: PlaybackState.STATE_NONE

        val reproduciendo = perfil?.estadosReproduciendo?.contains(estadoInt)
            ?: (estadoInt == PlaybackState.STATE_PLAYING)

        var artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        if (artista.isEmpty()) {
            // Para radios sin perfil explícito, intentamos usar el nombre de la app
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

        val caratula   = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val esGenerica = esCaratulaGenerica(meta, ctrl.packageName, perfil)

        if (perfil?.esRadio == true) {
            publicarEstadoRadio(artista, caratula, reproduciendo, ctrl.packageName, perfil, esGenerica)
        } else {
            publicarEstadoMusica(meta, artista, caratula, reproduciendo, ctrl.packageName, perfil, playbackState, esGenerica)
        }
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
        scope.launch(Dispatchers.Main) { _state.value = nuevo }
    }

    private fun publicarEstadoMusica(
        meta: MediaMetadata?,
        artista: String,
        caratula: Bitmap?,
        reproduciendo: Boolean,
        packageName: String,
        perfil: AppProfile?,
        playbackState: PlaybackState?,
        esGenerica: Boolean
    ) {
        val nuevo = MusicState(
            titulo                = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            artista               = artista,
            album                 = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "",
            caratula              = caratula,
            reproduciendo         = reproduciendo,
            paqueteApp            = packageName,
            duracion              = if (perfil?.ignorarDuracion == true) 0L
            else meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            posicion              = playbackState?.position ?: 0L,
            esCaratulaParaPalette = !esGenerica
        )
        scope.launch(Dispatchers.Main) { _state.value = nuevo }
    }

    private fun esCaratulaGenerica(
        meta: MediaMetadata?,
        packageName: String,
        perfil: AppProfile?
    ): Boolean {
        if (perfil?.esRadio != true) return false
        return !(meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "").contains(" - ")
    }
}
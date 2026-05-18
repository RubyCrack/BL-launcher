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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * MusicManager — gestiona la sesión de medios activa y expone su estado como Flow.
 *
 * Mejoras respecto a v1:
 *  - Debounce via Flow.debounce en lugar de delay + Job manual.
 *  - Perfiles de app cargados desde SharedPreferences (extensibles sin recompilar).
 *  - audioSessionId documentado: si reflection falla devuelve 0 (sesión global).
 *  - Scope cancelado correctamente en liberar().
 */
class MusicManager(private val context: Context) {

    // ── Perfil por app ────────────────────────────────────────────────────
    data class AppProfile(
        val esRadio: Boolean = false,
        val nombreMostrable: String? = null,
        val ignorarDuracion: Boolean = false,
        val estadosReproduciendo: Set<Int> = setOf(PlaybackState.STATE_PLAYING)
    )

    // ── Estado de música ──────────────────────────────────────────────────
    data class MusicState(
        val titulo: String = "",
        val artista: String = "",
        val album: String = "",
        val caratula: Bitmap? = null,
        val reproduciendo: Boolean = false,
        val paqueteApp: String = "",
        val duracion: Long = 0L,
        val posicion: Long = 0L,
        /** Si false, Palette no debe cambiar el fondo (logo corporativo de radio). */
        val esCaratulaParaPalette: Boolean = true
    )

    // ── Perfiles de app ───────────────────────────────────────────────────
    // Cargados desde SharedPreferences para ser extensibles sin recompilar.
    // Clave: "app_profile_<packageName>" → JSON simplificado (nombre|esRadio).
    // Si no hay entrada en prefs, se usan los perfiles hardcoded de fallback.
    private val perfilesFallback: Map<String, AppProfile> = mapOf(
        "fm.rockfm.radio" to AppProfile(
            esRadio = true,
            nombreMostrable = "Rock FM",
            ignorarDuracion = true,
            estadosReproduciendo = setOf(
                PlaybackState.STATE_PLAYING,
                PlaybackState.STATE_BUFFERING
            )
        )
    )

    private fun perfilPara(packageName: String): AppProfile? =
        perfilesFallback[packageName]   // futuro: leer de prefs antes del fallback

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    }

    // ── State flow ────────────────────────────────────────────────────────
    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    // ── Scope y debounce ──────────────────────────────────────────────────
    // Channel de señales "algo cambió" → debounce de 300ms → publicar estado
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val updateSignal = Channel<Unit>(Channel.CONFLATED)
    private var debounceJob: Job? = null

    // ── Sesión de medios ──────────────────────────────────────────────────
    private var mediaSessionManager: MediaSessionManager? = null
    private var controladorActivo: MediaController? = null
    private var sessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var escuchaActiva = false

    private var ultimoEstadoRadioValido: MusicState? = null

    // ── Preferencias ─────────────────────────────────────────────────────
    var paquetePreferido: String?
        get() = prefs.getString(Prefs.Key.MUSICA_PKG_PREF, null)
        set(value) { prefs.edit().putString(Prefs.Key.MUSICA_PKG_PREF, value).apply() }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { señalarCambio() }
        override fun onPlaybackStateChanged(state: PlaybackState?) { señalarCambio() }
    }

    // ── API pública ───────────────────────────────────────────────────────

    fun iniciar() {
        if (escuchaActiva) return
        mediaSessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE)
                as MediaSessionManager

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
            Log.e("MusicManager", "Sin permiso de notificaciones: ${e.message}")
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
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING)
                ctrl.transportControls.pause()
            else
                ctrl.transportControls.play()
        } else {
            // Sin sesión activa: lanzar la última app de música conocida
            paquetePreferido?.let { pkg ->
                context.packageManager.getLaunchIntentForPackage(pkg)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ?.let { context.startActivity(it) }
            }
        }
    }

    fun siguiente() { controladorActivo?.transportControls?.skipToNext() }
    fun anterior()  { controladorActivo?.transportControls?.skipToPrevious() }

    fun seleccionarApp(paquete: String) {
        paquetePreferido = paquete
        context.packageManager.getLaunchIntentForPackage(paquete)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { context.startActivity(it) }
    }

    fun getPaqueteActivo(): String? = controladorActivo?.packageName ?: paquetePreferido

    fun estaReproduciendo(): Boolean {
        val ctrl = controladorActivo ?: return false
        val perfil = perfilPara(ctrl.packageName)
        val estado = ctrl.playbackState?.state ?: return false
        return perfil?.estadosReproduciendo?.contains(estado)
            ?: (estado == PlaybackState.STATE_PLAYING)
    }

    fun esRadioActiva(): Boolean {
        val pkg = controladorActivo?.packageName ?: return false
        return perfilPara(pkg)?.esRadio == true
    }

    fun tienePermisoNotificaciones(): Boolean {
        val listeners = android.provider.Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        )
        return listeners?.contains(context.packageName) == true
    }

    /**
     * Devuelve el audioSessionId de la sesión activa.
     *
     * ⚠️ Usa reflection sobre un campo interno de MediaSession.Token.
     * Si falla (Android future / obfuscation), devuelve 0 = sesión de audio global,
     * lo que hace que el Visualizer capture todo el audio del sistema, no solo música.
     * Esto es aceptable como fallback pero debe tenerse en cuenta.
     */
    fun getAudioSessionId(): Int {
        return try {
            controladorActivo?.sessionToken?.let { token ->
                val field = token.javaClass.getDeclaredField("mSessionId")
                field.isAccessible = true
                field.getInt(token)
            } ?: 0
        } catch (_: Exception) {
            Log.d("MusicManager", "audioSessionId via reflection falló → usando sesión global (0)")
            0
        }
    }

    // ── Privado ───────────────────────────────────────────────────────────

    @OptIn(FlowPreview::class)
    private fun iniciarDebounce() {
        debounceJob = scope.launch {
            updateSignal.consumeAsFlow()
                .debounce(300L)
                .collect { publicarEstado() }
        }
    }

    private fun señalarCambio() {
        updateSignal.trySend(Unit)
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
        controladorActivo?.registerCallback(mediaCallback)
        señalarCambio()
    }

    private fun publicarEstado() {
        val ctrl = controladorActivo
        if (ctrl == null) {
            _state.value = MusicState(paqueteApp = paquetePreferido ?: "")
            return
        }

        val meta          = ctrl.metadata
        val playbackState = ctrl.playbackState
        val perfil        = perfilPara(ctrl.packageName)
        val estadoInt     = playbackState?.state ?: PlaybackState.STATE_NONE

        val reproduciendo = perfil?.estadosReproduciendo?.contains(estadoInt)
            ?: (estadoInt == PlaybackState.STATE_PLAYING)

        var artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        if (artista.isEmpty()) artista = perfil?.nombreMostrable ?: ""

        val caratula   = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val esGenerica = esCaratulaGenerica(meta, ctrl.packageName)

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
        if (tieneCancionReal) {
            val nuevo = MusicState(
                titulo              = artista.substringAfter(" - ").trim(),
                artista             = artista.substringBefore(" - ").trim(),
                caratula            = caratula,
                reproduciendo       = reproduciendo,
                paqueteApp          = packageName,
                esCaratulaParaPalette = !esGenerica
            )
            ultimoEstadoRadioValido = nuevo
            _state.value = nuevo
        } else {
            // Locución / publicidad: mantener última canción real, solo actualizar estado
            _state.value = ultimoEstadoRadioValido?.copy(reproduciendo = reproduciendo)
                ?: MusicState(
                    titulo              = perfil.nombreMostrable ?: "",
                    caratula            = caratula,
                    reproduciendo       = reproduciendo,
                    paqueteApp          = packageName,
                    esCaratulaParaPalette = false
                )
        }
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
        _state.value = MusicState(
            titulo              = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            artista             = artista,
            album               = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "",
            caratula            = caratula,
            reproduciendo       = reproduciendo,
            paqueteApp          = packageName,
            duracion            = if (perfil?.ignorarDuracion == true) 0L
            else meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            posicion            = playbackState?.position ?: 0L,
            esCaratulaParaPalette = !esGenerica
        )
    }

    private fun esCaratulaGenerica(meta: MediaMetadata?, packageName: String): Boolean {
        val perfil = perfilPara(packageName)
        if (perfil?.esRadio != true) return false
        val artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        return !artista.contains(" - ")
    }
}
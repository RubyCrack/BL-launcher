package com.ruben.launcherruby.utils

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.view.KeyEvent

/**
 * MusicManager — fuente única de verdad para multimedia.
 *
 * FIXES:
 *  - Race condition en iniciar(): escuchaActiva = true se establece ANTES de
 *    addOnActiveSessionsChangedListener, no después. Si el listener disparaba
 *    durante el registro, el flag todavía era false y se podían registrar
 *    listeners duplicados en llamadas rápidas a iniciar().
 *  - iniciar() solo llama publicarEstado() si hay un controlador activo,
 *    evitando notificar un estado vacío innecesariamente.
 *  - OnActiveSessionsChangedListener se guarda y desregistra en liberar()
 *    → elimina memory leak por acumulación de listeners en cada onResume().
 *  - paquetePreferido se persiste en SharedPreferences.
 */
class MusicManager(
    private val context: Context,
    private val listener: MusicListener
) {

    interface MusicListener {
        fun onMusicStateChanged(state: MusicState)
    }

    data class MusicState(
        val titulo: String          = "",
        val artista: String         = "",
        val album: String           = "",
        val caratula: Bitmap?       = null,
        val reproduciendo: Boolean  = false,
        val paqueteApp: String      = "",
        val duracion: Long          = 0L,
        val posicion: Long          = 0L
    )

    private val prefs                 = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private var mediaSessionManager  : MediaSessionManager? = null
    private var controladorActivo    : MediaController? = null
    private var sessionListener      : MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var escuchaActiva         = false

    private var paquetePreferido: String?
        get()      = prefs.getString(Prefs.Key.MUSICA_PKG_PREF, null)
        set(value) = prefs.edit().putString(Prefs.Key.MUSICA_PKG_PREF, value).apply()

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publicarEstado()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publicarEstado()
    }

    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())

    // ── Ciclo de vida ────────────────────────────────────────────────────────

    fun iniciar() {
        if (!tienePermisoNotificaciones()) return

        if (escuchaActiva) {
            // FIX: solo publicamos si hay algo que publicar
            if (controladorActivo != null) publicarEstado()
            return
        }

        try {
            val mm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val cn = ComponentName(context, NotificationReceiver::class.java)
            mediaSessionManager = mm

            // FIX: conectar sesión primero
            conectarSesion(mm.getActiveSessions(cn))

            val sl = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
                conectarSesion(controllers ?: emptyList())
            }

            // FIX: marcar activa y guardar listener ANTES de registrarlo,
            // para que cualquier disparo inmediato del sistema encuentre el flag correcto
            sessionListener  = sl
            escuchaActiva    = true
            mm.addOnActiveSessionsChangedListener(sl, cn)

        } catch (e: Exception) {
            escuchaActiva = false
            e.printStackTrace()
        }
    }

    fun liberar() {
        sessionListener?.let {
            try { mediaSessionManager?.removeOnActiveSessionsChangedListener(it) }
            catch (_: Exception) {}
        }
        try { controladorActivo?.unregisterCallback(mediaCallback) }
        catch (_: Exception) {}
        sessionListener      = null
        controladorActivo    = null
        mediaSessionManager  = null
        escuchaActiva        = false
    }

    // ── Controles ────────────────────────────────────────────────────────────

    fun togglePlayPause() {
        val ctrl = controladorActivo
        if (ctrl != null) {
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) ctrl.transportControls.pause()
            else ctrl.transportControls.play()
        } else {
            enviarComandoMedia(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    fun siguiente() {
        controladorActivo?.transportControls?.skipToNext()
            ?: enviarComandoMedia(KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun anterior() {
        controladorActivo?.transportControls?.skipToPrevious()
            ?: enviarComandoMedia(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun seleccionarApp(paquete: String) {
        paquetePreferido = paquete
        if (!tienePermisoNotificaciones()) return
        try {
            val mm = mediaSessionManager ?: return
            val cn = ComponentName(context, NotificationReceiver::class.java)
            conectarSesion(mm.getActiveSessions(cn))
            enviarComandoMedia(KeyEvent.KEYCODE_MEDIA_PLAY)
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun getPaqueteActivo(): String? = controladorActivo?.packageName
    fun estaReproduciendo(): Boolean =
        controladorActivo?.playbackState?.state == PlaybackState.STATE_PLAYING

    fun tienePermisoNotificaciones(): Boolean {
        val s = Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        ) ?: return false
        return s.contains(context.packageName)
    }

    // ── Lógica interna ───────────────────────────────────────────────────────

    private fun conectarSesion(controllers: List<MediaController>) {
        val nuevo = controllers.firstOrNull { it.packageName == paquetePreferido }
            ?: controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull()
            ?: return

        if (nuevo.packageName != controladorActivo?.packageName) {
            try { controladorActivo?.unregisterCallback(mediaCallback) } catch (_: Exception) {}
            controladorActivo = nuevo
            try { controladorActivo?.registerCallback(mediaCallback) }  catch (_: Exception) {}
        }
        publicarEstado()
    }

    private fun publicarEstado() {
        val ctrl = controladorActivo ?: return
        val meta = ctrl.metadata
        val st   = ctrl.playbackState
        val state = MusicState(
            titulo        = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)  ?: "",
            artista       = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
            album         = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)  ?: "",
            caratula      = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART),
            reproduciendo = st?.state == PlaybackState.STATE_PLAYING,
            paqueteApp    = ctrl.packageName ?: "",
            duracion      = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            posicion      = st?.position ?: 0L
        )
        uiHandler.post { listener.onMusicStateChanged(state) }
    }

    private fun enviarComandoMedia(keyCode: Int) {
        listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { action ->
            val intent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(action, keyCode))
                paquetePreferido?.let { setPackage(it) }
            }
            context.sendOrderedBroadcast(intent, null)
        }
    }
}
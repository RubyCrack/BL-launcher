package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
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
    private val context: Context,
    // FIX-C2: ProfilePrefsManager recibido por constructor en lugar de crear una
    // instancia propia. Antes: MusicManager, HomeActivity, HomeMusicAppSelectorController
    // y HomeAppFallbackController creían instancias separadas con locks y currentProfile
    // independientes — podían ver perfiles diferentes tras un cambio rápido.
    // Ahora la instancia única vive en HomeViewModel/HomeActivity y se comparte.
    private val profilePrefs: ProfilePrefsManager
) {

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
        val esCaratulaParaPalette: Boolean = true,
        val esRadioNativaSinCaratula: Boolean = false,
        val frecuenciaRadio: String = ""
    )

    companion object {
        private const val APP_PACKAGE = "com.ruben.launcherruby"
        private const val NOTIFICATION_RECEIVER_CLASS = "com.ruben.launcherruby.core.common.NotificationReceiver"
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
        // FIX-RECT: SCALE_DST_RECT eliminado del companion. RectF es mutable —
        // si scaleBitmapIfNeeded() se llamara desde dos hilos simultáneos,
        // el .set() de uno corrompería el rect del otro silenciosamente.
        // Se construye inline con los valores finales: coste mínimo, sin riesgo.
        private val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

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

    private var lastGenericaTitle: String? = null
    private var lastGenericaArtist: String? = null
    private var lastGenericaDuration: Long = -1L
    private var lastGenericaState: Int = -1
    private var lastGenericaResult: Boolean = false

    private val regexFrecuencia = Regex(
        """\b(\d{2,3}[.,]\d)\s*(FM|AM|MHz|KHz)?\b""",
        RegexOption.IGNORE_CASE
    )

    private fun extraerFrecuenciaRadio(texto: String): String? =
        regexFrecuencia.find(texto)?.groups?.get(1)?.value?.replace(',', '.')

    private fun esRadioGenerica(meta: MediaMetadata?, playbackState: PlaybackState?): Boolean {
        val duracion = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L
        if (duracion > 0L) return false

        val estado = playbackState?.state ?: return false
        if (estado != PlaybackState.STATE_PLAYING &&
            estado != PlaybackState.STATE_BUFFERING) return false

        val titulo  = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""

        if (titulo == lastGenericaTitle && artista == lastGenericaArtist &&
            duracion == lastGenericaDuration && estado == lastGenericaState) {
            return lastGenericaResult
        }

        val result = when {
            extraerFrecuenciaRadio(titulo) != null                       -> true
            artista.contains(" - ") || titulo.contains(" - ")            -> true
            titulo.isEmpty() && artista.isEmpty() && duracion <= 0L      -> true
            else                                                          -> false
        }

        lastGenericaTitle = titulo
        lastGenericaArtist = artista
        lastGenericaDuration = duracion
        lastGenericaState = estado
        lastGenericaResult = result
        return result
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

    // FIX-CACHE: appLabelCache con límite LRU de 20 entradas.
    // HashMap sin cota nunca libera memoria — en una head unit con muchas apps
    // instaladas acumularía strings indefinidamente. 20 cubre todas las apps
    // de música reales con margen.
    private val appLabelCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 20
    }

    private val _state = MutableStateFlow(MusicState())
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

    private var ultimoEstadoRadioValido: MusicState? = null
    private var ultimaCaratulaRadioValida: Bitmap? = null
    private var ultimaCaratulaRaw: Bitmap? = null
    private var ultimaCaratulaProcesada: Bitmap? = null
    private var ultimaCaratulaGeneration = -1
    private var ultimaCaratulaWidth = -1
    private var ultimaCaratulaHeight = -1

    private var lastMetaTitle: String? = null
    private var lastMetaArtist: String? = null
    private var lastMetaAlbum: String? = null

    private var lastRegexTitle: String? = null
    private var lastRegexArtist: String? = null
    private var lastRegexResult: Boolean = false

    private var paquetePreferidoCached: String? =
        profilePrefs.getNullableString(Prefs.Key.MUSICA_PKG_PREF)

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
            debounceRequestUpdate()
        }
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            perfilCache = null  // FIX-CACHE: perfilEfectivo() depende de playbackState vía esRadioGenerica()
            requestUpdate()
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
        } catch (e: SecurityException) {
            Log.e("MusicManager", "Sin permiso: ${e.message}")
        }
    }

    fun liberar() {
        lifecycleGeneration.incrementAndGet()
        metaDebounceJob?.cancel()
        metaDebounceJob = null
        debounceJob?.cancel()
        debounceJob = null

        controladorActivo?.unregisterCallback(mediaCallback)
        sessionListener?.let { mediaSessionManager?.removeOnActiveSessionsChangedListener(it) }
        escuchaActiva = false

        // Cerrar el canal antes de cancelar el scope para evitar
        // que consumeAsFlow() lance ClosedReceiveChannelException internamente.
        // No es necesario cerrar un SharedFlow.
        scope.cancel()

        synchronized(publicationLock) {
            _state.value    = MusicState()
            _caratula.value = null
            ultimoEstadoRadioValido   = null
            ultimaCaratulaRadioValida = null
            ultimaCaratulaRaw         = null
            ultimaCaratulaProcesada   = null
            perfilCache               = null
            lastGenericaTitle         = null
            lastGenericaArtist        = null
            lastMetaTitle             = null
            lastMetaArtist            = null
            lastMetaAlbum             = null
            lastRegexTitle            = null
            lastRegexArtist           = null
        }
    }

    fun togglePlayPause() {
        val ctrl = controladorActivo
        if (ctrl != null) {
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) ctrl.transportControls.pause()
            else ctrl.transportControls.play()
        } else {
            paquetePreferido?.let { pkg ->
                JancarAppCatalog.launch(context, pkg, Intent.FLAG_ACTIVITY_NEW_TASK)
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
        precargarNombreApp(paquete)
        JancarAppCatalog.launch(context, paquete, Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun getPaqueteActivo(): String? {
        val preferred = paquetePreferido
        val active = controladorActivo?.packageName
        if (JancarAppCatalog.isNativeRadioPackage(preferred) &&
            JancarAppCatalog.isNativeBluetoothSourcePackage(active)
        ) {
            return preferred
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
    private fun iniciarDebounce(generation: Long) {
        debounceJob?.cancel() // FIX-DOUBLE-INIT: evita job huérfano si iniciar() se llama dos veces
        debounceJob = scope.launch {
            // FIX-DEBOUNCE-FREEZE: sample(100L) asegura actualización fluida bajo bombardeo RDS.
            // SharedFlow no se cierra nunca, evitando bugs de reconexión.
            updateSignal.sample(100L).collect { publicarEstado(generation) }
        }
    }

    private fun requestUpdate() { updateSignal.tryEmit(Unit) }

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
     * SCALE_PAINT es companion (inmutable, sin riesgo de concurrencia).
     * RectF se construye inline con valores finales: una instancia local
     * por llamada, sin riesgo de corrupción entre hilos.
     *
     * REVERT-WEAKREF: ultimaCaratulaRaw vuelve a ser referencia fuerte.
     * El bitmap de MediaMetadata permanece vivo mientras la sesión esté activa —
     * Android no lo recicla bajo nosotros. Una WeakReference permitía al GC limpiar
     * la referencia de identidad (src === raw) justo cuando se necesitaba como ancla
     * de comparación, especialmente al cambiar de canción dentro del mismo álbum
     * (misma carátula, título diferente → caché por título no matchea → fallback
     * WeakReference ya recolectado → reprocesado innecesario).
     */
    private fun scaleBitmapIfNeeded(src: Bitmap?, titulo: String, artista: String, album: String): Bitmap? {
        src ?: return null

        // FIX-GC-CHURN: Si la canción es exactamente la misma, y ya tenemos la carátula procesada,
        // abortamos antes de que Android intente comprobar el generationId del IPC Bitmap fantasma.
        if (titulo.isNotEmpty() && titulo == lastMetaTitle &&
            artista == lastMetaArtist &&
            album == lastMetaAlbum &&
            ultimaCaratulaProcesada != null) {
            return ultimaCaratulaProcesada
        }

        val max = MAX_CARATULA_PX
        val generation = src.generationId
        // Referencia fuerte: el bitmap de MediaMetadata permanece vivo mientras la sesión está activa
        // (Android no lo recicla bajo nosotros). Una WeakReference permitiría al GC limpiar la referencia
        // justo cuando se necesita como ancla de comparación, derrotando el propósito de la caché.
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
            Canvas(dst).drawBitmap(src, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), SCALE_PAINT)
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

        lastMetaTitle = titulo
        lastMetaArtist = artista
        lastMetaAlbum = album

        return processed
    }

    private fun conectarSesion(controllers: List<MediaController>) {
        val nuevo = seleccionarSesionActiva(controllers)

        if (nuevo?.sessionToken == controladorActivo?.sessionToken) {
            return
        }

        controladorActivo?.unregisterCallback(mediaCallback)
        controladorActivo          = nuevo
        perfilCache                = null
        ultimoEstadoRadioValido    = null
        ultimaCaratulaRadioValida  = null
        lastGenericaTitle          = null
        lastGenericaArtist         = null
        lastMetaTitle              = null
        lastMetaArtist             = null
        lastMetaAlbum              = null
        lastRegexTitle             = null
        lastRegexArtist            = null
        controladorActivo?.registerCallback(mediaCallback)

        // FIX-PKG-PREF: si la nueva sesión activa es de una app distinta al paquete
        // preferido Y está reproduciendo/buffering activamente, actualizamos el preferido.
        // Esto corrige el caso en que el usuario abre Deezer o RockFM directamente
        // sin pasar por seleccionarApp(): el paquete preferido quedaba apuntando a la
        // última app guardada (p.ej. Spotify) y el icono del dock no se actualizaba.
        nuevo?.let { ctrl ->
            val estado = ctrl.playbackState?.state
            val activo = estado == PlaybackState.STATE_PLAYING ||
                    estado == PlaybackState.STATE_BUFFERING
            if (activo && ctrl.packageName != paquetePreferido) {
                paquetePreferido = ctrl.packageName
            }
        }

        nuevo?.packageName?.let { precargarNombreApp(it) }
        requestUpdate()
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
        val paqueteObjetivo = paquetePreferido
        val protegerRadioNativa = JancarAppCatalog.isNativeRadioPackage(paqueteObjetivo)

        val selectables = controllers.filterNot {
            protegerRadioNativa && JancarAppCatalog.isNativeBluetoothSourcePackage(it.packageName)
        }

        return selectables.firstOrNull { it.packageName == paqueteObjetivo && isSesionActiva(it) }
            ?: selectables.firstOrNull { isSesionActiva(it) }
            ?: selectables.firstOrNull { it.packageName == paqueteObjetivo }
            ?: selectables.firstOrNull()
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

        val reproduciendo = perfil?.estadosReproduciendo?.contains(estadoInt)
            ?: (estadoInt == PlaybackState.STATE_PLAYING)

        val artista = obtenerNombreArtista(ctrl, meta, perfil)
        val caratulaRaw = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        synchronized(publicationLock) {
            if (generation != lifecycleGeneration.get()) return
            publicarEstadoControlador(ctrl, meta, playbackState, perfil, artista, reproduciendo, caratulaRaw)
        }
    }

    private fun publicarEstadoSinControlador(generation: Long) {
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
        meta: MediaMetadata?,
        playbackState: PlaybackState?,
        perfil: AppProfile?,
        artista: String,
        reproduciendo: Boolean,
        caratulaRaw: Bitmap?
    ) {
        val titulo = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val caratulaProcesada = scaleBitmapIfNeeded(caratulaRaw, titulo, artista, album)
        val esRadio = perfil?.esRadio == true
        val tieneCancionReal = esRadio && artista.contains(" - ")
        val esRadioNativaSinCaratula =
            esRadioNativaSinCaratula(ctrl.packageName, meta, perfil, artista)

        if (tieneCancionReal) {
            ultimaCaratulaRadioValida = caratulaProcesada
        }

        _caratula.value = resolverCaratulaFinal(
            caratulaProcesada,
            esRadio,
            tieneCancionReal,
            esRadioNativaSinCaratula
        )

        val esGenerica = esCaratulaGenerica(meta, perfil)
        if (perfil != null && perfil.esRadio) {
            publicarEstadoRadio(
                meta,
                artista,
                reproduciendo,
                ctrl.packageName,
                perfil,
                esGenerica,
                esRadioNativaSinCaratula
            )
        } else {
            val params = MusicaParams(meta, artista, reproduciendo, ctrl.packageName, perfil, playbackState, esGenerica)
            publicarEstadoMusica(params)
        }
    }

    private fun resolverCaratulaFinal(
        caratulaProcesada: Bitmap?,
        esRadio: Boolean,
        tieneCancionReal: Boolean,
        esRadioNativaSinCaratula: Boolean
    ): Bitmap? = when {
        esRadioNativaSinCaratula -> null
        esRadio && !tieneCancionReal && ultimoEstadoRadioValido != null ->
            ultimaCaratulaRadioValida ?: caratulaProcesada
        else -> caratulaProcesada
    }

    private fun esRadioNativaSinCaratula(
        packageName: String,
        meta: MediaMetadata?,
        perfil: AppProfile?,
        artista: String
    ): Boolean {
        if (perfil?.esRadio != true) return false
        val titulo = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""

        if (titulo == lastRegexTitle && artista == lastRegexArtist) {
            return lastRegexResult
        }

        val tieneCancionReal = artista.contains(" - ") || titulo.contains(" - ")
        val result = if (tieneCancionReal) {
            false
        } else {
            val tieneFrecuencia = extraerFrecuenciaRadio(titulo) != null ||
                    extraerFrecuenciaRadio(artista) != null
            tieneFrecuencia || perfil.esRadioNativa || perfilPara(packageName)?.esRadioNativa == true
        }

        lastRegexTitle = titulo
        lastRegexArtist = artista
        lastRegexResult = result
        return result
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
        synchronized(appLabelCache) { appLabelCache[packageName] } ?: packageName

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
            appName               = obtenerNombreApp(p.packageName),
            duracion              = if (p.perfil?.ignorarDuracion == true) 0L
            else p.meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            posicion              = p.playbackState?.position ?: 0L,
            esCaratulaParaPalette = !p.esGenerica
        )
        _state.value = nuevo
    }

    private fun publicarEstadoRadio(
        meta: MediaMetadata?,
        artista: String,
        reproduciendo: Boolean,
        packageName: String,
        perfil: AppProfile,
        esGenerica: Boolean,
        esRadioNativaSinCaratula: Boolean
    ) {
        if (esRadioNativaSinCaratula) {
            val titulo = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
            val frecuencia = extraerFrecuenciaRadio(titulo)
                ?: extraerFrecuenciaRadio(artista)
                ?: ""
            val textoPrincipal = frecuencia.ifBlank {
                titulo.ifBlank { perfil.nombreMostrable ?: "FM" }
            }
            val nuevo = MusicState(
                titulo = textoPrincipal,
                artista = "",
                reproduciendo = reproduciendo,
                paqueteApp = packageName,
                appName = obtenerNombreApp(packageName),
                esCaratulaParaPalette = false,
                esRadioNativaSinCaratula = true,
                frecuenciaRadio = frecuencia
            )
            if (_state.value != nuevo) _state.value = nuevo
            return
        }

        val tieneCancionReal = artista.contains(" - ")
        val nuevo = if (tieneCancionReal) {
            MusicState(
                titulo                = artista.substringAfter(" - ").trim(),
                artista               = artista.substringBefore(" - ").trim(),
                reproduciendo         = reproduciendo,
                paqueteApp            = packageName,
                appName               = obtenerNombreApp(packageName),
                esCaratulaParaPalette = !esGenerica
            ).also { ultimoEstadoRadioValido = it }
        } else {
            ultimoEstadoRadioValido?.copy(reproduciendo = reproduciendo)
                ?: MusicState(
                    titulo                = perfil.nombreMostrable ?: "",
                    reproduciendo         = reproduciendo,
                    paqueteApp            = packageName,
                    appName               = obtenerNombreApp(packageName),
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
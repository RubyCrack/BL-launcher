package com.ruben.launcherruby.ui.activities

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.util.LruCache
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.animation.ObjectAnimator
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModelProvider
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.MusicUiState
import com.google.android.gms.maps.CameraUpdateFactory
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.HomeAutoLaunchController
import com.ruben.launcherruby.ui.home.HomeAppFallbackController
import com.ruben.launcherruby.ui.home.HomeClockFormatter
import com.ruben.launcherruby.ui.home.HomeHmiSafetyController
import com.ruben.launcherruby.ui.home.HomeLocationStatusController
import com.ruben.launcherruby.ui.home.HomeMusicAppSelectorController
import com.ruben.launcherruby.ui.home.HomeMusicUiController
import com.ruben.launcherruby.ui.home.HomePaletteExtractor
import com.ruben.launcherruby.ui.home.HomeStartupPermissionsController
import com.ruben.launcherruby.ui.home.HomeStartupHealthController
import com.ruben.launcherruby.ui.home.HomeTelemetryFormatter
import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.AutoResizeTextView
import com.ruben.launcherruby.ui.views.AngularTachoView
import com.ruben.launcherruby.ui.views.CircularGaugeView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.util.Calendar

/**
 * HomeActivity v5.1 — AC8257 Hardened Edition
 *
 * FIXES v5.1 sobre v5.0:
 *
 *  FIX-STUB-MAP  stubMapView = b.stubMapView estaba comentado (línea 396 original).
 *         Consecuencia: stubMapView era siempre null en modo "card", lo que hacía
 *         que la condición `tipo == "card" && stubMapView != null` fuera siempre
 *         false. El else-branch llamaba inicializarMapaPostLaunch() directamente
 *         con mapInflated = false, devolviendo null como MapView → el MapManager
 *         nunca se creaba → el mapa no cargaba. Esta es la causa principal del
 *         fallo intermitente observado en la pantalla izquierda (negra).
 *         Solución: descomentar la asignación.
 *
 *  FIX-SAVESTATE  MapView requiere 5 callbacks de ciclo de vida:
 *         onCreate, onResume, onPause, onSaveInstanceState, onDestroy.
 *         Faltaba onSaveInstanceState. En el AC8257 con LMK agresivo, si el
 *         proceso muere mientras la Activity está en background y el sistema
 *         intenta restaurarlo, el MapView puede quedar en estado inconsistente
 *         al recrearse (tiles corruptos, cámara reseteada a 0,0).
 *         Solución: añadir override onSaveInstanceState que delega en
 *         mapManager.guardarEstado(outState).
 */
class HomeActivity : AppCompatActivity() {

    // ── Layouts ───────────────────────────────────────────────────────────
    private sealed class Binding {
        class Classic(val b: ActivityHomeBinding) : Binding()
        class Card(val b: ActivityHomeCardBinding) : Binding()
        class Performance(val b: ActivityHomePerformanceBinding) : Binding()
    }
    private lateinit var ui: Binding
    private val classicUi     get() = (ui as? Binding.Classic)?.b
    private val cardUi        get() = (ui as? Binding.Card)?.b
    private val performanceUi get() = (ui as? Binding.Performance)?.b

    // ── Vistas resueltas UNA SOLA VEZ en initViews() ─────────────────────
    private var txtClock:          TextView? = null
    private var txtVelocidad:      TextView? = null
    private var txtTiempoDock:     TextView? = null
    private var txtSongName:       TextView? = null
    private var txtArtistAndAlbum: TextView? = null
    private var imgAppActual:      ImageView? = null
    private var btnPlayPause:      View? = null
    private var imgAlbum:          ImageView? = null
    private var albumCard:         View? = null
    private var albumGlowView:     ImageView? = null
    private var musicWidget:       View? = null
    private var musicProgress:     ProgressBar? = null
    private var musicProgressBlock: com.ruben.launcherruby.ui.views.HorizontalFillProgressView? = null
    private var musicProgressRing: com.ruben.launcherruby.ui.views.PillProgressView? = null
    private var btnSelectorMusica: View? = null
    private var iconGps:           ImageView? = null
    private var iconBluetooth:     ImageView? = null
    private var mapOverlayNoche:   View? = null
    private var mapFallbackText:    TextView? = null
    private var txtThermalWarningGlobal: TextView? = null
    private lateinit var btnHome:           View
    private lateinit var btnPhone:          View
    private lateinit var btnApps:           View
    private lateinit var btnMusic:          ImageView
    private lateinit var btnNav:            View
    private lateinit var btnWeb:            View
    private lateinit var btnSettings:       View

    // ── ViewStubs para Instant Launch (v5.0) ──────────────────────────────
    private var stubMapView: android.view.ViewStub? = null
    private var mapInflated = false

    // Opcionales (solo en algunos layouts)
    private var radioWaveView:      com.ruben.launcherruby.ui.views.RadioWaveView? = null
    private var animatedBackground: com.ruben.launcherruby.ui.views.AnimatedGradientView? = null
    private var backgroundGradient: ImageView? = null
    private var controlsLayout:     View? = null
    private var txtTimeCurrent:     TextView? = null
    private var txtTimeTotal:       TextView? = null
    private var tachoViewCard:      AngularTachoView? = null
    private var btnNext:            View? = null
    private var btnPrev:            View? = null
    private var btnModoNoche:       View? = null

    // Vistas del Mapa (Soportan ViewStub en modo Card)
    private var navInfoCard:        View? = null
    private var navProgressBar:     ProgressBar? = null
    private var txtNavDist:         TextView? = null
    private var txtNavStreet:       TextView? = null
    private var btnZoomInCard:      View? = null
    private var btnZoomOutCard:     View? = null
    private var btnVolume:          View? = null
    private var btnCompass:         View? = null

    // Fix v4.3 Gold: Vistas que causaban errores de referencia
    private var txtWeatherLabel:    TextView? = null
    private var txtKmh:             View?     = null

    // Cards (v3.5.0) - Soportan carga diferida
    private var cardRpm:     com.google.android.material.card.MaterialCardView? = null
    private var cardWeather: com.google.android.material.card.MaterialCardView? = null
    private var cardMusic:   com.google.android.material.card.MaterialCardView? = null

    // Slots modulares — solo Card dashboard
    private var slotCardA: android.widget.FrameLayout? = null
    private var slotCardB: android.widget.FrameLayout? = null

    // Performance Dashboard Gauges (v4.1)
    private var gaugeTurbo:   CircularGaugeView? = null
    private var gaugeCoolant: CircularGaugeView? = null
    private var gaugeLoad:    CircularGaugeView? = null
    private var gaugeIntake:  CircularGaugeView? = null
    private var gaugeVoltage: CircularGaugeView? = null
    private var gaugeOil:     CircularGaugeView? = null

    // ── Variables Globales ──────────────────────────────────────────────────
    private val prefs: SharedPreferences by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private val clockFormatter by lazy { HomeClockFormatter() }
    private val autoLaunchController by lazy {
        HomeAutoLaunchController(
            applicationContext,
            profilePrefs,
            lifecycleScope
        ) { isDestroyed || isFinishing }
    }
    private val musicManager: MusicManager get() = viewModel.musicManager
    private val viewModel: HomeViewModel by lazy {
        ViewModelProvider(this)[HomeViewModel::class.java]
    }
    private var mapManager: MapManager? = null

    // ── Estado interno y Caché de UI (v4.4 Efficiency) ─────────────────────
    private var cacheUltimasRpm:      String? = null
    private var cacheUltimaVelocidad: String? = null
    private var cacheUltimoColorBordeRpm: Int? = null
    private var cacheUltimoBoost:     String? = null
    private var cacheUltimaTelemetria:String? = null
    private var cacheUltimoTermico:   String? = null
    private var cacheUltimoReloj:     String? = null
    private var cacheUltimoTitulo:    String? = null
    private var cacheUltimoPaquete:   String? = null
    private var cachePaletteKey:      Long = -1L
    private var cachePaletteResult:   HomePaletteExtractor.Result? = null
    private var paletteSolicitadaKey: Long = -1L
    private var radioWaveDefaultHeight = 0
    private var songTextNormalSizePx = 0f
    private var artistTextNormalSizePx = 0f
    private var songTextNormalTypeface: Typeface? = null
    private var fmTunerTypeface: Typeface? = null
    private var fmTunerModeActive = false

    // FIX: LruCache limitado por bytes en lugar de por conteo de entradas.
    // Un Drawable de icono puede ocupar 30-150 KB según densidad de pantalla.
    // Con límite de 20 entradas se podía retener hasta ~3 MB sin control real.
    // Límite de 512 KB: cubre ~10-15 iconos típicos sin presionar la RAM de 1 GB.
    // sizeOf() estima el tamaño en KB del Drawable a partir de sus dimensiones
    // intrínsecas. Para Drawables sin tamaño intrínseco se asume 4 KB (icono pequeño).
    private val iconCache = object : LruCache<String, android.graphics.drawable.Drawable>(512) {
        override fun sizeOf(key: String, value: android.graphics.drawable.Drawable): Int {
            val w = value.intrinsicWidth.takeIf { it > 0 } ?: 48
            val h = value.intrinsicHeight.takeIf { it > 0 } ?: 48
            // ARGB_8888: 4 bytes per pixel → /1024 para KB
            return (w * h * 4).coerceAtLeast(1024) / 1024
        }
    }
    private val musicAppSelectorController by lazy {
        // FIX BUG 4: profilePrefs compartido — evita 3 instancias de ProfilePrefsManager
        HomeMusicAppSelectorController(this, lifecycleScope, musicManager, profilePrefs)
    }
    private val appFallbackController by lazy {
        // FIX BUG 4: profilePrefs compartido
        HomeAppFallbackController(this, lifecycleScope, profilePrefs)
    }
    private val hmiSafetyController by lazy {
        HomeHmiSafetyController(
            this,
            prefs,
            lifecycleScope,
            restoreMusicControls = { actualizarVisibilidadControles(ultimoEstado ?: musicManager.state.value) },
            updateThermalPerformance = ::actualizarEstadoTermicoPerformance
        )
    }
    private val locationStatusController by lazy {
        HomeLocationStatusController(
            this,
            prefs,
            lifecycleScope,
            isActivityDestroyed = { isDestroyed || isFinishing },
            updateSpeedText = { txtVelocidad?.text = it },
            updateMapPosition = { mapManager?.actualizarPosicion(it) },
            updateWeatherPosition = { viewModel.weatherManager.actualizarPosicionGps(it) }
        )
    }
    private val musicUiController by lazy { HomeMusicUiController() }
    private val startupPermissionsController by lazy {
        HomeStartupPermissionsController(this, prefs) {
            iniciarGPS()
            actualizarIconosEstado()
            gestionarVisualizador(musicManager.state.value)
            solicitarPermisoSiNecesario()
        }
    }
    private val startupHealthController by lazy {
        HomeStartupHealthController(this, lifecycleScope, musicManager, viewModel.carManager)
    }

    private var dashboardActual:   String? = null
    private var ultimoEstadoNoche: Boolean? = null
    private var isNeedleSweepActive = false
    private var hasPerformedSweep = false
    private var cacheRealTelemetryState: TelemetryUiState? = null
    private var ultimoEstadoLuces: Boolean? = null
    private var ultimoEstado:      MusicManager.MusicState? = null
    private var vinylAnimator:     ObjectAnimator? = null
    private var albumGlowAnimator: ObjectAnimator? = null
    private var needleSweepAnimatorSet: android.animation.AnimatorSet? = null
    private var dynamicAlbumBackgroundCache: Boolean? = null
    private var cachedMusicProgressStyle: String? = null
    private var cachedWaveMode: String? = null
    private var cachedUiTheme: String? = null
    private var cachedMotionMode: String? = null
    private var cachedReduceMotionWhileDriving: Boolean? = null
    private var cachedSpeedAdaptiveHmi: Boolean? = null
    // FIX HOT-PATH: vinyl y formato hora leídos en rutas frecuentes → cacheados en onResume()
    private var cachedVinylEffect: Boolean? = null
    private var cachedFormatoHora: String? = null
    private var ultimoTimestamp    = 0L

    // FIX #8: lifecycleScope con mainImmediate.
    private var progressJob: Job? = null
    private var paletteJob: Job? = null
    private var blurJob: Job? = null
    private var radioWaveStopJob: Job? = null
    private var velocidadEsKm = true
    private var velocimetroVisible = true

    // FIX v3.4.5: Gating de Telemetría.
    private var ultimoUpdateVisualTacho = 0L

    // FIX #7: modoNocheForzado cacheado en memoria.
    private var _modoNocheForzado: String = ""

    private var modoNocheForzado: String
        get() = _modoNocheForzado
        set(value) {
            if (_modoNocheForzado == value) return
            _modoNocheForzado = value
            profilePrefs.putString(Prefs.Key.MODO_NOCHE, value)
        }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tipo = profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        dashboardActual = tipo

        _modoNocheForzado = profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)

        ui = when (tipo) {
            "card" -> Binding.Card(ActivityHomeCardBinding.inflate(layoutInflater).also { setContentView(it.root) })
            "performance" -> Binding.Performance(ActivityHomePerformanceBinding.inflate(layoutInflater).also { setContentView(it.root) })
            else -> Binding.Classic(ActivityHomeBinding.inflate(layoutInflater).also { setContentView(it.root) })
        }

        initViews()
        window.ocultarBarrasSistema()
        configurarBotones()
        if (!startupPermissionsController.requestIfNeeded()) {
            solicitarPermisoSiNecesario()
        }
        iniciarRelojCoroutine()
        aplicarModoNoche()
        viewModel.weatherManager.pedirConPrefs()

        // ── INICIALIZACIÓN DEL MAPA ──
        // Card se inicializa inline: un launch diferido podía arrancar MapView
        // después de onPause() y dejarlo sin su pausa correspondiente.
        if (tipo == "card") {
            inflarComponentesPesados()
            reaplicarModoNochePostInflate()   // FIX-MODONOCHE-PREINFLATE
            inicializarMapaPostLaunch(savedInstanceState)
        } else {
            // FIX-CLASSIC-STUB: inflarComponentesPesados también infla el stub,
            // pero para classic no hay Binding.Card → llamamos directamente inflate().
            // stubMapView se asigna en initViews() → bloque Classic.
            val stub = stubMapView
            if (stub != null) {
                stub.inflate()
                mapInflated = true
            }
            reaplicarModoNochePostInflate()       // FIX-MODONOCHE-PREINFLATE
            inicializarMapaPostLaunch(savedInstanceState)
        }

        observarFlujosDeDatos()
        autoLaunchController.schedulePostStartup()
        startupHealthController.scheduleCheck()
        startNeedleSweepAnimation()
    }

    /**
     * MapView necesita onSaveInstanceState para preservar su
     * estado (tiles, posición, zoom) ante kills del LMK del AC8257.
     * Sin este guardado, al restaurar el proceso el mapa recarga la escena desde cero y
     * puede arrancar en lat 0/0 o con tiles corruptos.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapManager?.guardarEstado(outState)
    }

    private fun inflarComponentesPesados() {
        // FIX-STUB-INFLATE: el stub DEBE inflarse aquí antes de buscar el MapView.
        // Sin inflate() el ViewStub es un nodo de tamaño 0 y R.id.mapView no existe
        // en el árbol → root.findViewById(R.id.mapView) devuelve null → MapManager
        // nunca se crea → pantalla negra. Esta era la causa raíz principal del fallo.
        val stub = stubMapView
        if (stub != null) {
            stub.inflate()
            mapInflated = true
        }

        val root = when (val u = ui) {
            is Binding.Card -> u.b.root
            else -> return
        }

        // Vistas del XML padre — siempre disponibles, independientemente del stub.
        txtVelocidad   = root.findViewById(R.id.txtVelocidad)
        txtKmh         = root.findViewById(R.id.txtKmh)
        iconGps        = root.findViewById(R.id.iconGps)
        iconBluetooth  = root.findViewById(R.id.iconBluetooth)
        // mapOverlayNoche vive en stub_map_content → disponible DESPUÉS de inflate()
        mapOverlayNoche = root.findViewById(R.id.mapOverlayNoche)
        mapFallbackText = root.findViewById(R.id.mapFallbackText)

        navInfoCard    = root.findViewById(R.id.navInfoCard)
        navProgressBar = root.findViewById(R.id.navProgressBar)
        txtNavDist     = root.findViewById(R.id.txtNavDist)
        txtNavStreet   = root.findViewById(R.id.txtNavStreet)

        btnZoomInCard  = root.findViewById(R.id.btnZoomInCard)
        btnZoomOutCard = root.findViewById(R.id.btnZoomOutCard)
        btnVolume      = root.findViewById(R.id.btnVolume)
        btnCompass     = root.findViewById(R.id.btnCompass)

        configurarBotonesMapaCard()
    }

    private fun inicializarMapaPostLaunch(savedInstanceState: Bundle?) {
        // FIX-FINDVIEWBYID-ROOT: NO usar window.decorView.rootView.
        // En ROMs de head unit Android 9 el DecorView añade capas intermedias
        // (status bar, navigation bar stubs) que en algunos casos no propagan
        // correctamente el árbol de vistas de la Activity hacia el Content Frame.
        // Buscar desde la raíz del binding garantiza el árbol correcto.
        // El ViewStub ya fue inflado antes de llegar aquí (en onCreate o en
        // inflarComponentesPesados), así que R.id.mapView ya existe en el árbol.
        val bindingRoot: android.view.View = when (val u = ui) {
            is Binding.Classic    -> u.b.root
            is Binding.Card       -> u.b.root
            is Binding.Performance -> u.b.root
        }

        val mv: com.google.android.gms.maps.MapView? = bindingRoot.findViewById(R.id.mapView)
        mapFallbackText = bindingRoot.findViewById(R.id.mapFallbackText)
        actualizarFallbackMapa()

        if (mv == null) {
            MapDiagnostics.markError("Home mapView null; mapInflated=$mapInflated")
            android.util.Log.e("HomeActivity", "inicializarMapaPostLaunch: mapView es null — " +
                    "stub no inflado o id incorrecto. mapInflated=$mapInflated")
            return
        }

        mapManager = MapManager(
            context = this,
            mapView = mv,
            onMapLoaded = {
                val shield = bindingRoot.findViewById<View>(R.id.mapFlashbangShield)
                val allowsMotion = MotionSettingsManager.allowsDecorativeMotion(cachedMotionMode ?: "normal")
                if (allowsMotion) {
                    shield?.animate()?.alpha(0f)?.setDuration(500)?.withEndAction { shield.visibility = View.GONE }
                } else {
                    shield?.visibility = View.GONE
                }
            },
            onNavegacion = { d, c -> activarNavegacionUI(d, c) }
        ).also {
            it.inicializar(savedInstanceState)
            it.setPreferenciaEstilo(
                profilePrefs.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE)
            )
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                it.iniciar()
            }
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                it.reanudar()
            }
        }
        actualizarFallbackMapa()
    }

    private fun actualizarFallbackMapa() {
        val fallback = mapFallbackText ?: return
        val state = MapDiagnostics.inspect(this)
        if (state.usable) {
            fallback.visibility = View.GONE
            return
        }
        fallback.text = "MAPA NO DISPONIBLE\n${MapDiagnostics.compactStatus(this)}"
        fallback.visibility = View.VISIBLE
    }

    private fun configurarBotonesMapaCard() {
        btnZoomInCard?.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) }
        btnZoomOutCard?.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) }
        btnVolume?.setOnClickListener { (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_SAME, android.media.AudioManager.FLAG_SHOW_UI) }
        btnCompass?.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
    }

    override fun onStart() {
        super.onStart()
        mapManager?.iniciar()
        viewModel.registrarTelemetria()
    }

    override fun onStop() {
        viewModel.desregistrarTelemetria()
        mapManager?.detener()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        autoLaunchController.cancelPendingReturn()
        if (profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO) != dashboardActual) { recreate(); return }

        // Cachear preferencias para evitar lectura en Main Thread en paths calientes
        dynamicAlbumBackgroundCache = profilePrefs.getBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, Prefs.Default.DYNAMIC_ALBUM_BACKGROUND)
        cachedMusicProgressStyle = profilePrefs.getString(Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE)
        cachedWaveMode = profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE)
        cachedUiTheme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        cachedMotionMode = MotionSettingsManager.normalize(
            profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE)
        )
        cachedReduceMotionWhileDriving = profilePrefs.getBoolean(
            Prefs.Key.REDUCE_MOTION_WHILE_DRIVING,
            Prefs.Default.REDUCE_MOTION_WHILE_DRIVING
        )
        cachedSpeedAdaptiveHmi = prefs.getBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, Prefs.Default.SPEED_ADAPTIVE_HMI)
        // FIX HOT-PATH: cachear aquí para evitar lecturas de prefs en actualizarEfectoVinilo()
        // (llamada desde onMusicStateChanged, ruta frecuente) y actualizarRelojYCalendario()
        // (cada 30 s en Main Thread dentro de repeatOnLifecycle).
        cachedVinylEffect  = profilePrefs.getBoolean(Prefs.Key.VINYL_EFFECT, Prefs.Default.VINYL_EFFECT)
        cachedFormatoHora  = profilePrefs.getString(Prefs.Key.FORMATO_HORA, Prefs.Default.FORMATO_HORA)

        velocidadEsKm = profilePrefs.getString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"
        velocimetroVisible = prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        txtVelocidad?.visibility = if (velocimetroVisible) View.VISIBLE else View.GONE
        txtKmh?.visibility = if (velocimetroVisible) View.VISIBLE else View.GONE
        _modoNocheForzado = profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        window.ocultarBarrasSistema()
        aplicarPreferenciaMovimiento()
        musicManager.iniciar()
        viewModel.weatherManager.refrescarPreferencias()
        iniciarGPS()
        mapManager?.reanudar()
        actualizarFallbackMapa()
        actualizarIconosEstado()
        aplicarTemaSeleccionado()
        reaplicarFondoMusicalActual()
        aplicarWowModeEfectos()
        actualizarVisibilidadControles(ultimoEstado ?: musicManager.state.value)

        navInfoCard?.visibility = View.GONE
        navProgressBar?.visibility = View.GONE

        sincronizarLedsFisicos(null)
    }

    override fun onPause() {
        super.onPause()
        animatedBackground?.pausarAnimador()
        // FIX-A4: Pausar/cancelar animators INFINITE para que no mantengan
        // referencias fuertes a views de la Activity mientras está en background.
        // Sin esto, el LMK del AC8257 no puede reclamar la Activity.
        albumGlowAnimator?.cancel()
        albumGlowView?.alpha = 0f
        albumGlowView?.visibility = View.GONE
        vinylAnimator?.let { if (it.isStarted) it.pause() }
        detenerGPS()
        radioWaveStopJob?.cancel()
        radioWaveStopJob = null
        radioWaveView?.detener()
        mapManager?.pausar()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        mapManager?.bajaMemoria()
    }

    override fun onDestroy() {
        super.onDestroy()
        needleSweepAnimatorSet?.cancel()
        // FIX-A4+M1: Cancelar animators INFINITE para liberar referencias a views.
        albumGlowAnimator?.cancel()
        albumGlowAnimator = null
        vinylAnimator?.cancel()
        vinylAnimator = null
        progressJob?.cancel()
        paletteJob?.cancel()
        blurJob?.cancel()
        radioWaveStopJob?.cancel()
        detenerGPS()
        radioWaveView?.detener()
        mapManager?.liberar()
        // FIX: cerrar selector de música para que coroutines pendientes no
        // accedan a un PopupWindow ya dismissed.
        musicAppSelectorController.dismiss()
        // FIX: limpiar el perfil activo del controlador de auto-launch.
        // Si HomeActivity se recrea (p.ej. cambio de dashboard), el auto-launch
        // puede volver a dispararse para ese perfil sin afectar a otros perfiles.
        autoLaunchController.clearProfile(profilePrefs.activeProfile)
        autoLaunchController.destroy()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapManager?.bajaMemoria()
    }

    private fun initViews() {
        when (val u = ui) {
            is Binding.Classic -> {
                val b = u.b
                txtClock = b.txtClockMap; txtVelocidad = b.txtVelocidad; txtTiempoDock = b.txtMapTempValor
                txtSongName = b.txtSongName; txtArtistAndAlbum = b.txtArtistAndAlbum; imgAppActual = b.imgAppActual
                btnPlayPause = b.btnPlayPause; imgAlbum = b.imgAlbum; albumCard = b.cardAlbum; musicWidget = b.musicWidget
                albumGlowView = b.albumGlowView
                musicProgress = b.musicProgress; btnSelectorMusica = b.btnSelectorMusica
                musicProgressBlock = b.musicProgressBlock
                musicProgressRing = b.musicProgressRing

                // FIX-CLASSIC-STUB-ASSIGN: stubMapView debe asignarse aquí.
                // En classic, iconGps, iconBluetooth y mapOverlayNoche viven en
                // stub_map_content.xml → solo estarán disponibles DESPUÉS de inflate(),
                // que ocurre en onCreate() justo tras initViews(). Las referencias
                // se resolverán en inicializarMapaPostLaunch via root.findViewById().
                stubMapView = b.stubMapView

                iconGps = b.root.findViewById(R.id.iconGps)
                iconBluetooth = b.root.findViewById(R.id.iconBluetooth)
                mapOverlayNoche = b.root.findViewById(R.id.mapOverlayNoche)
                txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                btnHome = b.bottomDock.btnHome; btnPhone = b.bottomDock.btnPhone; btnApps = b.bottomDock.btnApps; btnMusic = b.bottomDock.btnMusic
                btnNav = b.bottomDock.btnNav; btnWeb = b.bottomDock.btnWeb; btnSettings = b.bottomDock.btnSettings
                animatedBackground = b.animatedBackground; backgroundGradient = b.backgroundGradient
                radioWaveView = b.radioWaveView; controlsLayout = b.controlsLayout; btnModoNoche = null
                btnNext = b.btnNext; btnPrev = b.btnPrev
                txtKmh = b.root.findViewById(R.id.txtKmh)
                txtWeatherLabel = b.root.findViewById(R.id.txtWeatherLabel)
            }
            is Binding.Card -> {
                val b = u.b
                cardRpm = b.rpmWidget; cardWeather = b.weatherWidget; cardMusic = b.musicWidget
                txtClock = b.txtClockStrip; txtTiempoDock = b.txtTiempoDock
                txtSongName = b.txtSongName; txtArtistAndAlbum = b.txtArtistAndAlbum; imgAppActual = b.imgAppActual
                btnPlayPause = b.btnPlayPause; imgAlbum = b.imgAlbum; albumCard = b.cardAlbum; musicWidget = b.musicWidget
                albumGlowView = null // Only exists in Classic mode currently
                musicProgress = b.musicProgress; btnSelectorMusica = b.btnSelectorMusica
                musicProgressBlock = b.musicProgressBlock
                musicProgressRing = b.musicProgressRing

                btnHome = b.bottomDock.btnHome; btnPhone = b.bottomDock.btnPhone; btnApps = b.bottomDock.btnApps; btnMusic = b.bottomDock.btnMusic
                btnNav = b.bottomDock.btnNav; btnWeb = b.bottomDock.btnWeb; btnSettings = b.bottomDock.btnSettings
                animatedBackground = b.musicAnimatedBackground; backgroundGradient = b.backgroundGradient
                radioWaveView = b.radioWaveView; controlsLayout = b.controlsLayout
                txtTimeCurrent = null; txtTimeTotal = null; tachoViewCard = b.tachoViewCard
                btnNext = b.btnNext; btnPrev = b.btnPrev; slotCardA = b.slotCardA; slotCardB = b.slotCardB
                txtWeatherLabel = b.root.findViewById(R.id.txtWeatherLabel)
                txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                // FIX-STUB-MAP: asignación descomentada. Sin esta línea,
                // stubMapView era siempre null y el mapa nunca se inicializaba
                // en modo "card" — causa raíz del fallo intermitente.
                stubMapView = b.stubMapView
            }
            is Binding.Performance -> {
                val b = u.b
                txtClock = null; txtVelocidad = b.txtVelocidadPerf; txtTiempoDock = null
                txtSongName = null; txtArtistAndAlbum = null; imgAppActual = null
                btnPlayPause = null; imgAlbum = null; albumCard = null; musicWidget = null
                albumGlowView = null
                musicProgress = null; musicProgressBlock = null; musicProgressRing = null; btnSelectorMusica = null

                iconGps = b.root.findViewById(R.id.iconGps)
                iconBluetooth = b.root.findViewById(R.id.iconBluetooth)
                mapOverlayNoche = b.root.findViewById(R.id.mapOverlayNoche)
                txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                btnHome = b.bottomDock.btnHome; btnPhone = b.bottomDock.btnPhone; btnApps = b.bottomDock.btnApps; btnMusic = b.bottomDock.btnMusic
                btnNav = b.bottomDock.btnNav; btnWeb = b.bottomDock.btnWeb; btnSettings = b.bottomDock.btnSettings
                animatedBackground = b.animatedBackground; radioWaveView = null

                gaugeTurbo = b.gaugeTurbo; gaugeCoolant = b.gaugeCoolant; gaugeLoad = b.gaugeLoad
                gaugeIntake = b.gaugeIntake; gaugeVoltage = b.gaugeVoltage; gaugeOil = b.gaugeOil

                txtWeatherLabel = b.root.findViewById(R.id.txtWeatherLabel)
                txtKmh = b.root.findViewById(R.id.txtKmh)
            }
        }
        cacheMusicUiDefaults()
        hmiSafetyController.bindViews(controlsLayout, txtSongName, animatedBackground, radioWaveView)
        locationStatusController.bindIcons(iconGps, iconBluetooth)
        musicUiController.bindViews(
            HomeMusicUiController.MusicViews(
                musicProgress,
                musicProgressBlock,
                musicProgressRing,
                albumCard,
                txtTimeCurrent,
                txtTimeTotal,
                btnPlayPause,
                controlsLayout,
                btnPrev,
                btnNext
            ),
            ui is Binding.Card
        )
        if (ui is Binding.Card) inflarSlots()
        aplicarWowModeEfectos()
    }

    private fun aplicarWowModeEfectos() {
        val neon = prefs.getBoolean("neon_glow_enabled", true)
        val thermal = prefs.getBoolean("thermal_glow_enabled", true)
        val metal = prefs.getBoolean("metal_glow_enabled", true)

        tachoViewCard?.isNeonGlowEnabled = neon
        radioWaveView?.setThermalGlow(thermal)

        gaugeTurbo?.isMetalGlowEnabled = metal
        gaugeCoolant?.isMetalGlowEnabled = metal
        gaugeLoad?.isMetalGlowEnabled = metal
        gaugeIntake?.isMetalGlowEnabled = metal
        gaugeVoltage?.isMetalGlowEnabled = metal
        gaugeOil?.isMetalGlowEnabled = metal
    }

    private fun cacheMusicUiDefaults() {
        val waveHeight = radioWaveView?.layoutParams?.height ?: 0
        if (radioWaveDefaultHeight <= 0 && waveHeight > 0) radioWaveDefaultHeight = waveHeight
        if (songTextNormalSizePx <= 0f) {
            txtSongName?.let { view ->
                songTextNormalSizePx = view.textSize
                songTextNormalTypeface = view.typeface
            }
        }
        if (artistTextNormalSizePx <= 0f) {
            txtArtistAndAlbum?.let { artistTextNormalSizePx = it.textSize }
        }
    }

    private fun actualizarModoRadioFmNativa(state: MusicManager.MusicState) {
        val activar = state.esRadioNativaSinCaratula
        if (activar == fmTunerModeActive) return
        fmTunerModeActive = activar

        // WOW Factor: Crossfade Animations
        if (activar) {
            albumCard?.animate()?.alpha(0f)?.setDuration(300)?.withEndAction { albumCard?.visibility = View.GONE }
            imgAlbum?.animate()?.alpha(0f)?.setDuration(300)?.withEndAction { imgAlbum?.visibility = View.GONE }
            txtArtistAndAlbum?.animate()?.alpha(0f)?.setDuration(300)?.withEndAction { txtArtistAndAlbum?.visibility = View.GONE }
            albumGlowView?.animate()?.alpha(0f)?.setDuration(300)?.withEndAction { albumGlowView?.visibility = View.GONE }
        } else {
            albumCard?.apply { visibility = View.VISIBLE; alpha = 0f; animate().alpha(1f).setDuration(300).withEndAction(null) }
            imgAlbum?.apply { visibility = View.VISIBLE; alpha = 0f; animate().alpha(1f).setDuration(300).withEndAction(null) }
            txtArtistAndAlbum?.apply { visibility = View.VISIBLE; alpha = 0f; animate().alpha(1f).setDuration(300).withEndAction(null) }
            albumGlowView?.apply { visibility = View.VISIBLE; alpha = 0f }
        }

        configurarTextoSintonizador(activar)
        configurarRadioWaveSintonizador(activar)
    }

    private fun configurarTextoSintonizador(activar: Boolean) {
        val song = txtSongName ?: return
        (song as? AutoResizeTextView)?.autoResizeEnabled = !activar
        if (activar) {
            // WOW Factor: Tipografía gigante y gruesa para el modo FM
            if (fmTunerTypeface == null) fmTunerTypeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            song.setTypeface(fmTunerTypeface)
            song.setTextSize(
                TypedValue.COMPLEX_UNIT_SP,
                if (ui is Binding.Card) 72f else 84f
            )
        } else {
            song.setTypeface(songTextNormalTypeface, Typeface.BOLD)
            if (songTextNormalSizePx > 0f) {
                song.setTextSize(TypedValue.COMPLEX_UNIT_PX, songTextNormalSizePx)
            }
            if (artistTextNormalSizePx > 0f) {
                txtArtistAndAlbum?.setTextSize(TypedValue.COMPLEX_UNIT_PX, artistTextNormalSizePx)
            }
        }
    }

    private fun configurarRadioWaveSintonizador(activar: Boolean) {
        val wave = radioWaveView ?: return
        val params = wave.layoutParams ?: return
        val targetHeight = if (activar) {
            (resources.displayMetrics.density * FM_WAVE_HEIGHT_DP).toInt()
        } else {
            radioWaveDefaultHeight.takeIf { it > 0 } ?: params.height
        }
        if (params.height != targetHeight) {
            params.height = targetHeight
            wave.layoutParams = params
        }
    }

    private fun iniciarRelojCoroutine() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    actualizarRelojYCalendario()
                    comprobarModoNocheAutomatico()
                    if (prefs.getBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, Prefs.Default.THERMAL_WATCHDOG_ON)) comprobarSaludTermica()
                    delay(30_000L)
                }
            }
        }
    }

    private fun inflarSlots() {
        // En v4.0 los slots se manejan via layout resources existentes.
    }

    private fun observarFlujosDeDatos() {
        lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.musicUiState.collectLatest { onMusicUiStateChanged(it) } }
                launch { musicManager.state.collectLatest { onMusicStateChanged(it) } }
                launch { viewModel.weatherUiState.collectLatest { onWeatherUiStateChanged(it) } }
                launch { viewModel.telemetryUiState.collectLatest { onTelemetryUiStateChanged(it) } }
                launch { musicManager.caratulaFlow.collectLatest { actualizarCaratula(it) } }
                launch { com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.collectLatest { onMcuStateChanged(it) } }
            }
        }
    }

    private fun onMcuStateChanged(state: com.ruben.launcherruby.utils.McuState) {
        if (state.reverseActive) {
            animatedBackground?.pausarAnimador()
            albumGlowAnimator?.cancel()
            albumGlowView?.alpha = 0f
            albumGlowView?.visibility = android.view.View.GONE
            radioWaveView?.let(::ocultarVisualizador)
            mapManager?.pausar()
        } else {
            aplicarPreferenciaMovimiento()
            gestionarVisualizador(musicManager.state.value)
            mapManager?.reanudar()
        }
    }

    private fun onTelemetryUiStateChanged(state: TelemetryUiState) {
        LauncherEventBus.updateTelemetry(state.status, state.statusDetail)
        actualizarEstadoTelemetriaPerformance(state.status)

        if (state.requiresWeatherFallback) {
            viewModel.weatherManager.actualizarTemperaturaCanbus(null)
        } else {
            actualizarTemperaturaVisual(state.rawState)
        }

        if (isNeedleSweepActive) {
            cacheRealTelemetryState = state
        } else {
            actualizarRpmVisual(state)
            actualizarWidgetsPerformance(state)
        }

        actualizarLucesModoNoche(state.rawState)
        actualizarIconosEstadoSiProcede()
        gestionarHmiPorVelocidad(state.speed)
    }

    private fun actualizarRpmVisual(state: TelemetryUiState) {
        val ahora = android.os.SystemClock.uptimeMillis()

        if (state.rpmText != cacheUltimasRpm) {
            classicUi?.txtRpm?.text = state.rpmText
            cardUi?.txtRpmCard?.text = state.rpmText
            cacheUltimasRpm = state.rpmText
        }

        if (state.rpmBorderColor != cacheUltimoColorBordeRpm) {
            classicUi?.cardRpmMap?.strokeColor = state.rpmBorderColor
            cardUi?.rpmWidget?.strokeColor = state.rpmBorderColor
            cacheUltimoColorBordeRpm = state.rpmBorderColor
        }

        if (ahora - ultimoUpdateVisualTacho >= GATING_TACHO_MS) {
            tachoViewCard?.setRpm(state.rpm)
            performanceUi?.tachoViewPerformance?.setRpm(state.rpm)
            ultimoUpdateVisualTacho = ahora
        }
    }

    private fun startNeedleSweepAnimation() {
        if (hasPerformedSweep) return
        hasPerformedSweep = true
        isNeedleSweepActive = true

        val maxRpm = 8000
        val maxSpeed = 240 // WOW Factor: Startup de vehículo de rendimiento

        val sweepUp = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 800
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val fraction = anim.animatedValue as Float
                aplicarValoresSweep((maxRpm * fraction).toInt(), (maxSpeed * fraction).toInt())
            }
        }

        val sweepDown = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 600
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { anim ->
                val fraction = anim.animatedValue as Float
                val realRpm = cacheRealTelemetryState?.rpm ?: 0
                val realSpeed = cacheRealTelemetryState?.speed ?: 0
                val currentRpm = (maxRpm * fraction).toInt().coerceAtLeast(realRpm)
                val currentSpeed = (maxSpeed * fraction).toInt().coerceAtLeast(realSpeed)
                aplicarValoresSweep(currentRpm, currentSpeed)
            }
        }

        needleSweepAnimatorSet = android.animation.AnimatorSet().apply {
            playSequentially(sweepUp, sweepDown)
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    isNeedleSweepActive = false

                    // Forzar actualización de cache para que los valores reales se pinten
                    cacheUltimaVelocidad = null
                    cacheUltimasRpm = null

                    cacheRealTelemetryState?.let {
                        actualizarRpmVisual(it)
                        actualizarWidgetsPerformance(it)
                    } ?: run {
                        aplicarValoresSweep(0, 0)
                    }
                }
            })
            start()
        }
    }

    private fun aplicarValoresSweep(rpm: Int, speed: Int) {
        val rpmText = rpm.toString()
        val speedText = speed.toString()

        classicUi?.txtRpm?.text = rpmText
        cardUi?.txtRpmCard?.text = rpmText
        txtVelocidad?.text = speedText

        tachoViewCard?.setRpm(rpm)
        performanceUi?.tachoViewPerformance?.setRpm(rpm)

        if (ui is Binding.Performance) {
            val b = (ui as Binding.Performance).b
            b.txtRpmPerf.text = rpmText
            b.txtVelocidadPerf.text = speedText
        }
    }

    private fun actualizarWidgetsPerformance(state: TelemetryUiState) {
        if (ui !is Binding.Performance) return
        val b = (ui as Binding.Performance).b

        b.txtRpmPerf.text = state.rpmText

        if (state.speedText != cacheUltimaVelocidad) {
            b.txtVelocidadPerf.text = state.speedText
            cacheUltimaVelocidad = state.speedText
        }

        if (state.boostText != cacheUltimoBoost) {
            b.txtBoostPerf.text = state.boostText
            cacheUltimoBoost = state.boostText
        }

        val s = state.rawState
        gaugeTurbo?.setData(HomeTelemetryFormatter.floatValueOrZero(s.turboBoost), 0f, 2f, "TURBO", "BAR", COLOR_GAUGE_TURBO)
        gaugeCoolant?.setData(HomeTelemetryFormatter.intValueOrZero(s.coolantTemp), 40f, 120f, "COOLANT", "°C", COLOR_GAUGE_COOLANT)
        gaugeLoad?.setData(HomeTelemetryFormatter.floatValueOrZero(s.engineLoad), 0f, 100f, "LOAD", "%", COLOR_GAUGE_LOAD)

        gaugeIntake?.setData(0f, 0f, 60f, "INTAKE", "°C", COLOR_GAUGE_INTAKE)
        gaugeVoltage?.setData(HomeTelemetryFormatter.floatValueOrZero(s.batteryVoltage), 10f, 15f, "VOLTAGE", "V", COLOR_GAUGE_VOLTAGE)
        gaugeOil?.setData(0f, 40f, 150f, "OIL", "°C", COLOR_GAUGE_OIL)
    }

    private fun actualizarEstadoTelemetriaPerformance(status: LauncherEventBus.TelemetryStatus) {
        val texto = when (status) {
            LauncherEventBus.TelemetryStatus.TORQUE -> "TORQUE OK"
            LauncherEventBus.TelemetryStatus.HYBRID -> "HYBRID OK"
            LauncherEventBus.TelemetryStatus.CANBUS -> "CANBUS OK"
            LauncherEventBus.TelemetryStatus.TIMEOUT -> "SIN DATOS"
            LauncherEventBus.TelemetryStatus.UNKNOWN -> "OBD --"
        }
        if (texto == cacheUltimaTelemetria) return
        performanceUi?.txtTelemetryStatusPerf?.text = texto
        performanceUi?.txtTelemetryStatusPerf?.setTextColor(
            if (status == LauncherEventBus.TelemetryStatus.TIMEOUT) COLOR_TEXT_WARNING else COLOR_TEXT_NORMAL
        )
        cacheUltimaTelemetria = texto
    }

    private fun actualizarEstadoTermicoPerformance(active: Boolean, tempC: Int?) {
        val baseText = tempC?.let { "CPU $it°C" } ?: "TEMP N/A"
        val texto = if (active) "THERMAL OVERHEAT" else baseText

        if (texto == cacheUltimoTermico) return
        performanceUi?.txtThermalStatusPerf?.text = texto
        performanceUi?.txtThermalStatusPerf?.setTextColor(
            if (active) COLOR_TEXT_WARNING else COLOR_TEXT_MUTED
        )
        txtThermalWarningGlobal?.visibility = if (active) View.VISIBLE else View.GONE
        txtThermalWarningGlobal?.text = if (active) tempC?.let { "$it°C" } ?: "THERMAL" else "THERMAL"
        cacheUltimoTermico = texto
    }

    private fun gestionarHmiPorVelocidad(velocidad: Int) {
        // FIX-M7: Si no hay telemtría CAN/OBD (velocidad==0), usar velocidad GPS
        // como fallback para que el HMI adaptativo funcione sin telemétría externa.
        // Sin esto, los controles de música nunca se ocultan a alta velocidad
        // en vehículos sin CANbus/OBD conectado — contradice la prioridad HMI #2.
        val speedForHmi = if (velocidad > 0) velocidad else {
            LauncherEventBus.health.value.lastGpsSpeedKmh
        }
        hmiSafetyController.manageBySpeed(speedForHmi, cachedSpeedAdaptiveHmi)
        if (cachedReduceMotionWhileDriving == true && speedForHmi > REDUCE_MOTION_SPEED_THRESHOLD_KMH) {
            animatedBackground?.pausarAnimador()
            radioWaveView?.let(::ocultarVisualizador)
            albumGlowAnimator?.cancel()
            albumGlowView?.alpha = 0f
            albumGlowView?.visibility = View.GONE
        } else {
            aplicarPreferenciaMovimiento()
        }
    }

    private fun comprobarSaludTermica() {
        hmiSafetyController.checkThermalHealth()
    }

    private fun actualizarTemperaturaVisual(state: CarTelemetryManager.CarState) {
        val tempTexto = state.temperaturaExterior.takeIf { HomeTelemetryFormatter.isKnownTelemetry(it) }?.let { temp ->
            viewModel.weatherManager.actualizarTemperaturaCanbus(temp)
            "$temp°"
        }
        // FIX-M4: En Classic, CAN escribe a su propio TextView (txtMapTempCanbus).
        // En Card, solo sobreescribimos txtTiempoDock si hay dato CAN real,
        // para que el weather API no compita con CAN por el mismo widget.
        tempTexto?.let { txt ->
            classicUi?.txtMapTempCanbus?.text = txt
            // Card: txtTiempoDock muestra CAN cuando disponible (CAN es más fiable)
            cardUi?.txtTiempoDock?.text = txt
        }
    }

    private fun actualizarLucesModoNoche(state: CarTelemetryManager.CarState) {
        val lucesActuales: Boolean? = HomeTelemetryFormatter.telemetryBooleanOrNull(state.lucesEncendidas)
        if (lucesActuales != ultimoEstadoLuces) { ultimoEstadoLuces = lucesActuales; aplicarModoNocheAutomatico(lucesActuales) }
    }

    private fun actualizarVisibilidadControles(state: MusicManager.MusicState) {
        val esRadio = musicManager.esRadioActiva()
        val esRadioNativa = state.esRadioNativaSinCaratula
        val usaSkip = musicManager.radioUsaSkip()
        val style = cachedMusicProgressStyle ?: profilePrefs.getString(Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE)
        musicUiController.updateControls(esRadio, esRadioNativa, usaSkip, style, state.reproduciendo)
    }
    private fun onWeatherUiStateChanged(state: WeatherUiState) {
        classicUi?.let {
            it.txtMapTempValor.text = state.tempStr
            it.txtMapEmoji.text = state.emoji
            it.txtMapTempValor.alpha = state.staleAlpha
            it.txtMapEmoji.alpha = state.staleAlpha
        }
        cardUi?.let {
            txtTiempoDock?.text = state.textoCorto
            it.txtTiempoDock.alpha = state.staleAlpha
            it.txtWeatherDesc.text = state.weatherDesc
            it.txtWeatherDesc.alpha = state.staleAlpha
            it.txtTempSourceLabel.text = state.sourceLabel
            it.txtTempSourceLabel.setTextColor(state.sourceColor)
            it.txtWeatherCity.text = state.cityName
        }

        txtWeatherLabel?.text = state.labelStr
        cardWeather?.setCardBackgroundColor(state.backgroundColor)
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        ultimoEstado = state; ultimoTimestamp = SystemClock.elapsedRealtime()
        actualizarVisibilidadControles(state)
        actualizarModoRadioFmNativa(state)
        gestionarVisualizador(state)
        actualizarIconoApp(state)
        actualizarProgreso(state)
        // WOW Factor: Animaciones Reactivas (Glow)
        if (state.reproduciendo && !fmTunerModeActive && MotionSettingsManager.allowsDecorativeMotion(cachedMotionMode)) {
            if (albumGlowAnimator == null && albumGlowView != null) {
                albumGlowAnimator = ObjectAnimator.ofFloat(albumGlowView, "alpha", 0.4f, 0.9f).apply {
                    duration = 3000
                    repeatMode = ObjectAnimator.REVERSE
                    repeatCount = ObjectAnimator.INFINITE
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationStart(animation: android.animation.Animator) {
                            albumGlowView?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        }
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            albumGlowView?.setLayerType(View.LAYER_TYPE_NONE, null)
                        }
                        override fun onAnimationCancel(animation: android.animation.Animator) {
                            albumGlowView?.setLayerType(View.LAYER_TYPE_NONE, null)
                        }
                    })
                }
            }
            if (albumGlowView?.visibility != View.VISIBLE) {
                albumGlowView?.visibility = View.VISIBLE
                albumGlowAnimator?.start()
            }
        } else {
            albumGlowAnimator?.cancel()
            albumGlowView?.alpha = 0f
            albumGlowView?.visibility = View.GONE
        }
        actualizarEfectoVinilo(state.reproduciendo)
    }

    private fun actualizarEfectoVinilo(reproduciendo: Boolean) {
        // FIX HOT-PATH: antes leía profilePrefs.getBoolean() en cada llamada desde
        // onMusicStateChanged() — ruta frecuente. Ahora usa caché de onResume().
        val vinylEnabled = cachedVinylEffect ?: profilePrefs.getBoolean(Prefs.Key.VINYL_EFFECT, Prefs.Default.VINYL_EFFECT)
        val card = albumCard as? com.google.android.material.card.MaterialCardView ?: return
        if (vinylEnabled) {
            val radius = card.height.toFloat() / 2f
            if (radius > 0) card.radius = radius
            if (vinylAnimator == null) {
                vinylAnimator = crearVinylAnimator(card)
            }
            controlarVinylPlayback(reproduciendo)
        } else {
            vinylAnimator?.cancel()
            card.rotation = 0f
            card.radius = 24f * resources.displayMetrics.density // ~24dp
        }
    }

    private fun crearVinylAnimator(card: com.google.android.material.card.MaterialCardView): ObjectAnimator =
        ObjectAnimator.ofFloat(card, "rotation", 0f, 360f).apply {
            duration = 18000
            repeatCount = ObjectAnimator.INFINITE
            interpolator = LinearInterpolator()
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: android.animation.Animator) {
                    card.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    card.setLayerType(View.LAYER_TYPE_NONE, null)
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    card.setLayerType(View.LAYER_TYPE_NONE, null)
                }
                override fun onAnimationPause(animation: android.animation.Animator) {
                    card.setLayerType(View.LAYER_TYPE_NONE, null)
                }
                override fun onAnimationResume(animation: android.animation.Animator) {
                    card.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                }
            })
        }

    private fun controlarVinylPlayback(reproduciendo: Boolean) {
        if (reproduciendo) {
            if (vinylAnimator?.isPaused == true) vinylAnimator?.resume()
            else if (vinylAnimator?.isStarted != true) vinylAnimator?.start()
        } else {
            if (vinylAnimator?.isStarted == true) vinylAnimator?.pause()
        }
    }

    private fun gestionarVisualizador(state: MusicManager.MusicState) {
        val wv = radioWaveView ?: return
        val esRadio = musicManager.esRadioActiva()
        val modo = cachedWaveMode ?: profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE)

        if (!esRadio || modo == "off" || !MotionSettingsManager.allowsDecorativeMotion(cachedMotionMode)) {
            ocultarVisualizador(wv)
            return
        }

        // Algunas radios publican breves estados "pausado" entre actualizaciones
        // de metadatos. Mantener la onda durante ese margen evita que el
        // suavizado vuelva a cero y parezca que la animación se reinicia.
        if (!state.reproduciendo) {
            programarParadaVisualizador(wv)
            return
        }

        radioWaveStopJob?.cancel()
        radioWaveStopJob = null
        wv.visibility = View.VISIBLE
        if (modo == "reactive") iniciarVisualizadorReactivo(wv) else wv.iniciar()
    }

    private fun ocultarVisualizador(wv: com.ruben.launcherruby.ui.views.RadioWaveView) {
        radioWaveStopJob?.cancel()
        radioWaveStopJob = null
        wv.detener()
        wv.visibility = View.GONE
    }

    private fun programarParadaVisualizador(wv: com.ruben.launcherruby.ui.views.RadioWaveView) {
        if (radioWaveStopJob?.isActive == true) return
        radioWaveStopJob = lifecycleScope.launch {
            delay(RADIO_WAVE_STOP_GRACE_MS)
            if (!musicManager.esRadioActiva() || !musicManager.state.value.reproduciendo) {
                wv.detener()
                wv.visibility = View.GONE
            }
            radioWaveStopJob = null
        }
    }

    private fun iniciarVisualizadorReactivo(wv: com.ruben.launcherruby.ui.views.RadioWaveView) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            wv.iniciarConVisualizer(musicManager.getAudioSessionId())
            return
        }

        wv.iniciar()
        if (!prefs.getBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, false)) {
            prefs.edit { putBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, true) }
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (startupPermissionsController.onRequestPermissionsResult(requestCode)) return
        if (requestCode != REQ_RECORD_AUDIO) return
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (granted) {
            gestionarVisualizador(musicManager.state.value)
        }
    }

    private fun onMusicUiStateChanged(uiState: MusicUiState) {
        val titulo = uiState.tituloMostrable
        val subtitulo = uiState.subtituloMostrable
        val textKey = "$titulo|$subtitulo"
        if (textKey == cacheUltimoTitulo) return

        val isPlaying = musicManager.state.value.reproduciendo
        val doSlide = isPlaying && !cacheUltimoTitulo.isNullOrEmpty()

        if (doSlide) {
            animarCambioTexto(txtSongName) { txtSongName?.text = titulo }
            animarCambioTexto(txtArtistAndAlbum) {
                txtArtistAndAlbum?.text = subtitulo
                txtArtistAndAlbum?.visibility = if (subtitulo.isBlank()) View.GONE else View.VISIBLE
            }
        } else {
            listOfNotNull(txtSongName, txtArtistAndAlbum).forEach { v ->
                v.animate().cancel()
                v.alpha = 1f
                v.translationX = 0f
            }
            aplicarTextoMusica(titulo, subtitulo)
        }
        cacheUltimoTitulo = textKey
    }

    private fun aplicarTextoMusica(titulo: String, subtitulo: String) {
        txtSongName?.text = titulo
        txtArtistAndAlbum?.text = subtitulo
        txtArtistAndAlbum?.visibility = if (subtitulo.isBlank()) View.GONE else View.VISIBLE
    }

    private fun animarCambioTexto(v: View?, onMiddle: () -> Unit) {
        v ?: return
        v.animate().cancel()
        v.animate().translationX(-50f).alpha(0f).setDuration(150).withLayer().withEndAction {
            onMiddle()
            v.translationX = 50f
            v.animate().translationX(0f).alpha(1f).setDuration(200).withLayer().start()
        }.start()
    }


    private fun actualizarIconoApp(state: MusicManager.MusicState) {
        if (state.paqueteApp == cacheUltimoPaquete) return
        cacheUltimoPaquete = state.paqueteApp

        if (state.paqueteApp.isEmpty()) {
            btnMusic.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
            return
        }

        val cached = iconCache[state.paqueteApp]
        if (cached != null) {
            imgAppActual?.setImageDrawable(cached)
            btnMusic.setImageDrawable(cached)
            btnMusic.imageTintList = null
            return
        }

        lifecycleScope.launch {
            val icon = withContext(DispatcherProvider.io) {
                runCatching { packageManager.getApplicationIcon(state.paqueteApp) }.getOrNull()
            }
            if (!isDestroyed && state.paqueteApp == cacheUltimoPaquete && icon != null) {
                iconCache.put(state.paqueteApp, icon)
                imgAppActual?.setImageDrawable(icon)
                btnMusic.setImageDrawable(icon)
                btnMusic.imageTintList = null
            } else if (!isDestroyed && state.paqueteApp == cacheUltimoPaquete) {
                // FIX-ICON-CACHE: la app no está instalada → limpiar cacheUltimoPaquete
                // para que la próxima actualización de estado (con otra app) no quede
                // bloqueada por la guardia `if (state.paqueteApp == cacheUltimoPaquete)`.
                cacheUltimoPaquete = null
                btnMusic.setImageResource(R.drawable.ic_music_note)
                aplicarTemaSeleccionado()
            }
        }
    }

    private var cacheUltimoTituloCaratula: String? = null

    private fun actualizarCaratula(bitmap: Bitmap?) {
        val currentTitle = musicManager.state.value.titulo
        val isNewSong = currentTitle != cacheUltimoTituloCaratula
        cacheUltimoTituloCaratula = currentTitle

        val doCrossfade = isNewSong && musicManager.state.value.reproduciendo && !fmTunerModeActive && imgAlbum?.drawable != null

        if (doCrossfade && bitmap != null) {
            val currentDrawable = imgAlbum?.drawable
            val oldDrawable = if (currentDrawable is android.graphics.drawable.TransitionDrawable) {
                currentDrawable.getDrawable(1).constantState?.newDrawable()?.mutate()
            } else {
                currentDrawable?.constantState?.newDrawable()?.mutate()
            } ?: android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            val newDrawable = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            val transition = android.graphics.drawable.TransitionDrawable(arrayOf(oldDrawable, newDrawable))
            transition.isCrossFadeEnabled = true
            imgAlbum?.setImageDrawable(transition)
            transition.startTransition(350)
            procesarNuevaCaratula(bitmap, setBitmap = false)
        } else {
            procesarNuevaCaratula(bitmap, setBitmap = true)
        }
        if (ui is Binding.Card) (btnPlayPause as? ImageView)?.imageTintList = android.content.res.ColorStateList.valueOf(Color.BLACK)
    }

    private fun procesarNuevaCaratula(bitmap: Bitmap?, setBitmap: Boolean = true) {
        if (bitmap != null) {
            if (setBitmap) imgAlbum?.setImageBitmap(bitmap)
            if (ultimoEstado?.esCaratulaParaPalette == true) {
                aplicarFondoDinamico(bitmap)
            } else {
                paletteJob?.cancel()
                aplicarTemaSeleccionado()
            }
            aplicarEfectoAura(bitmap)
        } else {
            manejarSinCaratula()
        }
        actualizarEfectoVinilo(ultimoEstado?.reproduciendo == true)
    }

    private fun aplicarEfectoAura(bitmap: Bitmap) {
        val dynamicBg = dynamicAlbumBackgroundCache ?: profilePrefs.getBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, Prefs.Default.DYNAMIC_ALBUM_BACKGROUND)
        blurJob?.cancel()
        if (dynamicBg && MotionSettingsManager.allowsDecorativeMotion(cachedMotionMode)) {
            blurJob = lifecycleScope.launch(DispatcherProvider.default) {
                val blurred = com.ruben.launcherruby.ui.views.BlurUtils.createGlassmorphismAura(applicationContext, bitmap)
                withContext(DispatcherProvider.mainImmediate) {
                    if (isActive) albumGlowView?.setImageBitmap(blurred)
                }
            }
        } else {
            albumGlowView?.setImageDrawable(null)
        }
    }

    private fun manejarSinCaratula() {
        if (!musicManager.esRadioActiva()) {
            paletteJob?.cancel()
            blurJob?.cancel()
            imgAlbum?.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
            albumGlowView?.setImageDrawable(null)
        }
    }

    private fun actualizarProgreso(state: MusicManager.MusicState) {
        if (state.reproduciendo) {
            iniciarProgresoCoroutine(state)
        } else {
            progressJob?.cancel()
            progressJob = null
        }
    }
    private fun iniciarProgresoCoroutine(initialState: MusicManager.MusicState) {
        progressJob?.cancel()
        progressJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            var s = initialState
            while (isActive && musicManager.estaReproduciendo()) {
                if (s.duracion > 0) {
                    val duracionInt = s.duracion.toInt()
                    musicProgress?.max = duracionInt
                    musicProgressBlock?.max = duracionInt
                    musicProgressRing?.max = duracionInt
                    val actual = (s.posicion + (SystemClock.elapsedRealtime() - ultimoTimestamp)).coerceAtMost(s.duracion).coerceAtLeast(0)

                    // Solo actualizamos si no ha sobrepasado la duración (para que se quede clavado en el final)
                    if (actual <= s.duracion) {
                        val actualInt = actual.toInt()
                        musicProgress?.progress = actualInt
                        musicProgressBlock?.progress = actualInt
                        musicProgressRing?.progress = actualInt
                    }
                    txtTimeCurrent?.text = formatearTiempo(actual); txtTimeTotal?.text = formatearTiempo(s.duracion)
                }
                delay(1000L)
                // FIX-M8: Verificar que la Activity sigue viva tras el delay.
                // Si onDestroy() se ejecutó durante el delay de 1s, acceder a vistas
                // de una Activity destruida puede lanzar excepciones en ROMs modificadas.
                if (isDestroyed || isFinishing) break
                s = ultimoEstado ?: break
            }
        }
    }

    private fun aplicarFondoDinamico(bitmap: Bitmap) {
        val key = paletteKey(bitmap)
        cachePaletteResult?.takeIf { cachePaletteKey == key }?.let {
            aplicarPaletteResult(it)
            return
        }

        paletteSolicitadaKey = key
        paletteJob?.cancel()
        paletteJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            val result = withContext(DispatcherProvider.default) {
                HomePaletteExtractor.extract(bitmap)
            } ?: return@launch

            if (isFinishing || isDestroyed || paletteSolicitadaKey != key || ultimoEstado?.esCaratulaParaPalette != true) {
                return@launch
            }

            cachePaletteKey = key
            cachePaletteResult = result
            aplicarPaletteResult(result)
        }
    }

    private fun reaplicarFondoMusicalActual() {
        if (!profilePrefs.getBoolean(
                Prefs.Key.DYNAMIC_ALBUM_BACKGROUND,
                Prefs.Default.DYNAMIC_ALBUM_BACKGROUND
            )
        ) {
            return
        }
        if (ultimoEstado?.esCaratulaParaPalette == true) {
            musicManager.caratulaFlow.value?.let(::aplicarFondoDinamico)
        }
    }

    private fun paletteKey(bitmap: Bitmap): Long =
        (System.identityHashCode(bitmap).toLong() shl 32) xor bitmap.generationId.toLong()

    private fun aplicarPaletteResult(result: HomePaletteExtractor.Result) {
        if (isFinishing || isDestroyed) return
        val dynamicBg = dynamicAlbumBackgroundCache
            ?: profilePrefs.getBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, Prefs.Default.DYNAMIC_ALBUM_BACKGROUND)
        if (dynamicBg) {
            animatedBackground?.setColores(result.vibrant, result.dimmed)
            backgroundGradient?.setColorFilter(result.dimmed, android.graphics.PorterDuff.Mode.MULTIPLY)
            aplicarColorProgreso(result.vibrant)
            radioWaveView?.setColor(result.vibrant)
            sincronizarLedsFisicos(result.led)
        } else {
            aplicarTemaSeleccionado()
            val themeColor = colorAcentoActual()
            aplicarColorProgreso(themeColor)
            radioWaveView?.setColor(themeColor)
            sincronizarLedsFisicos(themeColor)
        }
    }

    private fun aplicarTemaSeleccionado() { aplicarTemaSeleccionadoManual(cachedUiTheme ?: profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)) }
    private fun aplicarTemaSeleccionadoManual(tema: String) {
        val accent = buildList {
            add(btnHome)
            classicUi?.let { b -> add(b.txtVelocidad); add(b.txtClockMap); add(b.txtMapEmoji) }

            navProgressBar?.let { add(it) }
            musicProgress?.let { add(it) }
            musicProgressBlock?.let { add(it) }
            musicProgressRing?.let { add(it) }
            txtVelocidad?.let { add(it) }
            txtTiempoDock?.let { add(it) }
            txtKmh?.let { add(it) }
        }
        ThemeManager.applyTheme(tema, animatedBackground, backgroundGradient, accent)
        aplicarPreferenciaMovimiento()
        mapManager?.notificarCambioTemaLauncher()
    }

    private fun aplicarPreferenciaMovimiento() {
        val mode = cachedMotionMode ?: MotionSettingsManager.normalize(
            profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE)
        )
        val allowsMotion = MotionSettingsManager.allowsDecorativeMotion(mode)
        if (allowsMotion) {
            animatedBackground?.reanudarAnimador()
        } else {
            animatedBackground?.pausarAnimador()
            albumGlowAnimator?.cancel()
            albumGlowView?.alpha = 0f
            albumGlowView?.visibility = View.GONE
            radioWaveView?.let(::ocultarVisualizador)
        }
        mapManager?.setAnimacionesDecorativas(allowsMotion)
    }

    private fun colorAcentoActual(): Int {
        val themeName = cachedUiTheme ?: profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        return ThemeManager.getThemeColors(themeName).accent
    }

    private fun aplicarColorProgreso(color: Int) {
        val tint = android.content.res.ColorStateList.valueOf(color)
        musicProgress?.progressTintList = tint

        // WOW Factor: Sincronizar el "track" vacío con el mismo color al 20% de opacidad
        // para que contraste siempre correctamente con fondos oscuros.
        val trackColor = androidx.core.graphics.ColorUtils.setAlphaComponent(color, 51)
        val trackTint = android.content.res.ColorStateList.valueOf(trackColor)
        musicProgress?.progressBackgroundTintList = trackTint

        musicProgressBlock?.setProgressColor(color)
        musicProgressBlock?.setTrackColor(trackColor)

        musicProgressRing?.setProgressColor(color)
        musicProgressRing?.setTrackColor(trackColor)
    }

    private fun aplicarModoNocheAutomatico(luces: Boolean?) { aplicarTemaSeleccionadoManual(if (luces == true) "Dark" else profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)) }
    private fun aplicarModoNoche() {
        val n = if (_modoNocheForzado == "on") true else if (_modoNocheForzado == "off") false else esHoraNocturna()
        if (n == ultimoEstadoNoche) return
        ultimoEstadoNoche = n
        // mapOverlayNoche puede ser null antes de inflate() del stub.
        // El setter es seguro — si es null simplemente no aplica el overlay,
        // pero el estado quedará registrado y se aplicará cuando
        // reaplicarModoNochePostInflate() lo llame tras el inflate.
        mapOverlayNoche?.visibility = if (n) View.VISIBLE else View.GONE
        mapManager?.setModoNoche(n)
        btnModoNoche?.alpha = if (_modoNocheForzado == "on") 1f else if (_modoNocheForzado == "off") 0.4f else 0.75f
    }

    /**
     * FIX-MODONOCHE-PREINFLATE: tras inflate() del stub, mapOverlayNoche ya
     * existe en el árbol. Reseteamos ultimoEstadoNoche para forzar que
     * aplicarModoNoche() vuelva a ejecutar la rama del overlay — antes del
     * inflate la llamada en onCreate era efectivamente un no-op sobre el overlay.
     */
    private fun reaplicarModoNochePostInflate() {
        ultimoEstadoNoche = null
        aplicarModoNoche()
    }

    private fun esHoraNocturna(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h !in 7..19
    }
    private fun comprobarModoNocheAutomatico() { if (_modoNocheForzado == "auto") aplicarModoNoche() }

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        locationStatusController.startGps(velocidadEsKm, velocimetroVisible)
    }

    private fun detenerGPS() {
        locationStatusController.stopGps()
    }

    @SuppressLint("MissingPermission")
    private fun actualizarIconosEstado() {
        locationStatusController.updateStatusIcons()
    }

    private fun actualizarIconosEstadoSiProcede() {
        locationStatusController.updateStatusIconsIfNeeded()
    }

    private fun actualizarRelojYCalendario() {
        // FIX HOT-PATH: antes leía profilePrefs.getString() en Main Thread cada 30 s
        // dentro de repeatOnLifecycle. Ahora usa caché de onResume().
        val clock = clockFormatter.snapshot(cachedFormatoHora ?: profilePrefs.getString(Prefs.Key.FORMATO_HORA, Prefs.Default.FORMATO_HORA))

        if (clock.time != cacheUltimoReloj) {
            txtClock?.text = clock.time
            cacheUltimoReloj = clock.time
            classicUi?.let {
                it.txtMapDiaSemana.text = clock.shortDay
                it.txtMapDia.text = clock.dayNumber
            }
            cardUi?.let {
                it.txtCalMonth.text = clock.month
                it.txtCalDayName.text = clock.dayName
                it.txtCalDayNum.text = clock.dayNumber
            }
        }
    }

    private fun formatearTiempo(ms: Long): String {
        val t = ms / 1000
        val m = t / 60
        val s = t % 60
        return if (s < 10) "$m:0$s" else "$m:$s"
    }

    fun activarNavegacionUI(d: String, c: String) {
        navInfoCard?.visibility = View.VISIBLE
        navProgressBar?.visibility = View.VISIBLE
        txtNavDist?.text = d
        txtNavStreet?.text = c
    }
    private fun solicitarPermisoSiNecesario() { if (!musicManager.tienePermisoNotificaciones()) runCatching { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) } }

    private fun View.setBounceClickListener(action: (View) -> Unit) {
        setOnClickListener { v ->
            if (!MotionSettingsManager.allowsTouchFeedback(cachedMotionMode)) {
                action(v)
                return@setOnClickListener
            }
            // WOW Factor: Bounce animation on click
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withLayer().withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).withLayer().start()
            }.start()
            action(v)
        }
    }

    private fun configurarBotones() {
        btnHome.setBounceClickListener { mapManager?.limpiarBusqueda(); navInfoCard?.visibility = View.GONE; navProgressBar?.visibility = View.GONE }
        btnPhone.setBounceClickListener {
            appFallbackController.launchOrSelect(
                title = "Seleccionar teléfono",
                currentPackage = prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
                saveSelection = { prefs.edit { putString(Prefs.Key.PKG_PHONE, it) } }
            )
        }
        btnApps.setBounceClickListener { startActivity(Intent(this, AppsActivity::class.java)) }
        btnMusic.setBounceClickListener { musicAppSelectorController.openActiveOrSelector(it) }
        btnNav.setBounceClickListener {
            val p = profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
            appFallbackController.launchOrSelect(
                title = "Seleccionar navegación",
                currentPackage = p,
                saveSelection = { profilePrefs.putString(Prefs.Key.PKG_NAV, it) }
            )
        }
        btnWeb.setBounceClickListener {
            val p = prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH)
            appFallbackController.launchOrSelect("Seleccionar buscador", p, {
                prefs.edit { putString(Prefs.Key.PKG_SEARCH, it) }
            }, fallbackUrl = "https://www.google.com")
        }
        btnSettings.setBounceClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        btnSelectorMusica?.setOnClickListener { musicAppSelectorController.showSelector(it) }
        btnPlayPause?.setOnClickListener { musicManager.togglePlayPause() }
        btnNext?.setOnClickListener { musicManager.siguiente() }; btnPrev?.setOnClickListener { musicManager.anterior() }
        musicWidget?.setOnClickListener { if (musicManager.esRadioActiva()) musicManager.togglePlayPause() }
        classicUi?.let { b ->
            btnModoNoche?.setOnClickListener { modoNocheForzado = if (_modoNocheForzado == "auto") "on" else if (_modoNocheForzado == "on") "off" else "auto"; aplicarModoNoche() }
            b.btnMiUbicacion.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
            b.btnZoomIn.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) }
            b.btnZoomOut.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) }
            b.btnBuscar.setOnClickListener { val q = b.editBusqueda.text.toString(); if (q.isNotBlank()) mapManager?.buscar(q) }
        }
        cardUi?.let { b ->
            btnZoomInCard?.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) }
            btnZoomOutCard?.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) }
            btnVolume?.setOnClickListener { (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_SAME, android.media.AudioManager.FLAG_SHOW_UI) }
            btnCompass?.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
            b.weatherWidget.setOnClickListener { viewModel.weatherManager.pedirConPrefs(true) }
        }
    }

    private fun sincronizarLedsFisicos(c: Int?) {
        val m = prefs.getSafeString(Prefs.Key.LED_MODE, Prefs.Default.LED_MODE); val f = if (m == "static") prefs.getInt(Prefs.Key.LED_STATIC_COLOR, Prefs.Default.LED_STATIC_COLOR) else (c ?: Color.RED)
        ThemeManager.updatePhysicalButtonsColor(applicationContext, f)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    companion object {
        private val COLOR_GAUGE_TURBO   = "#4CAF50".toColorInt()
        private val COLOR_GAUGE_COOLANT = "#2196F3".toColorInt()
        private val COLOR_GAUGE_LOAD    = "#FF9800".toColorInt()
        private val COLOR_GAUGE_INTAKE  = "#9C27B0".toColorInt()
        private val COLOR_GAUGE_VOLTAGE = "#FFEB3B".toColorInt()
        private val COLOR_GAUGE_OIL     = "#F44336".toColorInt()

        private val COLOR_TEXT_WARNING  = "#FFFF7043".toColorInt()
        private val COLOR_TEXT_NORMAL   = "#88FFFFFF".toColorInt()
        private val COLOR_TEXT_MUTED    = "#66FFFFFF".toColorInt()

        private const val REQ_RECORD_AUDIO = 1001
        private const val GATING_TACHO_MS = 25L
        private const val FM_WAVE_HEIGHT_DP = 104f
        private const val RADIO_WAVE_STOP_GRACE_MS = 1_200L
        private const val REDUCE_MOTION_SPEED_THRESHOLD_KMH = 30


        // Movido a métodos de instancia
    }
}
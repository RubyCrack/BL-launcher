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
import android.view.View
import android.view.ViewTreeObserver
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
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.HomeStartupPermissionsController
import com.ruben.launcherruby.ui.home.HomeStartupHealthController
import com.ruben.launcherruby.ui.home.HomeTelemetryFormatter
import com.ruben.launcherruby.core.common.LauncherBackgrounds
import com.ruben.launcherruby.core.common.getSafeString
import com.ruben.launcherruby.core.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.maps.LocationFusionAdapter
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.NavigationState
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.views.BlurUtils
import com.ruben.launcherruby.ui.views.RadioWaveView
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import com.ruben.launcherruby.ui.views.AutoResizeTextView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.util.Calendar
import kotlin.math.exp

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

    // ── ViewStubs para Instant Launch (v5.0) ──────────────────────────────
    private var mapInflated = false


    // ── Vistas resueltas (paso 1 del troceado: migrándose a HomeViews por grupos) ──
    // Grupos ya migrados: Performance gauges.
    private val views = HomeViews()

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
    // Dirty-check del TextView CAN dedicado de Classic (txtMapTempCanbus) para no forzar
    // relayout en cada tick (~40 ms). Ya NO arbitra quién posee el dock de Card: ese widget
    // sigue exclusivamente al estado de WeatherManager (fuenteCanbus) en onWeatherUiStateChanged.
    private var cacheClassicCanTemp:  String? = null
    private var cacheUltimoReloj:     String? = null
    private var cacheUltimoTitulo:    String? = null
    private var cacheUltimoPaquete:   String? = null
    private var cachePaletteKey:      Long = -1L
    private var cachePaletteResult:   HomePaletteExtractor.Result? = null
    private var paletteSolicitadaKey: Long = -1L
    private var dynamicMusicPaletteApplied = false
    private var radioWaveDefaultHeight = 0
    private var songTextNormalSizePx = 0f
    private var artistTextNormalSizePx = 0f
    private var songTextNormalTypeface: Typeface? = null
    private var fmTunerModeActive = false
    private var performanceSafetyWidgetActive = false
    private var canLogActiveForSafety = false
    private var latestMapSafetyState = MapSafetyState.State()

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
    // Fusión GPS+CAN (claude_proposal.md, P1): veto de fixes imposibles + filtro
    // complementario usando la velocidad real del vehículo. El flag se relee de
    // prefsCache (refresh en onResume) → el toggle de Settings aplica sin reiniciar.
    // Flag OFF (default) ⇒ passthrough exacto al comportamiento anterior, revertible (A5).
    private val locationFusionAdapter by lazy {
        LocationFusionAdapter(vehicleSpeedKmh = {
            val s = viewModel.carManager.state.value
            // velocidad = CAN/OBD ya resuelta (km/h); inválida si ambas fuentes en timeout.
            if (s.canTimedOut && s.obdTimedOut) null else s.velocidad
        })
    }
    private val locationStatusController by lazy {
        HomeLocationStatusController(
            this,
            prefs,
            lifecycleScope,
            isActivityDestroyed = { isDestroyed || isFinishing },
            updateSpeedText = { views.txtVelocidad?.text = it },
            updateMapPosition = { loc ->
                if (prefsCache.mapFusionOn) {
                    locationFusionAdapter.fuse(loc)?.let { fused ->
                        mapManager?.actualizarPosicion(fused)
                    }
                } else {
                    // OFF: olvida el estado para que un re-ON arranque limpio,
                    // sin vetar el primer fix contra una posición antigua.
                    locationFusionAdapter.reset()
                    mapManager?.actualizarPosicion(loc)
                }
            },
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
    // FIX-MCU-TRANSITION: solo reaccionar a transiciones de marcha atrás,
    // no a cada emisión de McuState (freno/ACC/keys).
    private var ultimoReverseActive: Boolean? = null
    private var isNeedleSweepActive = false
    private var hasPerformedSweep = false
    private var cacheRealTelemetryState: TelemetryUiState? = null
    private var ultimoEstadoLuces: Boolean? = null
    private var ultimoEstado:      MusicManager.MusicState? = null
    private var vinylSpinJob:      Job? = null
    private var albumGlowAnimator: ObjectAnimator? = null
    private var needleSweepAnimatorSet: android.animation.AnimatorSet? = null
    // FIX-PREFSCACHE: los ~11 campos cached* (tema, motion, wave, vinyl, formato hora,
    // dynamic background, HMI adaptativo, unidades…) se centralizan en HomePrefsCache.
    // Se rellena en el constructor y se re-lee con refresh() en onResume(); los hot-paths
    // leen prefsCache.* sin tocar disco ni necesitar el fallback `?:` defensivo.
    private val prefsCache by lazy { HomePrefsCache(profilePrefs, prefs) }
    private var ultimoTimestamp    = 0L

    // FIX #8: lifecycleScope con mainImmediate.
    private var progressJob: Job? = null
    private var paletteJob: Job? = null
    private var blurJob: Job? = null
    private var albumFallbackJob: Job? = null
    private var vinylEaseBackJob: Job? = null
    private var radioWaveStopJob: Job? = null
    // FIX-ICON-JOB: la carga de icono hacía PackageManager.getApplicationIcon (decode en
    // eMMC lento del AC8257) en un launch fire-and-forget no cancelable. Con una fuente de
    // radio que cambia de paquete en ráfaga se acumulaban varios decodes simultáneos aunque
    // solo el último se usara. Job único: se cancela el anterior antes de lanzar el nuevo.
    private var iconJob: Job? = null
    private var radioArtJob: Job? = null
    private var hasRealAlbumArt = false
    private var lastVinylSpinUpMs = 0L
    private var vinylSpeedHoldUntilMs = 0L
    private var vinylEndHoldUntilMs = 0L
    private var vinylCurrentSpeed = VINYL_NORMAL_SPEED
    private var vinylTargetSpeed = VINYL_NORMAL_SPEED
    private var vinylLastFrameMs = 0L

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

        // PERF: el windowBackground (@color/home_launch_bg) solo sirve para evitar
        // el flash blanco durante el arranque en frío. Una vez inflado el contenido
        // (raíz opaca a pantalla completa) queda tapado al 100%, así que dibujarlo
        // por frame es overdraw puro. Lo limpiamos para quitar una capa global.
        window.setBackgroundDrawable(null)

        initViews()
        aplicarPerformanceTachoWidget()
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
            val stub = views.stubMapView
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
        limpiarFondoArranqueTrasPrimerFrame()
    }

    /**
     * El tema Theme.LauncherRuby.Home pinta un fondo opaco durante el arranque para evitar la
     * ventana en blanco mientras onCreate infla el mapa GMS (síntoma "no aparece, de repente salta").
     * Una vez dibujado el primer frame —el dashboard/mapa ya cubre la ventana— soltamos ese fondo
     * para no pagar fill-rate de más, conservando la optimización windowBackground=@null del base.
     */
    private fun limpiarFondoArranqueTrasPrimerFrame() {
        val decor = window.decorView
        lateinit var preDrawListener: ViewTreeObserver.OnPreDrawListener
        preDrawListener = ViewTreeObserver.OnPreDrawListener {
            decor.viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            window.setBackgroundDrawable(null)
            true
        }
        decor.viewTreeObserver.addOnPreDrawListener(preDrawListener)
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
        val stub = views.stubMapView
        if (stub != null) {
            stub.inflate()
            mapInflated = true
        }

        val root = when (val u = ui) {
            is Binding.Card -> u.b.root
            else -> return
        }

        // Vistas del XML padre — siempre disponibles, independientemente del stub.
        views.txtVelocidad   = root.findViewById(R.id.txtVelocidad)
        views.txtKmh         = root.findViewById(R.id.txtKmh)
        views.iconGps        = root.findViewById(R.id.iconGps)
        views.iconBluetooth  = root.findViewById(R.id.iconBluetooth)
        // mapOverlayNoche vive en stub_map_content → disponible DESPUÉS de inflate()
        views.mapOverlayNoche = root.findViewById(R.id.mapOverlayNoche)
        views.mapFallbackText = root.findViewById(R.id.mapFallbackText)

        views.navInfoCard    = root.findViewById(R.id.navInfoCard)
        views.navProgressBar = root.findViewById(R.id.navProgressBar)
        views.txtNavDist     = root.findViewById(R.id.txtNavDist)
        views.txtNavStreet   = root.findViewById(R.id.txtNavStreet)
        views.imgNavTurn     = root.findViewById(R.id.imgNavTurn)
        views.txtNavEta      = root.findViewById(R.id.txtNavEta)

        views.btnZoomInCard  = root.findViewById(R.id.btnZoomInCard)
        views.btnZoomOutCard = root.findViewById(R.id.btnZoomOutCard)
        views.btnVolume      = root.findViewById(R.id.btnVolume)
        views.btnCompass     = root.findViewById(R.id.btnCompass)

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
        views.mapFallbackText = bindingRoot.findViewById(R.id.mapFallbackText)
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
                val allowsMotion = prefsCache.motion.transitions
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
        val fallback = views.mapFallbackText ?: return
        val state = MapDiagnostics.inspect(this)
        if (state.usable) {
            fallback.visibility = View.GONE
            return
        }
        fallback.text = "MAPA NO DISPONIBLE\n${MapDiagnostics.compactStatus(this)}"
        fallback.visibility = View.VISIBLE
    }

    private fun configurarBotonesMapaCard() {
        views.btnZoomInCard?.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) }
        views.btnZoomOutCard?.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) }
        views.btnVolume?.setOnClickListener { (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_SAME, android.media.AudioManager.FLAG_SHOW_UI) }
        views.btnCompass?.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
    }

    override fun onStart() {
        super.onStart()
        mapManager?.iniciar()
        viewModel.registrarTelemetria()
    }

    override fun onStop() {
        // FIX-PROGRESS-BG: el loop de progreso (1 Hz) vivía en lifecycleScope y
        // seguía despertando el Main Thread con la Activity invisible (música en
        // otra app encima). Se cancela aquí; al volver, repeatOnLifecycle re-colecta
        // musicManager.state → onMusicStateChanged → actualizarProgreso lo relanza.
        progressJob?.cancel()
        progressJob = null
        viewModel.desregistrarTelemetria()
        mapManager?.detener()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        autoLaunchController.cancelPendingReturn()
        if (profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO) != dashboardActual) { recreate(); return }

        // Cachear preferencias para evitar lectura en Main Thread en paths calientes
        // FIX-PREFSCACHE: snapshot único de las prefs de hot-path (antes ~11 asignaciones cached*).
        prefsCache.refresh()
        aplicarPerformanceTachoWidget()
        val showSpeed = prefsCache.velocimetroVisible && !(performanceUi != null && performanceSafetyWidgetActive)
        views.txtVelocidad?.visibility = if (showSpeed) View.VISIBLE else View.GONE
        views.txtKmh?.visibility = if (showSpeed) View.VISIBLE else View.GONE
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

        views.navInfoCard?.visibility = View.GONE
        views.navProgressBar?.visibility = View.GONE

        sincronizarLedsFisicos(null)
    }

    override fun onPause() {
        super.onPause()
        views.animatedBackground?.pausarAnimador()
        // FIX-A4: Pausar/cancelar animators INFINITE para que no mantengan
        // referencias fuertes a views de la Activity mientras está en background.
        // Sin esto, el LMK del AC8257 no puede reclamar la Activity.
        albumGlowAnimator?.cancel()
        views.albumGlowView?.alpha = 0f
        views.albumGlowView?.visibility = View.GONE
        pausarVinylSpin(views.albumCard as? com.google.android.material.card.MaterialCardView)
        detenerGPS()
        radioWaveStopJob?.cancel()
        radioWaveStopJob = null
        views.radioWaveView?.detener()
        mapManager?.pausar()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        mapManager?.bajaMemoria()
        // FIX-TRIM-CACHES: con UI oculta y el LMK del AC8257 presionando, soltar recursos
        // regenerables: el contexto RenderScript del aura (memoria nativa + worker thread),
        // iconos (hasta 512 KB de Drawables) y el último resultado de Palette. Se regeneran
        // solos al volver. La presión severa en primer plano la cubre onLowMemory().
        // TRIM_MEMORY_UI_HIDDEN es el único nivel no obsoleto en API 34 (los RUNNING_* lo están).
        // No se toca cacheUltimoPaquete: la view sigue reteniendo el icono visible.
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            com.ruben.launcherruby.ui.views.BlurUtils.release()
            AppIconCache.trim()
            cachePaletteResult = null
            cachePaletteKey = -1L
            dynamicMusicPaletteApplied = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        needleSweepAnimatorSet?.cancel()
        // FIX-A4+M1: Cancelar animators INFINITE para liberar referencias a views.
        albumGlowAnimator?.cancel()
        albumGlowAnimator = null
        vinylSpinJob?.cancel()
        vinylSpinJob = null
        progressJob?.cancel()
        paletteJob?.cancel()
        blurJob?.cancel()
        albumFallbackJob?.cancel()
        albumFallbackJob = null
        vinylEaseBackJob?.cancel()
        vinylEaseBackJob = null
        radioWaveStopJob?.cancel()
        iconJob?.cancel()
        radioArtJob?.cancel()
        detenerGPS()
        views.radioWaveView?.detener()
        mapManager?.liberar()
        // FIX: cerrar selector de música para que coroutines pendientes no
        // accedan a un PopupWindow ya dismissed.
        musicAppSelectorController.dismiss()
        // FIX-AUDIT-4: cerrar diálogos modales de los controllers para no filtrar
        // ventanas si la Activity se destruye/recrea con uno abierto.
        appFallbackController.dismissDialogs()
        startupPermissionsController.dismissDialogs()
        // FIX: limpiar el perfil activo del controlador de auto-launch.
        // Si HomeActivity se recrea (p.ej. cambio de dashboard), el auto-launch
        // puede volver a dispararse para ese perfil sin afectar a otros perfiles.
        autoLaunchController.clearProfile(profilePrefs.activeProfile)
        autoLaunchController.destroy()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapManager?.bajaMemoria()
        com.ruben.launcherruby.ui.views.BlurUtils.release()
    }

    private fun initViews() {
        when (val u = ui) {
            is Binding.Classic -> {
                val b = u.b
                views.txtClock = b.txtClockMap; views.txtVelocidad = b.txtVelocidad; views.txtTiempoDock = b.txtMapTempValor
                views.txtSongName = b.txtSongName; views.txtArtistAndAlbum = b.txtArtistAndAlbum; views.imgAppActual = b.imgAppActual
                views.btnPlayPause = b.btnPlayPause; views.imgAlbum = b.imgAlbum; views.albumCard = b.cardAlbum; views.musicWidget = b.musicWidget
                views.albumGlowView = b.albumGlowView
                views.musicProgress = b.musicProgress; views.btnSelectorMusica = b.btnSelectorMusica
                views.musicProgressBlock = b.musicProgressBlock
                views.musicProgressRing = b.musicProgressRing

                // FIX-CLASSIC-STUB-ASSIGN: stubMapView debe asignarse aquí.
                // En classic, iconGps, iconBluetooth y mapOverlayNoche viven en
                // stub_map_content.xml → solo estarán disponibles DESPUÉS de inflate(),
                // que ocurre en onCreate() justo tras initViews(). Las referencias
                // se resolverán en inicializarMapaPostLaunch via root.findViewById().
                views.stubMapView = b.stubMapView

                views.iconGps = b.root.findViewById(R.id.iconGps)
                views.iconBluetooth = b.root.findViewById(R.id.iconBluetooth)
                views.mapOverlayNoche = b.root.findViewById(R.id.mapOverlayNoche)
                views.txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                views.btnHome = b.bottomDock.btnHome; views.btnPhone = b.bottomDock.btnPhone; views.btnApps = b.bottomDock.btnApps; views.btnMusic = b.bottomDock.btnMusic
                views.btnNav = b.bottomDock.btnNav; views.btnWeb = b.bottomDock.btnWeb; views.btnSettings = b.bottomDock.btnSettings
                views.animatedBackground = b.animatedBackground; views.backgroundGradient = b.backgroundGradient
                views.radioWaveView = b.radioWaveView; views.controlsLayout = b.controlsLayout; views.btnModoNoche = null
                views.btnNext = b.btnNext; views.btnPrev = b.btnPrev
                views.txtKmh = b.root.findViewById(R.id.txtKmh)
            }
            is Binding.Card -> {
                val b = u.b
                views.cardRpm = b.rpmWidget; views.cardWeather = b.weatherWidget; views.cardMusic = b.musicWidget
                views.txtClock = b.txtClockStrip; views.txtTiempoDock = b.txtTiempoDock
                views.txtSongName = b.txtSongName; views.txtArtistAndAlbum = b.txtArtistAndAlbum; views.imgAppActual = b.imgAppActual
                views.btnPlayPause = b.btnPlayPause; views.imgAlbum = b.imgAlbum; views.albumCard = b.cardAlbum; views.musicWidget = b.musicWidget
                views.albumGlowView = null // Only exists in Classic mode currently
                views.musicProgress = b.musicProgress; views.btnSelectorMusica = b.btnSelectorMusica
                views.musicProgressBlock = b.musicProgressBlock
                views.musicProgressRing = b.musicProgressRing

                views.btnHome = b.bottomDock.btnHome; views.btnPhone = b.bottomDock.btnPhone; views.btnApps = b.bottomDock.btnApps; views.btnMusic = b.bottomDock.btnMusic
                views.btnNav = b.bottomDock.btnNav; views.btnWeb = b.bottomDock.btnWeb; views.btnSettings = b.bottomDock.btnSettings
                views.animatedBackground = b.musicAnimatedBackground; views.backgroundGradient = b.backgroundGradient
                views.radioWaveView = b.radioWaveView; views.controlsLayout = b.controlsLayout
                views.txtTimeCurrent = null; views.txtTimeTotal = null; views.tachoViewCard = b.tachoViewCard
                views.safeRouteViewCard = b.safeRouteViewCard
                views.btnNext = b.btnNext; views.btnPrev = b.btnPrev; views.slotCardA = b.slotCardA; views.slotCardB = b.slotCardB
                views.btnShuffle = b.btnShuffle; views.btnRepeat = b.btnRepeat
                views.txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                // FIX-STUB-MAP: asignación descomentada. Sin esta línea,
                // stubMapView era siempre null y el mapa nunca se inicializaba
                // en modo "card" — causa raíz del fallo intermitente.
                views.stubMapView = b.stubMapView
            }
            is Binding.Performance -> {
                val b = u.b
                views.txtClock = null; views.txtVelocidad = b.txtVelocidadPerf; views.txtTiempoDock = null
                views.txtSongName = null; views.txtArtistAndAlbum = null; views.imgAppActual = null
                views.btnPlayPause = null; views.imgAlbum = null; views.albumCard = null; views.musicWidget = null
                views.albumGlowView = null
                views.musicProgress = null; views.musicProgressBlock = null; views.musicProgressRing = null; views.btnSelectorMusica = null

                views.iconGps = b.root.findViewById(R.id.iconGps)
                views.iconBluetooth = b.root.findViewById(R.id.iconBluetooth)
                views.mapOverlayNoche = b.root.findViewById(R.id.mapOverlayNoche)
                views.txtThermalWarningGlobal = b.root.findViewById(R.id.txtThermalWarningGlobal)

                views.btnHome = b.bottomDock.btnHome; views.btnPhone = b.bottomDock.btnPhone; views.btnApps = b.bottomDock.btnApps; views.btnMusic = b.bottomDock.btnMusic
                views.btnNav = b.bottomDock.btnNav; views.btnWeb = b.bottomDock.btnWeb; views.btnSettings = b.bottomDock.btnSettings
                views.animatedBackground = b.animatedBackground; views.radioWaveView = null

                views.gaugeTurbo = b.gaugeTurbo; views.gaugeCoolant = b.gaugeCoolant; views.gaugeLoad = b.gaugeLoad
                views.gaugeIntake = b.gaugeIntake; views.gaugeVoltage = b.gaugeVoltage; views.gaugeOil = b.gaugeOil
                views.safeRouteViewPerformance = b.safeRouteViewPerformance

                views.txtKmh = b.root.findViewById(R.id.txtKmh)
            }
        }
        cacheMusicUiDefaults()
        hmiSafetyController.bindViews(views.controlsLayout, views.txtSongName, views.animatedBackground, views.radioWaveView)
        locationStatusController.bindIcons(views.iconGps, views.iconBluetooth)
        musicUiController.bindViews(
            HomeMusicUiController.MusicViews(
                views.musicProgress,
                views.musicProgressBlock,
                views.musicProgressRing,
                views.albumCard,
                views.txtTimeCurrent,
                views.txtTimeTotal,
                views.btnPlayPause,
                views.controlsLayout,
                views.btnPrev,
                views.btnNext
            ),
            ui is Binding.Card
        )
        if (ui is Binding.Card) inflarSlots()
        aplicarWowModeEfectos()
    }

    private fun aplicarWowModeEfectos() {
        // AUDIT Codex #5: glow ahora perfilado (PROFILE_KEYS). Debe leerse por
        // profilePrefs, no por el store global, o reaparece el split-store de MAP_FUSION.
        val neon = profilePrefs.getBoolean(Prefs.Key.NEON_GLOW_ON, Prefs.Default.NEON_GLOW_ON)
        val thermal = profilePrefs.getBoolean(Prefs.Key.THERMAL_GLOW_ON, Prefs.Default.THERMAL_GLOW_ON)
        val metal = profilePrefs.getBoolean(Prefs.Key.METAL_GLOW_ON, Prefs.Default.METAL_GLOW_ON)

        views.tachoViewCard?.isNeonGlowEnabled = neon
        views.radioWaveView?.setThermalGlow(thermal)

        views.gaugeTurbo?.isMetalGlowEnabled = metal
        views.gaugeCoolant?.isMetalGlowEnabled = metal
        views.gaugeLoad?.isMetalGlowEnabled = metal
        views.gaugeIntake?.isMetalGlowEnabled = metal
        views.gaugeVoltage?.isMetalGlowEnabled = metal
        views.gaugeOil?.isMetalGlowEnabled = metal
    }

    private fun cacheMusicUiDefaults() {
        val waveHeight = views.radioWaveView?.layoutParams?.height ?: 0
        if (radioWaveDefaultHeight <= 0 && waveHeight > 0) radioWaveDefaultHeight = waveHeight
        if (songTextNormalSizePx <= 0f) {
            views.txtSongName?.let { view ->
                songTextNormalSizePx = view.textSize
                songTextNormalTypeface = view.typeface
            }
        }
        if (artistTextNormalSizePx <= 0f) {
            views.txtArtistAndAlbum?.let { artistTextNormalSizePx = it.textSize }
        }
    }

    private fun actualizarModoRadioFmNativa(state: MusicManager.MusicState) {
        val activar = state.esRadioNativaSinCaratula
        if (activar == fmTunerModeActive) return
        fmTunerModeActive = activar

        // La radio nativa sin carátula se muestra como una pista normal: el icono de la app
        // de radio ocupa el hueco de la carátula (lo carga mostrarIconoRadioEnCaratula /
        // manejarSinCaratula), con el nombre de emisora como título, su onda y los controles
        // de emisora. La línea de "artista" se oculta porque la radio no la tiene. (Antes este
        // modo ocultaba la carátula y mostraba texto gigante de sintonizador.)
        views.albumCard?.apply { animate().cancel(); visibility = View.VISIBLE; alpha = 1f }
        views.imgAlbum?.apply { animate().cancel(); visibility = View.VISIBLE; alpha = 1f }
        views.txtArtistAndAlbum?.apply {
            animate().cancel()
            visibility = if (activar) View.GONE else View.VISIBLE
            alpha = 1f
        }
        views.albumGlowView?.apply {
            animate().cancel()
            visibility = if (activar) View.GONE else View.VISIBLE
            alpha = 0f
        }

        restablecerTextoCancion()
        configurarRadioWaveSintonizador(activar)
        if (activar) mostrarIconoRadioEnCaratula(state.paqueteApp)
    }

    /** Restaura tipografía/tamaño normales del título y artista (sin modo tuner gigante). */
    private fun restablecerTextoCancion() {
        val song = views.txtSongName ?: return
        (song as? AutoResizeTextView)?.autoResizeEnabled = true
        song.setTypeface(songTextNormalTypeface, Typeface.BOLD)
        if (songTextNormalSizePx > 0f) {
            song.setTextSize(TypedValue.COMPLEX_UNIT_PX, songTextNormalSizePx)
        }
        if (artistTextNormalSizePx > 0f) {
            views.txtArtistAndAlbum?.setTextSize(TypedValue.COMPLEX_UNIT_PX, artistTextNormalSizePx)
        }
    }

    /** Carga el icono de la app de radio en el hueco de la carátula (radio sin artwork real). */
    private fun mostrarIconoRadioEnCaratula(paquete: String) {
        val img = views.imgAlbum ?: return
        AppIconCache[paquete]?.let { img.setImageDrawable(it); return }
        if (paquete.isEmpty()) {
            img.setImageResource(R.drawable.ic_music_note)
            return
        }
        radioArtJob?.cancel()
        radioArtJob = lifecycleScope.launch {
            val icon = withContext(DispatcherProvider.io) {
                AppIconCache.load(applicationContext, paquete)
            }
            if (isDestroyed || !musicManager.esRadioActiva()) return@launch
            if (icon != null) {
                img.setImageDrawable(icon)
            } else {
                img.setImageResource(R.drawable.ic_music_note)
            }
        }
    }

    private fun configurarRadioWaveSintonizador(activar: Boolean) {
        val wave = views.radioWaveView ?: return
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
                launch { MapSafetyState.state.collectLatest { onMapSafetyStateChanged(it) } }
                launch { NavigationState.state.collectLatest { onNavigationStateChanged(it) } }
                launch { CanBusDiagnosticLogger.state.collectLatest { onCanBusLoggerStateChanged(it) } }
            }
        }
    }

    private fun onMapSafetyStateChanged(state: MapSafetyState.State) {
        latestMapSafetyState = state
        actualizarPerformanceSafetyWidget()
    }

    private fun onCanBusLoggerStateChanged(state: CanBusDiagnosticLogger.SessionState) {
        canLogActiveForSafety = state.active
        actualizarPerformanceSafetyWidget()
    }

    private fun onMcuStateChanged(state: McuState) {
        // FIX-MCU-TRANSITION: McuState también emite por freno, ACC y key events —
        // sin esta guardia, cada pisada de freno re-ejecutaba mapView.onResume(),
        // gestionarVisualizador() y aplicarPreferenciaMovimiento() en Main Thread.
        // Solo nos interesa la TRANSICIÓN de marcha atrás.
        if (state.reverseActive == ultimoReverseActive) return
        ultimoReverseActive = state.reverseActive

        if (state.reverseActive) {
            views.animatedBackground?.pausarAnimador()
            albumGlowAnimator?.cancel()
            views.albumGlowView?.alpha = 0f
            views.albumGlowView?.visibility = View.GONE
            views.radioWaveView?.let(::ocultarVisualizador)
            mapManager?.pausar()
        } else {
            aplicarPreferenciaMovimiento()
            gestionarVisualizador(musicManager.state.value)
            // FIX-MCU-LIFECYCLE: el collector sigue vivo entre onPause y onStop
            // (repeatOnLifecycle STARTED). Sin esta guardia podíamos hacer
            // mapView.onResume() con la Activity pausada — violación de ciclo de
            // vida del MapView (contexto GL) en el GE8300. onResume() de la
            // Activity ya llama a mapManager.reanudar() cuando toca.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                mapManager?.reanudar()
            }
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
            views.tachoViewCard?.setRpm(state.rpm)
            performanceUi?.tachoViewPerformance?.setRpm(state.rpm)
            ultimoUpdateVisualTacho = ahora
        }
    }

    private fun aplicarPerformanceTachoWidget() {
        val safety = profilePrefs.getString(
            Prefs.Key.PERFORMANCE_TACHO_WIDGET,
            Prefs.Default.PERFORMANCE_TACHO_WIDGET
        ) == "safety"
        performanceSafetyWidgetActive = safety
        views.tachoViewCard?.visibility = if (safety) View.GONE else View.VISIBLE
        views.safeRouteViewCard?.visibility = if (safety) View.VISIBLE else View.GONE
        cardUi?.txtRpmCard?.visibility = if (safety) View.GONE else View.VISIBLE

        performanceUi?.let { b ->
            b.tachoViewPerformance.visibility = if (safety) View.GONE else View.VISIBLE
            views.safeRouteViewPerformance?.visibility = if (safety) View.VISIBLE else View.GONE
            val telemetriaVisibility = if (safety) View.GONE else View.VISIBLE
            b.txtRpmPerf.visibility = telemetriaVisibility
            b.txtRpmLabel.visibility = telemetriaVisibility
            b.txtBoostPerf.visibility = telemetriaVisibility
            b.txtBoostLabel.visibility = telemetriaVisibility
            b.txtTelemetryStatusPerf.visibility = telemetriaVisibility
            b.txtThermalStatusPerf.visibility = telemetriaVisibility
            b.txtVelocidadPerf.visibility = telemetriaVisibility
            views.txtKmh?.visibility = if (!safety && prefsCache.velocimetroVisible) View.VISIBLE else View.GONE
        }

        actualizarPerformanceSafetyWidget()
    }

    private fun actualizarPerformanceSafetyWidget() {
        if (!performanceSafetyWidgetActive) return
        val radar = latestMapSafetyState.radar
        fun apply(view: com.ruben.launcherruby.ui.views.SafeRouteView) {
            view.setData(
                radarTitle = radar?.title,
                radarDistance = radar?.distanceText,
                radarAhead = radar?.ahead == true,
                canLogActive = canLogActiveForSafety
            )
        }
        views.safeRouteViewCard?.let(::apply)
        views.safeRouteViewPerformance?.let(::apply)
    }

    private fun startNeedleSweepAnimation() {
        if (performanceSafetyWidgetActive) return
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
        views.txtVelocidad?.text = speedText

        views.tachoViewCard?.setRpm(rpm)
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
        views.gaugeTurbo?.setData(HomeTelemetryFormatter.floatValueOrZero(s.turboBoost), 0f, 2f, "TURBO", "BAR", COLOR_GAUGE_TURBO)
        views.gaugeCoolant?.setData(HomeTelemetryFormatter.intValueOrZero(s.coolantTemp), 40f, 120f, "COOLANT", "°C", COLOR_GAUGE_COOLANT)
        views.gaugeLoad?.setData(HomeTelemetryFormatter.floatValueOrZero(s.engineLoad), 0f, 100f, "LOAD", "%", COLOR_GAUGE_LOAD)

        views.gaugeIntake?.setData(0f, 0f, 60f, "INTAKE", "°C", COLOR_GAUGE_INTAKE)
        views.gaugeVoltage?.setData(HomeTelemetryFormatter.floatValueOrZero(s.batteryVoltage), 10f, 15f, "VOLTAGE", "V", COLOR_GAUGE_VOLTAGE)
        views.gaugeOil?.setData(0f, 40f, 150f, "OIL", "°C", COLOR_GAUGE_OIL)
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
        views.txtThermalWarningGlobal?.visibility = if (active) View.VISIBLE else View.GONE
        views.txtThermalWarningGlobal?.text = if (active) tempC?.let { "$it°C" } ?: "THERMAL" else "THERMAL"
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
        hmiSafetyController.manageBySpeed(speedForHmi, prefsCache.speedAdaptiveHmi)
        if (prefsCache.reduceMotionWhileDriving && speedForHmi > REDUCE_MOTION_SPEED_THRESHOLD_KMH) {
            views.animatedBackground?.pausarAnimador()
            views.radioWaveView?.let(::ocultarVisualizador)
            albumGlowAnimator?.cancel()
            views.albumGlowView?.alpha = 0f
            views.albumGlowView?.visibility = View.GONE
            // FIX-RIPPLE-HMI: el ripple INFINITE de radares también es motion decorativo.
            // Antes seguía pulsando a alta velocidad bajo reduce-motion (aquí solo se
            // calmaban las decoraciones de música). El else lo restaura vía
            // aplicarPreferenciaMovimiento() → setAnimacionesDecorativas(allowsMotion).
            mapManager?.setAnimacionesDecorativas(false)
        } else {
            aplicarPreferenciaMovimiento()
        }
    }

    private fun comprobarSaludTermica() {
        hmiSafetyController.checkThermalHealth()
    }

    private fun actualizarTemperaturaVisual(state: CarTelemetryManager.CarState) {
        val tempCan = state.temperaturaExterior.takeIf { HomeTelemetryFormatter.isKnownTelemetry(it) }
        // Fuente única de verdad del dock de Card: alimentamos SIEMPRE a WeatherManager.
        // Con dato CAN válido emite un estado fuenteCanbus (temperatura ya convertida a la
        // unidad del usuario, °C/°F); con null revierte a la última lectura de API. El dock
        // (txtTiempoDock) se pinta SOLO en onWeatherUiStateChanged, que ya distingue CAN vs
        // API por state.fuenteCanbus. Así se elimina el doble dueño del mismo widget (y el
        // bug de que el path CAN directo escribía "$temp°" en Celsius ignorando °F).
        // actualizarTemperaturaCanbus() ya hace dirty-check, así que llamarlo por tick es barato.
        viewModel.weatherManager.actualizarTemperaturaCanbus(tempCan)

        // Classic tiene un TextView CAN dedicado, independiente del weather. Solo se actualiza
        // con dato CAN real (igual que antes) y con dirty-check para no forzar relayout cada tick.
        if (tempCan == null) return
        val canTexto = "$tempCan°"
        if (canTexto == cacheClassicCanTemp) return
        cacheClassicCanTemp = canTexto
        classicUi?.txtMapTempCanbus?.text = canTexto
    }

    private fun actualizarLucesModoNoche(state: CarTelemetryManager.CarState) {
        val lucesActuales: Boolean? = HomeTelemetryFormatter.telemetryBooleanOrNull(state.lucesEncendidas)
        if (lucesActuales != ultimoEstadoLuces) { ultimoEstadoLuces = lucesActuales; aplicarModoNocheAutomatico(lucesActuales) }
    }

    private fun actualizarVisibilidadControles(state: MusicManager.MusicState) {
        val esRadio = musicManager.esRadioActiva()
        val esRadioNativa = state.esRadioNativaSinCaratula
        val usaSkip = musicManager.radioUsaSkip()
        val style = prefsCache.musicProgressStyle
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
            // El dock sigue exclusivamente al estado de WeatherManager: state.textoCorto ya
            // contiene la temperatura CAN (convertida) cuando fuenteCanbus, o la de API si no.
            // Sin el viejo guard cacheUltimaTempCan, no hay dos escritores compitiendo por él.
            views.txtTiempoDock?.text = state.textoCorto
            it.txtTiempoDock.alpha = state.staleAlpha
            it.txtWeatherDesc.text = state.weatherDesc
            it.txtWeatherDesc.alpha = state.staleAlpha
            it.txtTempSourceLabel.text = state.sourceLabel
            it.txtTempSourceLabel.setTextColor(state.sourceColor)
            it.txtWeatherCity.text = state.cityName
        }

        views.cardWeather?.setCardBackgroundColor(state.backgroundColor)
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        ultimoEstado = state; ultimoTimestamp = SystemClock.elapsedRealtime()
        actualizarVisibilidadControles(state)
        actualizarModoRadioFmNativa(state)
        gestionarVisualizador(state)
        actualizarIconoApp(state)
        actualizarProgreso(state)
        actualizarAnimadorFondoMusical()
        actualizarShuffleRepeat(state)
        // WOW Factor: Animaciones Reactivas (Glow)
        // Canvas controla el fondo animado especial; el aura de carátula conserva
        // el comportamiento previo para no apagar efectos en perfiles existentes.
        if (state.reproduciendo && !fmTunerModeActive && prefsCache.motion.glow) {
            if (albumGlowAnimator == null && views.albumGlowView != null) {
                albumGlowAnimator = ObjectAnimator.ofFloat(views.albumGlowView, "alpha", 0.4f, 0.9f).apply {
                    duration = 3000
                    repeatMode = ObjectAnimator.REVERSE
                    repeatCount = ObjectAnimator.INFINITE
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationStart(animation: android.animation.Animator) {
                            views.albumGlowView?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        }
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            views.albumGlowView?.setLayerType(View.LAYER_TYPE_NONE, null)
                        }
                        override fun onAnimationCancel(animation: android.animation.Animator) {
                            views.albumGlowView?.setLayerType(View.LAYER_TYPE_NONE, null)
                        }
                    })
                }
            }
            if (views.albumGlowView?.visibility != View.VISIBLE) {
                views.albumGlowView?.visibility = View.VISIBLE
                albumGlowAnimator?.start()
            }
        } else {
            albumGlowAnimator?.cancel()
            views.albumGlowView?.alpha = 0f
            views.albumGlowView?.visibility = View.GONE
        }
        extenderHoldViniloTrasPausa(state)
        actualizarEfectoVinilo(debeGirarVinilo(state))
    }

    private fun actualizarEfectoVinilo(reproduciendo: Boolean) {
        // FIX HOT-PATH: antes leía profilePrefs.getBoolean() en cada llamada desde
        // onMusicStateChanged() — ruta frecuente. Ahora usa caché de onResume().
        val vinylEnabled = prefsCache.vinylEffect
        val card = views.albumCard as? com.google.android.material.card.MaterialCardView ?: return
        if (vinylEnabled) {
            val radius = card.height.toFloat() / 2f
            if (radius > 0) card.radius = radius
            if (reproduciendo) iniciarVinylSpin(card) else pausarVinylSpin(card)
        } else {
            detenerVinylSpin(card, resetRotation = true)
            card.radius = 24f * resources.displayMetrics.density // ~24dp
        }
    }

    private fun iniciarVinylSpin(card: com.google.android.material.card.MaterialCardView) {
        if (vinylSpinJob?.isActive == true) return
        card.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        vinylLastFrameMs = SystemClock.uptimeMillis()
        vinylSpinJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            try {
                while (isActive) {
                    val state = ultimoEstado
                    if (state != null) {
                        extenderHoldViniloTrasPausa(state)
                        if (!debeGirarVinilo(state)) break
                    }
                    actualizarVelocidadViniloDesdeEstadoActual()

                    val now = SystemClock.uptimeMillis()
                    val deltaMs = (now - vinylLastFrameMs).coerceIn(0L, VINYL_FRAME_DELTA_MAX_MS)
                    vinylLastFrameMs = now
                    vinylCurrentSpeed += (vinylTargetSpeed - vinylCurrentSpeed) * VINYL_SPEED_SMOOTHING
                    card.rotation = (card.rotation + VINYL_BASE_DEGREES_PER_MS * vinylCurrentSpeed * deltaMs) % 360f
                    delay(VINYL_FRAME_DELAY_MS)
                }
            } finally {
                card.setLayerType(View.LAYER_TYPE_NONE, null)
                vinylSpinJob = null
            }
        }
    }

    private fun pausarVinylSpin(card: com.google.android.material.card.MaterialCardView?) {
        vinylSpinJob?.cancel()
        vinylSpinJob = null
        card?.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    private fun detenerVinylSpin(card: com.google.android.material.card.MaterialCardView?, resetRotation: Boolean) {
        pausarVinylSpin(card)
        vinylTargetSpeed = VINYL_NORMAL_SPEED
        vinylCurrentSpeed = VINYL_NORMAL_SPEED
        vinylSpeedHoldUntilMs = 0L
        vinylEndHoldUntilMs = 0L
        if (resetRotation) card?.rotation = 0f
    }

    private fun debeGirarVinilo(state: MusicManager.MusicState): Boolean {
        val now = SystemClock.elapsedRealtime()
        return state.reproduciendo || now < vinylEndHoldUntilMs || now < vinylSpeedHoldUntilMs
    }

    private fun extenderHoldViniloTrasPausa(state: MusicManager.MusicState) {
        if (state.reproduciendo) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVinylSpinUpMs > VINYL_END_RECENT_SPIN_MS) return
        val holdUntil = now + VINYL_END_HOLD_MS
        vinylEndHoldUntilMs = maxOf(vinylEndHoldUntilMs, holdUntil)
        vinylSpeedHoldUntilMs = maxOf(vinylSpeedHoldUntilMs, holdUntil)
        ajustarVelocidadObjetivoVinilo(vinylTargetSpeed.coerceAtLeast(VINYL_HANDOFF_SPEED))
    }

    private fun actualizarVelocidadViniloDesdeEstadoActual() {
        val state = ultimoEstado ?: return
        if (state.duracion <= 0L) {
            actualizarVelocidadVinilo(state, posicionActual = 0L)
            return
        }
        actualizarVelocidadVinilo(state, calcularPosicionMusicaActual(state))
    }

    private fun calcularPosicionMusicaActual(state: MusicManager.MusicState): Long =
        (state.posicion + (SystemClock.elapsedRealtime() - ultimoTimestamp))
            .coerceAtMost(state.duracion)
            .coerceAtLeast(0L)

    private fun actualizarVelocidadVinilo(state: MusicManager.MusicState, posicionActual: Long) {
        val now = SystemClock.elapsedRealtime()
        if (!prefsCache.vinylEffect || !state.reproduciendo || state.duracion <= 0L) {
            if (now >= vinylSpeedHoldUntilMs && now >= vinylEndHoldUntilMs) {
                ajustarVelocidadObjetivoVinilo(VINYL_NORMAL_SPEED)
            }
            return
        }
        val restante = (state.duracion - posicionActual).coerceAtLeast(0L)
        val velocidadObjetivo = if (restante <= VINYL_SPIN_UP_WINDOW_MS) {
            lastVinylSpinUpMs = now
            if (restante <= VINYL_END_HOLD_ARM_MS) {
                val holdUntil = now + VINYL_END_HOLD_MS
                vinylEndHoldUntilMs = maxOf(vinylEndHoldUntilMs, holdUntil)
                vinylSpeedHoldUntilMs = maxOf(vinylSpeedHoldUntilMs, holdUntil)
            }
            val avance = 1.0 - (restante.toDouble() / VINYL_SPIN_UP_WINDOW_MS.toDouble())
            VINYL_NORMAL_SPEED + ((VINYL_MAX_SPEED - VINYL_NORMAL_SPEED) * curvaExponencialVinilo(avance)).toFloat()
        } else if (now < vinylSpeedHoldUntilMs) {
            return
        } else {
            VINYL_NORMAL_SPEED
        }
        ajustarVelocidadObjetivoVinilo(velocidadObjetivo)
    }

    private fun curvaExponencialVinilo(avance: Double): Double {
        val t = avance.coerceIn(0.0, 1.0)
        return (1.0 - exp(-VINYL_EXPONENTIAL_STRENGTH * t)) / (1.0 - exp(-VINYL_EXPONENTIAL_STRENGTH))
    }

    private fun ajustarVelocidadObjetivoVinilo(speed: Float) {
        vinylTargetSpeed = speed.coerceIn(VINYL_NORMAL_SPEED, VINYL_MAX_SPEED)
    }

    private fun mantenerImpulsoViniloSiHayTransicion() {
        val now = SystemClock.elapsedRealtime()
        val viniloActivo = vinylSpinJob?.isActive == true || now < vinylEndHoldUntilMs
        if (!prefsCache.vinylEffect || !viniloActivo || now - lastVinylSpinUpMs > VINYL_HANDOFF_RECENT_MS) return

        vinylSpeedHoldUntilMs = now + VINYL_HANDOFF_HOLD_MS
        ajustarVelocidadObjetivoVinilo(vinylTargetSpeed.coerceAtLeast(VINYL_HANDOFF_SPEED))
        vinylEaseBackJob?.cancel()
        vinylEaseBackJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            delay(VINYL_HANDOFF_HOLD_MS)
            if (isActive && !isDestroyed && !isFinishing) {
                vinylSpeedHoldUntilMs = 0L
                ajustarVelocidadObjetivoVinilo(VINYL_NORMAL_SPEED)
            }
        }
    }

    private fun gestionarVisualizador(state: MusicManager.MusicState) {
        val wv = views.radioWaveView ?: return
        val esRadio = musicManager.esRadioActiva()
        val modo = prefsCache.waveMode

        // La onda solo aparece en radio (es su único indicador "vivo": no hay carátula ni
        // barra de progreso). Por eso se desacopla del toggle de rendimiento motion.fft —
        // que apaga los decorativos de música— y se rige solo por waveMode (off = sin onda).
        // El modo simulado por defecto es barato (LUT senoidal, sin Visualizer ni micro).
        if (!esRadio || modo == "off") {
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
            animarCambioTexto(views.txtSongName) { views.txtSongName?.text = titulo }
            animarCambioTexto(views.txtArtistAndAlbum) {
                views.txtArtistAndAlbum?.text = subtitulo
                views.txtArtistAndAlbum?.visibility = if (subtitulo.isBlank()) View.GONE else View.VISIBLE
            }
        } else {
            listOfNotNull(views.txtSongName, views.txtArtistAndAlbum).forEach { v ->
                v.animate().cancel()
                v.alpha = 1f
                v.translationX = 0f
            }
            aplicarTextoMusica(titulo, subtitulo)
        }
        cacheUltimoTitulo = textKey
    }

    private fun aplicarTextoMusica(titulo: String, subtitulo: String) {
        views.txtSongName?.text = titulo
        views.txtArtistAndAlbum?.text = subtitulo
        views.txtArtistAndAlbum?.visibility = if (subtitulo.isBlank()) View.GONE else View.VISIBLE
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
            views.btnMusic.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
            return
        }

        val cached = AppIconCache[state.paqueteApp]
        if (cached != null) {
            views.imgAppActual?.setImageDrawable(cached)
            views.btnMusic.setImageDrawable(cached)
            views.btnMusic.imageTintList = null
            return
        }

        iconJob?.cancel()
        iconJob = lifecycleScope.launch {
            val icon = withContext(DispatcherProvider.io) {
                AppIconCache.load(applicationContext, state.paqueteApp)
            }
            if (!isDestroyed && state.paqueteApp == cacheUltimoPaquete && icon != null) {
                views.imgAppActual?.setImageDrawable(icon)
                views.btnMusic.setImageDrawable(icon)
                views.btnMusic.imageTintList = null
            } else if (!isDestroyed && state.paqueteApp == cacheUltimoPaquete) {
                // FIX-ICON-CACHE: la app no está instalada → limpiar cacheUltimoPaquete
                // para que la próxima actualización de estado (con otra app) no quede
                // bloqueada por la guardia `if (state.paqueteApp == cacheUltimoPaquete)`.
                cacheUltimoPaquete = null
                views.btnMusic.setImageResource(R.drawable.ic_music_note)
                aplicarTemaSeleccionado()
            }
        }
    }

    private var cacheUltimoTituloCaratula: String? = null

    private fun actualizarCaratula(bitmap: Bitmap?) {
        val currentTitle = musicManager.state.value.titulo
        val isNewSong = currentTitle != cacheUltimoTituloCaratula
        cacheUltimoTituloCaratula = currentTitle

        val doCrossfade = isNewSong && ultimoEstado?.reproduciendo == true && !fmTunerModeActive && views.imgAlbum?.drawable != null

        if (doCrossfade && bitmap != null) {
            val currentDrawable = views.imgAlbum?.drawable
            val oldDrawable = if (currentDrawable is android.graphics.drawable.TransitionDrawable) {
                currentDrawable.getDrawable(1).constantState?.newDrawable()?.mutate()
            } else {
                currentDrawable?.constantState?.newDrawable()?.mutate()
            } ?: android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            val newDrawable = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            val transition = android.graphics.drawable.TransitionDrawable(arrayOf(oldDrawable, newDrawable))
            transition.isCrossFadeEnabled = true
            views.imgAlbum?.setImageDrawable(transition)
            transition.startTransition(350)
            procesarNuevaCaratula(bitmap, setBitmap = false)
        } else {
            procesarNuevaCaratula(bitmap, setBitmap = true)
        }
        if (ui is Binding.Card) (views.btnPlayPause as? ImageView)?.imageTintList = android.content.res.ColorStateList.valueOf(Color.BLACK)
    }

    private fun procesarNuevaCaratula(bitmap: Bitmap?, setBitmap: Boolean = true) {
        if (bitmap != null) {
            albumFallbackJob?.cancel()
            hasRealAlbumArt = true
            mantenerImpulsoViniloSiHayTransicion()
            if (setBitmap) views.imgAlbum?.setImageBitmap(bitmap)
            // FIX-AUDIT-5: solo extraer Palette si el fondo dinámico está activo.
            // Antes se llamaba a aplicarFondoDinamico() para toda carátula real
            // aunque DYNAMIC_ALBUM_BACKGROUND estuviese OFF: HomePaletteExtractor.extract
            // corría y su resultado se descartaba en aplicarPaletteResult → CPU/GPU
            // desperdiciada y microtirones al cambiar de canción en radios lentas (§7/§13).
            if (ultimoEstado?.esCaratulaParaPalette == true && prefsCache.dynamicAlbumBackground) {
                aplicarFondoDinamico(bitmap)
            } else {
                paletteJob?.cancel()
                dynamicMusicPaletteApplied = false
                aplicarTemaSeleccionado()
            }
            aplicarEfectoAura(bitmap)
        } else {
            manejarSinCaratula()
        }
        ultimoEstado?.let(::extenderHoldViniloTrasPausa)
        actualizarEfectoVinilo(ultimoEstado?.let(::debeGirarVinilo) == true)
    }

    private fun aplicarEfectoAura(bitmap: Bitmap) {
        val dynamicBg = prefsCache.dynamicAlbumBackground
        blurJob?.cancel()
        if (dynamicBg && prefsCache.motion.glow) {
            blurJob = lifecycleScope.launch(DispatcherProvider.default) {
                val blurred = com.ruben.launcherruby.ui.views.BlurUtils.createGlassmorphismAura(applicationContext, bitmap)
                withContext(DispatcherProvider.mainImmediate) {
                    if (isActive) views.albumGlowView?.setImageBitmap(blurred)
                }
            }
        } else {
            views.albumGlowView?.setImageDrawable(null)
        }
    }

    private fun manejarSinCaratula() {
        if (musicManager.esRadioActiva()) {
            // Radio sin carátula real: el icono de la app de radio ocupa el hueco.
            albumFallbackJob?.cancel()
            hasRealAlbumArt = false
            mostrarIconoRadioEnCaratula(musicManager.state.value.paqueteApp)
            return
        }
        if (debeMantenerCaratulaDuranteTransicion()) {
            programarFallbackCaratula()
            return
        }
        aplicarPlaceholderMusica()
    }

    private fun debeMantenerCaratulaDuranteTransicion(): Boolean =
        ultimoEstado?.reproduciendo == true &&
            hasRealAlbumArt &&
            !fmTunerModeActive &&
            views.imgAlbum?.drawable != null

    private fun programarFallbackCaratula() {
        albumFallbackJob?.cancel()
        albumFallbackJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            delay(ALBUM_ART_HANDOFF_TIMEOUT_MS)
            if (isActive && !isDestroyed && !isFinishing && debeMantenerCaratulaDuranteTransicion()) {
                aplicarPlaceholderMusica()
            }
        }
    }

    private fun aplicarPlaceholderMusica() {
        albumFallbackJob?.cancel()
        hasRealAlbumArt = false
        paletteJob?.cancel()
        blurJob?.cancel()
        dynamicMusicPaletteApplied = false
        views.imgAlbum?.setImageResource(R.drawable.ic_music_note)
        aplicarTemaSeleccionado()
        views.albumGlowView?.setImageDrawable(null)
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
                    views.musicProgress?.max = duracionInt
                    views.musicProgressBlock?.max = duracionInt
                    views.musicProgressRing?.max = duracionInt
                    val actual = (s.posicion + (SystemClock.elapsedRealtime() - ultimoTimestamp)).coerceAtMost(s.duracion).coerceAtLeast(0)

                    // Solo actualizamos si no ha sobrepasado la duración (para que se quede clavado en el final)
                    if (actual <= s.duracion) {
                        val actualInt = actual.toInt()
                        views.musicProgress?.progress = actualInt
                        views.musicProgressBlock?.progress = actualInt
                        views.musicProgressRing?.progress = actualInt
                    }
                    views.txtTimeCurrent?.text = formatearTiempo(actual); views.txtTimeTotal?.text = formatearTiempo(s.duracion)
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
        val dynamicBg = prefsCache.dynamicAlbumBackground
        if (dynamicBg) {
            dynamicMusicPaletteApplied = true
            aplicarModoCanvasMusical()
            views.animatedBackground?.setColores(result.vibrant, result.dimmed)
            // Con wallpaper activo, no tintamos backgroundGradient con el color del álbum: mantenemos
            // la foto + scrim. El gradiente animado del panel musical sí refleja el álbum.
            if (!LauncherBackgrounds.isWallpaperActive(profilePrefs)) {
                views.backgroundGradient?.setColorFilter(result.dimmed, android.graphics.PorterDuff.Mode.MULTIPLY)
            }
            aplicarColorProgreso(result.vibrant)
            views.radioWaveView?.setColor(result.vibrant)
            sincronizarLedsFisicos(result.led)
        } else {
            dynamicMusicPaletteApplied = false
            aplicarTemaSeleccionado()
            val themeColor = colorAcentoActual()
            aplicarColorProgreso(themeColor)
            views.radioWaveView?.setColor(themeColor)
            sincronizarLedsFisicos(themeColor)
        }
    }

    private fun aplicarTemaSeleccionado() { aplicarTemaSeleccionadoManual(prefsCache.uiTheme) }
    private fun aplicarTemaSeleccionadoManual(tema: String) {
        val accent = buildList {
            add(views.btnHome)
            classicUi?.let { b -> add(b.txtVelocidad); add(b.txtClockMap); add(b.txtMapEmoji) }

            views.navProgressBar?.let { add(it) }
            views.musicProgress?.let { add(it) }
            views.musicProgressBlock?.let { add(it) }
            views.musicProgressRing?.let { add(it) }
            views.txtVelocidad?.let { add(it) }
            views.txtTiempoDock?.let { add(it) }
            views.txtKmh?.let { add(it) }
        }
        // Wallpaper personalizado: si está activo, lo pintamos sobre backgroundGradient (con scrim)
        // y NO dejamos que el tema lo tinte (filterImg=null). render() va ANTES de applyTheme para
        // que el caso "sin wallpaper" restaure el degradado + limpie el scrim previo, y el tema
        // reaplique su tint. Ver core/common/LauncherBackgrounds.
        val wallpaperActivo = LauncherBackgrounds.isWallpaperActive(profilePrefs)
        LauncherBackgrounds.renderWallpaper(
            lifecycleScope, views.backgroundGradient, profilePrefs, R.drawable.bg_map_gradient
        ) { !isFinishing && !isDestroyed }
        ThemeManager.applyTheme(
            tema,
            views.animatedBackground,
            if (wallpaperActivo) null else views.backgroundGradient,
            accent
        )
        dynamicMusicPaletteApplied = false
        aplicarModoCanvasMusical()
        aplicarPreferenciaMovimiento()
        mapManager?.notificarCambioTemaLauncher()
    }

    private fun aplicarPreferenciaMovimiento() {
        val m = prefsCache.motion
        aplicarModoCanvasMusical()
        actualizarAnimadorFondoMusical()
        if (!m.glow) {
            albumGlowAnimator?.cancel()
            views.albumGlowView?.alpha = 0f
            views.albumGlowView?.visibility = View.GONE
        }
        // La onda es exclusiva de radio y se rige por waveMode (no por motion.fft):
        // dejamos que gestionarVisualizador decida en cada caso.
        gestionarVisualizador(musicManager.state.value)
        mapManager?.setAnimacionesDecorativas(m.map)
    }

    private fun aplicarModoCanvasMusical() {
        views.animatedBackground?.let { background ->
            background.setCanvasIntensity(prefsCache.musicCanvasIntensity)
            background.setCanvasMode(isMusicCanvasActivo())
        }
    }

    /**
     * Gobierna el animador del fondo de la card de música.
     *
     * Solo se mueve si el movimiento ambiental está permitido (motion.ambient) Y hay
     * música sonando. Con la música parada el gradiente queda estático: nada que
     * acompañar, y se evita despertar la CPU cada ~100ms en idle (GE8300).
     * La propia view ya se pausa también al ocultarse la ventana.
     */
    private fun actualizarAnimadorFondoMusical() {
        val debeAnimar = prefsCache.motion.ambient && musicManager.estaReproduciendo()
        if (debeAnimar) {
            views.animatedBackground?.reanudarAnimador()
        } else {
            views.animatedBackground?.pausarAnimador()
        }
    }

    private fun isMusicCanvasActivo(): Boolean =
        prefsCache.dynamicAlbumBackground &&
                prefsCache.musicCanvasBackground &&
                ultimoEstado?.esCaratulaParaPalette == true &&
                dynamicMusicPaletteApplied &&
                prefsCache.motion.canvas

    /**
     * Refleja shuffle/repeat en sus botones: tinta acento cuando están activos, blanco tenue
     * cuando no, y alterna el icono de repeat (todas las pistas ↔ una pista). Solo visibles para música
     * que soporta esos modos (Spotify sí); ocultos en radio o si la sesión no los expone.
     */
    private fun actualizarShuffleRepeat(state: MusicManager.MusicState) {
        val esRadio = musicManager.esRadioActiva()
        val accent = colorAcentoActual()
        val tenue = 0x80FFFFFF.toInt()
        views.btnShuffle?.let { b ->
            b.visibility = if (!esRadio && state.soportaShuffle) View.VISIBLE else View.GONE
            b.imageTintList = android.content.res.ColorStateList.valueOf(if (state.shuffleOn) accent else tenue)
        }
        views.btnRepeat?.let { b ->
            b.visibility = if (!esRadio && state.soportaRepeat) View.VISIBLE else View.GONE
            when (state.repeatMode) {
                android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ONE -> {
                    b.setImageResource(R.drawable.ic_repeat_one)
                    b.imageTintList = android.content.res.ColorStateList.valueOf(accent)
                }
                android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ALL,
                android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_GROUP -> {
                    b.setImageResource(R.drawable.ic_repeat)
                    b.imageTintList = android.content.res.ColorStateList.valueOf(accent)
                }
                else -> {
                    b.setImageResource(R.drawable.ic_repeat)
                    b.imageTintList = android.content.res.ColorStateList.valueOf(tenue)
                }
            }
        }
    }

    private fun colorAcentoActual(): Int {
        val themeName = prefsCache.uiTheme
        return ThemeManager.getThemeColors(themeName).accent
    }

    private fun aplicarColorProgreso(color: Int) {
        val tint = android.content.res.ColorStateList.valueOf(color)
        views.musicProgress?.progressTintList = tint

        // WOW Factor: Sincronizar el "track" vacío con el mismo color al 20% de opacidad
        // para que contraste siempre correctamente con fondos oscuros.
        val trackColor = androidx.core.graphics.ColorUtils.setAlphaComponent(color, 51)
        val trackTint = android.content.res.ColorStateList.valueOf(trackColor)
        views.musicProgress?.progressBackgroundTintList = trackTint

        views.musicProgressBlock?.setProgressColor(color)
        views.musicProgressBlock?.setTrackColor(trackColor)

        views.musicProgressRing?.setProgressColor(color)
        views.musicProgressRing?.setTrackColor(trackColor)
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
        // El estilo del mapa (claro de día / oscuro por tema de noche) ya define la apariencia,
        // igual que Google Maps: NO superponemos un velo negro encima. El overlay #66000000
        // apagaba el mapa claro de noche y enturbiaba los mapas oscuros, restando contraste a
        // las carreteras. La conmutación día/noche la sigue haciendo mapManager.setModoNoche().
        views.mapOverlayNoche?.visibility = View.GONE
        mapManager?.setModoNoche(n)
        views.btnModoNoche?.alpha = if (_modoNocheForzado == "on") 1f else if (_modoNocheForzado == "off") 0.4f else 0.75f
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
        locationStatusController.startGps(prefsCache.velocidadEsKm, prefsCache.velocimetroVisible)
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
        val clock = clockFormatter.snapshot(prefsCache.formatoHora)

        if (clock.time != cacheUltimoReloj) {
            views.txtClock?.text = clock.time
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
        views.navInfoCard?.visibility = View.VISIBLE
        views.navProgressBar?.visibility = View.VISIBLE
        views.txtNavDist?.text = d
        views.txtNavStreet?.text = c
    }

    /**
     * Banner de navegación tipo Google Maps, alimentado por la notificación en vivo de Maps
     * (NavigationState ← NotificationReceiver). Solo visible mientras hay navegación activa.
     */
    private fun onNavigationStateChanged(s: NavigationState.State) {
        val card = views.navInfoCard ?: return
        if (!s.active) {
            card.visibility = View.GONE
            views.navProgressBar?.visibility = View.GONE
            return
        }
        views.imgNavTurn?.setImageResource(iconoManiobra(s.maneuver))
        views.txtNavDist?.text = s.distance.ifBlank { "—" }
        views.txtNavStreet?.text = s.instruction
        views.txtNavEta?.let { eta ->
            if (s.eta.isBlank()) {
                eta.visibility = View.GONE
            } else {
                eta.text = s.eta
                eta.visibility = View.VISIBLE
            }
        }
        views.navProgressBar?.visibility = View.GONE
        card.visibility = View.VISIBLE
    }

    private fun iconoManiobra(m: NavigationState.Maneuver): Int = when (m) {
        NavigationState.Maneuver.TURN_LEFT   -> R.drawable.ic_nav_turn_left
        NavigationState.Maneuver.TURN_RIGHT  -> R.drawable.ic_nav_turn_right
        NavigationState.Maneuver.UTURN       -> R.drawable.ic_nav_uturn
        NavigationState.Maneuver.ROUNDABOUT  -> R.drawable.ic_nav_roundabout
        NavigationState.Maneuver.DESTINATION -> R.drawable.ic_nav_destination
        else                                 -> R.drawable.ic_nav_straight
    }

    // FIX-AUDIT-8: antes lanzaba los ajustes del sistema en CADA arranque sin el
    // permiso de notification listener — invasivo. Ahora se auto-abre una sola vez;
    // después el usuario lo concede desde Settings → General → Permisos (que abre
    // el mismo ACTION_NOTIFICATION_LISTENER_SETTINGS). No bloquea Home.
    private fun solicitarPermisoSiNecesario() {
        if (musicManager.tienePermisoNotificaciones()) return
        if (prefs.getBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, false)) return
        prefs.edit { putBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, true) }
        runCatching { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
    }

    private fun View.setBounceClickListener(action: (View) -> Unit) {
        setOnClickListener { v ->
            if (!prefsCache.motion.touch) {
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
        views.btnHome.setBounceClickListener { mapManager?.limpiarBusqueda(); views.navInfoCard?.visibility = View.GONE; views.navProgressBar?.visibility = View.GONE }
        views.btnPhone.setBounceClickListener {
            appFallbackController.launchOrSelect(
                title = "Seleccionar teléfono",
                currentPackage = prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE),
                saveSelection = { prefs.edit { putString(Prefs.Key.PKG_PHONE, it) } }
            )
        }
        views.btnApps.setBounceClickListener { startActivity(Intent(this, AppsActivity::class.java)) }
        views.btnMusic.setBounceClickListener { musicAppSelectorController.openActiveOrSelector(it) }
        views.btnNav.setBounceClickListener {
            val p = profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
            appFallbackController.launchOrSelect(
                title = "Seleccionar navegación",
                currentPackage = p,
                saveSelection = { profilePrefs.putString(Prefs.Key.PKG_NAV, it) }
            )
        }
        views.btnWeb.setBounceClickListener {
            val p = prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH)
            appFallbackController.launchOrSelect("Seleccionar buscador", p, {
                prefs.edit { putString(Prefs.Key.PKG_SEARCH, it) }
            }, fallbackUrl = "https://www.google.com")
        }
        views.btnSettings.setBounceClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        views.btnSelectorMusica?.setOnClickListener { musicAppSelectorController.showSelector(it) }
        views.btnPlayPause?.setOnClickListener { musicManager.togglePlayPause() }
        views.btnNext?.setOnClickListener { musicManager.siguiente() }; views.btnPrev?.setOnClickListener { musicManager.anterior() }
        views.btnShuffle?.setOnClickListener { musicManager.toggleShuffle() }
        views.btnRepeat?.setOnClickListener { musicManager.cicloRepeat() }
        views.musicWidget?.setOnClickListener { if (musicManager.esRadioActiva()) musicManager.togglePlayPause() }
        classicUi?.let { b ->
            views.btnModoNoche?.setOnClickListener { modoNocheForzado = if (_modoNocheForzado == "auto") "on" else if (_modoNocheForzado == "on") "off" else "auto"; aplicarModoNoche() }
            b.btnMiUbicacion.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
            b.btnZoomIn.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) }
            b.btnZoomOut.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) }
            b.btnBuscar.setOnClickListener { val q = b.editBusqueda.text.toString(); if (q.isNotBlank()) mapManager?.buscar(q) }
        }
        cardUi?.let { b ->
            // FIX-DEAD-LISTENERS: los listeners de zoom/volumen/brújula vivían aquí
            // duplicados, pero en card configurarBotones() corre ANTES de
            // inflarComponentesPesados() → views.btnZoomInCard etc. eran null y las
            // 4 líneas eran no-ops. El cableado real es configurarBotonesMapaCard().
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
        private const val VINYL_BASE_DEGREES_PER_MS = 360f / 18_000f
        private const val VINYL_NORMAL_SPEED = 1f
        private const val VINYL_MAX_SPEED = 3.5f
        private const val VINYL_HANDOFF_SPEED = 2.75f
        private const val VINYL_SPEED_SMOOTHING = 0.18f
        private const val VINYL_EXPONENTIAL_STRENGTH = 2.4
        private const val VINYL_SPIN_UP_WINDOW_MS = 10_000L
        private const val VINYL_HANDOFF_HOLD_MS = 3_000L
        private const val VINYL_HANDOFF_RECENT_MS = 7_000L
        private const val VINYL_END_HOLD_ARM_MS = 1_500L
        private const val VINYL_END_HOLD_MS = 6_000L
        private const val VINYL_END_RECENT_SPIN_MS = 7_000L
        private const val VINYL_FRAME_DELAY_MS = 16L
        private const val VINYL_FRAME_DELTA_MAX_MS = 50L
        private const val ALBUM_ART_HANDOFF_TIMEOUT_MS = 3_500L


        // Movido a funciones de instancia
    }
}

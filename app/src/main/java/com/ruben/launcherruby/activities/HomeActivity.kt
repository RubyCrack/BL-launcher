package com.ruben.launcherruby.activities

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.maps.CameraUpdateFactory
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.utils.*
import com.ruben.launcherruby.views.AutoResizeTextView
import com.ruben.launcherruby.views.AngularTachoView
import com.ruben.launcherruby.views.CircularGaugeView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.*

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
class HomeActivity : AppCompatActivity(), WeatherManager.WeatherListener {

    // ── Layouts ───────────────────────────────────────────────────────────
    private sealed class Binding {
        class Classic(val b: ActivityHomeBinding) : Binding()
        class Card(val b: ActivityHomeCardBinding) : Binding()
        class Performance(val b: ActivityHomePerformanceBinding) : Binding()
    }
    private data class PaletteResult(val vibrant: Int, val dimmed: Int, val led: Int?)
    private data class MusicAppEntry(val label: String, val packageName: String, val icon: Drawable?)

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
    private var btnSelectorMusica: View? = null
    private var iconGps:           ImageView? = null
    private var iconBluetooth:     ImageView? = null
    private var mapOverlayNoche:   View? = null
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
    private var radioWaveView:      com.ruben.launcherruby.views.RadioWaveView? = null
    private var animatedBackground: com.ruben.launcherruby.views.AnimatedGradientView? = null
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

    // Watchdogs (v3.5.0)
    private var hmiReducidoPorVelocidad = false
    private var throttleTermicoActivo = false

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

    // ── Managers ──────────────────────────────────────────────────────────
    private val prefs: SharedPreferences by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private lateinit var musicManager:   MusicManager
    private lateinit var weatherManager: WeatherManager
    private lateinit var carManager:     CarTelemetryManager
    private var mapManager: MapManager? = null

    // ── Estado interno y Caché de UI (v4.4 Efficiency) ─────────────────────
    private var cacheUltimaVelocidad: String? = null
    private var cacheUltimasRpm:      String? = null
    private var cacheUltimoBoost:     String? = null
    private var cacheUltimaTelemetria:String? = null
    private var cacheUltimoTermico:   String? = null
    private var cacheUltimoReloj:     String? = null
    private var cacheUltimoTitulo:    String? = null
    private var cacheUltimoPaquete:   String? = null
    private var cachePaletteKey:      Long = -1L
    private var cachePaletteResult:   PaletteResult? = null
    private var paletteSolicitadaKey: Long = -1L
    private var ultimoUpdateIconosEstado = 0L
    private var radioWaveDefaultHeight = 0
    private var songTextNormalSizePx = 0f
    private var artistTextNormalSizePx = 0f
    private var songTextNormalTypeface: Typeface? = null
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
            // ARGB_8888: 4 bytes por pixel → /1024 para KB
            return (w * h * 4).coerceAtLeast(1024) / 1024
        }
    }
    private var musicAppsCache: List<MusicAppEntry>? = null

    private var dashboardActual:   String? = null
    private var ultimoEstadoNoche: Boolean? = null
    private var ultimoEstadoLuces: Boolean? = null
    private var ultimoEstado:      MusicManager.MusicState? = null
    private var ultimoTimestamp    = 0L

    private var locationManager: LocationManager? = null
    private var menuMusicaPopup: PopupWindow? = null

    // FIX #8: lifecycleScope con mainImmediate.
    private var progressJob: Job? = null
    private var paletteJob: Job? = null
    private var velocidadEsKm = true
    private var velocimetroVisible = true

    // FIX v3.4.5: Gating de Telemetría.
    private var ultimoUpdateVisualTacho = 0L

    // ── Formatters ──────────────────
    private val fmtHora12  by lazy { SimpleDateFormat("hh:mm a", Locale.getDefault()) }
    private val fmtHora24  by lazy { SimpleDateFormat("HH:mm",   Locale.getDefault()) }
    private val fmtMes     by lazy { SimpleDateFormat("MMMM",    Locale.getDefault()) }
    private val fmtDiaSem  by lazy { SimpleDateFormat("EEE",     Locale.getDefault()) }
    private val fmtDiaNom  by lazy { SimpleDateFormat("EEEE",    Locale.getDefault()) }
    private val fmtDiaNum  by lazy { SimpleDateFormat("dd",      Locale.getDefault()) }

    /**
     * FIX LEAK: Listener estático con WeakReference (v4.5).
     * Evita que el LocationManager del sistema retenga la Activity.
     */
    private class SafeLocationListener(activity: HomeActivity) : LocationListener {
        private val ref = WeakReference(activity)

        override fun onLocationChanged(location: Location) {
            val act = ref.get() ?: return
            if (act.isDestroyed || act.isFinishing) return

            LauncherEventBus.updateGps(location)

            val valorInt = if (act.velocidadEsKm) (location.speed * 3.6f).toInt() else (location.speed * 2.237f).toInt()
            val valorStr = valorInt.toString()

            if (act.velocimetroVisible && valorStr != act.cacheUltimaVelocidad) {
                act.txtVelocidad?.text = valorStr
                act.cacheUltimaVelocidad = valorStr
            }
            act.mapManager?.actualizarPosicion(location)
        }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            // Requerido por API 28.
        }
        override fun onProviderEnabled(provider: String) {
            // No requiere acción visual en el dock
        }
        override fun onProviderDisabled(provider: String) {
            ref.get()?.txtVelocidad?.text = "--"
        }
    }

    private var locationListener: SafeLocationListener? = null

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
        locationListener = SafeLocationListener(this)

        _modoNocheForzado = profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)

        ui = when (tipo) {
            "card" -> Binding.Card(ActivityHomeCardBinding.inflate(layoutInflater).also { setContentView(it.root) })
            "performance" -> Binding.Performance(ActivityHomePerformanceBinding.inflate(layoutInflater).also { setContentView(it.root) })
            else -> Binding.Classic(ActivityHomeBinding.inflate(layoutInflater).also { setContentView(it.root) })
        }

        musicManager   = MusicManager(this)
        weatherManager = WeatherManager(this, this)
        carManager     = CarTelemetryManager(this)

        initViews()
        solicitarPermisoSiNecesario()
        window.ocultarBarrasSistema()
        configurarBotones()
        iniciarRelojCoroutine()
        aplicarModoNoche()
        weatherManager.pedirConPrefs()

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
        programarAutoLaunchPostArranque()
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

        if (mv == null) {
            android.util.Log.e("HomeActivity", "inicializarMapaPostLaunch: mapView es null — " +
                    "stub no inflado o id incorrecto. mapInflated=$mapInflated")
            return
        }

        mapManager = MapManager(this, mv) { d, c -> activarNavegacionUI(d, c) }.also {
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
        carManager.registrar()
    }

    override fun onStop() {
        carManager.desregistrar()
        mapManager?.detener()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        cancelarAutoReturnPendiente()
        if (profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO) != dashboardActual) { recreate(); return }
        velocidadEsKm = profilePrefs.getString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"
        velocimetroVisible = prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        txtVelocidad?.visibility = if (velocimetroVisible) View.VISIBLE else View.GONE
        txtKmh?.visibility = if (velocimetroVisible) View.VISIBLE else View.GONE
        _modoNocheForzado = profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        window.ocultarBarrasSistema()
        animatedBackground?.reanudarAnimador()
        musicManager.iniciar()
        weatherManager.refrescarPreferencias()
        iniciarGPS()
        mapManager?.reanudar()
        actualizarIconosEstado()
        aplicarTemaSeleccionado()
        aplicarWowModeEfectos()

        navInfoCard?.visibility = View.GONE
        navProgressBar?.visibility = View.GONE

        sincronizarLedsFisicos(null)
    }

    override fun onPause() {
        super.onPause()
        animatedBackground?.pausarAnimador()
        detenerGPS()
        radioWaveView?.detener()
        mapManager?.pausar()
    }

    override fun onDestroy() {
        super.onDestroy()
        progressJob?.cancel()
        paletteJob?.cancel()
        musicManager.liberar()
        weatherManager.liberar()
        detenerGPS()
        carManager.desregistrar()
        radioWaveView?.detener()
        mapManager?.liberar()
        menuMusicaPopup?.dismiss()
        // FIX: anular referencia para que coroutines pendientes no accedan
        // a un PopupWindow ya dismissed y para que el GC pueda recogerlo.
        menuMusicaPopup = null
        // FIX: limpiar el perfil activo de autoLaunchExecutedProfiles.
        // Al ser un companion object (estático), el Set sobrevive a la destrucción
        // de la Activity. Si HomeActivity se recrea (p.ej. cambio de dashboard),
        // el auto-launch no volvería a dispararse aunque fuera correcto hacerlo.
        // Se elimina solo el perfil actual para no afectar a otros perfiles activos.
        autoLaunchExecutedProfiles.remove(profilePrefs.activeProfile)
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
                musicProgress = null; btnSelectorMusica = null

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
            song.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL))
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
                launch { musicManager.state.collectLatest { onMusicStateChanged(it) } }
                launch { weatherManager.state.collectLatest { onWeatherChanged(it) } }
                launch { carManager.state.collectLatest { onCarTelemetryChanged(it) } }
                launch { musicManager.caratulaFlow.collectLatest { actualizarCaratula(it) } }
            }
        }
    }

    private fun onCarTelemetryChanged(state: CarTelemetryManager.CarState) {
        val telemetryStatus = if (state.timeout) {
            LauncherEventBus.TelemetryStatus.TIMEOUT
        } else {
            resolverEstadoTelemetria(state)
        }

        LauncherEventBus.updateTelemetry(telemetryStatus)
        actualizarEstadoTelemetriaPerformance(telemetryStatus)

        if (state.timeout) {
            weatherManager.actualizarTemperaturaCanbus(null)
        } else {
            actualizarTemperaturaVisual(state)
        }

        actualizarRpmVisual(state)
        actualizarLucesModoNoche(state)
        actualizarWidgetsPerformance(state)
        actualizarIconosEstadoSiProcede()
        gestionarHmiPorVelocidad(state.velocidad)
    }

    private fun actualizarRpmVisual(state: CarTelemetryManager.CarState) {
        val ahora = android.os.SystemClock.uptimeMillis()
        val rpmTexto = if (state.rpm > 0) state.rpm.toString() else "--"

        if (rpmTexto != cacheUltimasRpm) {
            classicUi?.txtRpm?.text = rpmTexto
            cardUi?.txtRpmCard?.text = rpmTexto
            cacheUltimasRpm = rpmTexto
        }

        if (ahora - ultimoUpdateVisualTacho >= GATING_TACHO_MS) {
            tachoViewCard?.setRpm(state.rpm)
            performanceUi?.tachoViewPerformance?.setRpm(state.rpm)
            ultimoUpdateVisualTacho = ahora
        }
    }

    private fun actualizarWidgetsPerformance(s: CarTelemetryManager.CarState) {
        if (ui !is Binding.Performance) return
        val b = (ui as Binding.Performance).b

        b.txtRpmPerf.text = if (s.rpm > 0) s.rpm.toString() else "--"
        b.txtVelocidadPerf.text = s.velocidad.toString()
        val boostTexto = formatearBoost(s.turboBoost)
        if (boostTexto != cacheUltimoBoost) {
            b.txtBoostPerf.text = boostTexto
            cacheUltimoBoost = boostTexto
        }

        gaugeTurbo?.setData(s.turboBoost.valueOrZero(), 0f, 2f, "TURBO", "BAR", "#4CAF50".toColorInt())
        gaugeCoolant?.setData(s.coolantTemp.valueOrZero(), 40f, 120f, "COOLANT", "°C", "#2196F3".toColorInt())
        gaugeLoad?.setData(s.engineLoad.valueOrZero(), 0f, 100f, "LOAD", "%", "#FF9800".toColorInt())

        gaugeIntake?.setData(0f, 0f, 60f, "INTAKE", "°C", "#9C27B0".toColorInt())
        gaugeVoltage?.setData(s.batteryVoltage.valueOrZero(), 10f, 15f, "VOLTAGE", "V", "#FFEB3B".toColorInt())
        gaugeOil?.setData(0f, 40f, 150f, "OIL", "°C", "#F44336".toColorInt())
    }

    private fun formatearBoost(boost: Float): String {
        if (boost.isUnknownTelemetry()) return "-- bar"
        return String.format(Locale.US, "%.1f bar", boost.coerceAtLeast(0f))
    }

    private fun Int.isKnownTelemetry(): Boolean =
        this != CarTelemetryManager.UNKNOWN_INT

    private fun Float.isUnknownTelemetry(): Boolean =
        isNaN()

    private fun Int.valueOrZero(): Float =
        if (isKnownTelemetry()) toFloat() else 0f

    private fun Float.valueOrZero(): Float =
        if (isUnknownTelemetry()) 0f else this

    private fun Int.toTelemetryBooleanOrNull(): Boolean? =
        when (this) {
            1 -> true
            0 -> false
            else -> null
        }

    private fun resolverEstadoTelemetria(state: CarTelemetryManager.CarState): LauncherEventBus.TelemetryStatus {
        val hasTorque = !state.obdTimedOut && (
                state.obdRpm.isKnownTelemetry() ||
                        state.obdSpeed.isKnownTelemetry() ||
                        !state.turboBoost.isUnknownTelemetry() ||
                        !state.engineLoad.isUnknownTelemetry() ||
                        state.coolantTemp.isKnownTelemetry() ||
                        !state.batteryVoltage.isUnknownTelemetry()
                )
        val hasCanbus = !state.canTimedOut && (
                state.canRpm.isKnownTelemetry() ||
                        state.canSpeed.isKnownTelemetry() ||
                        state.temperaturaExterior.isKnownTelemetry() ||
                        state.lucesEncendidas.isKnownTelemetry() ||
                        state.puertaAbierta.isKnownTelemetry()
                )
        return when {
            hasTorque && hasCanbus -> LauncherEventBus.TelemetryStatus.HYBRID
            hasTorque -> LauncherEventBus.TelemetryStatus.TORQUE
            hasCanbus -> LauncherEventBus.TelemetryStatus.CANBUS
            else -> LauncherEventBus.TelemetryStatus.UNKNOWN
        }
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
            if (status == LauncherEventBus.TelemetryStatus.TIMEOUT) "#FFFF7043".toColorInt() else "#88FFFFFF".toColorInt()
        )
        cacheUltimaTelemetria = texto
    }

    private fun actualizarEstadoTermicoPerformance(active: Boolean, tempC: Int?) {
        val baseText = tempC?.let { "CPU $it°C" } ?: "THERMAL OK"
        val texto = if (active) "THERMAL OVERHEAT" else baseText
        
        if (texto == cacheUltimoTermico) return
        performanceUi?.txtThermalStatusPerf?.text = texto
        performanceUi?.txtThermalStatusPerf?.setTextColor(
            if (active) "#FFFF7043".toColorInt() else "#66FFFFFF".toColorInt()
        )
        txtThermalWarningGlobal?.visibility = if (active) View.VISIBLE else View.GONE
        txtThermalWarningGlobal?.text = if (active) tempC?.let { "$it°C" } ?: "THERMAL" else "THERMAL"
        cacheUltimoTermico = texto
    }

    private fun gestionarHmiPorVelocidad(velocidad: Int) {
        val hmiPreferido = prefs.getBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, Prefs.Default.SPEED_ADAPTIVE_HMI)
        if (!hmiPreferido) { if (hmiReducidoPorVelocidad) restaurarHmiNormal(); return }
        val modoVelAlta = velocidad > 80
        if (modoVelAlta && !hmiReducidoPorVelocidad) aplicarHmiSeguridad()
        else if (!modoVelAlta && hmiReducidoPorVelocidad) restaurarHmiNormal()
    }

    private fun aplicarHmiSeguridad() {
        hmiReducidoPorVelocidad = true
        controlsLayout?.animate()?.alpha(0f)?.setDuration(500)?.withEndAction { if (hmiReducidoPorVelocidad) controlsLayout?.visibility = View.GONE }?.start()
        txtSongName?.animate()?.scaleX(1.15f)?.scaleY(1.15f)?.setDuration(500)?.start()
    }

    private fun restaurarHmiNormal() {
        hmiReducidoPorVelocidad = false
        actualizarVisibilidadControles(ultimoEstado ?: musicManager.state.value)
        controlsLayout?.animate()?.alpha(1f)?.setDuration(500)?.start()
        txtSongName?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(500)?.start()
    }

    private fun comprobarSaludTermica() {
        lifecycleScope.launch {
            val tempC = withContext(DispatcherProvider.io) {
                runCatching {
                    val thermalFile = File("/sys/class/thermal/thermal_zone0/temp")
                    if (!thermalFile.exists()) return@runCatching null
                    val tempRaw = thermalFile.readText().trim().toInt()
                    if (tempRaw > 1000) tempRaw / 1000 else tempRaw
                }.getOrNull()
            } ?: return@launch

            when {
                tempC > 75 && !throttleTermicoActivo -> activarModoAhorroTermico(tempC)
                tempC < 65 && throttleTermicoActivo -> desactivarModoAhorroTermico(tempC)
                else -> {
                    LauncherEventBus.updateThermal(throttleTermicoActivo, tempC)
                    actualizarEstadoTermicoPerformance(throttleTermicoActivo, tempC)
                }
            }
        }
    }

    private fun activarModoAhorroTermico(tempC: Int? = null) {
        throttleTermicoActivo = true
        LauncherEventBus.updateThermal(true, tempC)
        actualizarEstadoTermicoPerformance(true, tempC)
        animatedBackground?.pausarAnimador()
        radioWaveView?.detener()
        AlertUtils.show(this, "Ahorro térmico activo 🌡️")
    }

    private fun desactivarModoAhorroTermico(tempC: Int? = null) {
        throttleTermicoActivo = false
        LauncherEventBus.updateThermal(false, tempC)
        actualizarEstadoTermicoPerformance(false, tempC)
        animatedBackground?.reanudarAnimador()
        AlertUtils.show(this, "Temperatura OK")
    }

    private fun actualizarTemperaturaVisual(state: CarTelemetryManager.CarState) {
        val tempTexto = state.temperaturaExterior.takeIf { it.isKnownTelemetry() }?.let { temp ->
            weatherManager.actualizarTemperaturaCanbus(temp)
            "$temp°"
        }
        tempTexto?.let { txt -> classicUi?.txtMapTempCanbus?.text = txt; cardUi?.txtTiempoDock?.text = txt }
    }

    private fun actualizarLucesModoNoche(state: CarTelemetryManager.CarState) {
        val lucesActuales: Boolean? = state.lucesEncendidas.toTelemetryBooleanOrNull()
        if (lucesActuales != ultimoEstadoLuces) { ultimoEstadoLuces = lucesActuales; aplicarModoNocheAutomatico(lucesActuales) }
    }

    private fun actualizarVisibilidadControles(state: MusicManager.MusicState) {
        val esRadio = musicManager.esRadioActiva()
        val esRadioNativa = state.esRadioNativaSinCaratula
        val usaSkip = musicManager.radioUsaSkip()
        musicProgress?.visibility = if (esRadio) View.GONE else View.VISIBLE
        txtTimeCurrent?.visibility = if (esRadio) View.GONE else View.VISIBLE
        txtTimeTotal?.visibility = if (esRadio) View.GONE else View.VISIBLE
        btnPlayPause?.visibility = if (esRadio) View.GONE else View.VISIBLE
        controlsLayout?.visibility = if (!esRadio || usaSkip || esRadioNativa) View.VISIBLE else View.GONE
        configurarBotonesSiguienteAnterior(esRadio, usaSkip, esRadioNativa)
    }

    private fun configurarBotonesSiguienteAnterior(esRadio: Boolean, usaSkip: Boolean, esRadioNativa: Boolean) {
        if (!esRadio) { btnPrev?.visibility = View.VISIBLE; btnNext?.visibility = View.VISIBLE }
        else if (usaSkip || esRadioNativa) { btnPrev?.visibility = View.VISIBLE; btnNext?.visibility = View.VISIBLE }
        else { btnPrev?.visibility = View.GONE; btnNext?.visibility = View.GONE }
    }

    override fun onWeatherChanged(state: WeatherManager.WeatherState) {
        classicUi?.let {
            val tempStr = "${state.temperatura}°"
            it.txtMapTempValor.text = tempStr
            it.txtMapEmoji.text = state.emoji
        }
        cardUi?.let {
            txtTiempoDock?.text = state.textoCorto
        }

        val labelStr = "WEATHER ${state.emoji}"
        txtWeatherLabel?.text = labelStr
        aplicarFondoAtmosferico(state)
    }

    private fun aplicarFondoAtmosferico(state: WeatherManager.WeatherState) {
        val colorBase = when {
            state.temperatura < 15 -> "#E00A1A30".toColorInt()
            state.temperatura > 25 -> "#E02B1208".toColorInt()
            else -> "#CC121212".toColorInt()
        }
        cardWeather?.setCardBackgroundColor(colorBase)
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        ultimoEstado = state; ultimoTimestamp = SystemClock.elapsedRealtime()
        actualizarVisibilidadControles(state)
        actualizarModoRadioFmNativa(state)
        gestionarVisualizador(state)
        actualizarTextoMusica(state)
        actualizarIconoApp(state)
        actualizarProgreso(state)
        
        // WOW Factor: Animaciones Reactivas (Bounce + Glow)
        if (state.reproduciendo && !fmTunerModeActive) {
            albumCard?.animate()?.scaleX(0.95f)?.scaleY(0.95f)?.setDuration(100)?.withEndAction {
                albumCard?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(150)?.start()
            }?.start()
            
            if (albumGlowView?.tag == null) {
                albumGlowView?.visibility = View.VISIBLE
                val pulse = android.animation.ObjectAnimator.ofFloat(albumGlowView, "alpha", 0.1f, 0.4f)
                pulse.duration = 1000
                pulse.repeatMode = android.animation.ObjectAnimator.REVERSE
                pulse.repeatCount = android.animation.ObjectAnimator.INFINITE
                pulse.start()
                albumGlowView?.tag = pulse
            }
        } else {
            (albumGlowView?.tag as? android.animation.ObjectAnimator)?.cancel()
            albumGlowView?.tag = null
            albumGlowView?.alpha = 0f
            albumGlowView?.visibility = View.GONE
        }
    }

    private fun gestionarVisualizador(state: MusicManager.MusicState) {
        val wv = radioWaveView ?: return
        val esRadio = musicManager.esRadioActiva(); val modo = profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE)
        if (!esRadio || !state.reproduciendo || modo == "off") { wv.detener(); wv.visibility = View.GONE; return }
        wv.visibility = View.VISIBLE
        if (modo == "reactive") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) wv.iniciarConVisualizer(musicManager.getAudioSessionId())
            else { wv.iniciar(); if (!prefs.getBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, false)) { prefs.edit { putBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, true) }; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO) } }
        } else wv.iniciar()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_RECORD_AUDIO) return
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (granted) {
            gestionarVisualizador(musicManager.state.value)
        }
    }

    private fun actualizarTextoMusica(state: MusicManager.MusicState) {
        val titulo = if (state.esRadioNativaSinCaratula) {
            state.frecuenciaRadio.ifBlank { state.titulo }.ifBlank { "FM" }
        } else {
            state.titulo.ifEmpty { getString(R.string.sin_reproduccion) }
        }
        if (titulo != cacheUltimoTitulo) {
            txtSongName?.text = titulo
            txtArtistAndAlbum?.text = state.artista.ifEmpty { state.album }
            cacheUltimoTitulo = titulo
        }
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
                btnMusic.setImageResource(R.drawable.ic_music_note)
                aplicarTemaSeleccionado()
            }
        }
    }

    private fun actualizarCaratula(bitmap: Bitmap?) {
        if (bitmap != null) {
            imgAlbum?.setImageBitmap(bitmap)
            if (ultimoEstado?.esCaratulaParaPalette == true) {
                aplicarFondoDinamico(bitmap)
            } else {
                paletteJob?.cancel()
                aplicarTemaSeleccionado()
            }
        } else if (!musicManager.esRadioActiva()) {
            paletteJob?.cancel()
            imgAlbum?.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
        }
        if (ui is Binding.Card) (btnPlayPause as? ImageView)?.imageTintList = android.content.res.ColorStateList.valueOf(Color.BLACK)
    }

    private fun actualizarProgreso(state: MusicManager.MusicState) { if (state.reproduciendo) iniciarProgresoCoroutine(state) }
    private fun iniciarProgresoCoroutine(initialState: MusicManager.MusicState) {
        progressJob?.cancel()
        progressJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            var s = initialState
            while (isActive && musicManager.estaReproduciendo()) {
                if (s.duracion > 0) {
                    musicProgress?.max = s.duracion.toInt()
                    val actual = (s.posicion + (SystemClock.elapsedRealtime() - ultimoTimestamp)).coerceAtMost(s.duracion).coerceAtLeast(0)
                    musicProgress?.progress = actual.toInt(); txtTimeCurrent?.text = formatearTiempo(actual); txtTimeTotal?.text = formatearTiempo(s.duracion)
                }
                delay(1000L); s = ultimoEstado ?: break
            }
        }
    }

    private fun aplicarFondoDinamico(bitmap: Bitmap) {
        if (profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) != "Dark") {
            paletteJob?.cancel()
            aplicarTemaSeleccionado()
            return
        }

        val key = paletteKey(bitmap)
        cachePaletteResult?.takeIf { cachePaletteKey == key }?.let {
            aplicarPaletteResult(it)
            return
        }

        paletteSolicitadaKey = key
        paletteJob?.cancel()
        paletteJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            val result = withContext(DispatcherProvider.default) {
                runCatching {
                    val muestra = bitmap.scale(64, 64, false)
                    try {
                        val p = androidx.palette.graphics.Palette.from(muestra).generate()
                        val v = p.getVibrantColor("#1A1A2E".toColorInt())
                        PaletteResult(
                            vibrant = v,
                            dimmed = ThemeManager.dimColor(v, 0.4f),
                            led = p.vibrantSwatch?.rgb ?: p.dominantSwatch?.rgb
                        )
                    } finally {
                        if (muestra !== bitmap) {
                            muestra.recycle()
                        }
                    }
                }.getOrNull()
            } ?: return@launch

            if (isFinishing || isDestroyed || paletteSolicitadaKey != key || ultimoEstado?.esCaratulaParaPalette != true) {
                return@launch
            }

            cachePaletteKey = key
            cachePaletteResult = result
            aplicarPaletteResult(result)
        }
    }

    private fun paletteKey(bitmap: Bitmap): Long =
        (System.identityHashCode(bitmap).toLong() shl 32) xor bitmap.generationId.toLong()

    private fun aplicarPaletteResult(result: PaletteResult) {
        if (isFinishing || isDestroyed) return
        animatedBackground?.setColores(result.vibrant, result.dimmed)
        backgroundGradient?.setColorFilter(result.dimmed, android.graphics.PorterDuff.Mode.MULTIPLY)
        radioWaveView?.setColor(result.vibrant)
        cardUi?.musicProgress?.progressTintList = android.content.res.ColorStateList.valueOf(result.vibrant)
        sincronizarLedsFisicos(result.led)
    }

    private fun aplicarTemaSeleccionado() { aplicarTemaSeleccionadoManual(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)) }
    private fun aplicarTemaSeleccionadoManual(tema: String) {
        val accent = buildList {
            add(btnHome)
            classicUi?.let { b -> add(b.txtVelocidad); add(b.txtClockMap); add(b.txtMapEmoji) }

            navProgressBar?.let { add(it) }
            txtVelocidad?.let { add(it) }
            txtTiempoDock?.let { add(it) }
            txtKmh?.let { add(it) }
        }
        ThemeManager.applyTheme(tema, animatedBackground, backgroundGradient, accent)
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
        if (!prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)) {
            txtVelocidad?.text = "--"
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = locationManager ?: (applicationContext.getSystemService(LOCATION_SERVICE) as LocationManager).also { locationManager = it }
        val prov = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return
        }
        val listener = locationListener ?: return
        try {
            val intervalo = prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
                .coerceIn(2_000L, 10_000L)
            val distancia = prefs.getSafeFloat(Prefs.Key.GPS_DISTANCIA_M, Prefs.Default.GPS_DISTANCIA)
                .coerceIn(0f, 50f)
            lm.requestLocationUpdates(prov, intervalo, distancia, listener as LocationListener)
            lm.getLastKnownLocation(prov)?.takeIf { esLastKnownLocationValida(it) }?.let { loc ->
                listener.onLocationChanged(loc)
            }
        } catch (_: Exception) {
            // Ignorado.
        }
    }

    private fun esLastKnownLocationValida(location: Location): Boolean {
        val ageMs = System.currentTimeMillis() - location.time
        val precisionOk = !location.hasAccuracy() || location.accuracy <= LAST_KNOWN_LOCATION_ACCURACY_MAX_M
        return ageMs in 0..LAST_KNOWN_LOCATION_MAX_AGE_MS && precisionOk
    }

    private fun detenerGPS() {
        try {
            locationListener?.let { locationManager?.removeUpdates(it as LocationListener) }
        } catch (_: Exception) {
            // Ignorado.
        }
    }

    @SuppressLint("MissingPermission")
    private fun actualizarIconosEstado() {
        lifecycleScope.launch(DispatcherProvider.io) {
            val gpsColor = resolverColorGps()
            val conn = hayBluetoothConectado()
            val bluetoothColor = if (conn) "#2196F3".toColorInt() else "#555555".toColorInt()
            withContext(DispatcherProvider.main) {
                if (!isDestroyed) {
                    iconGps?.imageTintList = android.content.res.ColorStateList.valueOf(gpsColor)
                    iconBluetooth?.imageTintList = android.content.res.ColorStateList.valueOf(bluetoothColor)
                }
            }
        }
    }

    private fun actualizarIconosEstadoSiProcede() {
        val ahora = SystemClock.elapsedRealtime()
        if (ahora - ultimoUpdateIconosEstado < STATUS_ICONS_REFRESH_MS) return
        ultimoUpdateIconosEstado = ahora
        actualizarIconosEstado()
    }

    private fun resolverColorGps(): Int {
        val gpsEnabledByUser = prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        val providerEnabled = runCatching {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                    (getSystemService(LOCATION_SERVICE) as LocationManager).isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)

        if (!gpsEnabledByUser || !providerEnabled) return "#555555".toColorInt()

        val lastFixAtMs = LauncherEventBus.health.value.lastGpsFixAtMs
        val hasRecentFix = lastFixAtMs > 0L &&
                SystemClock.elapsedRealtime() - lastFixAtMs <= GPS_FIX_RECENT_MS

        return if (hasRecentFix) "#4CAF50".toColorInt() else "#FFC107".toColorInt()
    }

    @SuppressLint("MissingPermission")
    private fun hayBluetoothConectado(): Boolean =
        runCatching {
            val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            adapter?.isEnabled == true &&
                    (adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothAdapter.STATE_CONNECTED ||
                            adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothAdapter.STATE_CONNECTED)
        }.getOrDefault(false)

    private fun actualizarRelojYCalendario() {
        val d = Date()
        val f = if (profilePrefs.getString(Prefs.Key.FORMATO_HORA, Prefs.Default.FORMATO_HORA) == "12") fmtHora12 else fmtHora24
        val horaStr = f.format(d)

        if (horaStr != cacheUltimoReloj) {
            txtClock?.text = horaStr
            cacheUltimoReloj = horaStr
            classicUi?.let { it.txtMapDiaSemana.text = fmtDiaSem.format(d).uppercase(); it.txtMapDia.text = fmtDiaNum.format(d) }
            cardUi?.let { it.txtCalMonth.text = fmtMes.format(d).uppercase(); it.txtCalDayName.text = fmtDiaNom.format(d); it.txtCalDayNum.text = fmtDiaNum.format(d) }
        }
    }

    private fun formatearTiempo(ms: Long): String { val t = ms / 1000; return "%d:%02d".format(t / 60, t % 60) }

    fun activarNavegacionUI(d: String, c: String) {
        navInfoCard?.visibility = View.VISIBLE
        navProgressBar?.visibility = View.VISIBLE
        txtNavDist?.text = d
        txtNavStreet?.text = c
    }
    private fun solicitarPermisoSiNecesario() { if (!musicManager.tienePermisoNotificaciones()) runCatching { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) } }

    private fun View.setBounceClickListener(action: (View) -> Unit) {
        setOnClickListener { v ->
            // WOW Factor: Bounce animation on click
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
            action(v)
        }
    }

    private fun configurarBotones() {
        btnHome.setBounceClickListener { mapManager?.limpiarBusqueda(); navInfoCard?.visibility = View.GONE; navProgressBar?.visibility = View.GONE }
        btnPhone.setBounceClickListener { val p = prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE); packageManager.getLaunchIntentForPackage(p)?.let { startActivity(it) } ?: AlertUtils.show(this, "Error Phone") }
        btnApps.setBounceClickListener { startActivity(Intent(this, AppsActivity::class.java)) }
        btnMusic.setBounceClickListener { abrirMusicaActivaOSelector(it) }
        btnNav.setBounceClickListener {
            val p = profilePrefs.getString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
            packageManager.getLaunchIntentForPackage(p)?.let { startActivity(it) } ?: AlertUtils.show(this, "Error Nav")
        }
        btnWeb.setBounceClickListener {
            val p = prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH)
            val intent = packageManager.getLaunchIntentForPackage(p)
            if (intent != null) {
                startActivity(intent)
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, "https://www.google.com".toUri()))
            }
        }
        btnSettings.setBounceClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        btnSelectorMusica?.setOnClickListener { mostrarSelectorMusica(it) }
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
            b.weatherWidget.setOnClickListener { weatherManager.pedirConPrefs(true) }
        }
    }

    private fun programarAutoLaunchPostArranque() {
        val perfilActivo = profilePrefs.activeProfile
        if (perfilActivo in autoLaunchExecutedProfiles) return
        if (!profilePrefs.getBoolean(Prefs.Key.AUTO_LAUNCH_APPS, Prefs.Default.AUTO_LAUNCH_APPS)) return

        lifecycleScope.launch {
            delay(AUTO_LAUNCH_INITIAL_DELAY_MS)
            if (isDestroyed || isFinishing) return@launch

            val app1Package = resolverPaqueteLanzable(
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, Prefs.Default.AUTO_LAUNCH_APP_1)
            )
            val app2Package = resolverPaqueteLanzable(
                profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_APP_2, Prefs.Default.AUTO_LAUNCH_APP_2)
            )?.takeUnless { it == app1Package }

            if (app1Package.isNullOrBlank() && app2Package.isNullOrBlank()) return@launch

            autoLaunchExecutedProfiles.add(perfilActivo)

            val returnMode = profilePrefs.getString(Prefs.Key.AUTO_LAUNCH_RETURN, "30s")
            ejecutarAutoLaunchDesdeContexto(applicationContext, app1Package, app2Package, returnMode)
        }
    }

    private fun resolverPaqueteLanzable(packageName: String?): String? =
        packageName?.takeIf { it.isNotBlank() && packageManager.getLaunchIntentForPackage(it) != null }

    private fun abrirMusicaActivaOSelector(anchor: View) {
        val paquete = musicManager.getPaqueteActivo()
        val intent = paquete?.let { packageManager.getLaunchIntentForPackage(it) }
        if (intent != null) {
            startActivity(intent)
        } else {
            mostrarSelectorMusica(anchor)
        }
    }

    private fun mostrarSelectorMusica(anchor: View) {
        menuMusicaPopup?.dismiss()
        val parent = window.decorView.findViewById<ViewGroup>(android.R.id.content)
        val v = layoutInflater.inflate(R.layout.popup_musica, parent, false)
        val c = v.findViewById<LinearLayout>(R.id.menuContenedor)
        menuMusicaPopup = PopupWindow(v, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); elevation = 20f; showAsDropDown(anchor, -200, 15) }
        lifecycleScope.launch {
            val apps = withContext(DispatcherProvider.io) { obtenerAppsDeMusica() }
            if (isFinishing || isDestroyed || menuMusicaPopup?.isShowing != true) return@launch
            apps.forEach { app ->
                agregarEntradaMenuMusica(c, app)
            }
        }
    }

    private fun agregarEntradaMenuMusica(container: LinearLayout, app: MusicAppEntry) {
        val row = layoutInflater.inflate(R.layout.item_menu_musica, container, false)
        app.icon?.let { row.findViewById<ImageView>(R.id.imgMenuApp).setImageDrawable(it) }
        row.findViewById<TextView>(R.id.txtMenuApp).text = app.label
        row.setOnClickListener {
            musicManager.seleccionarApp(app.packageName)
            menuMusicaPopup?.dismiss()
        }
        container.addView(row)
    }

    private fun obtenerAppsDeMusica(): List<MusicAppEntry> {
        val activo = musicManager.getPaqueteActivo()
        musicAppsCache?.takeIf { activo == null || it.any { app -> app.packageName == activo } }?.let { return it }

        val paquetes = mutableSetOf<String>()
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), 0)
            .forEach { paquetes.add(it.activityInfo.packageName) }
        packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
            .forEach { paquetes.add(it.activityInfo.packageName) }
        activo?.let { paquetes.add(it) }

        MUSIC_APP_FALLBACKS.forEach { pkg ->
            runCatching { packageManager.getPackageInfo(pkg, 0); paquetes.add(pkg) }
        }

        return paquetes.asSequence()
            .filter { it != packageName }
            .mapNotNull { pkg ->
                runCatching {
                    val info = packageManager.getApplicationInfo(pkg, 0)
                    MusicAppEntry(
                        label = packageManager.getApplicationLabel(info).toString(),
                        packageName = pkg,
                        icon = packageManager.getApplicationIcon(info)
                    )
                }.getOrNull()
            }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
            .toList()
            .also { musicAppsCache = it }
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
        private const val REQ_RECORD_AUDIO = 1001
        private const val GATING_TACHO_MS = 25L
        private const val AUTO_LAUNCH_INITIAL_DELAY_MS = 4_500L
        private const val AUTO_LAUNCH_BETWEEN_APPS_DELAY_MS = 1_000L
        private const val AUTO_RETURN_30S_MS = 30_000L
        private const val AUTO_RETURN_1M_MS = 60_000L
        private const val GPS_FIX_RECENT_MS = 15_000L
        private const val STATUS_ICONS_REFRESH_MS = 3_000L
        private const val FM_TEXT_SIZE_CLASSIC_SP = 52f
        private const val FM_TEXT_SIZE_CARD_SP = 44f
        private const val FM_WAVE_HEIGHT_DP = 104f
        private const val LAST_KNOWN_LOCATION_MAX_AGE_MS = 15 * 60 * 1000L
        private const val LAST_KNOWN_LOCATION_ACCURACY_MAX_M = 80f
        private val autoLaunchExecutedProfiles = mutableSetOf<String>()
        private val autoReturnHandler = Handler(Looper.getMainLooper())
        private var autoReturnRunnable: Runnable? = null
        private val MUSIC_APP_FALLBACKS = listOf(
            "com.spotify.music", "deezer.android.app", "fm.rockfm.radio", "com.google.android.music",
            "com.android.car.radio", "com.ivoox.app.android", "es.cope.android", "com.onda.android",
            "es.cadenaser.android", "com.mytuner.radio", "com.radio.fmradio", "com.jancar.radio",
            "com.xyauto.radio", "com.android.fmradio"
        )

        private fun ejecutarAutoLaunchDesdeContexto(
            context: Context,
            firstPackage: String?,
            secondPackage: String?,
            returnMode: String
        ) {
            val appContext = context.applicationContext
            val firstLaunched = lanzarPaqueteDesdeContexto(appContext, firstPackage)

            autoReturnHandler.postDelayed({
                val secondLaunched = lanzarPaqueteDesdeContexto(appContext, secondPackage)
                if (firstLaunched || secondLaunched) {
                    programarAutoReturnDesdeAutoLaunch(appContext, returnMode)
                }
            }, AUTO_LAUNCH_BETWEEN_APPS_DELAY_MS)
        }

        private fun lanzarPaqueteDesdeContexto(context: Context, packageName: String?): Boolean {
            val limpio = packageName?.takeIf { it.isNotBlank() } ?: return false
            val intent = context.packageManager.getLaunchIntentForPackage(limpio)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return false

            return runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }

        private fun programarAutoReturnDesdeAutoLaunch(context: Context, mode: String) {
            val delayMs = when (mode) {
                "30s" -> AUTO_RETURN_30S_MS
                "1m" -> AUTO_RETURN_1M_MS
                else -> return
            }

            autoReturnRunnable?.let { autoReturnHandler.removeCallbacks(it) }

            val appContext = context.applicationContext
            val runnable = Runnable {
                autoReturnRunnable = null
                val intent = Intent(appContext, HomeActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { appContext.startActivity(intent) }
            }
            autoReturnRunnable = runnable
            autoReturnHandler.postDelayed(runnable, delayMs)
        }

        private fun cancelarAutoReturnPendiente() {
            autoReturnRunnable?.let { runnable ->
                autoReturnHandler.removeCallbacks(runnable)
                autoReturnRunnable = null
            }
        }
    }
}

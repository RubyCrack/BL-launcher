package com.ruben.launcherruby.activities

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.maps.CameraUpdateFactory
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.utils.*
import com.ruben.launcherruby.views.AngularTachoView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean

class HomeActivity : AppCompatActivity(), WeatherManager.WeatherListener {

    // ── Layouts ───────────────────────────────────────────────────────────
    private sealed class Binding {
        class Classic(val b: ActivityHomeBinding) : Binding()
        class Card(val b: ActivityHomeCardBinding) : Binding()
    }
    private lateinit var ui: Binding
    private val classicUi get() = (ui as? Binding.Classic)?.b
    private val cardUi    get() = (ui as? Binding.Card)?.b

    // ── Vistas resueltas UNA SOLA VEZ en initViews() ─────────────────────
    private lateinit var txtClock:          TextView
    private lateinit var txtVelocidad:      TextView
    private lateinit var txtTiempoDock:     TextView
    private lateinit var txtSongName:       TextView
    private lateinit var txtArtistAndAlbum: TextView
    private lateinit var imgAppActual:      ImageView
    private lateinit var btnPlayPause:      View
    private lateinit var imgAlbum:          ImageView
    private lateinit var musicWidget:       View
    private lateinit var musicProgress:     ProgressBar
    private lateinit var btnSelectorMusica: View
    private lateinit var iconGps:           ImageView
    private lateinit var iconBluetooth:     ImageView
    private lateinit var mapOverlayNoche:   View
    private lateinit var btnHome:           View
    private lateinit var btnPhone:          View
    private lateinit var btnApps:           View
    private lateinit var btnMusic:          ImageView
    private lateinit var btnNav:            View
    private lateinit var btnWeb:            View
    private lateinit var btnSettings:       View

    // Opcionales (solo en uno de los layouts)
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

    // Cards para efecto breathing
    private var cardRpm:     com.google.android.material.card.MaterialCardView? = null
    private var cardWeather: com.google.android.material.card.MaterialCardView? = null
    private var cardMusic:   com.google.android.material.card.MaterialCardView? = null
    private var breathingAnimator: android.animation.ValueAnimator? = null

    // Slots modulares — solo Card dashboard
    private var slotCardA: android.widget.FrameLayout? = null
    private var slotCardB: android.widget.FrameLayout? = null
    // Referencias a las views dentro de cada slot (null si el slot está vacío)
    private var slotAClimaTemp:   TextView? = null
    private var slotAClimaEmoji:  TextView? = null
    private var slotAClimaDesc:   TextView? = null
    private var slotAClimaCiudad: TextView? = null
    private var slotBClimaTemp:   TextView? = null
    private var slotBClimaEmoji:  TextView? = null
    private var slotBClimaDesc:   TextView? = null
    private var slotBClimaCiudad: TextView? = null
    private var slotAShuffleBtnShuffle: android.widget.ImageButton? = null
    private var slotAShuffleBtnRepeat:  android.widget.ImageButton? = null
    private var slotBShuffleBtnShuffle: android.widget.ImageButton? = null
    private var slotBShuffleBtnRepeat:  android.widget.ImageButton? = null

    // ── Managers ──────────────────────────────────────────────────────────
    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
    }
    private lateinit var musicManager:   MusicManager
    private lateinit var weatherManager: WeatherManager
    private lateinit var carManager:     CarTelemetryManager
    private var mapManager: MapManager? = null

    // ── Estado interno ────────────────────────────────────────────────────
    private var dashboardActual:   String? = null
    private var ultimoEstadoNoche: Boolean? = null
    private var ultimoEstadoLuces: Boolean? = null
    private var ultimoEstado:      MusicManager.MusicState? = null
    private var ultimoTimestamp    = 0L

    // FIX: AtomicBoolean para acceso seguro desde el callback de Palette (hilo arbitrario)
    private val paletteActiva = AtomicBoolean(false)
    private var locationManager: LocationManager? = null
    private var menuMusicaPopup: PopupWindow? = null

    // FIX: Scope dedicado en Main.immediate para emisiones de UI.
    private val uiScope = CoroutineScope(SupervisorJob() + DispatcherProvider.mainImmediate)

    private var progressJob: Job? = null

    // FIX #7 — Unidad de velocidad cacheada en onResume().
    // getSafeString() adquiere un lock sobre SharedPreferences; llamarlo en cada
    // tick del LocationListener (cada 2s) es innecesario: la unidad no cambia
    // durante la conducción. Se actualiza en onResume() antes de que el GPS arranque.
    private var velocidadEsKm = true

    // ── Formatters (lazy para no crearlos si no se usan) ──────────────────
    private val fmtHora12  by lazy { SimpleDateFormat("hh:mm a", Locale.getDefault()) }
    private val fmtHora24  by lazy { SimpleDateFormat("HH:mm",   Locale.getDefault()) }
    private val fmtMes     by lazy { SimpleDateFormat("MMMM",    Locale.getDefault()) }
    private val fmtDiaSem  by lazy { SimpleDateFormat("EEE",     Locale.getDefault()) }
    private val fmtDiaNom  by lazy { SimpleDateFormat("EEEE",    Locale.getDefault()) }
    private val fmtDiaNum  by lazy { SimpleDateFormat("dd",      Locale.getDefault()) }

    // ── LocationListener ──────────────────────────────────────────────────
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // FIX #7: leer velocidadEsKm del campo cacheado, no de prefs en cada tick.
            val valor = if (velocidadEsKm) (location.speed * 3.6f).toInt()
            else               (location.speed * 2.237f).toInt()
            txtVelocidad.text = valor.toString()
            mapManager?.actualizarPosicion(location)
        }
        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(p0: String?, p1: Int, p2: Bundle?) {
            // Deprecated in API 29, required for implementation on API 28
        }
        override fun onProviderEnabled(provider: String) {
            // No action needed
        }
        override fun onProviderDisabled(provider: String) {
            txtVelocidad.text = "--"
        }
    }

    // ── Modo noche ────────────────────────────────────────────────────────
    private var modoNocheForzado: String
        get()      = prefs.getSafeString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE)
        set(value) = prefs.edit().putString(Prefs.Key.MODO_NOCHE, value).apply()

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val tipo = prefs.getSafeString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        dashboardActual = tipo

        ui = if (tipo == "card") {
            Binding.Card(ActivityHomeCardBinding.inflate(layoutInflater)
                .also { setContentView(it.root) })
        } else {
            Binding.Classic(ActivityHomeBinding.inflate(layoutInflater)
                .also { setContentView(it.root) })
        }

        musicManager   = MusicManager(this)
        weatherManager = WeatherManager(this, this)
        carManager     = CarTelemetryManager(this)

        initViews()

        solicitarPermisoSiNecesario()
        window.ocultarBarrasSistema()
        configurarBotones()
        iniciarRelojCoroutine()
        iniciarBreathingAnimation()
        aplicarModoNoche()
        weatherManager.pedirConPrefs()

        val mv = classicUi?.mapView ?: cardUi!!.mapView
        mapManager = MapManager(this, mv) { dist, calle ->
            activarNavegacionUI(dist, calle)
        }.also { 
            it.inicializar(savedInstanceState)
            // Sincronizar preferencia de usuario al arrancar
            val modoMapa = prefs.getSafeString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE)
            it.setPreferenciaEstilo(modoMapa)
        }

        observarFlujosDeDatos()
    }

    override fun onStart()  { super.onStart();  carManager.registrar() }
    override fun onStop()   { super.onStop();   carManager.desregistrar() }

    override fun onResume() {
        super.onResume()

        if (prefs.getSafeString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO) != dashboardActual) {
            recreate(); return
        }

        // FIX #7: cachear la unidad de velocidad ANTES de que el GPS empiece a emitir.
        velocidadEsKm = prefs.getSafeString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"

        // FIX #3: reanudar el animador de fondo al volver al primer plano.
        animatedBackground?.reanudarAnimador()

        musicManager.iniciar()
        iniciarGPS()
        mapManager?.reanudar()
        actualizarIconosEstado()
        aplicarTemaSeleccionado()

        cardUi?.let { b ->
            b.navInfoCard.visibility    = View.GONE
            b.navProgressBar.visibility = View.GONE
        }

        sincronizarLedsFisicos(null)
    }

    override fun onPause() {
        super.onPause()

        // FIX #3: pausar el animador de fondo — no quemar CPU/GPU mientras la
        // Activity no es visible. AnimatedGradientView.pausarAnimador() suprime
        // los invalidate() del ValueAnimator interno.
        animatedBackground?.pausarAnimador()

        detenerGPS()
        radioWaveView?.detener()
        mapManager?.pausar()
        capturarThumbnailDashboard()
    }

    override fun onDestroy() {
        super.onDestroy()

        // FIX #2: cancelar el breathingAnimator antes de que el uiScope se cancele,
        // para que no siga emitiendo callbacks contra vistas ya destruidas.
        breathingAnimator?.cancel()
        breathingAnimator = null

        uiScope.cancel()
        progressJob?.cancel()
        progressJob = null

        musicManager.liberar()
        weatherManager.liberar()

        detenerGPS()
        carManager.desregistrar()

        radioWaveView?.detener()
        mapManager?.liberar()

        menuMusicaPopup?.dismiss()
        menuMusicaPopup = null
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == REQ_RECORD_AUDIO &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            val modo = prefs.getSafeString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE)
            if (modo == "reactive") {
                ultimoEstado?.let { gestionarVisualizador(it) }
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Inicialización de vistas (una sola vez)
    // ─────────────────────────────────────────────────────────────────────

    private fun initViews() {
        when (val u = ui) {
            is Binding.Classic -> {
                val b = u.b
                txtClock           = b.txtClockMap
                txtVelocidad       = b.txtVelocidad
                txtTiempoDock      = b.txtMapTempValor
                txtSongName        = b.txtSongName
                txtArtistAndAlbum  = b.txtArtistAndAlbum
                imgAppActual       = b.imgAppActual
                btnPlayPause       = b.btnPlayPause
                imgAlbum           = b.imgAlbum
                musicWidget        = b.musicWidget
                musicProgress      = b.musicProgress
                btnSelectorMusica  = b.btnSelectorMusica
                iconGps            = b.iconGps
                iconBluetooth      = b.iconBluetooth
                mapOverlayNoche    = b.mapOverlayNoche
                btnHome            = b.btnHome
                btnPhone           = b.btnPhone
                btnApps            = b.btnApps
                btnMusic           = b.btnMusic
                btnNav             = b.btnNav
                btnWeb             = b.btnWeb
                btnSettings        = b.btnSettings
                animatedBackground = b.animatedBackground
                backgroundGradient = b.backgroundGradient
                radioWaveView      = b.radioWaveView
                btnModoNoche       = b.btnModoNoche
            }
            is Binding.Card -> {
                val b = u.b
                cardRpm     = b.rpmWidget
                cardWeather = b.weatherWidget
                cardMusic   = b.musicWidget

                txtClock           = b.txtClock
                txtVelocidad       = b.txtVelocidad
                txtTiempoDock      = b.txtTiempoDock
                txtSongName        = b.txtSongName
                txtArtistAndAlbum  = b.txtArtistAndAlbum
                imgAppActual       = b.imgAppActual
                btnPlayPause       = b.btnPlayPause
                imgAlbum           = b.imgAlbum
                musicWidget        = b.musicWidget
                musicProgress      = b.musicProgress
                btnSelectorMusica  = b.btnSelectorMusica
                iconGps            = b.iconGps
                iconBluetooth      = b.iconBluetooth
                mapOverlayNoche    = b.mapOverlayNoche
                btnHome            = b.btnHome
                btnPhone           = b.btnPhone
                btnApps            = b.btnApps
                btnMusic           = b.btnMusic
                btnNav             = b.btnNav
                btnWeb             = b.btnWeb
                btnSettings        = b.btnSettings
                animatedBackground = b.animatedBackground
                backgroundGradient = b.backgroundGradient
                radioWaveView      = b.radioWaveView
                controlsLayout     = b.controlsLayout
                txtTimeCurrent     = b.txtTimeCurrent
                txtTimeTotal       = b.txtTimeTotal
                tachoViewCard      = b.tachoViewCard
                btnNext            = b.btnNext
                btnPrev            = b.btnPrev
                slotCardA          = b.slotCardA
                slotCardB          = b.slotCardB
            }
        }
        if (ui is Binding.Card) inflarSlots()
    }

    // ─────────────────────────────────────────────────────────────────────
    // Reloj
    // ─────────────────────────────────────────────────────────────────────

    private fun iniciarRelojCoroutine() {
        lifecycleScope.launch {
            while (isActive) {
                actualizarRelojYCalendario()
                comprobarModoNocheAutomatico()
                delay(30_000L)
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Flujos de datos
    // ─────────────────────────────────────────────────────────────────────

    private fun observarFlujosDeDatos() {
        // FIX v3.4.2: Usar uiScope (Main.immediate) para observar flujos.
        // Esto evita que la actualización de UI se quede encolada tras animaciones pesadas.
        uiScope.launch { musicManager.state.collectLatest  { onMusicStateChanged(it) } }
        uiScope.launch { weatherManager.state.collectLatest { onWeatherChanged(it) } }
        uiScope.launch { carManager.state.collectLatest    { onCarTelemetryChanged(it) } }
        uiScope.launch { musicManager.caratulaFlow.collectLatest { actualizarCaratula(it) } }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Slots modulares — Card dashboard
    // ─────────────────────────────────────────────────────────────────────

    private fun inflarSlots() {
        val slotAVal = prefs.getSafeString(Prefs.Key.SLOT_CARD_A, Prefs.Default.SLOT_CARD_A)
        val slotBVal = prefs.getSafeString(Prefs.Key.SLOT_CARD_B, Prefs.Default.SLOT_CARD_B)

        inflarSlotEn(slotCardA, slotAVal, esSlotA = true)
        inflarSlotEn(slotCardB, slotBVal, esSlotA = false)
    }

    private fun inflarSlotEn(contenedor: android.widget.FrameLayout?, valor: String, esSlotA: Boolean) {
        contenedor ?: return
        contenedor.removeAllViews()

        limpiarReferenciasSlot(esSlotA)

        when (valor) {
            "clima"          -> inflarSlotClima(contenedor, esSlotA)
            "shuffle_repeat" -> inflarSlotShuffle(contenedor, esSlotA)
        }

        sincronizarVisibilidadSlotRadio(contenedor, valor)
    }

    private fun limpiarReferenciasSlot(esSlotA: Boolean) {
        if (esSlotA) {
            slotAClimaTemp = null; slotAClimaEmoji = null
            slotAClimaDesc = null; slotAClimaCiudad = null
            slotAShuffleBtnShuffle = null; slotAShuffleBtnRepeat = null
        } else {
            slotBClimaTemp = null; slotBClimaEmoji = null
            slotBClimaDesc = null; slotBClimaCiudad = null
            slotBShuffleBtnShuffle = null; slotBShuffleBtnRepeat = null
        }
    }

    private fun inflarSlotClima(contenedor: android.widget.FrameLayout, esSlotA: Boolean) {
        val v = layoutInflater.inflate(R.layout.slot_clima_expandido, contenedor, false)
        if (esSlotA) {
            slotAClimaEmoji  = v.findViewById(R.id.slotEmoji)
            slotAClimaTemp   = v.findViewById(R.id.slotTempGrande)
            slotAClimaDesc   = v.findViewById(R.id.slotDesc)
            slotAClimaCiudad = v.findViewById(R.id.slotCiudadSlot)
        } else {
            slotBClimaEmoji  = v.findViewById(R.id.slotEmoji)
            slotBClimaTemp   = v.findViewById(R.id.slotTempGrande)
            slotBClimaDesc   = v.findViewById(R.id.slotDesc)
            slotBClimaCiudad = v.findViewById(R.id.slotCiudadSlot)
        }
        contenedor.addView(v)
    }

    private fun inflarSlotShuffle(contenedor: android.widget.FrameLayout, esSlotA: Boolean) {
        val v = layoutInflater.inflate(R.layout.slot_shuffle_repeat, contenedor, false)
        val btnShuffle = v.findViewById<android.widget.ImageButton>(R.id.slotBtnShuffle)
        val btnRepeat  = v.findViewById<android.widget.ImageButton>(R.id.slotBtnRepeat)

        if (esSlotA) {
            slotAShuffleBtnShuffle = btnShuffle
            slotAShuffleBtnRepeat  = btnRepeat
        } else {
            slotBShuffleBtnShuffle = btnShuffle
            slotBShuffleBtnRepeat  = btnRepeat
        }

        configurarBotonesShuffle(btnShuffle, btnRepeat)
        contenedor.addView(v)
    }

    // FIX #4: eliminada la reflexión inútil sobre MediaController.
    // Class.forName("android.media.session.MediaController").getMethod("getTransportControls")
    // siempre fallaba silenciosamente (el método no es estático) y tenía un coste
    // de ~5-15ms la primera vez por el class lookup en Dalvik/ART.
    // El toggle de alpha es el único comportamiento real del botón.
    private fun configurarBotonesShuffle(
        btnShuffle: android.widget.ImageButton,
        btnRepeat:  android.widget.ImageButton
    ) {
        btnShuffle.setOnClickListener {
            btnShuffle.alpha = if (btnShuffle.alpha < 0.9f) 1f else 0.4f
        }
        btnRepeat.setOnClickListener {
            btnRepeat.alpha = if (btnRepeat.alpha < 0.9f) 1f else 0.4f
        }
    }

    private fun aplicarFondoAtmosferico(state: WeatherManager.WeatherState) {
        val colorBase = when {
            state.temperatura < 15 -> Color.parseColor("#E00A1A30") // Frío: azul profundo
            state.temperatura > 25 -> Color.parseColor("#E02B1208") // Cálido: ámbar/tierra
            else                   -> Color.parseColor("#CC121212") // Templado: gris oscuro glass
        }
        cardWeather?.setCardBackgroundColor(colorBase)
    }

    // FIX #5: throttle de 64ms (~15fps) añadido al breathingAnimator.
    // Sin throttle, setStrokeColor() en tres MaterialCardView a 60fps generaba
    // ~180 invalidaciones/segundo extra. En la GE8300 cada invalidación extra
    // cuesta entre 0.5ms y 2ms de GPU. A 15fps el efecto de respiración es
    // indistinguible visualmente y el coste cae a ~45 invalidaciones/segundo.
    private fun iniciarBreathingAnimation() {
        if (breathingAnimator != null) return
        var ultimoBreath = 0L
        breathingAnimator = android.animation.ValueAnimator.ofFloat(0.1f, 0.4f).apply {
            duration    = 3000L
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode  = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val ahora = android.os.SystemClock.uptimeMillis()
                // FIX: throttle ajustado a 64ms (~15fps) para fluidez perceptible.
                // 500ms era demasiado lento (2fps) y causaba "tirones" visuales.
                if (ahora - ultimoBreath < 64L) return@addUpdateListener
                ultimoBreath = ahora
                val alpha = anim.animatedValue as Float
                val color = Color.argb((alpha * 255).toInt(), 255, 255, 255)
                cardRpm?.strokeColor     = color
                cardWeather?.strokeColor = color
                cardMusic?.strokeColor   = color
            }
            start()
        }
    }

    private fun sincronizarVisibilidadSlotRadio(contenedor: android.widget.FrameLayout, valor: String) {
        if (valor == "shuffle_repeat" && musicManager.esRadioActiva()) {
            contenedor.visibility = View.GONE
        }
    }

    private fun actualizarSlotClima(state: WeatherManager.WeatherState) {
        val ciudad = prefs.getSafeString(Prefs.Key.UBICACION_NOM, Prefs.Default.UBICACION_NOM)
        slotAClimaTemp?.text   = "${state.temperatura}${state.unidad}"
        slotAClimaEmoji?.text  = state.emoji
        slotAClimaDesc?.text   = state.textoCorto
        slotAClimaCiudad?.text = ciudad
        slotBClimaTemp?.text   = "${state.temperatura}${state.unidad}"
        slotBClimaEmoji?.text  = state.emoji
        slotBClimaDesc?.text   = state.textoCorto
        slotBClimaCiudad?.text = ciudad
    }

    // ─────────────────────────────────────────────────────────────────────
    // Callbacks de estado
    // ─────────────────────────────────────────────────────────────────────

    override fun onWeatherChanged(state: WeatherManager.WeatherState) {
        actualizarWidgetsClimaClassic(state)
        actualizarWidgetsClimaCard(state)
        actualizarSlotClima(state)
        aplicarFondoAtmosferico(state)
    }

    private fun actualizarWidgetsClimaClassic(state: WeatherManager.WeatherState) {
        classicUi?.let { b ->
            b.txtMapTempValor.text = "${state.temperatura}°"
            b.txtMapEmoji.text     = state.emoji
        }
    }

    private fun actualizarWidgetsClimaCard(state: WeatherManager.WeatherState) {
        cardUi?.let { b ->
            b.txtTempSourceLabel.text = if (state.fuenteCanbus) "CANbus" else "API"
            txtTiempoDock.text        = state.textoCorto
            b.txtWeatherDesc.text     = state.textoCorto
            b.txtWeatherCity.text     = prefs.getSafeString(Prefs.Key.UBICACION_NOM, Prefs.Default.UBICACION_NOM)
            b.txtWeatherLabel.text    = "WEATHER ${state.emoji}"
        }
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        ultimoEstado    = state
        ultimoTimestamp = System.currentTimeMillis()

        actualizarVisibilidadControles()
        gestionarVisualizador(state)
        actualizarTextoMusica(state)
        actualizarIconoApp(state)
        // FIX BITMAP-1: actualizarCaratula() ya NO se llama aquí.
        // La carátula llega por musicManager.caratulaFlow (ver observarFlujosDeDatos).
        actualizarProgreso(state)
    }

    private fun onCarTelemetryChanged(state: CarTelemetryManager.CarState) {
        if (state.timeout) {
            carManager.dumpTelemetryState()
            weatherManager.actualizarTemperaturaCanbus(null)
            return
        }

        actualizarTemperaturaVisual(state)
        actualizarRpmVisual(state)
        actualizarLucesModoNoche(state)
    }

    private fun actualizarTemperaturaVisual(state: CarTelemetryManager.CarState) {
        val tempTexto = when (val t = state.temperaturaExterior) {
            is CarTelemetryManager.Dato.Valor -> {
                weatherManager.actualizarTemperaturaCanbus(t.v)
                "${t.v}°"
            }
            else -> null
        }
        tempTexto?.let { txt ->
            classicUi?.txtMapTempCanbus?.text = txt
            cardUi?.txtTiempoDockCanbus?.text = txt
        }
    }

    private fun actualizarRpmVisual(state: CarTelemetryManager.CarState) {
        val rpmTexto = if (state.rpm > 0) state.rpm.toString() else "--"
        classicUi?.txtRpm?.text  = rpmTexto
        cardUi?.txtRpmCard?.text = rpmTexto
        tachoViewCard?.setRpm(state.rpm)
    }

    private fun actualizarLucesModoNoche(state: CarTelemetryManager.CarState) {
        val lucesActuales: Boolean? = when (val l = state.lucesEncendidas) {
            is CarTelemetryManager.Dato.Valor -> l.v
            else -> null
        }
        if (lucesActuales != ultimoEstadoLuces) {
            ultimoEstadoLuces = lucesActuales
            aplicarModoNocheAutomatico(lucesActuales)
        }
    }

    private fun actualizarVisibilidadControles() {
        val esRadio = musicManager.esRadioActiva()
        val usaSkip = musicManager.radioUsaSkip()

        musicProgress.visibility   = if (esRadio) View.GONE else View.VISIBLE
        txtTimeCurrent?.visibility = if (esRadio) View.GONE else View.VISIBLE
        txtTimeTotal?.visibility   = if (esRadio) View.GONE else View.VISIBLE
        btnPlayPause.visibility    = if (esRadio) View.GONE else View.VISIBLE

        controlsLayout?.visibility = if (!esRadio || usaSkip) View.VISIBLE else View.GONE

        configurarBotonesSiguienteAnterior(esRadio, usaSkip)

        val slotAVal = prefs.getSafeString(Prefs.Key.SLOT_CARD_A, Prefs.Default.SLOT_CARD_A)
        val slotBVal = prefs.getSafeString(Prefs.Key.SLOT_CARD_B, Prefs.Default.SLOT_CARD_B)
        if (slotAVal == "shuffle_repeat") slotCardA?.visibility = if (esRadio) View.GONE else View.VISIBLE
        if (slotBVal == "shuffle_repeat") slotCardB?.visibility = if (esRadio) View.GONE else View.VISIBLE
    }

    private fun configurarBotonesSiguienteAnterior(esRadio: Boolean, usaSkip: Boolean) {
        when {
            !esRadio -> {
                btnPrev?.let {
                    it.visibility = View.VISIBLE
                    (it as? android.widget.ImageButton)?.setImageResource(android.R.drawable.ic_media_previous)
                }
                btnNext?.let {
                    it.visibility = View.VISIBLE
                    (it as? android.widget.ImageButton)?.setImageResource(android.R.drawable.ic_media_next)
                }
            }
            usaSkip -> {
                val icPrev = runCatching { R.drawable.ic_radio_prev }.getOrDefault(android.R.drawable.ic_media_previous)
                val icNext = runCatching { R.drawable.ic_radio_next }.getOrDefault(android.R.drawable.ic_media_next)
                btnPrev?.let {
                    it.visibility = View.VISIBLE
                    (it as? android.widget.ImageButton)?.setImageResource(icPrev)
                }
                btnNext?.let {
                    it.visibility = View.VISIBLE
                    (it as? android.widget.ImageButton)?.setImageResource(icNext)
                }
            }
            else -> {
                btnPrev?.visibility = View.GONE
                btnNext?.visibility = View.GONE
            }
        }
    }

    private fun gestionarVisualizador(state: MusicManager.MusicState) {
        val wv      = radioWaveView ?: return
        val esRadio = musicManager.esRadioActiva()
        val modo    = prefs.getSafeString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE)

        if (!esRadio || !state.reproduciendo || modo == "off") {
            wv.detener()
            wv.visibility = View.GONE
            return
        }

        wv.visibility = View.VISIBLE

        if (modo == "reactive") {
            val tienePermiso = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (tienePermiso) {
                val sessionId = musicManager.getAudioSessionId()
                wv.iniciarConVisualizer(if (sessionId > 0) sessionId else 0)
            } else {
                wv.iniciar()
                if (!prefs.getBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, false)) {
                    prefs.edit().putBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, true).apply()
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
                }
            }
        } else {
            wv.iniciar()
        }
    }

    private fun actualizarTextoMusica(state: MusicManager.MusicState) {
        txtSongName.isSelected       = true
        txtArtistAndAlbum.isSelected = true
        txtSongName.text       = state.titulo.ifEmpty { getString(R.string.sin_reproduccion) }
        txtArtistAndAlbum.text = state.artista.ifEmpty { state.album }
    }

    private fun actualizarIconoApp(state: MusicManager.MusicState) {
        if (state.paqueteApp.isEmpty()) {
            btnMusic.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
            return
        }
        try {
            val icon = packageManager.getApplicationIcon(state.paqueteApp)
            imgAppActual.setImageDrawable(icon)
            btnMusic.setImageDrawable(icon)
            btnMusic.imageTintList = null
        } catch (_: Exception) {
            btnMusic.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
        }
    }

    // FIX BITMAP-1: firma cambiada de (MusicState) a (Bitmap?) — la carátula
    // ya no viaja en MusicState. esCaratulaParaPalette se lee de ultimoEstado
    // que siempre está actualizado cuando llega este callback.
    private fun actualizarCaratula(bitmap: Bitmap?) {
        if (bitmap != null) {
            imgAlbum.setImageBitmap(bitmap)
            val parapalette = ultimoEstado?.esCaratulaParaPalette ?: true
            if (parapalette) aplicarFondoDinamico(bitmap)
            else             aplicarTemaSeleccionado()
        } else if (!musicManager.esRadioActiva()) {
            imgAlbum.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
        }

        if (ui is Binding.Card) {
            (btnPlayPause as? ImageView)?.imageTintList =
                android.content.res.ColorStateList.valueOf(Color.BLACK)
        }
    }

    private fun actualizarProgreso(state: MusicManager.MusicState) {
        if (state.reproduciendo) {
            iniciarProgresoCoroutine(state)
        }
    }

    private fun iniciarProgresoCoroutine(initialState: MusicManager.MusicState) {
        progressJob?.cancel()
        progressJob = uiScope.launch {
            var estado = initialState
            while (isActive && musicManager.estaReproduciendo()) {
                if (estado.duracion > 0) {
                    musicProgress.max = estado.duracion.toInt()
                    val actual = (estado.posicion + (System.currentTimeMillis() - ultimoTimestamp))
                        .coerceAtMost(estado.duracion)
                    musicProgress.progress = actual.toInt()
                    txtTimeCurrent?.text   = formatearTiempo(actual)
                    txtTimeTotal?.text     = formatearTiempo(estado.duracion)
                }
                delay(1000L)
                estado = ultimoEstado ?: break
            }
        }
    }

    private fun aplicarFondoDinamico(bitmap: Bitmap) {
        val temaActual = prefs.getSafeString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (temaActual != "Dark" || !paletteActiva.compareAndSet(false, true)) {
            aplicarTemaSeleccionado()
            return
        }

        val muestra = Bitmap.createScaledBitmap(bitmap, 64, 64, false)

        // FIX PALETTE-THREAD: Palette.generate() invoca el callback en un hilo
        // de fondo (AsyncTask pool). Llamar a setColores(), setColorFilter() o
        // cualquier método de View desde ese hilo produce race conditions con
        // onDraw() que corre en Main — causa directa del efecto "va a trozos".
        // recycle() y reset del AtomicBoolean se hacen antes de saltar a Main
        // para no retener memoria innecesariamente en el hilo de fondo.
        androidx.palette.graphics.Palette.from(muestra).generate { palette ->
            muestra.recycle()
            paletteActiva.set(false)
            if (isFinishing || isDestroyed) return@generate

            val vibrant = palette?.getVibrantColor(Color.parseColor("#1A1A2E"))
                ?: Color.parseColor("#1A1A2E")
            val dimmed  = ThemeManager.dimColor(vibrant, 0.4f)
            val ledColor = if (ultimoEstado?.esCaratulaParaPalette == true) {
                palette?.vibrantSwatch?.rgb ?: palette?.dominantSwatch?.rgb
            } else null

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                animatedBackground?.setColores(vibrant, dimmed)
                backgroundGradient?.setColorFilter(dimmed, android.graphics.PorterDuff.Mode.MULTIPLY)
                radioWaveView?.setColor(vibrant)
                cardUi?.musicProgress?.progressTintList =
                    android.content.res.ColorStateList.valueOf(vibrant)
                sincronizarLedsFisicos(ledColor)
            }
        }
    }

    private fun aplicarTemaSeleccionado() {
        val tema = prefs.getSafeString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        aplicarTemaSeleccionadoManual(tema)
    }

    private fun aplicarTemaSeleccionadoManual(tema: String) {
        val accentViews = buildList {
            classicUi?.let { b ->
                add(b.btnHome); add(b.txtMapDia); add(b.txtMapTempValor)
                add(b.btnMapWidget1); add(b.txtVelocidad); add(b.txtKmh)
                add(b.txtClockMap); add(b.txtMapEmoji)
            }
            cardUi?.let { b ->
                add(b.btnHome); add(b.navProgressBar); add(b.txtVelocidad)
                add(b.txtKmh); add(b.txtCalDayNum); add(b.txtTiempoDock)
                add(b.imgWeatherIcon)
            }
        }
        ThemeManager.applyTheme(tema, animatedBackground, backgroundGradient, accentViews)
    }

    private fun aplicarModoNocheAutomatico(lucesEncendidas: Boolean?) {
        val tema = if (lucesEncendidas == true) "Dark"
        else prefs.getSafeString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        aplicarTemaSeleccionadoManual(tema)
    }

    private fun aplicarModoNoche() {
        val esNoche = when (modoNocheForzado) {
            "on"  -> true
            "off" -> false
            else  -> esHoraNocturna()
        }
        if (esNoche == ultimoEstadoNoche) return
        ultimoEstadoNoche = esNoche
        mapOverlayNoche.visibility = if (esNoche) View.VISIBLE else View.GONE
        
        // FIX v3.4.4: Sincronizar estilo real de Google Maps (JSON)
        mapManager?.setModoNoche(esNoche)

        btnModoNoche?.alpha = when (modoNocheForzado) {
            "on"  -> 1.0f
            "off" -> 0.4f
            else  -> 0.75f
        }
    }

    private fun esHoraNocturna(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h >= 20 || h < 7
    }

    private fun comprobarModoNocheAutomatico() {
        if (modoNocheForzado == "auto") aplicarModoNoche()
    }

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = locationManager
            ?: (getSystemService(LOCATION_SERVICE) as LocationManager).also { locationManager = it }
        val provider = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
            LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
        try {
            lm.requestLocationUpdates(provider, 2_000L, 2f, locationListener)
        } catch (e: Exception) {
            android.util.Log.e("HomeActivity", "Error GPS: ${e.message}")
        }
    }

    private fun detenerGPS() {
        try {
            locationManager?.removeUpdates(locationListener)
        } catch (e: Exception) {
            android.util.Log.e("HomeActivity", "Error detener GPS: ${e.message}")
        }
    }

    // FIX #6: bondedDevices movido a Dispatchers.IO.
    // En firmwares MediaTek Android 9, BluetoothAdapter.bondedDevices puede hacer
    // I/O al stack Bluetooth y bloquear el Main thread entre 5-30ms. Se llamaba
    // en onResume() en cada vuelta al primer plano. La consulta GPS (isProviderEnabled)
    // es segura en Main — solo lee un flag del sistema.
    @SuppressLint("MissingPermission")
    private fun actualizarIconosEstado() {
        // GPS — seguro en Main (solo lee estado del LocationManager, sin I/O)
        val tieneGps = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val gpsActivo = tieneGps &&
                (getSystemService(LOCATION_SERVICE) as LocationManager)
                    .isProviderEnabled(LocationManager.GPS_PROVIDER)
        iconGps.imageTintList = android.content.res.ColorStateList.valueOf(
            Color.parseColor(if (gpsActivo) "#4CAF50" else "#555555"))

        // Bluetooth — off Main thread para evitar I/O de bondedDevices en el AC8257
        lifecycleScope.launch(DispatcherProvider.io) {
            val bt = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            val btConectado = bt?.isEnabled == true &&
                    bt.bondedDevices?.any {
                        it.bondState == android.bluetooth.BluetoothDevice.BOND_BONDED
                    } == true
            withContext(DispatcherProvider.main) {
                if (!isDestroyed) {
                    iconBluetooth.imageTintList = android.content.res.ColorStateList.valueOf(
                        Color.parseColor(if (btConectado) "#2196F3" else "#555555"))
                }
            }
        }
    }

    private fun actualizarRelojYCalendario() {
        val ahora   = Date()
        val formato = if (prefs.getSafeString(
                Prefs.Key.FORMATO_HORA, Prefs.Default.FORMATO_HORA) == "12") fmtHora12 else fmtHora24
        txtClock.text = formato.format(ahora)
        classicUi?.let { b ->
            b.txtMapDiaSemana.text = fmtDiaSem.format(ahora).uppercase()
            b.txtMapDia.text       = fmtDiaNum.format(ahora)
        }
        cardUi?.let { b ->
            b.txtCalMonth.text   = fmtMes.format(ahora).uppercase()
            b.txtCalDayName.text = fmtDiaNom.format(ahora)
            b.txtCalDayNum.text  = fmtDiaNum.format(ahora)
        }
    }

    private fun formatearTiempo(ms: Long): String {
        val t = ms / 1000
        return "%d:%02d".format(t / 60, t % 60)
    }

    // FIX #8: delay aumentado de 500ms a 1200ms.
    // rootView.draw() en Main thread con escala 0.25 sobre el decorView completo
    // puede costar 30-80ms en la AC8257. Con 500ms de delay la transición de
    // Activity entrante aún no ha terminado y el draw se solapa con su animación,
    // produciendo un jank visible. A 1200ms la transición ya está estable.
    private fun capturarThumbnailDashboard() {
        val rootView = window.decorView.rootView
        if (rootView.width == 0 || rootView.height == 0) return
        lifecycleScope.launch {
            delay(1_200L)
            if (isDestroyed || isFinishing) return@launch
            val escala = 0.25f
            val bmp = android.graphics.Bitmap.createBitmap(
                (rootView.width  * escala).toInt(),
                (rootView.height * escala).toInt(),
                android.graphics.Bitmap.Config.RGB_565
            )
            val canvas = android.graphics.Canvas(bmp)
            canvas.scale(escala, escala)
            rootView.draw(canvas)
            withContext(DispatcherProvider.io) {
                runCatching {
                    val tipo = prefs.getSafeString(
                        Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
                    val fileName = if (tipo == "card") "dashboard_card.jpg"
                    else                "dashboard_classic.jpg"
                    FileOutputStream(File(filesDir, fileName)).use { out ->
                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 60, out)
                    }
                }
                bmp.recycle()
            }
        }
    }

    fun activarNavegacionUI(distancia: String, calle: String) {
        cardUi?.let { b ->
            b.navInfoCard.visibility    = View.VISIBLE
            b.navProgressBar.visibility = View.VISIBLE
            b.txtNavDist.text   = distancia
            b.txtNavStreet.text = calle
        }
    }

    private fun solicitarPermisoSiNecesario() {
        if (!musicManager.tienePermisoNotificaciones()) {
            runCatching {
                startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            }
        }
    }

    private fun configurarBotones() {
        btnHome.setOnClickListener {
            mapManager?.limpiarBusqueda()
            cardUi?.let { b ->
                b.navInfoCard.visibility    = View.GONE
                b.navProgressBar.visibility = View.GONE
            }
        }
        btnPhone.setOnClickListener {
            val pkg = prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE)
            packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
                ?: AlertUtils.show(this, "App de teléfono no instalada")
        }
        btnApps.setOnClickListener { startActivity(Intent(this, AppsActivity::class.java)) }
        btnMusic.setOnClickListener {
            musicManager.getPaqueteActivo()?.let { pkg ->
                packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
            }
        }
        btnNav.setOnClickListener {
            val pkg = prefs.getSafeString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
            packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
                ?: AlertUtils.show(this, "App de navegación no instalada")
        }
        btnWeb.setOnClickListener {
            val pkg = prefs.getSafeString(Prefs.Key.PKG_SEARCH, Prefs.Default.PKG_SEARCH)
            val launched = runCatching {
                packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
            }.isSuccess
            if (!launched) startActivity(
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com")))
        }
        btnSettings.setOnClickListener  { startActivity(Intent(this, SettingsActivity::class.java)) }
        btnSelectorMusica.setOnClickListener { mostrarSelectorMusica(it) }
        btnPlayPause.setOnClickListener { musicManager.togglePlayPause() }
        btnNext?.setOnClickListener { musicManager.siguiente() }
        btnPrev?.setOnClickListener { musicManager.anterior() }
        musicWidget.setOnClickListener { if (musicManager.esRadioActiva()) musicManager.togglePlayPause() }
        classicUi?.let { b ->
            b.btnModoNoche.setOnClickListener {
                modoNocheForzado = when (modoNocheForzado) {
                    "auto" -> "on"; "on" -> "off"; else -> "auto"
                }
                aplicarModoNoche()
            }
            b.btnMiUbicacion.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
            b.btnZoomIn.setOnClickListener  { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) }
            b.btnZoomOut.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) }
            b.btnBuscar.setOnClickListener {
                val q = b.editBusqueda.text.toString()
                if (q.isNotBlank()) mapManager?.buscar(q)
            }
        }
        cardUi?.let { b ->
            b.btnZoomInCard.setOnClickListener  { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomIn()) }
            b.btnZoomOutCard.setOnClickListener { mapManager?.googleMap?.moveCamera(CameraUpdateFactory.zoomOut()) }
            b.btnVolume.setOnClickListener {
                (getSystemService(AUDIO_SERVICE) as android.media.AudioManager)
                    .adjustStreamVolume(
                        android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.ADJUST_SAME,
                        android.media.AudioManager.FLAG_SHOW_UI
                    )
            }
            b.btnCompass.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
            b.weatherWidget.setOnClickListener { weatherManager.pedirConPrefs(ignorarThrottle = true) }
        }
    }

    private fun mostrarSelectorMusica(anchorView: View) {
        menuMusicaPopup?.dismiss()
        val popupView  = layoutInflater.inflate(R.layout.popup_musica, null)
        val contenedor = popupView.findViewById<LinearLayout>(R.id.menuContenedor)
        menuMusicaPopup = PopupWindow(
            popupView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = 20f
            showAsDropDown(anchorView, -200, 15)
        }
        lifecycleScope.launch {
            val appsMusica = withContext(DispatcherProvider.io) { obtenerAppsDeMusica() }
            if (isFinishing || isDestroyed || menuMusicaPopup?.isShowing != true) return@launch
            appsMusica.forEach { pkg ->
                runCatching {
                    val appInfo = packageManager.getApplicationInfo(pkg, 0)
                    val fila    = layoutInflater.inflate(R.layout.item_menu_musica, contenedor, false)
                    fila.findViewById<ImageView>(R.id.imgMenuApp)
                        .setImageDrawable(packageManager.getApplicationIcon(appInfo))
                    fila.findViewById<TextView>(R.id.txtMenuApp).text =
                        packageManager.getApplicationLabel(appInfo).toString()
                    fila.setOnClickListener {
                        musicManager.seleccionarApp(pkg)
                        menuMusicaPopup?.dismiss()
                    }
                    contenedor.addView(fila)
                }
            }
        }
    }

    private fun obtenerAppsDeMusica(): List<String> {
        val paquetes = mutableSetOf<String>()
        packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), 0)
            .forEach { paquetes.add(it.activityInfo.packageName) }
        packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
            .forEach { paquetes.add(it.activityInfo.packageName) }
        musicManager.getPaqueteActivo()?.let { paquetes.add(it) }
        listOf(
            "com.spotify.music", "deezer.android.app", "fm.rockfm.radio",
            "com.google.android.music", "com.amazon.mp3", "com.apple.android.music",
            "com.tidal.wave", "com.soundcloud.android", "com.android.car.radio",
            "com.ivoox.app.android", "es.cope.android", "com.onda.android",
            "es.cadenaser.android", "com.mytuner.radio", "com.radio.fmradio",
            "com.jancar.radio", "com.xyauto.radio", "com.android.fmradio"
        ).forEach { pkg ->
            runCatching { packageManager.getPackageInfo(pkg, 0); paquetes.add(pkg) }
        }
        return paquetes
            .filter { it != packageName }
            .sortedBy {
                runCatching {
                    packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(it, 0)).toString()
                }.getOrDefault(it)
            }
    }

    private fun sincronizarLedsFisicos(colorDinamico: Int? = null) {
        val ledMode = prefs.getSafeString(Prefs.Key.LED_MODE, Prefs.Default.LED_MODE)
        val colorFinal = if (ledMode == "static")
            prefs.getInt(Prefs.Key.LED_STATIC_COLOR, Prefs.Default.LED_STATIC_COLOR)
        else
            (colorDinamico ?: android.graphics.Color.parseColor("#FFFF0000"))
        ThemeManager.updatePhysicalButtonsColor(applicationContext, colorFinal)
    }

    companion object {
        private const val REQ_RECORD_AUDIO = 1001
    }
}
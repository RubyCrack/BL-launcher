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
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.utils.*
import com.ruben.launcherruby.views.AngularTachoView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    // ── Managers ──────────────────────────────────────────────────────────
    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
    }
    private lateinit var musicManager:   MusicManager
    private lateinit var weatherManager: WeatherManager
    private lateinit var carManager:     CarTelemetryManager
    private var mapManager: MapManager? = null

    // ── Estado interno ────────────────────────────────────────────────────
    private var dashboardActual:    String? = null
    private var ultimoEstadoNoche:  Boolean? = null
    // FIX: usar Boolean? simple en vez de Dato<Boolean> para comparación directa
    private var ultimoEstadoLuces:  Boolean? = null
    private var ultimoEstado:       MusicManager.MusicState? = null
    private var ultimoTimestamp     = 0L
    // FIX: AtomicBoolean para acceso seguro desde el callback de Palette (hilo arbitrario)
    private val paletteActiva       = AtomicBoolean(false)
    private var locationManager:    LocationManager? = null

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
            val esKm = prefs.getSafeString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"
            val valor = if (esKm) (location.speed * 3.6f).toInt()
            else      (location.speed * 2.237f).toInt()
            txtVelocidad.text = valor.toString()
            mapManager?.actualizarPosicion(location)
        }
        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(p0: String?, p1: Int, p2: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) { txtVelocidad.text = "--" }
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

        initViews()

        musicManager   = MusicManager(this)
        weatherManager = WeatherManager(this, this)
        carManager     = CarTelemetryManager(this)

        solicitarPermisoSiNecesario()
        window.ocultarBarrasSistema()
        configurarBotones()
        iniciarRelojCoroutine()
        aplicarModoNoche()
        weatherManager.pedirConPrefs()

        val mv = classicUi?.mapView ?: cardUi!!.mapView
        mapManager = MapManager(this, mv, prefs) { dist, calle ->
            activarNavegacionUI(dist, calle)
        }.also { it.inicializar(savedInstanceState) }

        observarFlujosDeDatos()
    }

    override fun onStart()  { super.onStart();  carManager.registrar() }
    override fun onStop()   { super.onStop();   carManager.desregistrar() }

    override fun onResume() {
        super.onResume()

        if (prefs.getSafeString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO) != dashboardActual) {
            recreate(); return
        }

        musicManager.iniciar()
        iniciarGPS()
        mapManager?.reanudar()
        actualizarIconosEstado()
        aplicarTemaSeleccionado()

        cardUi?.let { b ->
            b.navInfoCard.visibility  = View.GONE
            b.navProgressBar.visibility = View.GONE
        }

        if (prefs.getSafeBool(Prefs.Key.RADIO_VISUALIZER, Prefs.Default.RADIO_VISUALIZER) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
        }

        aplicarFuenteTemperatura()
    }

    override fun onPause() {
        super.onPause()
        detenerGPS()
        radioWaveView?.detener()
        mapManager?.pausar()
        capturarThumbnailDashboard()
    }

    override fun onDestroy() {
        super.onDestroy()
        musicManager.liberar()
        weatherManager.liberar()
        detenerGPS()
        radioWaveView?.detener()
        mapManager?.liberar()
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
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED &&
            musicManager.esRadioActiva() &&
            prefs.getSafeBool(Prefs.Key.RADIO_VISUALIZER, Prefs.Default.RADIO_VISUALIZER)
        ) {
            radioWaveView?.iniciarConVisualizer(0)
            radioWaveView?.visibility = View.VISIBLE
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Inicialización de vistas (una sola vez)
    // ─────────────────────────────────────────────────────────────────────

    private fun initViews() {
        when (val u = ui) {
            is Binding.Classic -> {
                val b = u.b
                txtClock          = b.txtClockMap
                txtVelocidad      = b.txtVelocidad
                txtTiempoDock     = b.txtMapTempValor
                txtSongName       = b.txtSongName
                txtArtistAndAlbum = b.txtArtistAndAlbum
                imgAppActual      = b.imgAppActual
                btnPlayPause      = b.btnPlayPause
                imgAlbum          = b.imgAlbum
                musicWidget       = b.musicWidget
                musicProgress     = b.musicProgress
                btnSelectorMusica = b.btnSelectorMusica
                iconGps           = b.iconGps
                iconBluetooth     = b.iconBluetooth
                mapOverlayNoche   = b.mapOverlayNoche
                btnHome           = b.btnHome
                btnPhone          = b.btnPhone
                btnApps           = b.btnApps
                btnMusic          = b.btnMusic
                btnNav            = b.btnNav
                btnWeb            = b.btnWeb
                btnSettings       = b.btnSettings
                animatedBackground = b.animatedBackground
                backgroundGradient = b.backgroundGradient
                radioWaveView     = b.radioWaveView
                btnModoNoche      = b.btnModoNoche
            }
            is Binding.Card -> {
                val b = u.b
                txtClock          = b.txtClock
                txtVelocidad      = b.txtVelocidad
                txtTiempoDock     = b.txtTiempoDock
                txtSongName       = b.txtSongName
                txtArtistAndAlbum = b.txtArtistAndAlbum
                imgAppActual      = b.imgAppActual
                btnPlayPause      = b.btnPlayPause
                imgAlbum          = b.imgAlbum
                musicWidget       = b.musicWidget
                musicProgress     = b.musicProgress
                btnSelectorMusica = b.btnSelectorMusica
                iconGps           = b.iconGps
                iconBluetooth     = b.iconBluetooth
                mapOverlayNoche   = b.mapOverlayNoche
                btnHome           = b.btnHome
                btnPhone          = b.btnPhone
                btnApps           = b.btnApps
                btnMusic          = b.btnMusic
                btnNav            = b.btnNav
                btnWeb            = b.btnWeb
                btnSettings       = b.btnSettings
                animatedBackground = b.animatedBackground
                backgroundGradient = b.backgroundGradient as? ImageView
                radioWaveView     = b.radioWaveView
                controlsLayout    = b.controlsLayout
                txtTimeCurrent    = b.txtTimeCurrent
                txtTimeTotal      = b.txtTimeTotal
                tachoViewCard     = b.tachoViewCard
                btnNext           = b.btnNext
                btnPrev           = b.btnPrev
            }
        }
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
        lifecycleScope.launch { musicManager.state.collectLatest  { onMusicStateChanged(it) } }
        lifecycleScope.launch { weatherManager.state.collectLatest { onWeatherChanged(it) } }
        lifecycleScope.launch { carManager.state.collectLatest    { onCarTelemetryChanged(it) } }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Callbacks de estado
    // ─────────────────────────────────────────────────────────────────────

    override fun onWeatherChanged(state: WeatherManager.WeatherState) {
        txtTiempoDock.text = state.textoCorto
        classicUi?.let { b ->
            b.txtMapTempValor.text = "${state.temperatura}°"
            b.txtMapEmoji.text     = state.emoji
        }
        cardUi?.let { b ->
            b.txtWeatherDesc.text  = state.textoCorto
            b.txtWeatherCity.text  = prefs.getSafeString(Prefs.Key.UBICACION_NOM, Prefs.Default.UBICACION_NOM)
            b.txtWeatherLabel.text = "WEATHER ${state.emoji}"
        }
        aplicarFuenteTemperatura()
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        ultimoEstado    = state
        ultimoTimestamp = System.currentTimeMillis()

        actualizarVisibilidadControles(state)
        gestionarVisualizador(state)
        actualizarTextoMusica(state)
        actualizarIconoApp(state)
        actualizarCaratula(state)
        actualizarProgreso(state)
    }

    private fun onCarTelemetryChanged(state: CarTelemetryManager.CarState) {
        if (state.timeout) { carManager.dumpTelemetryState(); return }

        // FIX: Dato<Int> → mostrar solo si tiene valor conocido
        val tempTexto = when (val t = state.temperaturaExterior) {
            is CarTelemetryManager.Dato.Valor -> "${t.v}°"
            else -> null
        }
        tempTexto?.let { txt ->
            classicUi?.txtMapTempCanbus?.text = txt
            cardUi?.txtTiempoDockCanbus?.text = txt
        }

        val rpmTexto = if (state.rpm > 0) state.rpm.toString() else "--"
        classicUi?.txtRpm?.text  = rpmTexto
        cardUi?.txtRpmCard?.text = rpmTexto
        tachoViewCard?.setRpm(state.rpm)

        // FIX: extraer Boolean? de Dato<Boolean> para comparación simple
        val lucesActuales: Boolean? = when (val l = state.lucesEncendidas) {
            is CarTelemetryManager.Dato.Valor -> l.v
            else -> null
        }
        if (lucesActuales != ultimoEstadoLuces) {
            ultimoEstadoLuces = lucesActuales
            aplicarModoNocheAutomatico(lucesActuales)
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Música — métodos separados
    // ─────────────────────────────────────────────────────────────────────

    private fun actualizarVisibilidadControles(state: MusicManager.MusicState) {
        val esRadio = musicManager.esRadioActiva()
        val controlVisibility = if (esRadio) View.GONE else View.VISIBLE
        listOf(btnNext, btnPrev, txtTimeCurrent, txtTimeTotal, controlsLayout)
            .forEach { it?.visibility = controlVisibility }
        musicProgress.visibility = controlVisibility
        btnPlayPause.visibility  = if (esRadio) View.GONE else View.VISIBLE
    }

    private fun gestionarVisualizador(state: MusicManager.MusicState) {
        val esRadio          = musicManager.esRadioActiva()
        val visualizerActivo = prefs.getSafeBool(Prefs.Key.RADIO_VISUALIZER, Prefs.Default.RADIO_VISUALIZER)
        val wv               = radioWaveView ?: return

        if (esRadio && visualizerActivo && state.reproduciendo) {
            val tienePermiso = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (tienePermiso) wv.iniciarConVisualizer(0) else wv.iniciar()
            wv.visibility = View.VISIBLE
        } else {
            wv.detener()
            wv.visibility = View.GONE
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

    /**
     * FIX Bug carátula pegada en radio:
     * Si caratula == null y es radio activa, NO limpiamos imgAlbum — mantenemos
     * la última carátula visible hasta que llegue una nueva válida.
     * Solo limpiamos si NO es radio (música local sin carátula = nota musical).
     */
    private fun actualizarCaratula(state: MusicManager.MusicState) {
        if (state.caratula != null) {
            imgAlbum.setImageBitmap(state.caratula)
            if (state.esCaratulaParaPalette) aplicarFondoDinamico(state.caratula)
            else aplicarTemaSeleccionado()
        } else if (!musicManager.esRadioActiva()) {
            // Solo limpiar la imagen si NO es radio — en radio mantenemos la última
            imgAlbum.setImageResource(R.drawable.ic_music_note)
            aplicarTemaSeleccionado()
        }
        // Si es radio y caratula == null → no tocamos imgAlbum; se queda la anterior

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
        lifecycleScope.launch {
            var estado = initialState
            while (isActive && musicManager.estaReproduciendo()) {
                if (estado.duracion > 0) {
                    musicProgress.max = estado.duracion.toInt()
                    val actual = (estado.posicion + (System.currentTimeMillis() - ultimoTimestamp))
                        .coerceAtMost(estado.duracion)
                    musicProgress.progress = actual.toInt()
                    txtTimeCurrent?.text = formatearTiempo(actual)
                    txtTimeTotal?.text   = formatearTiempo(estado.duracion)
                }
                delay(1_000L)
                estado = ultimoEstado ?: break
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Temperatura
    // ─────────────────────────────────────────────────────────────────────

    private fun aplicarFuenteTemperatura() {
        val usaCanbus = prefs.getSafeString(
            Prefs.Key.WIDGET_TEMP_SOURCE,
            Prefs.Default.WIDGET_TEMP_SOURCE
        ) == "canbus"

        classicUi?.let { b ->
            b.tempWeatherSource?.visibility = if (usaCanbus) View.GONE else View.VISIBLE
            b.tempCanbusSource?.visibility  = if (usaCanbus) View.VISIBLE else View.GONE
        }
        txtTiempoDock.visibility          = if (usaCanbus) View.GONE else View.VISIBLE
        cardUi?.txtTiempoDockCanbus?.visibility = if (usaCanbus) View.VISIBLE else View.GONE
        cardUi?.txtTempSourceLabel?.text  = if (usaCanbus) "CANbus" else "API"
    }

    // ─────────────────────────────────────────────────────────────────────
    // Tema y fondo
    // ─────────────────────────────────────────────────────────────────────

    private fun aplicarFondoDinamico(bitmap: Bitmap) {
        val temaActual = prefs.getSafeString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        // FIX: AtomicBoolean.compareAndSet — thread-safe; Palette.generate corre en hilo arbitrario
        if (temaActual != "Dark" || !paletteActiva.compareAndSet(false, true)) {
            aplicarTemaSeleccionado()
            return
        }

        androidx.palette.graphics.Palette.from(bitmap).generate { palette ->
            paletteActiva.set(false)
            val vibrant  = palette?.getVibrantColor(Color.parseColor("#1A1A2E"))
                ?: Color.parseColor("#1A1A2E")
            val dimmed   = ThemeManager.dimColor(vibrant, 0.4f)

            animatedBackground?.setColores(vibrant, dimmed)
            backgroundGradient?.setColorFilter(dimmed, android.graphics.PorterDuff.Mode.MULTIPLY)

            ultimoEstado?.takeIf { it.esCaratulaParaPalette }?.let {
                val ledColor = palette?.vibrantSwatch?.rgb ?: palette?.dominantSwatch?.rgb
                if (ledColor != null) ThemeManager.updatePhysicalButtonsColor(applicationContext, ledColor)
            }

            val lum = (0.299 * Color.red(vibrant) + 0.587 * Color.green(vibrant) +
                    0.114 * Color.blue(vibrant)) / 255
            radioWaveView?.setColor(
                if (lum > 0.5) Color.parseColor("#CC000000")
                else           Color.parseColor("#CCFFFFFF")
            )

            cardUi?.musicProgress?.progressTintList =
                android.content.res.ColorStateList.valueOf(vibrant)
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

    // ─────────────────────────────────────────────────────────────────────
    // Modo noche
    // ─────────────────────────────────────────────────────────────────────

    private fun aplicarModoNoche() {
        val esNoche = when (modoNocheForzado) {
            "on"  -> true
            "off" -> false
            else  -> esHoraNocturna()
        }
        if (esNoche == ultimoEstadoNoche) return
        ultimoEstadoNoche   = esNoche
        mapOverlayNoche.visibility = if (esNoche) View.VISIBLE else View.GONE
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

    // ─────────────────────────────────────────────────────────────────────
    // GPS
    // ─────────────────────────────────────────────────────────────────────

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return

        val lm = locationManager
            ?: (getSystemService(LOCATION_SERVICE) as LocationManager).also { locationManager = it }

        val provider = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
            LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER

        try {
            lm.requestLocationUpdates(provider, 2_000L, 2f, locationListener)
        } catch (_: Exception) {}
    }

    private fun detenerGPS() {
        try { locationManager?.removeUpdates(locationListener) } catch (_: Exception) {}
    }

    // ─────────────────────────────────────────────────────────────────────
    // UI helpers
    // ─────────────────────────────────────────────────────────────────────

    @SuppressLint("MissingPermission")
    private fun actualizarIconosEstado() {
        val tieneGps  = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val gpsActivo = tieneGps &&
                (getSystemService(LOCATION_SERVICE) as LocationManager)
                    .isProviderEnabled(LocationManager.GPS_PROVIDER)

        iconGps.imageTintList = android.content.res.ColorStateList.valueOf(
            Color.parseColor(if (gpsActivo) "#4CAF50" else "#555555")
        )

        val bt         = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val btConectado = bt?.isEnabled == true &&
                bt.bondedDevices?.any { it.bondState == android.bluetooth.BluetoothDevice.BOND_BONDED } == true

        iconBluetooth.imageTintList = android.content.res.ColorStateList.valueOf(
            Color.parseColor(if (btConectado) "#2196F3" else "#555555")
        )
    }

    private fun actualizarRelojYCalendario() {
        val ahora   = Date()
        val formato = if (prefs.getSafeString(Prefs.Key.FORMATO_HORA, Prefs.Default.FORMATO_HORA) == "12")
            fmtHora12 else fmtHora24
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

    private fun capturarThumbnailDashboard() {
        val rootView = window.decorView.rootView
        if (rootView.width == 0 || rootView.height == 0) return

        lifecycleScope.launch(Dispatchers.Main) {
            val escala = 0.25f
            val bmp    = Bitmap.createBitmap(
                (rootView.width  * escala).toInt(),
                (rootView.height * escala).toInt(),
                Bitmap.Config.RGB_565
            )
            val canvas = android.graphics.Canvas(bmp)
            canvas.scale(escala, escala)
            rootView.draw(canvas)

            withContext(Dispatchers.IO) {
                runCatching {
                    val tipo     = prefs.getSafeString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
                    val fileName = if (tipo == "card") "dashboard_card.jpg" else "dashboard_classic.jpg"
                    FileOutputStream(File(filesDir, fileName)).use { out ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 60, out)
                    }
                }
                bmp.recycle()
            }
        }
    }

    fun activarNavegacionUI(distancia: String, calle: String) {
        cardUi?.let { b ->
            b.navInfoCard.visibility   = View.VISIBLE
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

    // ─────────────────────────────────────────────────────────────────────
    // Botones
    // ─────────────────────────────────────────────────────────────────────

    private fun configurarBotones() {
        btnHome.setOnClickListener {
            mapManager?.limpiarBusqueda()
            cardUi?.let { b ->
                b.navInfoCard.visibility   = View.GONE
                b.navProgressBar.visibility = View.GONE
            }
        }
        btnPhone.setOnClickListener {
            val pkg = prefs.getSafeString(Prefs.Key.PKG_PHONE, Prefs.Default.PKG_PHONE)
            packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
                ?: AlertUtils.show(this, "App de teléfono no instalada")
        }
        btnApps.setOnClickListener     { startActivity(Intent(this, AppsActivity::class.java)) }
        btnMusic.setOnClickListener    { musicManager.getPaqueteActivo()?.let { pkg -> packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) } } }
        btnNav.setOnClickListener {
            val pkg = prefs.getSafeString(Prefs.Key.PKG_NAV, Prefs.Default.PKG_NAV)
            packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
                ?: AlertUtils.show(this, "App de navegación no instalada")
        }
        btnWeb.setOnClickListener      { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com"))) }
        btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        btnSelectorMusica.setOnClickListener { mostrarSelectorMusica(it) }
        btnPlayPause.setOnClickListener { musicManager.togglePlayPause() }
        btnNext?.setOnClickListener    { musicManager.siguiente() }
        btnPrev?.setOnClickListener    { musicManager.anterior() }
        musicWidget.setOnClickListener { if (musicManager.esRadioActiva()) musicManager.togglePlayPause() }

        classicUi?.let { b ->
            b.btnModoNoche?.setOnClickListener {
                modoNocheForzado = when (modoNocheForzado) {
                    "auto" -> "on"; "on" -> "off"; else -> "auto"
                }
                aplicarModoNoche()
            }
            b.btnMiUbicacion.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
            b.btnZoomIn.setOnClickListener { mapManager?.googleMap?.animateCamera(com.google.android.gms.maps.CameraUpdateFactory.zoomIn()) }
            b.btnZoomOut.setOnClickListener { mapManager?.googleMap?.animateCamera(com.google.android.gms.maps.CameraUpdateFactory.zoomOut()) }
            b.btnBuscar.setOnClickListener {
                val q = b.editBusqueda.text.toString()
                if (q.isNotBlank()) mapManager?.buscar(q)
            }
        }
        cardUi?.let { b ->
            b.btnZoomInCard.setOnClickListener  { mapManager?.googleMap?.animateCamera(com.google.android.gms.maps.CameraUpdateFactory.zoomIn()) }
            b.btnZoomOutCard.setOnClickListener { mapManager?.googleMap?.animateCamera(com.google.android.gms.maps.CameraUpdateFactory.zoomOut()) }
            b.btnVolume.setOnClickListener {
                (getSystemService(AUDIO_SERVICE) as android.media.AudioManager)
                    .adjustStreamVolume(
                        android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.ADJUST_SAME,
                        android.media.AudioManager.FLAG_SHOW_UI
                    )
            }
            b.btnCompass.setOnClickListener { mapManager?.centrarEnMiUbicacion() }
            b.weatherWidget.setOnClickListener {
                val actual = prefs.getSafeString(Prefs.Key.WIDGET_TEMP_SOURCE, Prefs.Default.WIDGET_TEMP_SOURCE)
                prefs.edit()
                    .putString(Prefs.Key.WIDGET_TEMP_SOURCE, if (actual == "weather") "canbus" else "weather")
                    .apply()
                aplicarFuenteTemperatura()
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Selector de música
    // ─────────────────────────────────────────────────────────────────────

    private fun mostrarSelectorMusica(anchorView: View) {
        val popupView  = layoutInflater.inflate(R.layout.popup_musica, null)
        val contenedor = popupView.findViewById<LinearLayout>(R.id.menuContenedor)
        val popup      = PopupWindow(
            popupView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = 20f
        }

        obtenerAppsDeMusica().forEach { pkg ->
            runCatching {
                val appInfo = packageManager.getApplicationInfo(pkg, 0)
                val fila    = layoutInflater.inflate(R.layout.item_menu_musica, contenedor, false)
                fila.findViewById<ImageView>(R.id.imgMenuApp)
                    .setImageDrawable(packageManager.getApplicationIcon(appInfo))
                fila.findViewById<TextView>(R.id.txtMenuApp).text =
                    packageManager.getApplicationLabel(appInfo).toString()
                fila.setOnClickListener { musicManager.seleccionarApp(pkg); popup.dismiss() }
                contenedor.addView(fila)
            }
        }
        popup.showAsDropDown(anchorView, -200, 15)
    }

    /**
     * FIX Selector de música — solo muestra reproductores reales.
     *
     * La consulta CATEGORY_LAUNCHER original traía cualquier app instalada.
     * Ahora usamos tres fuentes precisas:
     *  1. Apps declaradas en CATEGORY_APP_MUSIC
     *  2. Receptores de ACTION_MEDIA_BUTTON (reproductores reales)
     *  3. App activa actualmente
     *  4. Whitelist de reproductores conocidos
     */
    private fun obtenerAppsDeMusica(): List<String> {
        val paquetes = mutableSetOf<String>()

        // 1. Apps con categoría específica de música
        packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), 0
        ).forEach { paquetes.add(it.activityInfo.packageName) }

        // 2. Reproductores reales: responden a controles de medios
        packageManager.queryBroadcastReceivers(
            Intent(Intent.ACTION_MEDIA_BUTTON), 0
        ).forEach { paquetes.add(it.activityInfo.packageName) }

        // 3. App activa actualmente (aunque no esté en las anteriores)
        musicManager.getPaqueteActivo()?.let { paquetes.add(it) }

        // 4. Whitelist de apps conocidas que no siempre declaran los intents anteriores
        listOf(
            "com.spotify.music",
            "deezer.android.app",
            "fm.rockfm.radio",
            "com.google.android.music",
            "com.amazon.mp3",
            "com.apple.android.music",
            "com.tidal.wave",
            "com.soundcloud.android"
        ).forEach { pkg ->
            runCatching { packageManager.getPackageInfo(pkg, 0); paquetes.add(pkg) }
        }

        return paquetes
            .filter { it != packageName }
            .sortedBy {
                runCatching {
                    packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(it, 0)
                    ).toString()
                }.getOrDefault(it)
            }
    }

    // ─────────────────────────────────────────────────────────────────────
    companion object {
        private const val REQ_RECORD_AUDIO = 1001
    }
}
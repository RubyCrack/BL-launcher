package com.ruben.launcherruby.activities

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.palette.graphics.Palette
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.test.TestMapActivity
import com.ruben.launcherruby.utils.MapManager
import com.ruben.launcherruby.utils.MusicManager
import com.ruben.launcherruby.utils.Prefs
import com.ruben.launcherruby.utils.WeatherManager
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

class HomeActivity : AppCompatActivity(),
    MusicManager.MusicListener,
    WeatherManager.WeatherListener {

    // ── ViewBinding — un único objeto, sin findViewById repetidos ────────────
    // Usamos sealed class para soportar los dos layouts posibles
    private sealed class Binding {
        class Classic(val b: ActivityHomeBinding) : Binding()
        class Card(val b: ActivityHomeCardBinding) : Binding()
    }
    private lateinit var ui: Binding

    // Accesores cortos que funcionan en ambos layouts (devuelven null si no existe en ese layout)
    private val txtClock get() = when (val u = ui) { is Binding.Classic -> u.b.txtClock; is Binding.Card -> u.b.txtClock }
    private val txtVelocidad get() = when (val u = ui) { is Binding.Classic -> u.b.txtVelocidad; is Binding.Card -> null }
    private val txtKmh get() = when (val u = ui) { is Binding.Classic -> u.b.txtKmh; is Binding.Card -> null }
    private val speedWidget get() = when (val u = ui) { is Binding.Classic -> u.b.speedWidget; is Binding.Card -> null }
    private val txtTiempoDock get() = when (val u = ui) { is Binding.Classic -> u.b.txtTiempoDock; is Binding.Card -> u.b.txtTiempoDock }
    private val txtMapTempValor get() = when (val u = ui) { is Binding.Classic -> u.b.txtMapTempValor; is Binding.Card -> null }
    private val txtMapTempRango get() = when (val u = ui) { is Binding.Classic -> u.b.txtMapTempRango; is Binding.Card -> null }
    private val txtSongName get() = when (val u = ui) { is Binding.Classic -> u.b.txtSongName; is Binding.Card -> u.b.txtSongName }
    private val txtArtistAndAlbum get() = when (val u = ui) { is Binding.Classic -> u.b.txtArtistAndAlbum; is Binding.Card -> u.b.txtArtistAndAlbum }
    private val imgAppActual get() = when (val u = ui) { is Binding.Classic -> u.b.imgAppActual; is Binding.Card -> u.b.imgAppActual }
    private val btnPlayPause get() = when (val u = ui) { is Binding.Classic -> u.b.btnPlayPause; is Binding.Card -> u.b.btnPlayPause }
    private val imgAlbum get() = when (val u = ui) { is Binding.Classic -> u.b.imgAlbum; is Binding.Card -> u.b.imgAlbum }
    private val txtMiniTitulo get() = when (val u = ui) { is Binding.Classic -> u.b.txtMiniTitulo; is Binding.Card -> null }
    private val txtMiniArtista get() = when (val u = ui) { is Binding.Classic -> u.b.txtMiniArtista; is Binding.Card -> null }
    private val imgMiniAlbum get() = when (val u = ui) { is Binding.Classic -> u.b.imgMiniAlbum; is Binding.Card -> null }
    private val animatedBackground get() = when (val u = ui) { is Binding.Classic -> u.b.animatedBackground; is Binding.Card -> u.b.animatedBackground }
    private val mapOverlayNoche get() = when (val u = ui) { is Binding.Classic -> u.b.mapOverlayNoche; is Binding.Card -> null }
    private val bottomDock get() = when (val u = ui) { is Binding.Classic -> u.b.bottomDock; is Binding.Card -> null }
    private val backgroundGradient get() = when (val u = ui) { is Binding.Classic -> u.b.backgroundGradient; is Binding.Card -> u.b.backgroundGradient }
    private val iconGps get() = when (val u = ui) { is Binding.Classic -> u.b.iconGps; is Binding.Card -> null }
    private val iconBluetooth get() = when (val u = ui) { is Binding.Classic -> u.b.iconBluetooth; is Binding.Card -> null }
    private val albumGlowView get() = when (val u = ui) { is Binding.Classic -> u.b.albumGlowView; is Binding.Card -> null }
    private val musicWidget get() = when (val u = ui) { is Binding.Classic -> u.b.musicWidget; is Binding.Card -> u.b.musicWidget }
    private val layoutReproductorNormal get() = when (val u = ui) { is Binding.Classic -> u.b.layoutReproductorNormal; is Binding.Card -> u.b.layoutReproductorNormal }
    private val layoutMiniMusica get() = when (val u = ui) { is Binding.Classic -> u.b.layoutMiniMusica; is Binding.Card -> null }
    private val layoutSpotifyExtra get() = when (val u = ui) { is Binding.Classic -> u.b.layoutSpotifyExtra; is Binding.Card -> null }
    private val musicProgress get() = when (val u = ui) { is Binding.Classic -> u.b.musicProgress; is Binding.Card -> u.b.musicProgress }
    private val editBusqueda get() = when (val u = ui) { is Binding.Classic -> u.b.editBusqueda; is Binding.Card -> null }
    private val btnBuscar get() = when (val u = ui) { is Binding.Classic -> u.b.btnBuscar; is Binding.Card -> null }
    private val btnLimpiarBusqueda get() = when (val u = ui) { is Binding.Classic -> u.b.btnLimpiarBusqueda; is Binding.Card -> null }
    private val btnVolverAlSelector get() = when (val u = ui) { is Binding.Classic -> u.b.btnVolverAlSelector; is Binding.Card -> u.b.btnVolverAlSelector }
    private val btnSelectorMusica get() = when (val u = ui) { is Binding.Classic -> u.b.btnSelectorMusica; is Binding.Card -> u.b.btnSelectorMusica }
    private val btnNext get() = when (val u = ui) { is Binding.Classic -> u.b.btnNext; is Binding.Card -> u.b.btnNext }
    private val btnPrev get() = when (val u = ui) { is Binding.Classic -> u.b.btnPrev; is Binding.Card -> u.b.btnPrev }
    private val btnAbrirMaps get() = when (val u = ui) { is Binding.Classic -> u.b.btnAbrirMaps; is Binding.Card -> null }
    private val btnAbrirCajonApps get() = when (val u = ui) { is Binding.Classic -> u.b.btnAbrirCajonApps; is Binding.Card -> u.b.btnAbrirCajonApps }
    private val btnAjustes get() = when (val u = ui) { is Binding.Classic -> u.b.btnAjustes; is Binding.Card -> u.b.btnAjustes }
    private val btnAjustesVivid get() = when (val u = ui) { is Binding.Classic -> u.b.btnAjustesVivid; is Binding.Card -> null }
    private val btnModoNoche get() = when (val u = ui) { is Binding.Classic -> u.b.btnModoNoche; is Binding.Card -> null }
    private val btnSpotifyLikes get() = when (val u = ui) { is Binding.Classic -> u.b.btnSpotifyLikes; is Binding.Card -> null }
    private val btnSpotifyPlaylists get() = when (val u = ui) { is Binding.Classic -> u.b.btnSpotifyPlaylists; is Binding.Card -> null }
    private val btnSpotifyPodcasts get() = when (val u = ui) { is Binding.Classic -> u.b.btnSpotifyPodcasts; is Binding.Card -> null }
    private val btnSpotifyArtists get() = when (val u = ui) { is Binding.Classic -> u.b.btnSpotifyArtists; is Binding.Card -> null }
    private val btnZoomIn get() = when (val u = ui) { is Binding.Classic -> u.b.btnZoomIn; is Binding.Card -> null }
    private val btnZoomOut get() = when (val u = ui) { is Binding.Classic -> u.b.btnZoomOut; is Binding.Card -> null }
    private val btnMicrofono get() = when (val u = ui) { is Binding.Classic -> u.b.btnMicrofono; is Binding.Card -> null }
    private val btnIrCasa get() = when (val u = ui) { is Binding.Classic -> u.b.btnIrCasa; is Binding.Card -> null }
    private val btnIrTrabajo get() = when (val u = ui) { is Binding.Classic -> u.b.btnIrTrabajo; is Binding.Card -> null }
    private val btnMiUbicacion get() = when (val u = ui) { is Binding.Classic -> u.b.btnMiUbicacion; is Binding.Card -> null }
    private val btnMapWidget1 get() = when (val u = ui) { is Binding.Classic -> u.b.btnMapWidget1; is Binding.Card -> null }
    private val txtMapWidgetLabel get() = when (val u = ui) { is Binding.Classic -> u.b.txtMapWidgetLabel; is Binding.Card -> null }
    private val txtMapDiaSemana get() = when (val u = ui) { is Binding.Classic -> u.b.txtMapDiaSemana; is Binding.Card -> null }
    private val txtMapDia get() = when (val u = ui) { is Binding.Classic -> u.b.txtMapDia; is Binding.Card -> null }
    private val txtMapMes get() = when (val u = ui) { is Binding.Classic -> u.b.txtMapMes; is Binding.Card -> null }
    private val txtMapAnio get() = when (val u = ui) { is Binding.Classic -> u.b.txtMapAnio; is Binding.Card -> null }

    // ── Managers ─────────────────────────────────────────────────────────────
    private var mapManager: MapManager? = null
    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private lateinit var musicManager: MusicManager
    private lateinit var weatherManager: WeatherManager

    private var ultimoEstadoNoche: Boolean? = null
    private var animacionRotacion: android.animation.ObjectAnimator? = null

    // ── Reloj ────────────────────────────────────────────────────────────────
    private val handlerReloj = Handler(Looper.getMainLooper())
    private val runnableReloj = object : Runnable {
        override fun run() {
            val formato = if (prefs.getString(Prefs.Key.FORMATO_HORA, Prefs.Default.FORMATO_HORA) == "12")
                "hh:mm a" else "HH:mm"
            txtClock.text = SimpleDateFormat(formato, Locale.getDefault()).format(Date())
            comprobarModoNocheAutomatico()
            handlerReloj.postDelayed(this, 30_000)
        }
    }

    // ── Barra de progreso ────────────────────────────────────────────────────
    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressTask = object : Runnable {
        override fun run() {
            val estado = ultimoEstado
            if (estado != null && estado.duracion > 0 && musicManager.estaReproduciendo()) {
                musicProgress?.max = estado.duracion.toInt()
                musicProgress?.progress = (estado.posicion + (System.currentTimeMillis() - ultimoTimestamp))
                    .coerceAtMost(estado.duracion).toInt()
            }
            progressHandler.postDelayed(this, 1_000)
        }
    }

    private var ultimoEstado: MusicManager.MusicState? = null
    private var ultimoTimestamp = 0L
    private var modoExpandido = false

    private val speechLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val texto = result.data?.getStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_RESULTS
            )?.firstOrNull() ?: return@registerForActivityResult
            editBusqueda?.setText(texto)
            btnBuscar?.performClick()
        }
    }

    // ── GPS / velocímetro ────────────────────────────────────────────────────
    private var locationManager: LocationManager? = null
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val esKm = prefs.getString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"
            val valor = if (esKm) (location.speed * 3.6f).toInt()
            else (location.speed * 2.237f).toInt()
            actualizarVelocimetro(valor)
            mapManager?.actualizarPosicion(location)
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {
            txtVelocidad?.text = "--"
        }
    }

    // ── Modo nocturno ─────────────────────────────────────────────────────────
    private var modoNocheForzado: String
        get() = prefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE) ?: "auto"
        set(value) = prefs.edit().putString(Prefs.Key.MODO_NOCHE, value).apply()

    // ── Ciclo de vida ────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val tipo = prefs.getString(Prefs.Key.DASHBOARD_TIPO, "classic")
        android.util.Log.d("HOME", "Dashboard tipo = $tipo")

        if (tipo == "card") {
            val binding = ActivityHomeCardBinding.inflate(layoutInflater)
            ui = Binding.Card(binding)
            setContentView(binding.root)
        } else {
            val binding = ActivityHomeBinding.inflate(layoutInflater)
            ui = Binding.Classic(binding)
            setContentView(binding.root)
        }

        musicManager = MusicManager(this, this)
        weatherManager = WeatherManager(this, this)

        solicitarPermisoSiNecesario()
        ocultarBarrasSistema()
        configurarBotones()
        configurarGestoExpandir()

        handlerReloj.post(runnableReloj)
        aplicarModoNoche()
        actualizarWidgetsMapa()

        weatherManager.pedirConPrefs()

        if (tipo == "classic") {
            val mv = (ui as? Binding.Classic)?.b?.mapView
            mv?.let {
                mapManager = MapManager(this, it, prefs)
                mapManager?.inicializar()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        musicManager.iniciar()
        iniciarGPS()

        val esKm = prefs.getString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"
        txtKmh?.text = if (esKm) " km/h" else " mph"

        speedWidget?.visibility =
            if (prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)) View.VISIBLE else View.GONE

        mapManager?.reanudar()
        actualizarIconosEstado()

        val showMusic = prefs.getBoolean("show_music_widget", true)
        musicWidget?.visibility = if (showMusic) View.VISIBLE else View.GONE

        val showWidgets = prefs.getBoolean("show_android_widget", true)
        btnMapWidget1?.visibility = if (showWidgets) View.VISIBLE else View.GONE
        txtMapWidgetLabel?.visibility = if (showWidgets) View.VISIBLE else View.GONE

        aplicarFondoPantalla()
    }

    override fun onPause() {
        super.onPause()
        detenerGPS()
        mapManager?.pausar()
        capturarThumbnailDashboard()
    }

    override fun onDestroy() {
        super.onDestroy()
        musicManager.liberar()
        weatherManager.liberar()
        handlerReloj.removeCallbacks(runnableReloj)
        progressHandler.removeCallbacks(progressTask)
        detenerGPS()
        mapManager?.liberar()
        animacionRotacion?.cancel()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ocultarBarrasSistema()
    }

    // ── Listeners de managers ────────────────────────────────────────────────

    override fun onWeatherChanged(state: WeatherManager.WeatherState) {
        txtTiempoDock?.text = state.textoCorto
        txtMapTempValor?.text = "${state.temperatura}°"
        txtMapTempRango?.text = "${state.emoji} ${state.temperatura}°${state.unidad}"
    }

    override fun onMusicStateChanged(state: MusicManager.MusicState) {
        ultimoEstado = state
        ultimoTimestamp = System.currentTimeMillis()

        txtSongName?.text = state.titulo.ifEmpty { getString(R.string.sin_reproduccion) }
        txtArtistAndAlbum?.text = when {
            state.artista.isNotEmpty() && state.album.isNotEmpty() -> "${state.artista} • ${state.album}"
            state.artista.isNotEmpty() -> state.artista
            else -> ""
        }

        if (state.paqueteApp.isNotEmpty()) {
            try {
                imgAppActual?.setImageDrawable(packageManager.getApplicationIcon(state.paqueteApp))
                imgAppActual?.imageTintList = null
            } catch (_: Exception) {}
        }

        btnPlayPause?.setImageResource(
            if (state.reproduciendo) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )

        if (state.caratula != null) {
            if (imgAlbum?.tag != state.titulo) {
                imgAlbum?.setImageBitmap(state.caratula)
                imgAlbum?.tag = state.titulo
                if (modoNocheForzado != "on") aplicarFondoDinamico(state.caratula!!)
            }
        } else {
            if (imgAlbum?.tag != null) {
                imgAlbum?.setImageResource(R.drawable.ic_music_note)
                imgAlbum?.tag = null
                if (modoNocheForzado != "on") aplicarColoresDefecto()
            }
        }

        if (modoExpandido) {
            txtMiniTitulo?.text = state.titulo
            txtMiniArtista?.text = state.artista
            state.caratula?.let { imgMiniAlbum?.setImageBitmap(it) }
        }

        if (state.reproduciendo) iniciarRotacionCaratula()
        else pararRotacionCaratula()

        if (state.reproduciendo) {
            progressHandler.removeCallbacks(progressTask)
            progressHandler.post(progressTask)
        } else {
            progressHandler.removeCallbacks(progressTask)
        }
    }

    // ── GPS ──────────────────────────────────────────────────────────────────

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        if (!tienePermisoUbicacion()) return
        val lm = locationManager ?: run {
            locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
            locationManager!!
        }
        try {
            val intervalo = prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
            val distancia = prefs.getFloat(Prefs.Key.GPS_DISTANCIA_M, Prefs.Default.GPS_DISTANCIA.toFloat())
            val proveedor = when {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> return
            }
            lm.requestLocationUpdates(proveedor, intervalo, distancia, locationListener)
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun detenerGPS() {
        try { locationManager?.removeUpdates(locationListener) } catch (_: Exception) {}
    }

    private fun tienePermisoUbicacion() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

    // ── UI ───────────────────────────────────────────────────────────────────

    private fun actualizarVelocimetro(valor: Int) {
        txtVelocidad?.text = valor.toString()
        val color = when {
            valor <= 90 -> Color.parseColor("#4CAF50")
            valor <= 120 -> Color.parseColor("#FF9800")
            else -> Color.parseColor("#F44336")
        }
        txtVelocidad?.setTextColor(color)
        txtKmh?.setTextColor(color)
    }

    private fun aplicarModoNoche() {
        val esNoche = when (modoNocheForzado) {
            "on" -> true
            "off" -> false
            else -> esHoraNocturna()
        }

        if (esNoche == ultimoEstadoNoche) return
        ultimoEstadoNoche = esNoche

        if (esNoche) {
            animatedBackground?.setColores(Color.parseColor("#0D0D1A"), Color.parseColor("#050505"))
            mapOverlayNoche?.visibility = View.VISIBLE
            txtClock.setTextColor(Color.parseColor("#050505"))
            val attrs = window.attributes
            attrs.screenBrightness = 0.25f
            window.attributes = attrs
            bottomDock?.setBackgroundResource(R.drawable.bg_dock)
        } else {
            mapOverlayNoche?.visibility = View.GONE
            bottomDock?.setBackgroundColor(Color.parseColor("#1A1A1A"))
            txtClock.setTextColor(Color.WHITE)
            ultimoEstado?.caratula?.let { aplicarFondoDinamico(it) } ?: aplicarColoresDefecto()
            val attrs = window.attributes
            attrs.screenBrightness = prefs.getInt(Prefs.Key.BRILLO_VALOR, Prefs.Default.BRILLO_VALOR) / 100f
            window.attributes = attrs
            bottomDock?.setBackgroundColor(Color.parseColor("#1A1A1A"))
        }

        actualizarBotonNoche()
    }

    private fun comprobarModoNocheAutomatico() {
        if (modoNocheForzado == "auto") aplicarModoNoche()
    }

    private fun esHoraNocturna(): Boolean {
        val hora = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val ini = prefs.getInt(Prefs.Key.NOCHE_HORA_INI, Prefs.Default.NOCHE_HORA_INI)
        val fin = prefs.getInt(Prefs.Key.NOCHE_HORA_FIN, Prefs.Default.NOCHE_HORA_FIN)
        return if (ini > fin) hora >= ini || hora < fin else hora in ini until fin
    }

    private fun actualizarBotonNoche() {
        btnModoNoche?.alpha = when (modoNocheForzado) {
            "on" -> 1.0f
            "off" -> 0.4f
            else -> 0.75f
        }
    }

    private fun actualizarWidgetsMapa() {
        val cal = Calendar.getInstance()
        val locale = Locale.getDefault()
        txtMapDiaSemana?.text = SimpleDateFormat("EEE", locale).format(cal.time)
        txtMapDia?.text = cal.get(Calendar.DAY_OF_MONTH).toString()
        txtMapMes?.text = SimpleDateFormat("MMM", locale).format(cal.time)
        txtMapAnio?.text = cal.get(Calendar.YEAR).toString()
    }

    // ── Sistema ──────────────────────────────────────────────────────────────

    private fun ocultarBarrasSistema() {
        // API 30+ (minSdk = 28 así que cubrimos ambos casos)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            window.insetsController?.let { ctrl ->
                ctrl.hide(WindowInsets.Type.systemBars())
                ctrl.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_FULLSCREEN
                    )
        }
    }

    private fun actualizarIconosEstado() {
        val gpsActivo = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED &&
                (getSystemService(LOCATION_SERVICE) as LocationManager)
                    .isProviderEnabled(LocationManager.GPS_PROVIDER)

        iconGps?.imageTintList = android.content.res.ColorStateList.valueOf(
            Color.parseColor(if (gpsActivo) "#4CAF50" else "#555555")
        )

        // FIX: BluetoothAdapter.getDefaultAdapter() deprecado desde API 31
        val bt = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val btConectado = bt?.isEnabled == true &&
                bt.bondedDevices?.any { it.bondState == android.bluetooth.BluetoothDevice.BOND_BONDED } == true

        iconBluetooth?.imageTintList = android.content.res.ColorStateList.valueOf(
            Color.parseColor(if (btConectado) "#2196F3" else "#555555")
        )
    }

    private fun aplicarFondoPantalla() {
        val path = prefs.getString(Prefs.Key.WALLPAPER_PATH, null)
        if (path != null && java.io.File(path).exists()) {
            backgroundGradient?.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path))
            backgroundGradient?.background = null
        } else {
            backgroundGradient?.setImageBitmap(null)
            backgroundGradient?.setBackgroundResource(R.drawable.bg_map_gradient)
        }
    }

    private fun capturarThumbnailDashboard() {
        try {
            val rootView = window.decorView.rootView
            if (rootView.width == 0 || rootView.height == 0) return

            val escala = 0.25f
            val ancho = (rootView.width * escala).toInt()
            val alto = (rootView.height * escala).toInt()
            if (ancho == 0 || alto == 0) return

            val bitmap = Bitmap.createBitmap(ancho, alto, Bitmap.Config.RGB_565)
            val canvas = android.graphics.Canvas(bitmap)
            canvas.scale(escala, escala)
            rootView.draw(canvas)

            val file = File(filesDir, THUMBNAIL_FILE)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 60, out)
            }
            bitmap.recycle()
        } catch (_: Exception) {}
    }

    // ── Música ───────────────────────────────────────────────────────────────

    private fun configurarGestoExpandir() {
        val umbralPx = (200 * resources.displayMetrics.density).toInt()
        val detector = android.view.GestureDetector(this,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onFling(
                    e1: android.view.MotionEvent?,
                    e2: android.view.MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    val diffY = e2.y - (e1?.y ?: 0f)
                    if (musicManager.getPaqueteActivo()?.contains("spotify") != true) return false
                    if (Math.abs(diffY) < umbralPx) return false
                    alternarModoExpandido(diffY < 0)
                    return true
                }
            })
        musicWidget?.setOnTouchListener { _, event -> detector.onTouchEvent(event) }
    }

    private fun alternarModoExpandido(expandir: Boolean) {
        if (modoExpandido == expandir) return
        modoExpandido = expandir
        (musicWidget as? ViewGroup)?.let {
            android.transition.TransitionManager.beginDelayedTransition(it)
        }
        if (expandir) {
            layoutReproductorNormal?.visibility = View.GONE
            layoutMiniMusica?.visibility = View.VISIBLE
            layoutSpotifyExtra?.visibility = View.VISIBLE
            ultimoEstado?.let {
                txtMiniTitulo?.text = it.titulo
                txtMiniArtista?.text = it.artista
                it.caratula?.let { bmp -> imgMiniAlbum?.setImageBitmap(bmp) }
            }
        } else {
            layoutReproductorNormal?.visibility = View.VISIBLE
            layoutMiniMusica?.visibility = View.GONE
            layoutSpotifyExtra?.visibility = View.GONE
        }
    }

    private fun aplicarFondoDinamico(bitmap: Bitmap) {
        Palette.from(bitmap).generate { palette ->
            val colorVibrante = palette?.getVibrantColor(Color.parseColor("#1A1A2E"))
                ?: Color.parseColor("#1A1A2E")
            val colorOscuro = ajustarBrillo(colorVibrante, 0.4f)
            animatedBackground?.setColores(colorVibrante, colorOscuro)
            backgroundGradient?.setColorFilter(colorOscuro, android.graphics.PorterDuff.Mode.MULTIPLY)
            // Solo mostramos el glow cuando tenemos un color real
            albumGlowView?.setColorFilter(colorVibrante, android.graphics.PorterDuff.Mode.SRC_ATOP)
            albumGlowView?.alpha = 0.7f
            albumGlowView?.visibility = View.VISIBLE
        }
    }

    private fun aplicarColoresDefecto() {
        animatedBackground?.setColores(
            Color.parseColor("#1A1A2E"),
            Color.parseColor("#0A0A0A")
        )
        backgroundGradient?.clearColorFilter()
        // Ocultamos el glow completamente cuando no hay carátula
        albumGlowView?.visibility = View.GONE
    }

    private fun iniciarRotacionCaratula() {}
    private fun pararRotacionCaratula() {}

    private fun ajustarBrillo(color: Int, factor: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    // ── Botones ──────────────────────────────────────────────────────────────

    private fun configurarBotones() {
        btnVolverAlSelector?.setOnClickListener {
            prefs.edit().remove(Prefs.Key.SESION_ACTIVA).apply()
            startActivity(Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
            finish()
        }

        btnSelectorMusica?.setOnClickListener { mostrarSelectorMusica(it) }
        btnPlayPause?.setOnClickListener { musicManager.togglePlayPause() }
        btnNext?.setOnClickListener { musicManager.siguiente() }
        btnPrev?.setOnClickListener { musicManager.anterior() }

        btnAbrirMaps?.setOnClickListener {
            packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                ?.let { startActivity(it) }
                ?: Toast.makeText(this, "Maps no instalado", Toast.LENGTH_SHORT).show()
        }

        btnAbrirCajonApps?.setOnClickListener {
            startActivity(Intent(this, AppsActivity::class.java))
        }
        btnAjustes?.setOnClickListener {
            startActivity(Intent(this, TestMapActivity::class.java))
        }
        btnAjustesVivid?.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnModoNoche?.setOnClickListener {
            modoNocheForzado = when (modoNocheForzado) {
                "auto" -> "on"
                "on" -> "off"
                else -> "auto"
            }
            aplicarModoNoche()
            Toast.makeText(this, when (modoNocheForzado) {
                "on" -> "Modo noche activado"
                "off" -> "Modo noche desactivado"
                else -> "Modo noche automático"
            }, Toast.LENGTH_SHORT).show()
        }

        btnSpotifyLikes?.setOnClickListener { abrirUriSpotify("spotify:collection:tracks") }
        btnSpotifyPlaylists?.setOnClickListener { abrirUriSpotify("spotify:collection:playlists") }
        btnSpotifyPodcasts?.setOnClickListener { abrirUriSpotify("spotify:collection:podcasts") }
        btnSpotifyArtists?.setOnClickListener { abrirUriSpotify("spotify:collection:artists") }

        btnBuscar?.setOnClickListener {
            val consulta = editBusqueda?.text.toString()
            if (consulta.isBlank()) return@setOnClickListener
            val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            editBusqueda?.windowToken?.let { token -> imm.hideSoftInputFromWindow(token, 0) }
            mapManager?.buscar(consulta)
            btnLimpiarBusqueda?.visibility = View.VISIBLE
        }

        btnLimpiarBusqueda?.setOnClickListener {
            editBusqueda?.text?.clear()
            btnLimpiarBusqueda?.visibility = View.GONE
            mapManager?.limpiarBusqueda()
        }

        editBusqueda?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                btnBuscar?.performClick()
                true
            } else false
        }

        btnMiUbicacion?.setOnClickListener { mapManager?.centrarEnMiUbicacion() }

        btnZoomIn?.setOnClickListener {
            mapManager?.googleMap?.animateCamera(
                com.google.android.gms.maps.CameraUpdateFactory.zoomIn()
            )
        }
        btnZoomOut?.setOnClickListener {
            mapManager?.googleMap?.animateCamera(
                com.google.android.gms.maps.CameraUpdateFactory.zoomOut()
            )
        }

        btnMicrofono?.setOnClickListener {
            val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "¿A dónde vamos?")
            }
            try { speechLauncher.launch(intent) }
            catch (_: Exception) { editBusqueda?.requestFocus() }
        }

        // Activar marquee por código (no en XML)
        txtSongName?.isSelected = true
        txtArtistAndAlbum?.isSelected = true

        btnIrCasa?.setOnClickListener {
            val lat = prefs.getString(Prefs.Key.LAT_CASA, null)
            val lon = prefs.getString(Prefs.Key.LON_CASA, null)
            if (lat != null && lon != null) mapManager?.buscar("$lat,$lon")
            else Toast.makeText(this, "Configura tu casa en Ajustes", Toast.LENGTH_SHORT).show()
        }

        btnIrTrabajo?.setOnClickListener {
            val lat = prefs.getString(Prefs.Key.LAT_TRABAJO, null)
            val lon = prefs.getString(Prefs.Key.LON_TRABAJO, null)
            if (lat != null && lon != null) mapManager?.buscar("$lat,$lon")
            else Toast.makeText(this, "Configura tu trabajo en Ajustes", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mostrarSelectorMusica(anchorView: View) {
        val popupView = layoutInflater.inflate(R.layout.popup_musica, null)
        val contenedor = popupView.findViewById<LinearLayout>(R.id.menuContenedor)
        val popup = PopupWindow(
            popupView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = 20f
        }

        obtenerAppsDeMusica().forEach { pkg ->
            try {
                val appInfo = packageManager.getApplicationInfo(pkg, 0)
                val fila = layoutInflater.inflate(R.layout.item_menu_musica, contenedor, false)
                fila.findViewById<ImageView>(R.id.imgMenuApp)
                    .setImageDrawable(packageManager.getApplicationIcon(appInfo))
                fila.findViewById<TextView>(R.id.txtMenuApp).text =
                    packageManager.getApplicationLabel(appInfo).toString()
                fila.setOnClickListener {
                    musicManager.seleccionarApp(pkg)
                    popup.dismiss()
                }
                contenedor.addView(fila)
            } catch (_: Exception) {}
        }
        popup.showAsDropDown(anchorView, -200, 15)
    }

    private fun obtenerAppsDeMusica(): List<String> {
        val paquetes = mutableSetOf<String>()
        packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
            .forEach { paquetes.add(it.activityInfo.packageName) }
        packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), 0
        ).forEach { paquetes.add(it.activityInfo.packageName) }
        paquetes.remove(packageName)
        return paquetes.toList()
    }

    private fun abrirUriSpotify(uri: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).apply {
                setPackage("com.spotify.music")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Exception) {
            Toast.makeText(this, "Spotify no instalado", Toast.LENGTH_SHORT).show()
        }
    }

    private fun solicitarPermisoSiNecesario() {
        val yaPedido = prefs.getBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, false)
        if (!musicManager.tienePermisoNotificaciones() && !yaPedido) {
            prefs.edit().putBoolean(Prefs.Key.MUSICA_PERMISO_PEDIDO, true).apply()
            try {
                startActivity(
                    Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    companion object {
        const val THUMBNAIL_FILE = "dashboard_preview.jpg"
    }
}
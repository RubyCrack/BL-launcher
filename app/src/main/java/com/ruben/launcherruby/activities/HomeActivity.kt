package com.ruben.launcherruby.activities

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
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
import com.ruben.launcherruby.utils.MusicManager
import com.ruben.launcherruby.utils.Prefs
import com.ruben.launcherruby.utils.WeatherManager
import com.ruben.launcherruby.utils.MapManager
import com.ruben.launcherruby.test.TestMapActivity
import java.text.SimpleDateFormat
import java.util.*

class HomeActivity : AppCompatActivity(),
    MusicManager.MusicListener,
    WeatherManager.WeatherListener {

    private lateinit var mapManager: MapManager
    private lateinit var binding: ActivityHomeBinding
    private val prefs by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }

    private lateinit var musicManager: MusicManager
    private lateinit var weatherManager: WeatherManager

    // ── Reloj ────────────────────────────────────────────────────────────────
    private val handlerReloj = Handler(Looper.getMainLooper())
    private val runnableReloj = object : Runnable {
        override fun run() {
            val formato = if (prefs.getString(Prefs.Key.FORMATO_HORA, Prefs.Default.FORMATO_HORA) == "12")
                "hh:mm a" else "HH:mm"
            binding.txtClock.text = SimpleDateFormat(formato, Locale.getDefault()).format(Date())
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
                binding.musicProgress.max = estado.duracion.toInt()
                binding.musicProgress.progress =
                    (estado.posicion + (System.currentTimeMillis() - ultimoTimestamp))
                        .coerceAtMost(estado.duracion).toInt()
            }
            progressHandler.postDelayed(this, 1_000)
        }
    }

    private var ultimoEstado: MusicManager.MusicState? = null
    private var ultimoTimestamp = 0L
    private var modoExpandido = false

    // ── GPS / velocímetro ────────────────────────────────────────────────────
    private var locationManager: LocationManager? = null
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val esKm = prefs.getString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"
            val valor = if (esKm) (location.speed * 3.6f).toInt()
            else      (location.speed * 2.237f).toInt()
            actualizarVelocimetro(valor)
            mapManager.actualizarPosicion(location)   // ← única línea nueva
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {
            binding.txtVelocidad.text = "--"
        }
    }

    // ── Modo nocturno ─────────────────────────────────────────────────────────
    private var modoNocheForzado: String
        get()      = prefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE) ?: "auto"
        set(value) = prefs.edit().putString(Prefs.Key.MODO_NOCHE, value).apply()

    // ── Ciclo de vida ────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        musicManager   = MusicManager(this, this)
        weatherManager = WeatherManager(this, this)

        solicitarPermisoSiNecesario()
        ocultarBarrasSistema()
        configurarBotones()
        configurarGestoExpandir()

        handlerReloj.post(runnableReloj)
        progressHandler.post(progressTask)
        aplicarModoNoche()

        weatherManager.pedirConPrefs()

        mapManager = MapManager(this, binding.mapView, prefs)
        mapManager.inicializar()
    }

    override fun onResume() {
        super.onResume()
        musicManager.iniciar()
        iniciarGPS()

        // Actualizar etiqueta de unidad por si cambió en Settings
        val esKm = prefs.getString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"
        binding.txtKmh.text = if (esKm) " km/h" else " mph"

        // FIX: ID correcto del XML → speedWidget (no layoutVelocimetro)
        binding.speedWidget.visibility =
            if (prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)) View.VISIBLE else View.GONE

        mapManager.reanudar()

    }

    override fun onPause() {
        super.onPause()
        detenerGPS()
        mapManager.pausar()
    }

    override fun onDestroy() {
        super.onDestroy()
        musicManager.liberar()
        weatherManager.liberar()
        handlerReloj.removeCallbacks(runnableReloj)
        progressHandler.removeCallbacks(progressTask)
        detenerGPS()
        mapManager.liberar()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ocultarBarrasSistema()
    }

    // ── WeatherManager.WeatherListener ───────────────────────────────────────
    // FIX 1: tipo correcto → WeatherManager.WeatherState (no WeatherState suelto,
    //         que no existe en el scope de HomeActivity)
    // FIX 2: ID correcto → txtTiempoDock (el XML lo llama así, no txtTiempo)

    override fun onWeatherChanged(state: WeatherManager.WeatherState) {
        binding.txtTiempoDock.text = state.textoCorto
    }

    // ── MusicManager.MusicListener ───────────────────────────────────────────

    override fun onMusicStateChanged(state: MusicManager.MusicState) {
        ultimoEstado    = state
        ultimoTimestamp = System.currentTimeMillis()

        binding.txtSongName.text = state.titulo.ifEmpty { getString(R.string.sin_reproduccion) }
        binding.txtArtistAndAlbum.text = when {
            state.artista.isNotEmpty() && state.album.isNotEmpty() -> "${state.artista} • ${state.album}"
            state.artista.isNotEmpty() -> state.artista
            else -> ""
        }

        if (state.paqueteApp.isNotEmpty()) {
            try {
                binding.imgAppActual.setImageDrawable(
                    packageManager.getApplicationIcon(state.paqueteApp)
                )
                binding.imgAppActual.imageTintList = null
            } catch (_: Exception) {}
        }

        binding.btnPlayPause.setImageResource(
            if (state.reproduciendo) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )

        if (state.caratula != null) {
            binding.imgAlbum.setImageBitmap(state.caratula)
            if (modoNocheForzado != "on") aplicarFondoDinamico(state.caratula)
        } else {
            binding.imgAlbum.setImageResource(R.drawable.ic_music_note)
            if (modoNocheForzado != "on") aplicarColoresDefecto()
        }

        if (modoExpandido) {
            binding.txtMiniTitulo.text  = state.titulo
            binding.txtMiniArtista.text = state.artista
            state.caratula?.let { binding.imgMiniAlbum.setImageBitmap(it) }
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
            // Intervalo y distancia configurables desde SettingsActivity
            val intervalo = prefs.getLong(
                Prefs.Key.GPS_INTERVALO_MS,
                Prefs.Default.GPS_INTERVALO
            )
            val distancia = prefs.getFloat(
                Prefs.Key.GPS_DISTANCIA_M,
                Prefs.Default.GPS_DISTANCIA.toFloat()
            )
            val proveedor = when {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER)     -> LocationManager.GPS_PROVIDER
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

    private fun actualizarVelocimetro(valor: Int) {
        binding.txtVelocidad.text = valor.toString()
        val color = when {
            valor <= 90  -> Color.parseColor("#4CAF50")
            valor <= 120 -> Color.parseColor("#FF9800")
            else         -> Color.parseColor("#F44336")
        }
        binding.txtVelocidad.setTextColor(color)
        binding.txtKmh.setTextColor(color)
    }

    // ── Modo nocturno ────────────────────────────────────────────────────────

    private fun aplicarModoNoche() {
        val esNoche = when (modoNocheForzado) {
            "on"  -> true
            "off" -> false
            else  -> esHoraNocturna()
        }

        if (esNoche) {
            binding.animatedBackground.setColores(
                Color.parseColor("#0D0D1A"),
                Color.parseColor("#050505")
            )
            binding.mapOverlayNoche.visibility = View.VISIBLE
            binding.bottomDock.setBackgroundColor(Color.parseColor("#0D0D0D"))
            binding.txtClock.setTextColor(Color.parseColor("#666666"))
            val attrs = window.attributes
            attrs.screenBrightness = 0.25f
            window.attributes = attrs
        } else {
            binding.mapOverlayNoche.visibility = View.GONE
            binding.bottomDock.setBackgroundColor(Color.parseColor("#1A1A1A"))
            binding.txtClock.setTextColor(Color.WHITE)
            ultimoEstado?.caratula?.let { aplicarFondoDinamico(it) } ?: aplicarColoresDefecto()
            val attrs = window.attributes
            attrs.screenBrightness =
                prefs.getInt(Prefs.Key.BRILLO_VALOR, Prefs.Default.BRILLO_VALOR) / 100f
            window.attributes = attrs
        }

        actualizarBotonNoche()
    }

    private fun comprobarModoNocheAutomatico() {
        if (modoNocheForzado == "auto") aplicarModoNoche()
    }

    private fun esHoraNocturna(): Boolean {
        val hora = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val ini  = prefs.getInt(Prefs.Key.NOCHE_HORA_INI, Prefs.Default.NOCHE_HORA_INI)
        val fin  = prefs.getInt(Prefs.Key.NOCHE_HORA_FIN, Prefs.Default.NOCHE_HORA_FIN)
        // Correcto para rangos que cruzan medianoche (ej. 21:00 → 07:00)
        return if (ini > fin) hora >= ini || hora < fin
        else           hora in ini until fin
    }

    private fun actualizarBotonNoche() {
        // alpha visual: lleno=on, apagado=off, intermedio=auto
        binding.btnModoNoche.alpha = when (modoNocheForzado) {
            "on"  -> 1.0f
            "off" -> 0.4f
            else  -> 0.75f
        }
    }

    // ── UI ───────────────────────────────────────────────────────────────────

    private fun configurarBotones() {
        binding.btnVolverAlSelector.setOnClickListener {
            prefs.edit().remove(Prefs.Key.SESION_ACTIVA).apply()
            startActivity(Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
            finish()
        }

        binding.btnSelectorMusica.setOnClickListener { mostrarSelectorMusica(it) }
        binding.btnPlayPause.setOnClickListener      { musicManager.togglePlayPause() }
        binding.btnNext.setOnClickListener           { musicManager.siguiente() }
        binding.btnPrev.setOnClickListener           { musicManager.anterior() }

        binding.btnAbrirMaps.setOnClickListener {
            packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                ?.let { startActivity(it) }
                ?: Toast.makeText(this, "Maps no instalado", Toast.LENGTH_SHORT).show()
        }

        binding.btnAbrirCajonApps.setOnClickListener {
            startActivity(Intent(this, AppsActivity::class.java))
        }

        // FIX: btnAjustes existía en el XML sin listener → abre AdminActivity
        binding.btnAjustes.setOnClickListener {
            startActivity(Intent(this, TestMapActivity::class.java))
        }

        // btnAjustesVivid → SettingsActivity (brillo, modo noche, unidades, etc.)
        binding.btnAjustesVivid.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // Modo nocturno cíclico: auto → on → off → auto
        binding.btnModoNoche.setOnClickListener {
            modoNocheForzado = when (modoNocheForzado) {
                "auto" -> "on"
                "on"   -> "off"
                else   -> "auto"
            }
            aplicarModoNoche()
            Toast.makeText(this, when (modoNocheForzado) {
                "on"  -> "Modo noche activado"
                "off" -> "Modo noche desactivado"
                else  -> "Modo noche automático"
            }, Toast.LENGTH_SHORT).show()
        }

        binding.btnSpotifyLikes.setOnClickListener    { abrirUriSpotify("spotify:collection:tracks") }
        binding.btnSpotifyPlaylists.setOnClickListener { abrirUriSpotify("spotify:collection:playlists") }
        binding.btnSpotifyPodcasts.setOnClickListener  { abrirUriSpotify("spotify:collection:podcasts") }

        // ── Buscador de mapa ─────────────────────────────────────────────────────

        binding.btnBuscar.setOnClickListener {
            val consulta = binding.editBusqueda.text.toString()
            if (consulta.isBlank()) return@setOnClickListener

            // Ocultar teclado
            val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(binding.editBusqueda.windowToken, 0)

            mapManager.buscar(consulta, object : MapManager.BusquedaListener {
                override fun onResultadoEncontrado(nombre: String) {
                    binding.btnLimpiarBusqueda.visibility = View.VISIBLE
                    Toast.makeText(this@HomeActivity, "→ $nombre", Toast.LENGTH_SHORT).show()
                }
                override fun onSinResultados() {
                    Toast.makeText(this@HomeActivity, "Sin resultados", Toast.LENGTH_SHORT).show()
                }
                override fun onErrorBusqueda() {
                    Toast.makeText(this@HomeActivity, "Error de conexión", Toast.LENGTH_SHORT).show()
                }
            })
        }

    // Limpiar búsqueda y volver a seguir al coche
        binding.btnLimpiarBusqueda.setOnClickListener {
            binding.editBusqueda.text.clear()
            binding.btnLimpiarBusqueda.visibility = View.GONE
            mapManager.limpiarBusqueda()
        }

    // Buscar también al pulsar "Buscar" en el teclado
        binding.editBusqueda.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                binding.btnBuscar.performClick()
                true
            } else false
        }

    }

    private fun mostrarSelectorMusica(anchorView: View) {
        val popupView  = layoutInflater.inflate(R.layout.popup_musica, null)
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
                val fila    = layoutInflater.inflate(R.layout.item_menu_musica, contenedor, false)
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

    private fun configurarGestoExpandir() {
        val umbralPx = (200 * resources.displayMetrics.density).toInt()
        val detector = android.view.GestureDetector(this,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onFling(
                    e1: android.view.MotionEvent?, e2: android.view.MotionEvent,
                    velocityX: Float, velocityY: Float
                ): Boolean {
                    val diffY = e2.y - (e1?.y ?: 0f)
                    if (musicManager.getPaqueteActivo()?.contains("spotify") != true) return false
                    if (Math.abs(diffY) < umbralPx) return false
                    alternarModoExpandido(diffY < 0)
                    return true
                }
            })
        binding.musicWidget.setOnTouchListener { _, event -> detector.onTouchEvent(event) }
    }

    private fun alternarModoExpandido(expandir: Boolean) {
        if (modoExpandido == expandir) return
        modoExpandido = expandir
        android.transition.TransitionManager.beginDelayedTransition(binding.musicWidget as ViewGroup)
        if (expandir) {
            binding.layoutReproductorNormal.visibility = View.GONE
            binding.layoutMiniMusica.visibility        = View.VISIBLE
            binding.layoutSpotifyExtra.visibility      = View.VISIBLE
            ultimoEstado?.let {
                binding.txtMiniTitulo.text  = it.titulo
                binding.txtMiniArtista.text = it.artista
                it.caratula?.let { bmp -> binding.imgMiniAlbum.setImageBitmap(bmp) }
            }
        } else {
            binding.layoutReproductorNormal.visibility = View.VISIBLE
            binding.layoutMiniMusica.visibility        = View.GONE
            binding.layoutSpotifyExtra.visibility      = View.GONE
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun aplicarFondoDinamico(bitmap: android.graphics.Bitmap) {
        Palette.from(bitmap).generate { palette ->
            val colorVibrante = palette?.getVibrantColor(Color.parseColor("#1A1A2E"))
                ?: Color.parseColor("#1A1A2E")
            binding.animatedBackground.setColores(colorVibrante, ajustarBrillo(colorVibrante, 0.2f))
        }
    }

    private fun aplicarColoresDefecto() {
        binding.animatedBackground.setColores(
            Color.parseColor("#1A1A2E"),
            Color.parseColor("#0A0A0A")
        )
    }

    private fun ajustarBrillo(color: Int, factor: Float) = Color.argb(
        Color.alpha(color),
        (Color.red(color)   * factor).toInt().coerceIn(0, 255),
        (Color.green(color) * factor).toInt().coerceIn(0, 255),
        (Color.blue(color)  * factor).toInt().coerceIn(0, 255)
    )

    private fun obtenerAppsDeMusica(): List<String> {
        val paquetes = mutableSetOf<String>()
        packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
            .forEach { paquetes.add(it.activityInfo.packageName) }
        packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), 0)
            .forEach { paquetes.add(it.activityInfo.packageName) }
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
        if (!musicManager.tienePermisoNotificaciones()) {
            try {
                startActivity(
                    Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                Toast.makeText(this,
                    "Activa el permiso de notificaciones para ver la música",
                    Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun ocultarBarrasSistema() {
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
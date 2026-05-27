package com.ruben.launcherruby.activities

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Outline
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityMainBinding
import com.ruben.launcherruby.utils.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences

    private var animando = false
    private var tts: TextToSpeech? = null
    private var respirandoActivo = false
    private var animadorRespiracion: android.animation.ObjectAnimator? = null

    // FIX: SimpleDateFormat se creaba en cada llamada a actualizarSaludo() (cada onResume).
    // Son objetos pesados con tablas de localización internas — se instancian una sola vez.
    private val fmtDiaSemana by lazy { SimpleDateFormat("EEEE", Locale.getDefault()) }
    private val fmtMes       by lazy { SimpleDateFormat("MMMM", Locale.getDefault()) }

    private var locationManager: LocationManager? = null
    private lateinit var musicManager: MusicManager
    private lateinit var weatherManager: WeatherManager

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val velocidad = (location.speed * 3.6).toInt()
            if (::binding.isInitialized) binding.txtVelocidad.text = velocidad.toString()
        }
        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(p0: String?, p1: Int, p2: Bundle?) {
            // Deprecated in API 29, but still required for implementation in API 28
        }
        override fun onProviderEnabled(p0: String) {
            // No action needed when provider is enabled
        }
        override fun onProviderDisabled(p0: String) {
            // No action needed when provider is disabled
        }
    }

    private val pedirPermisoGPS: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val granted = results.values.all { it }
            if (granted) iniciarGPS()
            else AlertUtils.show(this, getString(R.string.permiso_gps_denegado))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_LauncherRuby)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)

        // ── LÓGICA DE SESIÓN ──────────────────────────────────────────────
        val tieneHome       = intent?.hasCategory(Intent.CATEGORY_HOME)     == true
        val tieneLauncher   = intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true
        val esAccionMain    = intent?.action == Intent.ACTION_MAIN
        val sesion          = prefs.getString(Prefs.Key.SESION_ACTIVA, null)
        val sesionConfirmada = prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false)

        // Caso 0: El usuario abrió la app DESDE EL CAJÓN de apps.
        // Condición estricta: CATEGORY_LAUNCHER presente pero SIN CATEGORY_HOME.
        // Cuando viene del botón Home físico, el sistema incluye CATEGORY_HOME
        // (con o sin CATEGORY_LAUNCHER según la ROM). Esta distinción es la clave
        // para no borrar la sesión cuando el usuario simplemente pulsa Home
        // estando en Spotify o cualquier otra app.
        if (esAccionMain && tieneLauncher && !tieneHome) {
            prefs.edit()
                .remove(Prefs.Key.SESION_ACTIVA)
                .remove(Prefs.Key.SESION_CONFIRMADA)
                .apply()
            inflarUI()
            return
        }

        // Caso 1: Botón Home del sistema. Redirigimos directo al launcher del perfil.
        if (tieneHome && sesion != null) {
            lanzarLauncherDePerfil(sesion)
            return
        }

        // Caso 2: Sesión recién confirmada — el usuario acaba de elegir perfil.
        // IMPORTANTE: leer sesionConfirmada ANTES de borrarlo de prefs.
        if (sesionConfirmada) {
            prefs.edit().remove(Prefs.Key.SESION_CONFIRMADA).apply()
            if (sesion != null) {
                lanzarLauncherDePerfil(sesion)
                return
            }
        }

        // Caso 3: Cold start real, reset, o sesión nula. Mostrar selector.
        inflarUI()
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        window.ocultarBarrasSistema()
        animando = false
        restaurarEstadoVisual()
        cargarDatos()
        actualizarSaludo()
        aplicarTemaGlobal()

        if (::musicManager.isInitialized) musicManager.iniciar()
        if (::weatherManager.isInitialized) weatherManager.pedirConPrefs()
    }

    override fun onPause() {
        super.onPause()
        try {
            locationManager?.removeUpdates(locationListener)
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error removiendo updates GPS: ${e.message}")
        }
    }

    private fun observarFlujosDeDatos() {
        lifecycleScope.launch {
            musicManager.state.collectLatest { state ->
                onMusicStateChanged(state)
            }
        }
        lifecycleScope.launch {
            weatherManager.state.collectLatest { state ->
                onWeatherChanged(state)
            }
        }
    }

    override fun onDestroy() {
        if (::musicManager.isInitialized)   musicManager.liberar()
        if (::weatherManager.isInitialized) weatherManager.liberar()
        try {
            locationManager?.removeUpdates(locationListener)
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error destruyendo GPS: ${e.message}")
        }

        // FIX LEAK: stop() y shutdown() son obligatorios para liberar el ServiceConnection del TTS
        tts?.let {
            try {
                it.stop()
                it.shutdown()
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "Error liberando TTS: ${e.message}")
            } finally {
                tts = null
            }
        }

        super.onDestroy()
    }

    private fun onWeatherChanged(state: WeatherManager.WeatherState) {
        if (::binding.isInitialized) {
            binding.txtTiempo.text = "🌍 ${state.textoCorto}"
        }
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        if (!::binding.isInitialized) return
        if (state.titulo.isNotEmpty()) {
            val texto = if (state.artista.isNotEmpty()) "${state.artista} - ${state.titulo}"
            else state.titulo
            binding.txtCancion.text = texto
        } else {
            binding.txtCancion.text = getString(R.string.esperando_musica)
        }

        when {
            state.paqueteApp.contains("deezer")  -> binding.iconoMusica.setImageResource(R.drawable.ic_deezer)
            state.paqueteApp.contains("spotify") -> binding.iconoMusica.setImageResource(R.drawable.ic_spotify)
            state.paqueteApp.isNotEmpty() -> {
                try {
                    val icono = packageManager.getApplicationIcon(state.paqueteApp)
                    binding.iconoMusica.setImageDrawable(icono)
                    binding.iconoMusica.imageTintList = null  // quitar tint para que se vea el color real del icono
                } catch (_: Exception) {
                    binding.iconoMusica.setImageResource(android.R.drawable.ic_media_play)
                }
            }
        }
    }

    private fun inflarUI() {
        binding        = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // CHANGED: Evitar doble inicialización si inflarUI se llama repetidamente por fallos en el lanzamiento
        if (!::musicManager.isInitialized) {
            musicManager   = MusicManager(this)
            weatherManager = WeatherManager(this)
            observarFlujosDeDatos()
        }

        // OPT: Diferir TTS para no retrasar el inflado de la UI inicial
        binding.root.post { iniciarTTS() }

        solicitarOIniciarGPS()
        weatherManager.pedirConPrefs()
        configurarUI()
        binding.txtCancion.isSelected = true
    }

    private fun actualizarSaludo() {
        val hora = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val saludo = when (hora) {
            in 6..12 -> getString(R.string.saludo_manana)
            in 13..20 -> getString(R.string.saludo_tarde)
            else -> getString(R.string.saludo_noche)
        }
        binding.txtSaludo.text = "$saludo,"

        val cal = Calendar.getInstance()
        val diaSemana = fmtDiaSemana.format(cal.time)
        val diaMes = cal.get(Calendar.DAY_OF_MONTH)
        val mes = fmtMes.format(cal.time)
        binding.fecha.text = "$diaSemana, $diaMes $mes"
    }

    private fun aplicarTemaGlobal() {
        val tema = prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)

        // Vistas de acento en MainActivity (Velocidad y Clima)
        val accentViews = listOf(binding.txtVelocidad, binding.txtTiempo)

        ThemeManager.applyTheme(tema, binding.animatedBgMain, binding.backgroundGradient, accentViews)
    }

    private fun configurarUI() {
        val redondeo = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
        }
        binding.imgPerfilPapa.outlineProvider = redondeo
        binding.imgPerfilPapa.clipToOutline   = true
        binding.imgPerfilRuben.outlineProvider = redondeo
        binding.imgPerfilRuben.clipToOutline   = true

        binding.btnPapa.setOnClickListener {
            if (!animando) animarSeleccion(it, binding.btnRuben, binding.glowPapa, "PAPA")
        }
        binding.btnRuben.setOnClickListener {
            if (!animando) animarSeleccion(it, binding.btnPapa, binding.glowRuben, "RUBEN")
        }

        binding.iconoMusica.setOnClickListener { musicManager.togglePlayPause() }
        binding.btnMusicaAnterior.setOnClickListener { musicManager.anterior() }
        binding.btnMusicaSiguiente.setOnClickListener { musicManager.siguiente() }

        binding.adminPerfiles.setOnClickListener {
            startActivity(Intent(this, AdminActivity::class.java))
        }

        binding.btnConfiguracion.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Back press is disabled in the launcher selection screen to prevent accidental exit
            }
        })

        ejecutarAnimacionEntrada()
    }

    private fun restaurarEstadoVisual() {
        binding.btnPapa.apply { alpha = 1f; scaleX = 1f; scaleY = 1f; translationX = 0f }
        binding.btnRuben.apply { alpha = 1f; scaleX = 1f; scaleY = 1f; translationX = 0f }
        binding.glowPapa.alpha = 0f
        binding.glowRuben.alpha = 0f
        binding.bloqueInfo.alpha = 1f
        binding.bloqueInfo.translationY = 0f
        binding.txtSaludo.alpha = 1f
        binding.reloj.alpha = 1f
        binding.fecha.alpha = 1f
        binding.widgetMusica.alpha = 1f
        binding.widgetMusica.translationY = 0f
        pararRespiracion()
    }

    private fun ejecutarAnimacionEntrada() {
        // Solo animar los elementos principales, sin solapar todo
        binding.btnPapa.translationX  = -300f; binding.btnPapa.alpha  = 0f
        binding.btnRuben.translationX =  300f; binding.btnRuben.alpha = 0f

        binding.btnPapa.animate().translationX(0f).alpha(1f).setDuration(500).start()
        binding.btnRuben.animate().translationX(0f).alpha(1f).setDuration(500).setStartDelay(80).start()

        // El resto aparece directamente, sin animar (el usuario no los mira al seleccionar perfil)
        binding.txtSaludo.alpha   = 1f
        binding.reloj.alpha       = 1f
        binding.fecha.alpha       = 1f
        binding.widgetMusica.alpha = 1f
        binding.widgetMusica.translationY = 0f

        iniciarRespiracion()
    }

    private fun iniciarRespiracion() {
        if (isDestroyed || isFinishing || respirandoActivo) return
        respirandoActivo = true
        animadorRespiracion = android.animation.ObjectAnimator.ofPropertyValuesHolder(
            binding.contenedorPerfiles,
            android.animation.PropertyValuesHolder.ofFloat("scaleX", 1f, 1.025f),
            android.animation.PropertyValuesHolder.ofFloat("scaleY", 1f, 1.025f)
        ).apply {
            duration      = 4000L
            repeatCount   = android.animation.ObjectAnimator.INFINITE
            repeatMode    = android.animation.ObjectAnimator.REVERSE
            interpolator  = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun pararRespiracion() {
        respirandoActivo = false
        animadorRespiracion?.cancel()
        animadorRespiracion = null
        binding.contenedorPerfiles.scaleX = 1f
        binding.contenedorPerfiles.scaleY = 1f
    }

    private fun animarSeleccion(vElegida: View, vOculta: View, glow: ImageView, perfil: String) {
        animando = true
        pararRespiracion()
        glow.animate().alpha(0.8f).setDuration(300).start()

        vOculta.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(400).start()
        vElegida.animate().scaleX(1.15f).scaleY(1.15f).setDuration(500).withEndAction {
            ejecutarLanzamiento(perfil)
        }.start()

        val textHablar = if (perfil == "PAPA") getString(R.string.hola_papa) else getString(R.string.hola_ruben)
        hablar(textHablar)
    }

    private fun ejecutarLanzamiento(perfil: String) {
        prefs.edit()
            .putString(Prefs.Key.SESION_ACTIVA, perfil)
            .putBoolean(Prefs.Key.SESION_CONFIRMADA, true)
            .apply()
        lanzarLauncherDePerfil(perfil)
    }

    private fun lanzarLauncherDePerfil(perfil: String) {
        val clavePackage = when (perfil) {
            "PAPA"  -> Prefs.Key.PKG_PAPA
            "RUBEN" -> Prefs.Key.PKG_RUBEN
            else    -> Prefs.Key.PKG_PAPA
        }

        val paquete = prefs.getString(clavePackage, null)

        if (paquete == packageName || paquete.isNullOrEmpty()) {
            lanzarHomeInterno()
            return
        }

        val intent = packageManager.getLaunchIntentForPackage(paquete)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(intent)
            finish()
        } else {
            manejarAppNoEncontrada(paquete)
        }
    }

    private fun lanzarHomeInterno() {
        val intent = Intent(this, HomeActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(intent)
        finish()
    }

    private fun manejarAppNoEncontrada(paquete: String) {
        AlertUtils.show(this, getString(R.string.app_no_instalada, paquete))
        prefs.edit().remove(Prefs.Key.SESION_ACTIVA).remove(Prefs.Key.SESION_CONFIRMADA).apply()
        animando = false
        if (!::binding.isInitialized) inflarUI()
    }

    private fun solicitarOIniciarGPS() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            iniciarGPS()
        else pedirPermisoGPS.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        val lm = locationManager ?: (getSystemService(LOCATION_SERVICE) as LocationManager).also { locationManager = it }
        val proveedor = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        }

        if (proveedor != null) {
            lm.removeUpdates(locationListener)
            lm.requestLocationUpdates(proveedor, 5000L, 5f, locationListener)
        }
    }

    private fun iniciarTTS() {
        // FIX: TextToSpeech registra un ServiceConnection internamente y llama al
        // listener desde el Main thread. Meterlo en Dispatchers.IO no aporta nada
        // y puede dejar el ServiceConnection colgado si la coroutine se cancela
        // antes de que el sistema invoque el callback. Se inicializa directamente
        // en Main; el propio sistema gestiona la conexión asíncrona al motor TTS.
        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("es", "ES")
            }
        }
    }

    private fun hablar(texto: String) {
        tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, null)
    }

    private fun cargarDatos() {
        binding.txtNombrePapa.text  = prefs.getString(Prefs.Key.NOMBRE_PAPA,  getString(R.string.nombre_papa_default))
        binding.txtNombreRuben.text = prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(R.string.nombre_ruben_default))
        cargarFotoLocal(prefs.getString(Prefs.Key.FOTO_PAPA, null),  binding.imgPerfilPapa)
        cargarFotoLocal(prefs.getString(Prefs.Key.FOTO_RUBEN, null), binding.imgPerfilRuben)
    }

    private fun cargarFotoLocal(path: String?, imageView: ImageView) {
        if (path != null && File(path).exists()) {
            lifecycleScope.launch {
                val bmp = withContext(DispatcherProvider.io) {
                    // OPT: Usar inSampleSize para decodificar una versión pequeña si el original es muy grande
                    val options = android.graphics.BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                        android.graphics.BitmapFactory.decodeFile(path, this)
                        // Si es mayor de 256px, escalamos
                        inSampleSize = if (outWidth > 256) outWidth / 256 else 1
                        inJustDecodeBounds = false
                        // Optimizar para RAM
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    }
                    android.graphics.BitmapFactory.decodeFile(path, options)
                }

                if (!isDestroyed) {
                    imageView.setImageBitmap(bmp)
                } else {
                    bmp?.recycle()
                }
            }
        } else {
            imageView.setImageResource(R.drawable.ic_sidebar_user)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }
}
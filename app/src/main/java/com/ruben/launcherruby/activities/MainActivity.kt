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
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences

    private var animando = false
    private var tts: TextToSpeech? = null
    private var respirandoActivo = false

    private var locationManager: LocationManager? = null
    private lateinit var musicManager: MusicManager
    private lateinit var weatherManager: WeatherManager

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val velocidad = (location.speed * 3.6).toInt()
            if (::binding.isInitialized) binding.txtVelocidad.text = velocidad.toString()
        }
        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(p0: String?, p1: Int, p2: Bundle?) {}
        override fun onProviderEnabled(p0: String) {}
        override fun onProviderDisabled(p0: String) {}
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

        // ── LÓGICA DE SESIÓN REAL ACTUALIZADA ─────────────────────────────
        val vieneDeHome      = intent?.hasCategory(Intent.CATEGORY_HOME) == true
        val esLauncherIcono  = intent?.action == Intent.ACTION_MAIN && intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true
        val sesion           = prefs.getString(Prefs.Key.SESION_ACTIVA, null)
        val sesionConfirmada = prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false)

        if (sesionConfirmada) {
            prefs.edit().remove(Prefs.Key.SESION_CONFIRMADA).apply()
        }

        // Caso 0: Si viene desde el icono del launcher, SIEMPRE mostramos selección.
        // Esto permite cambiar de perfil sin matar la app.
        if (esLauncherIcono) {
            inflarUI()
            return
        }

        // Caso 1: Botón Home del sistema pulsado. Redirigimos si hay sesión.
        if (sesion != null && vieneDeHome) {
            lanzarLauncherDePerfil(sesion)
            return
        }

        // Caso 2: Sesión recién confirmada (acaba de elegir perfil)
        if (sesion != null && sesionConfirmada) {
            lanzarLauncherDePerfil(sesion)
            return
        }

        // Caso 3: Cold Start real o reset.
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
        try { locationManager?.removeUpdates(locationListener) } catch (_: Exception) {}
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
        try { locationManager?.removeUpdates(locationListener) } catch (_: Exception) {}
        tts?.shutdown()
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

        iniciarTTS()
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

        // Actualizar Fecha
        val cal = Calendar.getInstance()
        val locale = Locale.getDefault()
        val diaSemana = SimpleDateFormat("EEEE", locale).format(cal.time)
        val diaMes = cal.get(Calendar.DAY_OF_MONTH)
        val mes = SimpleDateFormat("MMMM", locale).format(cal.time)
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
            override fun handleOnBackPressed() {}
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
        binding.btnPapa.translationX = -300f;  binding.btnPapa.alpha = 0f
        binding.btnRuben.translationX = 300f; binding.btnRuben.alpha = 0f
        binding.txtSaludo.alpha = 0f; binding.reloj.alpha = 0f; binding.fecha.alpha = 0f
        binding.widgetMusica.alpha = 0f; binding.widgetMusica.translationY = 50f

        binding.btnPapa.animate().translationX(0f).alpha(1f).setDuration(800).setStartDelay(200).start()
        binding.btnRuben.animate().translationX(0f).alpha(1f).setDuration(800).setStartDelay(300).start()

        binding.txtSaludo.animate().alpha(1f).setDuration(1000).start()
        binding.reloj.animate().alpha(1f).setDuration(1000).setStartDelay(100).start()
        binding.fecha.animate().alpha(1f).setDuration(1000).setStartDelay(200).start()
        
        binding.widgetMusica.animate().alpha(1f).translationY(0f).setDuration(800).setStartDelay(500).start()
        
        iniciarRespiracion()
    }

    private fun iniciarRespiracion() {
        if (isDestroyed || isFinishing) return
        // CHANGED: Flag para evitar que se acumulen múltiples hilos de animación recursiva
        if (respirandoActivo) return
        
        respirandoActivo = true
        binding.contenedorPerfiles.animate()
            .scaleX(1.025f).scaleY(1.025f)
            .setDuration(4000)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction { 
                if (isDestroyed || isFinishing) {
                    respirandoActivo = false
                    return@withEndAction
                }
                binding.contenedorPerfiles.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(4000)
                    .withEndAction { 
                        respirandoActivo = false
                        iniciarRespiracion() 
                    }
                    .start()
            }.start()
    }

    private fun pararRespiracion() {
        // CHANGED: Limpieza del flag al detener la animación
        respirandoActivo = false
        binding.contenedorPerfiles.animate().cancel()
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
            val intent = Intent(this, HomeActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(intent)
            finish()
            return
        }

        val intent = packageManager.getLaunchIntentForPackage(paquete)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(intent)
            finish()
        } else {
            AlertUtils.show(this, getString(R.string.app_no_instalada, paquete))
            prefs.edit().remove(Prefs.Key.SESION_ACTIVA).remove(Prefs.Key.SESION_CONFIRMADA).apply()
            animando = false
            if (!::binding.isInitialized) inflarUI()
        }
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
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) tts?.language = Locale("es", "ES")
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
            imageView.setImageURI(android.net.Uri.fromFile(File(path)))
        } else {
            imageView.setImageResource(R.drawable.ic_sidebar_user)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }
}
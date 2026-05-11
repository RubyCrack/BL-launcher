package com.ruben.launcherruby.activities

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Outline
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityMainBinding
import com.ruben.launcherruby.utils.MusicManager
import com.ruben.launcherruby.utils.Prefs
import com.ruben.launcherruby.utils.WeatherManager
import java.io.File
import java.util.Locale

@Suppress("DEPRECATION")
class MainActivity : AppCompatActivity(),
    MusicManager.MusicListener,
    WeatherManager.WeatherListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences

    private var animando = false
    private var tts: TextToSpeech? = null

    private lateinit var locationManager: LocationManager
    private lateinit var musicManager: MusicManager
    private lateinit var weatherManager: WeatherManager

    // ── Permisos ─────────────────────────────────────────────────────────────

    private val pedirPermisoGPS = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permisos ->
        val concedido = permisos[Manifest.permission.ACCESS_FINE_LOCATION] == true
                || permisos[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (concedido) iniciarGPS()
        else Toast.makeText(this, "Permiso de GPS denegado", Toast.LENGTH_SHORT).show()
    }

    // ── Ciclo de vida ────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_LauncherRuby)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)

        // ── LÓGICA DE SESIÓN ─────────────────────────────────────────────────
        val vieneDeHome     = intent?.hasCategory(Intent.CATEGORY_HOME) == true
        val sesion          = prefs.getString(Prefs.Key.SESION_ACTIVA, null)
        val sesionConfirmada = prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false)

        if (sesionConfirmada) {
            prefs.edit().remove(Prefs.Key.SESION_CONFIRMADA).apply()
        }

        if (vieneDeHome && sesion != null && sesionConfirmada) {
            lanzarLauncherDePerfil(sesion)
            return
        }

        if (!vieneDeHome) {
            prefs.edit().remove(Prefs.Key.SESION_ACTIVA).apply()
        }

        inflarUI()
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        ocultarBarrasSistema()
        animando = false
        restaurarEstadoVisual()
        cargarDatos()

        // 🔥 ESCUDOS AÑADIDOS: Solo iniciamos los managers si existen, evitando crasheos
        if (::musicManager.isInitialized) musicManager.iniciar()
        if (::weatherManager.isInitialized) weatherManager.pedirConPrefs()
    }

    override fun onDestroy() {
        if (::musicManager.isInitialized)   musicManager.liberar()
        if (::weatherManager.isInitialized) weatherManager.liberar()
        tts?.shutdown()
        super.onDestroy()
    }

    // ── WeatherManager.WeatherListener ───────────────────────────────────────

    override fun onWeatherChanged(state: WeatherManager.WeatherState) {
        if (::binding.isInitialized) {
            binding.txtTiempo.text = state.textoCorto
        }
    }

    // ── MusicManager.MusicListener ───────────────────────────────────────────

    override fun onMusicStateChanged(state: MusicManager.MusicState) {
        if (!::binding.isInitialized) return
        if (state.titulo.isNotEmpty()) {
            val texto = if (state.artista.isNotEmpty()) "${state.artista} - ${state.titulo}"
            else state.titulo
            binding.txtCancion.text = texto
        }
        when {
            state.paqueteApp.contains("deezer")  -> binding.iconoMusica.setImageResource(R.drawable.ic_deezer)
            state.paqueteApp.contains("spotify") -> binding.iconoMusica.setImageResource(R.drawable.ic_spotify)
            state.paqueteApp.isNotEmpty()        -> binding.iconoMusica.setImageResource(android.R.drawable.ic_media_play)
        }
    }

    // ── Helpers de inicialización ─────────────────────────────────────────────

    private fun inflarUI() {
        binding        = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        musicManager   = MusicManager(this, this)
        weatherManager = WeatherManager(this, this)

        iniciarTTS()
        solicitarOIniciarGPS()
        weatherManager.pedirConPrefs()
        configurarUI()
    }

    // ── UI ───────────────────────────────────────────────────────────────────

    private fun configurarUI() {
        listOf(binding.framePapa, binding.frameRuben).forEach { vista ->
            vista.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            vista.clipToOutline = true
        }

        cargarDatos()

        binding.adminPerfiles.setOnClickListener {
            if (!animando) startActivity(Intent(this, AdminActivity::class.java))
        }

        binding.btnPapa.setOnClickListener {
            if (!animando) {
                hablar("Bienvenido Perfil 1")
                animarSeleccion(it, binding.btnRuben, binding.glowPapa, "PAPA")
            }
        }

        binding.btnRuben.setOnClickListener {
            if (!animando) {
                hablar("Bienvenido Rubén")
                animarSeleccion(it, binding.btnPapa, binding.glowRuben, "RUBEN")
            }
        }

        binding.btnConfiguracion.setOnClickListener {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.error_generic), Toast.LENGTH_SHORT).show()
            }
        }

        binding.iconoMusica.setOnClickListener {
            musicManager.togglePlayPause()
            it.animate().scaleX(0.8f).scaleY(0.8f).setDuration(100).withEndAction {
                it.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
            }.start()
        }
        binding.btnMusicaSiguiente.setOnClickListener { musicManager.siguiente() }
        binding.btnMusicaAnterior.setOnClickListener  { musicManager.anterior() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })

        ejecutarAnimacionEntrada()
    }

    private fun restaurarEstadoVisual() {
        listOf(binding.glowPapa, binding.glowRuben).forEach {
            it.alpha = 0f; it.scaleX = 0.5f; it.scaleY = 0.5f
            it.translationX = 0f; it.translationY = 0f
        }
        listOf(binding.btnPapa, binding.btnRuben).forEach {
            it.translationX = 0f; it.translationY = 0f; it.scaleX = 1f; it.scaleY = 1f
        }
        listOf(
            binding.titulo, binding.reloj, binding.fecha, binding.widgetInfo,
            binding.widgetMusica, binding.btnPapa, binding.btnRuben, binding.adminPerfiles
        ).forEach { it.animate().alpha(1f).setDuration(300).start() }
    }

    // ── Animaciones ──────────────────────────────────────────────────────────

    private fun ejecutarAnimacionEntrada() {
        listOf(
            binding.titulo, binding.reloj, binding.fecha,
            binding.widgetInfo, binding.widgetMusica,
            binding.btnPapa, binding.btnRuben, binding.adminPerfiles
        ).forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = 30f
            view.animate()
                .alpha(1f).translationY(0f)
                .setDuration(450).setStartDelay(index * 80L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun animarSeleccion(
        view: View,
        otroLayout: View,
        glow: ImageView,
        perfil: String
    ) {
        animando = true
        val cx  = resources.displayMetrics.widthPixels / 2f
        val cy  = resources.displayMetrics.heightPixels / 2f
        val loc = IntArray(2).also { view.getLocationOnScreen(it) }
        val dx  = cx - (loc[0] + view.width / 2f)
        val dy  = cy - (loc[1] + view.height / 2f)

        listOf(
            otroLayout, binding.titulo, binding.reloj, binding.fecha,
            binding.widgetInfo, binding.widgetMusica, binding.adminPerfiles
        ).forEach { it.animate().alpha(0f).setDuration(250).start() }

        glow.alpha = 0f; glow.scaleX = 0.8f; glow.scaleY = 0.8f
        glow.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).withEndAction {
            glow.animate().alpha(0f).scaleX(2f).scaleY(2f).setDuration(500).start()
        }.start()

        view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).withEndAction {
            view.animate()
                .translationX(dx).translationY(dy)
                .scaleX(1.15f).scaleY(1.15f)
                .setDuration(400).setInterpolator(DecelerateInterpolator())
                .withEndAction { ejecutarLanzamiento(perfil) }
                .start()
        }.start()
    }

    // ── Lanzamiento de launcher por perfil ───────────────────────────────────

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

        // 🔥 ESCUDO AÑADIDO: Si la app elegida es la tuya propia, abrimos HomeActivity en lugar de bucle infinito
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
            Toast.makeText(this, "La app «$paquete» no está instalada.", Toast.LENGTH_LONG).show()

            prefs.edit()
                .remove(Prefs.Key.SESION_ACTIVA)
                .remove(Prefs.Key.SESION_CONFIRMADA)
                .apply()
            animando = false

            if (!::binding.isInitialized) inflarUI()
        }
    }

    // ── GPS ──────────────────────────────────────────────────────────────────

    private fun solicitarOIniciarGPS() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pedirPermisoGPS.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        } else {
            iniciarGPS()
        }
    }

    private fun iniciarGPS() {
        try {
            locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO),
                10f,
                object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)) {
                            val unidad = prefs.getString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) ?: "km"
                            val velocidad = if (unidad == "mi") (location.speed * 2.237).toInt()
                            else (location.speed * 3.6).toInt()

                            if (::binding.isInitialized) {
                                binding.txtVelocidad.text = velocidad.toString()
                            }
                        }
                        if (::weatherManager.isInitialized) {
                            weatherManager.pedir(location.latitude, location.longitude)
                        }
                    }
                    override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                    override fun onProviderEnabled(p: String) {}
                    override fun onProviderDisabled(p: String) {}
                }
            )
        } catch (e: SecurityException) { }
    }

    // ── TTS ──────────────────────────────────────────────────────────────────

    private fun iniciarTTS() {
        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.Builder().setLanguage("es").setRegion("ES").build()
                tts?.setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            }
        }
    }

    private fun hablar(texto: String) {
        tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "")
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun cargarDatos() {
        binding.txtNombrePapa.text =
            prefs.getString(Prefs.Key.NOMBRE_PAPA, getString(R.string.nombre_papa_default))
        binding.txtNombreRuben.text =
            prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(R.string.nombre_ruben_default))
        cargarFotoLocal(prefs.getString(Prefs.Key.FOTO_PAPA,  null), binding.imgPerfilPapa)
        cargarFotoLocal(prefs.getString(Prefs.Key.FOTO_RUBEN, null), binding.imgPerfilRuben)
    }

    private fun cargarFotoLocal(path: String?, imageView: ImageView) {
        if (!path.isNullOrEmpty()) {
            val file = File(path)
            if (file.exists()) imageView.setImageURI(Uri.fromFile(file))
        }
    }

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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ocultarBarrasSistema()
    }
}
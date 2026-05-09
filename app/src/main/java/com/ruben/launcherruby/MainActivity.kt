package com.ruben.launcherruby

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Outline
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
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
import com.ruben.launcherruby.databinding.ActivityMainBinding
import java.io.File
import java.util.Locale
import android.view.KeyEvent

@Suppress("DEPRECATION")
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private var animando = false

    // Control de tiempo para no saturar internet (Actualiza cada 15 mins)
    private var ultimaActualizacionTiempo: Long = 0
    // Motor de voz
    private var tts: TextToSpeech? = null

    // Motor del GPS
    private lateinit var locationManager: LocationManager

    private val requestLocationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permisos ->
        if (permisos[Manifest.permission.ACCESS_FINE_LOCATION] == true || permisos[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            iniciarGPS()
        } else {
            Toast.makeText(this, "Permiso de GPS denegado", Toast.LENGTH_SHORT).show()
        }
    }

    // Antena inteligente para interceptar Deezer y Spotify
    private val musicReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val accion = intent?.action ?: ""
            val artist = intent?.getStringExtra("artist") ?: ""
            val track  = intent?.getStringExtra("track") ?: ""

            // 1. Capturamos si la música está sonando o no
            // Spotify y Deezer suelen enviar un boolean llamado "playing"
            val estaSonando = intent?.getBooleanExtra("playing", false) ?: false

            if (track.isNotEmpty()) {
                val textoMusica = if (artist.isNotEmpty()) "$artist - $track" else track
                binding.txtCancion.text = textoMusica

                // 2. Lógica de Icono Dinámica (Marca + Estado)
                if (estaSonando) {
                    // Si suena, mostramos el logo de la App (Spotify o Deezer)
                    if (accion.contains("spotify", ignoreCase = true)) {
                        binding.iconoMusica.setImageResource(R.drawable.ic_spotify)
                    } else {
                        binding.iconoMusica.setImageResource(R.drawable.ic_deezer)
                    }
                    binding.iconoMusica.alpha = 1.0f // Brillo total
                } else {
                    // Si está en pausa, ponemos el icono universal de "PLAY"
                    // para que el usuario sepa que al tocar ahí, se reanudará
                    binding.iconoMusica.setImageResource(android.graphics.drawable.Icon.createWithResource(context!!, android.R.drawable.ic_media_play).resId)
                    binding.iconoMusica.alpha = 0.7f // Un poco más apagado para indicar "espera"
                }

                binding.iconoMusica.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_LauncherRuby)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = getSharedPreferences(AdminActivity.PREFS, MODE_PRIVATE)

        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true) {
            val sesion = prefs.getString(AdminActivity.KEY_SESION_ACTIVA, null)
            if (sesion != null) {
                lanzarLauncherDirecto(sesion)
                return
            }
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // INICIALIZAR MOTOR DE VOZ
        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.Builder().setLanguage("es").setRegion("ES").build()
                try {
                    val audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    tts?.setAudioAttributes(audioAttributes)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }

        // PERMISOS GPS
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestLocationPermission.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        } else {
            iniciarGPS()
        }

        // Tiempo por defecto (Salamanca)
        val latDef = prefs.getFloat(AdminActivity.KEY_LAT_DEFAULT, 40.965f) // Salamanca por defecto
        val lonDef = prefs.getFloat(AdminActivity.KEY_LON_DEFAULT, -5.664f)

        actualizarTiempoReal(latDef.toDouble(), lonDef.toDouble())

        binding.btnConfiguracion.setOnClickListener {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.error_generic), Toast.LENGTH_SHORT).show()
            }
        }

        configurarUI()
    }

    private fun configurarUI() {
        listOf(binding.framePapa, binding.frameRuben).forEach { vista ->
            vista.apply {
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
                clipToOutline = true
            }
        }

        cargarDatos()

        binding.adminPerfiles.setOnClickListener {
            if (!animando) {
                startActivity(Intent(this, AdminActivity::class.java))
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }
        }

        binding.btnPapa.setOnClickListener {
            if (!animando) {
                hablar("Bienvenido")
                val paquetePapa = prefs.getString(AdminActivity.KEY_PKG_PAPA, "com.android.launcher3") ?: "com.android.launcher3"
                animarSeleccion(it, binding.btnRuben, binding.glowPapa, paquetePapa)
            }
        }

        binding.btnRuben.setOnClickListener {
            if (!animando) {
                hablar("Bienvenido")
                val paqueteRuben = prefs.getString(AdminActivity.KEY_PKG_RUBEN, "com.telenav.launcher") ?: "com.telenav.launcher"
                animarSeleccion(it, binding.btnPapa, binding.glowRuben, paqueteRuben)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })

        // Control Play/Pause (Icono de la App)
        binding.iconoMusica.setOnClickListener {
            enviarComandoMedia(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            // Pequeña vibración visual al tocar
            it.animate().scaleX(0.8f).scaleY(0.8f).setDuration(100).withEndAction {
                it.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
            }.start()
        }

        // Control Siguiente
        binding.btnMusicaSiguiente.setOnClickListener {
            enviarComandoMedia(KeyEvent.KEYCODE_MEDIA_NEXT)
        }

        // Control Anterior
        binding.btnMusicaAnterior.setOnClickListener {
            enviarComandoMedia(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }

        ejecutarAnimacionEntrada()
    }

    private fun hablar(texto: String) {
        tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ocultarBarrasSistema()
    }

    private fun ocultarBarrasSistema() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN)
    }

    private fun ejecutarAnimacionEntrada() {
        val views = listOf(
            binding.titulo, binding.reloj, binding.fecha,
            binding.widgetInfo, binding.widgetMusica, // Widgets añadidos
            binding.btnPapa, binding.btnRuben, binding.adminPerfiles
        )

        views.forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = 30f
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(450)
                .setStartDelay(index * 80L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun animarSeleccion(view: View, otroLayout: View, glow: ImageView, pkg: String) {
        animando = true
        val cx = resources.displayMetrics.widthPixels / 2f
        val cy = resources.displayMetrics.heightPixels / 2f
        val loc = IntArray(2).also { view.getLocationOnScreen(it) }
        val dx = cx - (loc[0] + view.width / 2f)
        val dy = cy - (loc[1] + view.height / 2f)

        listOf(otroLayout, binding.titulo, binding.reloj,
            binding.fecha, binding.widgetInfo, binding.widgetMusica, binding.adminPerfiles).forEach {
            it.animate().alpha(0f).setDuration(250).start()
        }

        glow.alpha = 0f
        glow.scaleX = 0.8f; glow.scaleY = 0.8f
        glow.animate().alpha(1f).scaleX(1.0f).scaleY(1.0f).setDuration(150).withEndAction {
            glow.animate().alpha(0f).scaleX(2.0f).scaleY(2.0f).setDuration(500).start()
        }.start()

        view.animate()
            .scaleX(0.92f).scaleY(0.92f)
            .setDuration(80)
            .withEndAction {
                view.animate()
                    .translationX(dx).translationY(dy)
                    .scaleX(1.15f).scaleY(1.15f)
                    .setDuration(400)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction { ejecutarLanzamiento(pkg) }
                    .start()
            }.start()
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return

        ocultarBarrasSistema()
        animando = false

        listOf(binding.glowPapa, binding.glowRuben).forEach {
            it.apply { alpha = 0f; scaleX = 0.5f; scaleY = 0.5f; translationX = 0f; translationY = 0f }
        }

        listOf(binding.btnPapa, binding.btnRuben).forEach {
            it.apply { translationX = 0f; translationY = 0f; scaleX = 1f; scaleY = 1f }
        }

        listOf(
            binding.titulo, binding.reloj, binding.fecha, binding.widgetInfo, binding.widgetMusica,
            binding.btnPapa, binding.btnRuben, binding.adminPerfiles
        ).forEach { it.animate().alpha(1f).setDuration(300).start() }

        cargarDatos()

        // Registro de antena de música
        val intentFilter = IntentFilter().apply {
            addAction("com.android.music.metachanged")
            addAction("com.spotify.music.metadatachanged")
            // (Puedes añadir más si quieres, pero con estos dos ya cubres casi todo)
            addAction("com.android.music.playstatechanged")
            addAction("com.spotify.music.playbackstatechanged")
            addAction("com.deezer.android.playbackstatechanged")
        }
        ContextCompat.registerReceiver(this, musicReceiver, intentFilter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(musicReceiver) } catch (e: Exception) {}
    }

    private fun cargarDatos() {
        binding.txtNombrePapa.text = prefs.getString(AdminActivity.KEY_NOMBRE_PAPA, getString(R.string.nombre_papa_default))
        binding.txtNombreRuben.text = prefs.getString(AdminActivity.KEY_NOMBRE_RUBEN, getString(R.string.nombre_ruben_default))
        cargarFotoLocal(prefs.getString(AdminActivity.KEY_FOTO_PAPA, null), binding.imgPerfilPapa)
        cargarFotoLocal(prefs.getString(AdminActivity.KEY_FOTO_RUBEN, null), binding.imgPerfilRuben)
    }

    private fun cargarFotoLocal(path: String?, imageView: ImageView) {
        if (!path.isNullOrEmpty()) {
            val file = File(path)
            if (file.exists()) imageView.setImageURI(Uri.fromFile(file))
        }
    }

    private fun ejecutarLanzamiento(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            prefs.edit().putString(AdminActivity.KEY_SESION_ACTIVA, pkg).apply()
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(intent)
            finish()
        } else {
            animando = false
            Toast.makeText(this, "Error al abrir el launcher", Toast.LENGTH_SHORT).show()
        }
    }

    private fun lanzarLauncherDirecto(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(intent)
            finish()
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    private fun iniciarGPS() {
        try {
            locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
            val locationListener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (location == null) return
                    val speedKmH = (location.speed * 3.6).toInt()
                    binding.txtVelocidad.text = speedKmH.toString()
                    actualizarTiempoReal(location.latitude, location.longitude)
                }
                override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, locationListener)
        } catch (e: SecurityException) {}
    }

    private fun actualizarTiempoReal(lat: Double, lon: Double) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimaActualizacionTiempo < 900000) return
        ultimaActualizacionTiempo = ahora

        Thread {
            try {
                val urlString = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
                val connection = java.net.URL(urlString).openConnection() as java.net.HttpURLConnection
                if (connection.responseCode == 200) {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    val currentWeather = org.json.JSONObject(response).getJSONObject("current_weather")
                    val temp = currentWeather.getDouble("temperature").toInt()
                    val code = currentWeather.getInt("weathercode")
                    val emoji = when (code) {
                        0 -> "☀️"; 1, 2, 3 -> "⛅"; 45, 48 -> "🌫️"; 51, 53, 55 -> "🌧️"; 61, 63, 65 -> "☔"
                        71, 73, 75 -> "❄️"; 80, 81, 82 -> "🌦️"; 95, 96, 99 -> "⛈️"; else -> "🌡️"
                    }
                    runOnUiThread { binding.txtTiempo.text = "$emoji $temp°C" }
                }
            } catch (e: Exception) { ultimaActualizacionTiempo = 0 }
        }.start()
    }

    private fun enviarComandoMedia(keyCode: Int) {
        val eventDown = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        val eventUp = KeyEvent(KeyEvent.ACTION_UP, keyCode)

        val intent = Intent(Intent.ACTION_MEDIA_BUTTON)

        intent.putExtra(Intent.EXTRA_KEY_EVENT, eventDown)
        sendOrderedBroadcast(intent, null)

        intent.putExtra(Intent.EXTRA_KEY_EVENT, eventUp)
        sendOrderedBroadcast(intent, null)
    }

}
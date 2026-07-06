package com.ruben.launcherruby.ui.activities

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Outline
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.ImageView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.recyclerview.widget.LinearLayoutManager
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import com.ruben.launcherruby.databinding.ActivityMainBinding
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.ui.common.AppSelectionDialogStyler
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.startup.BootSessionPolicy
import com.ruben.launcherruby.ui.common.image.ImageDecode
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.core.prefs.getSafeFloat
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.features.weather.WeatherManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.ceil

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private val profilePrefs by lazy { ProfilePrefsManager(this) }

    private var esPrimerInicio = true
    private var animando = false
    private var tts: TextToSpeech? = null
    private var respirandoActivo = false
    private var animadorRespiracion: android.animation.ObjectAnimator? = null

    private val fmtDiaSemana by lazy { SimpleDateFormat("EEEE", Locale.getDefault()) }
    private val fmtMes       by lazy { SimpleDateFormat("MMMM",    Locale.getDefault()) }

    private var locationManager: LocationManager? = null
    private lateinit var musicManager: MusicManager
    private lateinit var weatherManager: WeatherManager
    private var velocimetroVisible = true
    private var autoLaunchJob: Job? = null
    private var delayedProfileLaunchJob: Job? = null
    private var ultimoPaqueteIconoMusica: String? = null
    private var iconJob: Job? = null
    private var profileSelectorDialog: AlertDialog? = null

    // FIX-PHOTO-CACHE: caché en memoria de bitmaps de perfil por path.
    // cargarDatos() se llama en cada onResume(), que antes decodificaba siempre
    // de disco aunque la imagen no hubiera cambiado. En eMMC lento esto supone
    // un spike de IO en cada vuelta. El caché solo decodifica si el path cambia.
    private var cachedBitmapPapa:  Pair<String, Bitmap>? = null
    private var cachedBitmapRuben: Pair<String, Bitmap>? = null

    /**
     * FIX LEAK: Listener estático con WeakReference para evitar que LocationManager
     * retenga la instancia de MainActivity.
     *
     * FIX #10: onLocationChanged ya NO usa runOnUiThread.
     * LocationManager entrega el callback en el mismo hilo que invocó
     * requestLocationUpdates(). Como la llamada se realiza desde el Main Thread
     * (en iniciarGPS()), onLocationChanged ya llega en Main Thread. El wrapper
     * runOnUiThread anterior era un dispatch redundante que añadía latencia
     * innecesaria sin ningún beneficio de seguridad de hilo.
     */
    private class SafeLocationListener(activity: MainActivity) : LocationListener {
        private val activityRef = WeakReference(activity)

        override fun onLocationChanged(location: Location) {
            val act = activityRef.get() ?: return
            if (act.isDestroyed || act.isFinishing) return
            // Acceso directo: ya estamos en Main Thread (ver comentario de clase).
            val velocidad = (location.speed * 3.6f).toInt().toString()
            if (act.velocimetroVisible) act.binding.txtVelocidad.text = velocidad
        }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(p0: String?, p1: Int, p2: Bundle?) {
            // Requerido por API 28 aunque esté depreciado en versiones superiores.
            // Se mantiene para garantizar compatibilidad con radios Android 9.
        }
        override fun onProviderEnabled(p0: String) {
            // No action needed
        }
        override fun onProviderDisabled(p0: String) {
            // No action needed
        }
    }

    private var locationListener: SafeLocationListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_LauncherRuby)
        super.onCreate(savedInstanceState)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.attachFrames(this, "Main") // PerfProbe (temporary diagnostic)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Splash personalizado: setTheme(Theme_LauncherRuby) deja windowBackground=@null, así que sin
        // esto el splash del usuario nunca se vería. Solo decodifica si hay SPLASH_PATH (opt-in).
        LauncherBackgrounds.applyCustomSplash(this, window, profilePrefs)

        prefs = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
        locationListener = SafeLocationListener(this)
        configurarBackBloqueado()

        val tieneHome = intent?.hasCategory(Intent.CATEGORY_HOME) == true

        // FIX-BOOT-SESSION: la sesión solo vale dentro del mismo arranque de la radio.
        // Antes SESION_ACTIVA sobrevivía al reinicio → al encender el coche se saltaba
        // el selector de perfil directo a HomeActivity (pantalla negra de por medio).
        val sesionDeEsteArranque = BootSessionPolicy.esMismoArranque(
            prefs.getString(Prefs.Key.SESION_BOOT_ID, null),
            BootSessionPolicy.leerBootIdActual()
        )
        if (!sesionDeEsteArranque) {
            prefs.edit {
                remove(Prefs.Key.SESION_ACTIVA)
                remove(Prefs.Key.SESION_CONFIRMADA)
                remove(Prefs.Key.SESION_BOOT_ID)
            }
        }
        val sesion          = if (sesionDeEsteArranque) prefs.getString(Prefs.Key.SESION_ACTIVA, null) else null
        val sesionConfirmada = sesionDeEsteArranque && prefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false)

        if (esAperturaDesdeCajon(intent)) {
            cerrarSesionDesdeLauncher(showToast = false)
            return
        }

        // FIX-HOME-RECREATE: al volver a Home en mitad de la sesión (mismo perfil) se
        // reutiliza la HomeActivity existente (SINGLE_TOP) en vez de destruirla y
        // recrearla; ver lanzarHomeInterno.
        if (tieneHome && sesion != null) { profilePrefs.setActiveProfile(sesion); lanzarLauncherDePerfil(sesion, reutilizarHome = true); return }
        if (sesionConfirmada) {
            prefs.edit { remove(Prefs.Key.SESION_CONFIRMADA) }
            if (sesion != null) { profilePrefs.setActiveProfile(sesion); lanzarLauncherDePerfil(sesion); return }
        }

        inflarUI()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (esAperturaDesdeCajon(intent)) {
            esPrimerInicio = true
            cerrarSesionDesdeLauncher(showToast = true)
        }
    }

    private fun esAperturaDesdeCajon(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_MAIN &&
                intent.hasCategory(Intent.CATEGORY_LAUNCHER) &&
                !intent.hasCategory(Intent.CATEGORY_HOME)

    private fun cerrarSesionDesdeLauncher(showToast: Boolean) {
        cancelarNavegacionPendiente()
        detenerGPS()
        prefs.edit {
            remove(Prefs.Key.SESION_ACTIVA)
            remove(Prefs.Key.SESION_CONFIRMADA)
            remove(Prefs.Key.SESION_BOOT_ID)
        }
        if (showToast) {
            android.widget.Toast.makeText(this, "Sesión cerrada", android.widget.Toast.LENGTH_SHORT).show()
        }
        inflarUI()
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        window.ocultarBarrasSistema()
        animando = false
        velocimetroVisible = prefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        binding.txtVelocidad.visibility = if (velocimetroVisible) View.VISIBLE else View.GONE
        iniciarGPSSiTienePermiso()

        if (esPrimerInicio) {
            esPrimerInicio = false
        } else {
            restaurarEstadoVisual()
            iniciarRespiracion()
        }

        cargarDatos()
        actualizarSaludo()
        aplicarTemaGlobal()
        if (::musicManager.isInitialized) musicManager.iniciar()
        if (::weatherManager.isInitialized) {
            weatherManager.refrescarPreferencias()
            weatherManager.pedirConPrefs()
        }
    }

    override fun onPause() { super.onPause(); cancelarNavegacionPendiente(); detenerGPS() }
    override fun onStop()  { super.onStop(); cancelarNavegacionPendiente() }

    private fun detenerGPS() {
        try {
            val lm = locationManager ?: (applicationContext.getSystemService(LOCATION_SERVICE) as LocationManager)
            locationListener?.let { lm.removeUpdates(it) }
        } catch (_: Exception) {
            // Ignorado: el listener puede no estar registrado o ya removido.
            // Se silencia para evitar crashes en el ciclo de vida de la Activity.
        }
    }

    private fun observarFlujosDeDatos() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { musicManager.state.collectLatest { onMusicStateChanged(it) } }
                launch { weatherManager.state.collectLatest { onWeatherChanged(it) } }
            }
        }
    }

    override fun onDestroy() {
        cancelarNavegacionPendiente()
        iconJob?.cancel()
        iconJob = null
        if (::binding.isInitialized) {
            pararRespiracion()
        } else {
            animadorRespiracion?.cancel()
            animadorRespiracion = null
            respirandoActivo = false
        }
        if (::musicManager.isInitialized)   musicManager.liberar()
        if (::weatherManager.isInitialized) weatherManager.liberar()
        profileSelectorDialog?.takeIf { it.isShowing }?.dismiss()
        profileSelectorDialog = null
        detenerGPS()
        locationListener = null
        locationManager = null

        tts?.let {
            try { it.stop(); it.shutdown() }
            catch (_: Exception) {
                // Silenciamos excepciones durante el apagado del TTS
            }
            finally { tts = null }
        }

        // FIX-PHOTO-CACHE: reciclar bitmaps cacheados para liberar memoria nativa.
        cachedBitmapPapa?.second?.takeIf { !it.isRecycled }?.recycle()
        cachedBitmapPapa = null
        cachedBitmapRuben?.second?.takeIf { !it.isRecycled }?.recycle()
        cachedBitmapRuben = null

        super.onDestroy()
    }

    private fun onWeatherChanged(state: WeatherManager.WeatherState) {
        if (::binding.isInitialized) {
            val climaStr = "🌍 ${state.textoCorto}"
            binding.txtTiempo.text = climaStr
        }
    }

    private fun onMusicStateChanged(state: MusicManager.MusicState) {
        if (!::binding.isInitialized) return
        actualizarTextoMusica(state)
        actualizarIconoMusica(state.paqueteApp)
    }

    private fun actualizarIconoMusica(paqueteApp: String) {
        if (paqueteApp == ultimoPaqueteIconoMusica) return
        ultimoPaqueteIconoMusica = paqueteApp
        iconJob?.cancel()
        when {
            paqueteApp.contains("deezer") -> {
                binding.iconoMusica.setImageResource(R.drawable.ic_deezer)
                binding.iconoMusica.imageTintList = null
            }
            paqueteApp.contains("spotify") -> {
                binding.iconoMusica.setImageResource(R.drawable.ic_spotify)
                binding.iconoMusica.imageTintList = null
            }
            paqueteApp.isNotEmpty() -> {
                iconJob = lifecycleScope.launch {
                    val paquete = paqueteApp
                    val icono = withContext(DispatcherProvider.io) {
                        runCatching { packageManager.getApplicationIcon(paquete) }.getOrNull()
                    }
                    if (!isDestroyed && paquete == musicManager.state.value.paqueteApp) {
                        if (icono != null) {
                            binding.iconoMusica.setImageDrawable(icono)
                            binding.iconoMusica.imageTintList = null
                        } else {
                            binding.iconoMusica.setImageResource(android.R.drawable.ic_media_play)
                        }
                    }
                }
            }
            else -> {
                binding.iconoMusica.setImageResource(R.drawable.ic_music_note)
                binding.iconoMusica.imageTintList = null
            }
        }
    }

    private fun actualizarTextoMusica(state: MusicManager.MusicState) {
        val titulo = state.titulo.trim()
        val artista = state.artista.trim()

        binding.txtCancion.text = titulo.ifEmpty { getString(R.string.esperando_musica) }
        binding.txtArtista.text = artista
        binding.txtArtista.visibility = if (artista.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun inflarUI() {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Main.inflateUi.start")
        esPrimerInicio = true
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Main.contentView.ready")
        if (!::musicManager.isInitialized) {
            // FIX-CTX-LEAK: applicationContext, no `this`. MusicManager registra un listener
            // en el MediaSessionManager de proceso; pasar la Activity la pinnearía.
            musicManager   = MusicManager(applicationContext, profilePrefs)
            weatherManager = WeatherManager(applicationContext, profilePrefs)
            observarFlujosDeDatos()
        }
        binding.root.post { if (!isDestroyed) iniciarTTS() }
        iniciarGPSSiTienePermiso()
        weatherManager.pedirConPrefs()
        configurarUI()
        binding.txtCancion.isSelected = true
        binding.txtArtista.isSelected = true
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Main.ui.ready")
    }

    private fun actualizarSaludo() {
        val hora = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val saludo = when (hora) {
            in 6..12 -> getString(R.string.saludo_manana)
            in 13..20 -> getString(R.string.saludo_tarde)
            else -> getString(R.string.saludo_noche)
        }
        val saludoFinal = "$saludo,"
        binding.txtSaludo.text = saludoFinal
        val cal = Calendar.getInstance()
        val diaNum = cal.get(Calendar.DAY_OF_MONTH)
        val fechaStr = "${fmtDiaSemana.format(cal.time)}, $diaNum ${fmtMes.format(cal.time)}"
        binding.fecha.text = fechaStr
    }

    private fun aplicarTemaGlobal() {
        val tema = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        // Wallpaper personalizado sobre backgroundGradient (con scrim); si está activo no lo tinta el
        // tema. Mismo contrato de orden que HomeActivity. Ver core/common/LauncherBackgrounds.
        val wallpaperActivo = LauncherBackgrounds.isWallpaperActive(profilePrefs)
        LauncherBackgrounds.renderWallpaper(
            lifecycleScope, binding.backgroundGradient, profilePrefs, R.drawable.bg_map_gradient
        ) { !isDestroyed && !isFinishing }
        ThemeManager.applyTheme(
            tema,
            binding.animatedBgMain,
            if (wallpaperActivo) null else binding.backgroundGradient,
            listOf(binding.txtVelocidad, binding.txtTiempo)
        )
        if (motionConfig().ambient) {
            binding.animatedBgMain.reanudarAnimador()
        } else {
            binding.animatedBgMain.pausarAnimador()
        }
    }

    private fun motionConfig(): MotionSettingsManager.MotionConfig =
        MotionSettingsManager.config(profilePrefs)

    private fun configurarUI() {
        val redondeo = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f) }
        }
        binding.imgPerfilPapa.outlineProvider = redondeo; binding.imgPerfilPapa.clipToOutline = true
        binding.imgPerfilRuben.outlineProvider = redondeo; binding.imgPerfilRuben.clipToOutline = true
        binding.btnPapa.setOnClickListener {
            cancelarNavegacionPendiente()
            if (!animando) animarSeleccion(it, binding.btnRuben, binding.glowPapa, "PAPA")
        }
        binding.btnRuben.setOnClickListener {
            cancelarNavegacionPendiente()
            if (!animando) animarSeleccion(it, binding.btnPapa, binding.glowRuben, "RUBEN")
        }
        binding.iconoMusica.setOnClickListener { musicManager.togglePlayPause() }
        binding.btnMusicaAnterior.setOnClickListener { musicManager.anterior() }
        binding.btnMusicaSiguiente.setOnClickListener { musicManager.siguiente() }
        binding.adminPerfiles.setOnClickListener {
            cancelarNavegacionPendiente()
            startActivity(Intent(this, AdminActivity::class.java))
        }
        binding.btnConfiguracion.setOnClickListener {
            cancelarNavegacionPendiente()
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        ejecutarAnimacionEntrada()
    }

    private fun configurarBackBloqueado() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Bloqueado en la pantalla de selección para evitar salir del launcher por accidente.
            }
        })
    }

    private fun restaurarEstadoVisual() {
        binding.btnPapa.apply { alpha = 1f; scaleX = 1f; scaleY = 1f; translationX = 0f }
        binding.btnRuben.apply { alpha = 1f; scaleX = 1f; scaleY = 1f; translationX = 0f }
        binding.glowPapa.alpha = 0f; binding.glowRuben.alpha = 0f
        binding.bloqueInfo.alpha = 1f; binding.bloqueInfo.translationY = 0f
        binding.txtSaludo.alpha = 1f; binding.reloj.alpha = 1f; binding.fecha.alpha = 1f
        binding.widgetMusica.alpha = 1f; binding.widgetMusica.translationY = 0f
        binding.txtAutoLaunchCountdown.visibility = View.GONE
        pararRespiracion()
    }

    private fun ejecutarAnimacionEntrada() {
        if (!motionConfig().transitions) {
            binding.btnPapa.translationX = 0f; binding.btnPapa.alpha = 1f
            binding.btnRuben.translationX = 0f; binding.btnRuben.alpha = 1f
            binding.bloqueInfo.translationY = 0f; binding.bloqueInfo.alpha = 1f
            binding.widgetMusica.translationY = 0f; binding.widgetMusica.alpha = 1f
            iniciarCuentaAtrasAutoLaunch()
            return
        }
        binding.btnPapa.translationX  = -300f; binding.btnPapa.alpha  = 0f
        binding.btnRuben.translationX =  300f; binding.btnRuben.alpha = 0f

        binding.bloqueInfo.translationY = -50f; binding.bloqueInfo.alpha = 0f
        binding.widgetMusica.translationY = 50f; binding.widgetMusica.alpha = 0f

        binding.btnPapa.animate().translationX(0f).alpha(1f).setDuration(500).start()
        binding.btnRuben.animate().translationX(0f).alpha(1f).setDuration(500).setStartDelay(80).start()

        binding.bloqueInfo.animate().translationY(0f).alpha(1f).setDuration(600).setStartDelay(200).start()
        binding.widgetMusica.animate().translationY(0f).alpha(1f).setDuration(600).setStartDelay(300).start()

        iniciarRespiracion()
        iniciarCuentaAtrasAutoLaunch()
    }

    private fun iniciarCuentaAtrasAutoLaunch() {
        val perfilPredeterminado = resolverPerfilPorDefectoAutoLaunch()
        if (perfilPredeterminado == ProfilePrefsManager.PROFILE_NONE) {
            cancelarAutoLaunchCountdown()
            return
        }

        autoLaunchJob?.cancel()
        autoLaunchJob = lifecycleScope.launch {
            for (i in AUTO_LAUNCH_SECONDS downTo 1) {
                if (!isActive || isFinishing || isDestroyed || animando) return@launch
                binding.txtAutoLaunchCountdown.text = "Iniciando perfil de $perfilPredeterminado en $i..."
                binding.txtAutoLaunchCountdown.visibility = View.VISIBLE
                delay(1000L)
            }
            binding.txtAutoLaunchCountdown.visibility = View.GONE
            if (isActive && !isFinishing && !isDestroyed && !animando) {
                ejecutarLanzamiento(perfilPredeterminado)
            }
        }
    }

    private fun cancelarAutoLaunchCountdown() {
        autoLaunchJob?.cancel()
        autoLaunchJob = null
        if (::binding.isInitialized) {
            binding.txtAutoLaunchCountdown.visibility = View.GONE
        }
    }

    private fun cancelarLanzamientoPerfilPendiente() {
        delayedProfileLaunchJob?.cancel()
        delayedProfileLaunchJob = null
    }

    private fun cancelarNavegacionPendiente() {
        cancelarAutoLaunchCountdown()
        cancelarLanzamientoPerfilPendiente()
    }

    private fun programarLanzamientoPerfil(perfil: String) {
        cancelarLanzamientoPerfilPendiente()
        delayedProfileLaunchJob = lifecycleScope.launch {
            delay(TTS_EXIT_GRACE_MS)
            if (isActive && !isFinishing && !isDestroyed && animando) {
                delayedProfileLaunchJob = null
                ejecutarLanzamiento(perfil)
            }
        }
    }

    private fun resolverPerfilPorDefectoAutoLaunch(): String =
        when (prefs.getString(Prefs.Key.PERFIL_POR_DEFECTO, Prefs.Default.PERFIL_POR_DEFECTO)) {
            ProfilePrefsManager.PROFILE_PAPA -> ProfilePrefsManager.PROFILE_PAPA
            ProfilePrefsManager.PROFILE_RUBEN -> ProfilePrefsManager.PROFILE_RUBEN
            else -> ProfilePrefsManager.PROFILE_NONE
        }

    /**
     * FIX-ANIM-SCALE: la versión anterior animaba scaleX/scaleY del contenedor
     * completo (que incluye bitmaps de perfil). En el PowerVR GE8300 una animación
     * de escala en un ViewGroup con bitmaps implica recompositar el árbol a 60 fps,
     * con alto fill-rate GPU.
     *
     * Alternativa: animar solo alpha en el mismo contenedor. La animación de alpha
     * puro sobre un ViewGroup se gestiona como un layer con un único paint alpha,
     * sin recompositación de cada hijo. Costo GPU ~4× menor en esta GPU.
     *
     * El efecto visual (pulso suave mientras se espera selección de perfil) se
     * mantiene de forma perceptualmente equivalente.
     */
    private fun iniciarRespiracion() {
        if (!motionConfig().ambient) {
            pararRespiracion()
            return
        }
        if (isDestroyed || isFinishing || respirandoActivo) return
        respirandoActivo = true
        animadorRespiracion = android.animation.ObjectAnimator.ofFloat(
            binding.contenedorPerfiles,
            "alpha",
            1f, 0.75f
        ).apply {
            duration = 4000L
            repeatCount = -1
            repeatMode = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.LinearInterpolator()
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: android.animation.Animator) {
                    binding.contenedorPerfiles.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    binding.contenedorPerfiles.setLayerType(View.LAYER_TYPE_NONE, null)
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    binding.contenedorPerfiles.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            })
            start()
        }
    }

    private fun pararRespiracion() {
        respirandoActivo = false
        animadorRespiracion?.cancel()
        animadorRespiracion = null
        // Restaurar alpha y escala por si quedó en estado intermedio
        binding.contenedorPerfiles.alpha  = 1f
        binding.contenedorPerfiles.scaleX = 1f
        binding.contenedorPerfiles.scaleY = 1f
    }

    private fun animarSeleccion(vElegida: View, vOculta: View, glow: ImageView, perfil: String) {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("profileTap:$perfil") // PerfProbe (temporary diagnostic)
        animando = true; pararRespiracion()
        if (!motionConfig().transitions) {
            // Sin transiciones: fijamos el estado final de forma instantánea (no es
            // movimiento) para que el toque tenga confirmación visual, no solo TTS.
            // El glow es VISIBLE@alpha0 por defecto (layout); solo tocamos alpha,
            // igual que restaurarEstadoVisual() — no se cambia visibility nunca.
            glow.alpha = 0.8f
            vOculta.alpha = 0f
            vElegida.scaleX = PROFILE_SELECTED_SCALE
            vElegida.scaleY = PROFILE_SELECTED_SCALE
            hablar(if (perfil == "PAPA") getString(R.string.hola_papa) else getString(R.string.hola_ruben))
            programarLanzamientoPerfil(perfil)
            return
        }
        glow.animate().alpha(0.8f).setDuration(300).start()
        vOculta.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(400).start()
        vElegida.animate().scaleX(PROFILE_SELECTED_SCALE).scaleY(PROFILE_SELECTED_SCALE).setDuration(500).withEndAction {
            programarLanzamientoPerfil(perfil)
        }.start()
        hablar(if (perfil == "PAPA") getString(R.string.hola_papa) else getString(R.string.hola_ruben))
    }

    private fun ejecutarLanzamiento(perfil: String) {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Main.profileLaunch:$perfil")
        cancelarAutoLaunchCountdown()
        profilePrefs.setActiveProfile(perfil)
        prefs.edit {
            putString(Prefs.Key.SESION_ACTIVA, perfil)
            putBoolean(Prefs.Key.SESION_CONFIRMADA, true)
            // FIX-BOOT-SESSION: la sesión queda ligada a este arranque de la radio.
            putString(Prefs.Key.SESION_BOOT_ID, BootSessionPolicy.leerBootIdActual())
        }
        lanzarLauncherDePerfil(perfil)
    }

    /**
     * @param reutilizarHome true solo al restaurar la sesión del mismo arranque (pulsación
     * de HOME a mitad de sesión, mismo perfil): reutiliza la HomeActivity viva con
     * SINGLE_TOP. Tras una selección explícita de perfil se mantiene el recreate completo
     * (false) para que tema/wallpaper del nuevo perfil se apliquen desde cero.
     */
    private fun lanzarLauncherDePerfil(perfil: String, reutilizarHome: Boolean = false) {
        val keyPaquete = if (perfil == "PAPA") Prefs.Key.PKG_PAPA else Prefs.Key.PKG_RUBEN
        val paquete = prefs.getString(keyPaquete, null)
        if (paquete == packageName || paquete.isNullOrEmpty()) { lanzarHomeInterno(reutilizarHome); return }
        packageManager.getLaunchIntentForPackage(paquete)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP); startActivity(it); finish()
        } ?: manejarAppNoEncontrada(keyPaquete, paquete)
    }

    private fun lanzarHomeInterno(reutilizarHome: Boolean = false) {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("startHome") // PerfProbe (temporary diagnostic)
        // FIX-HOME-RECREATE: sin SINGLE_TOP, CLEAR_TOP destruye la HomeActivity existente y
        // crea otra en CADA pulsación de HOME → re-init completo del MapView GMS (churn
        // térmico en el AC8257) y actividades destruidas retenidas por el hilo
        // androidmapsapi-TilePrep del SDK (leak de 1,8 MB por instancia visto en LeakCanary).
        // Mismo patrón que ya usaba HomeAutoLaunchController para el auto-return.
        var flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (reutilizarHome) flags = flags or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(Intent(this, HomeActivity::class.java).addFlags(flags))
        finish()
    }

    private fun manejarAppNoEncontrada(keyPaquete: String, paquete: String) {
        prefs.edit {
            remove(Prefs.Key.SESION_ACTIVA)
            remove(Prefs.Key.SESION_CONFIRMADA)
            remove(Prefs.Key.SESION_BOOT_ID)
        }
        if (!::binding.isInitialized) inflarUI()
        mostrarSelectorLauncherPerfil(keyPaquete, paquete)
    }

    private fun mostrarSelectorLauncherPerfil(keyPaquete: String, paquete: String) {
        lifecycleScope.launch {
            val apps = withContext(DispatcherProvider.io) { obtenerAppsLauncherParaPerfil() }
            if (isFinishing || isDestroyed) return@launch

            val dialogBinding = DialogAppSelectionBinding.inflate(layoutInflater)
            val dialog = AlertDialog.Builder(this@MainActivity)
                .setView(dialogBinding.root)
                .setOnCancelListener {
                    prefs.edit { putString(keyPaquete, packageName) }
                    AlertUtils.show(this@MainActivity, getString(R.string.app_no_instalada_fallback, paquete))
                    lanzarHomeInterno()
                }
                .create()
            profileSelectorDialog = dialog
            dialog.setOnDismissListener { profileSelectorDialog = null }

            AppSelectionDialogStyler.apply(
                dialogBinding,
                profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
            )
            dialogBinding.txtDialogTitle.text = "App de perfil no encontrada"
            dialogBinding.rvAppList.layoutManager = LinearLayoutManager(this@MainActivity)
            dialogBinding.rvAppList.adapter = AppSelectionAdapter(apps, packageManager) { _, selectedPackage ->
                onAppSeleccionada(keyPaquete, selectedPackage, dialog)
            }
            dialog.show()
            AppSelectionDialogStyler.prepareWindow(dialog.window)
        }
    }

    private fun onAppSeleccionada(keyPaquete: String, selectedPackage: String, dialog: AlertDialog) {
        prefs.edit { putString(keyPaquete, selectedPackage) }
        dialog.dismiss()
        if (selectedPackage == packageName) {
            lanzarHomeInterno()
            return
        }
        val launchIntent = packageManager.getLaunchIntentForPackage(selectedPackage)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(launchIntent)
            finish()
        } else {
            lanzarHomeInterno()
        }
    }

    private fun obtenerAppsLauncherParaPerfil(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .filterNot { it.second == packageName }
            .sortedBy { it.first.lowercase(Locale.getDefault()) }
        return listOf("BlackBird Home" to packageName) + apps
    }

    private fun iniciarGPSSiTienePermiso() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) iniciarGPS()
    }

    @SuppressLint("MissingPermission")
    private fun iniciarGPS() {
        if (!prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)) {
            if (::binding.isInitialized) binding.txtVelocidad.text = "--"
            return
        }
        val lm = locationManager ?: (applicationContext.getSystemService(LOCATION_SERVICE) as LocationManager).also { locationManager = it }
        val prov = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        }
        if (prov != null) {
            // Llamada desde Main Thread — onLocationChanged llegará en Main Thread.
            // SafeLocationListener no necesita runOnUiThread internamente.
            // Piso 1000ms para honrar el default de 1 Hz (GPS_INTERVALO). El 2000ms anterior
            // forzaba 0.5 Hz aquí aunque el usuario pidiera 1 Hz (misma trampa que el clamp de
            // SettingsActivity que cazó Codex).
            val intervalo = prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
                .coerceIn(1_000L, 10_000L)
            val distancia = prefs.getSafeFloat(Prefs.Key.GPS_DISTANCIA_M, Prefs.Default.GPS_DISTANCIA)
                .coerceIn(0f, 50f)
            locationListener?.let { lm.removeUpdates(it); lm.requestLocationUpdates(prov, intervalo, distancia, it) }
        }
    }

    private fun iniciarTTS() {
        tts?.shutdown()
        tts = TextToSpeech(applicationContext) {
            if (it == TextToSpeech.SUCCESS) {
                tts?.language = Locale("es", "ES")
                tts?.setSpeechRate(TTS_SPEECH_RATE)
            }
        }
    }

    private fun hablar(texto: String) { tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, null) }

    private fun cargarDatos() {
        binding.txtNombrePapa.text  = prefs.getString(Prefs.Key.NOMBRE_PAPA,  getString(R.string.nombre_papa_default))
        binding.txtNombreRuben.text = prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(R.string.nombre_ruben_default))
        cargarFotoLocal(prefs.getString(Prefs.Key.FOTO_PAPA, null),  binding.imgPerfilPapa,  isPapa = true)
        cargarFotoLocal(prefs.getString(Prefs.Key.FOTO_RUBEN, null), binding.imgPerfilRuben, isPapa = false)
    }

    /**
     * FIX-PHOTO-CACHE: comprueba caché en memoria antes de decodificar de disco.
     * Si el path no ha cambiado y el bitmap no fue reciclado, se reutiliza
     * directamente sin tocar el eMMC.
     *
     * En el AC8257 con eMMC lento, decodificar dos bitmaps de perfil en cada
     * onResume() supone ~20-50ms de IO bloqueante en el dispatcher IO además
     * de presión GC por los allocations del bitmap.
     */
    private fun getCachedBitmap(isPapa: Boolean): Pair<String, android.graphics.Bitmap>? =
        if (isPapa) cachedBitmapPapa else cachedBitmapRuben

    private fun setCachedBitmap(isPapa: Boolean, pair: Pair<String, android.graphics.Bitmap>) {
        if (isPapa) cachedBitmapPapa = pair else cachedBitmapRuben = pair
    }

    private fun clearCachedBitmap(isPapa: Boolean) {
        val cached = getCachedBitmap(isPapa)
        cached?.second?.takeIf { !it.isRecycled }?.recycle()
        if (isPapa) cachedBitmapPapa = null else cachedBitmapRuben = null
    }

    private fun recycleOldBitmap(isPapa: Boolean, newBmp: android.graphics.Bitmap) {
        val prev = getCachedBitmap(isPapa)
        prev?.second?.takeIf { !it.isRecycled && it !== newBmp }?.recycle()
    }

    private fun isCurrentProfileImageView(imageView: ImageView, isPapa: Boolean): Boolean =
        ::binding.isInitialized &&
                imageView === if (isPapa) binding.imgPerfilPapa else binding.imgPerfilRuben

    private fun currentProfilePhotoPath(isPapa: Boolean): String? =
        prefs.getString(if (isPapa) Prefs.Key.FOTO_PAPA else Prefs.Key.FOTO_RUBEN, null)

    private fun cargarFotoLocal(path: String?, imageView: ImageView, isPapa: Boolean) {
        if (path == null) {
            clearCachedBitmap(isPapa)
            imageView.setImageResource(R.drawable.ic_sidebar_user)
            return
        }

        val cached = getCachedBitmap(isPapa)
        if (cached != null && cached.first == path && !cached.second.isRecycled) {
            imageView.setImageBitmap(cached.second)
            return
        }

        // Tamaño real de la vista (avatar 180dp) → decodificar a px de pantalla, no a un fijo
        // que se pixela en densidades altas. Se calcula en Main antes de saltar a IO. Se multiplica
        // por la escala de selección (1.15x) para no perder nitidez cuando el perfil está elegido;
        // decodeForDisplay nunca hace upscaling, así que una foto pequeña no inventa detalle.
        val anchoVista = ImageDecode.anchoObjetivo(imageView, fallbackDp = AVATAR_FALLBACK_DP)
        val reqPx = ceil(anchoVista * PROFILE_SELECTED_SCALE).toInt()
        lifecycleScope.launch {
            val bmp = withContext(DispatcherProvider.io) {
                if (File(path).exists()) ImageDecode.decodeForDisplay(path, reqPx) else null
            }
            if (bmp == null) {
                if (!isFinishing && !isDestroyed && isCurrentProfileImageView(imageView, isPapa)) {
                    imageView.setImageResource(R.drawable.ic_sidebar_user)
                }
                return@launch
            }
            if (
                isFinishing ||
                isDestroyed ||
                !isCurrentProfileImageView(imageView, isPapa) ||
                currentProfilePhotoPath(isPapa) != path
            ) {
                bmp.recycle()
                return@launch
            }

            recycleOldBitmap(isPapa, bmp)
            setCachedBitmap(isPapa, path to bmp)
            imageView.setImageBitmap(bmp)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) window.ocultarBarrasSistema() }

    private companion object {
        // Avatares de perfil = 180dp en activity_main.xml. Fallback si la vista aún no está medida.
        private const val AVATAR_FALLBACK_DP = 180
        // El perfil elegido se escala a 1.15x; se decodifica a ese tamaño para que esté nítido a
        // escala máxima (con o sin animación) en vez de dejar que la GPU amplíe el bitmap en reposo.
        private const val PROFILE_SELECTED_SCALE = 1.15f
        private const val AUTO_LAUNCH_SECONDS = 5
        private const val TTS_EXIT_GRACE_MS = 350L
        private const val TTS_SPEECH_RATE = 1.12f
    }
}

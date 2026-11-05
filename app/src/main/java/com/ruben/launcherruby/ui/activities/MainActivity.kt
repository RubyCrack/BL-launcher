package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.core.theme.ScreenBrightnessPolicy
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Outline
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.ImageView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityMainBinding
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.core.startup.SharedPreferencesProfileSessionStore
import com.ruben.launcherruby.ui.common.image.ImageDecode
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchController
import com.ruben.launcherruby.ui.main.profile.MainProfilePhotoController
import com.ruben.launcherruby.ui.main.profile.ProfileLaunchGate
import com.ruben.launcherruby.ui.main.profile.ProfilePhotoSlot
import com.ruben.launcherruby.ui.legal.LegalNoticeController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.ui.common.UiMotionInterpolators
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.ceil

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private val legalNoticeController by lazy { LegalNoticeController(this) }
    private var initialLegalNoticePending = false
    private val profilePrefs by lazy { ProfilePrefsManager(this) }
    private val profileSessionCoordinator by lazy {
        ProfileSessionCoordinator(SharedPreferencesProfileSessionStore(prefs))
    }
    private val profileLaunchGate = ProfileLaunchGate()

    private var esPrimerInicio = true
    private var animando = false
    private var respirandoActivo = false
    private var animadorRespiracion: Runnable? = null
    private val breathingHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val fmtDiaSemana by lazy { SimpleDateFormat("EEEE", Locale.getDefault()) }
    private val fmtMes       by lazy { SimpleDateFormat("MMMM",    Locale.getDefault()) }

    private lateinit var profilePhotoController: MainProfilePhotoController
    private var autoLaunchJob: Job? = null
    private var powerMotionJob: Job? = null
    private lateinit var profileLaunchController: MainProfileLaunchController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        profilePhotoController = MainProfilePhotoController(lifecycleScope)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.attachFrames(this, "Main") // PerfProbe (temporary diagnostic)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
        initialLegalNoticePending = legalNoticeController.shouldShowOnFirstInstall(prefs)
        profileLaunchController = MainProfileLaunchController(
            activity = this,
            prefs = prefs,
            profilePrefs = profilePrefs,
            onLaunchFailure = ::recuperarSelectorTrasError
        )
        configurarBackBloqueado()

        if (initialLegalNoticePending) {
            // A clean installation enters the profile selector before the dashboard.
            inflarUI()
            return
        }

        val requestedProfile = intent.getStringExtra(EXTRA_LAUNCH_PROFILE)
        when {
            intent.getBooleanExtra(EXTRA_FORCE_PROFILE_SELECTOR, false) -> inflarUI()
            requestedProfile != null -> {
                if (!profileLaunchController.launchProfile(requestedProfile)) inflarUI()
            }
            else -> {
                val tieneHome = intent?.hasCategory(Intent.CATEGORY_HOME) == true
                when (
                    val action = profileSessionCoordinator.resolveStartup(
                        openedFromDrawer = esAperturaDesdeCajon(intent),
                        hasHomeCategory = tieneHome,
                        defaultProfile = perfilPorDefecto()
                    )
                ) {
                    ProfileSessionCoordinator.StartupAction.ShowSelector -> inflarUI()
                    is ProfileSessionCoordinator.StartupAction.LaunchProfile -> {
                        if (!profileLaunchController.launchProfile(action.profile, action.reuseHome)) inflarUI()
                    }
                }
            }
        }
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
        profileSessionCoordinator.clear()
        if (showToast) {
            AlertUtils.show(this, "Sesión cerrada")
        }
        inflarUI()
    }

    override fun onResume() {
        super.onResume()
        ScreenBrightnessPolicy.apply(window, profilePrefs)
        if (!::binding.isInitialized) {
            if (isFinishing || profileLaunchController.isLaunchPending) return
            inflarUI()
        }
        window.ocultarBarrasSistema()
        animando = false

        if (esPrimerInicio) {
            esPrimerInicio = false
        } else {
            restaurarEstadoVisual()
        }
        iniciarRespiracion()
        powerMotionJob?.cancel()
        powerMotionJob = lifecycleScope.launch {
            combine(JancarMcuEventMonitor.state, LauncherEventBus.health) { power, health ->
                power.powerAwake && ThermalRenderBudget.intervalMs(health.thermalLevel) != null
            }.distinctUntilChanged().collect { awake ->
                if (awake && !animando) iniciarRespiracion() else pararRespiracion()
            }
        }

        cargarDatos()
        actualizarFecha()
        aplicarTemaGlobal()
        if (initialLegalNoticePending) {
            initialLegalNoticePending = false
            legalNoticeController.show(prefs)
        }
    }

    override fun onPause() { super.onPause(); powerMotionJob?.cancel(); powerMotionJob = null; cancelarNavegacionPendiente() }
    override fun onStop()  { super.onStop(); cancelarNavegacionPendiente() }

    override fun onDestroy() {
        powerMotionJob?.cancel()
        legalNoticeController.dismiss()
        cancelarNavegacionPendiente()
        if (::binding.isInitialized) {
            pararRespiracion()
        } else {
            animadorRespiracion?.let(breathingHandler::removeCallbacks)
            animadorRespiracion = null
            respirandoActivo = false
        }

        if (::profilePhotoController.isInitialized) profilePhotoController.release()

        super.onDestroy()
    }

    private fun inflarUI() {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Main.inflateUi.start")
        esPrimerInicio = true
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.setBackgroundDrawable(null)
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Main.contentView.ready")
        configurarUI()
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Main.ui.ready")
    }

    private fun actualizarFecha() {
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
            lifecycleScope, binding.backgroundGradient, profilePrefs
        ) { !isDestroyed && !isFinishing }
        ThemeManager.applyTheme(
            tema,
            binding.animatedBgMain,
            if (wallpaperActivo) null else binding.backgroundGradient,
            emptyList()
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
            beginProfileSelection(it, binding.btnRuben, binding.glowPapa, "PAPA")
        }
        binding.btnRuben.setOnClickListener {
            beginProfileSelection(it, binding.btnPapa, binding.glowRuben, "RUBEN")
        }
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
        binding.reloj.alpha = 1f
        binding.fecha.alpha = 1f
        binding.contenedorAcciones.alpha = 1f; binding.contenedorAcciones.translationY = 0f
        binding.txtAutoLaunchCountdown.visibility = View.GONE
        pararRespiracion()
    }

    private fun ejecutarAnimacionEntrada() {
        if (!motionConfig().transitions || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            binding.btnPapa.translationX = 0f; binding.btnPapa.alpha = 1f
            binding.btnRuben.translationX = 0f; binding.btnRuben.alpha = 1f
            binding.bloqueInfo.translationY = 0f; binding.bloqueInfo.alpha = 1f
            binding.contenedorAcciones.translationY = 0f; binding.contenedorAcciones.alpha = 1f
            iniciarCuentaAtrasAutoLaunch()
            return
        }
        binding.btnPapa.translationX  = -300f; binding.btnPapa.alpha  = 0f
        binding.btnRuben.translationX =  300f; binding.btnRuben.alpha = 0f

        binding.bloqueInfo.translationY = -50f; binding.bloqueInfo.alpha = 0f
        binding.contenedorAcciones.translationY = 50f; binding.contenedorAcciones.alpha = 0f

        binding.btnPapa.animate().translationX(0f).alpha(1f).setDuration(500).setInterpolator(UiMotionInterpolators.automotive).withLayer().start()
        binding.btnRuben.animate().translationX(0f).alpha(1f).setDuration(500).setStartDelay(80).setInterpolator(UiMotionInterpolators.automotive).withLayer().start()

        binding.bloqueInfo.animate().translationY(0f).alpha(1f).setDuration(600).setStartDelay(200).setInterpolator(UiMotionInterpolators.automotive).withLayer().start()
        binding.contenedorAcciones.animate().translationY(0f).alpha(1f).setDuration(600).setStartDelay(300).setInterpolator(UiMotionInterpolators.automotive).withLayer().start()

        iniciarRespiracion()
        iniciarCuentaAtrasAutoLaunch()
    }

    private fun iniciarCuentaAtrasAutoLaunch() {
        if (initialLegalNoticePending || intent.getBooleanExtra(EXTRA_FORCE_PROFILE_SELECTOR, false)) {
            cancelarAutoLaunchCountdown()
            return
        }
        val perfilPredeterminado = resolverPerfilPorDefectoAutoLaunch()
        if (perfilPredeterminado == ProfilePrefsManager.PROFILE_NONE) {
            cancelarAutoLaunchCountdown()
            return
        }

        autoLaunchJob?.cancel()
        autoLaunchJob = lifecycleScope.launch {
            for (i in AUTO_LAUNCH_SECONDS downTo 1) {
                if (!isActive || isFinishing || isDestroyed || animando) return@launch
                binding.txtAutoLaunchCountdown.text = getString(R.string.profile_auto_launch_countdown, perfilPredeterminado, i)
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

    private fun cancelarNavegacionPendiente() {
        if (::profileLaunchController.isInitialized) profileLaunchController.cancelPendingLaunch()
        cancelarAutoLaunchCountdown()
        profileLaunchGate.cancelSelection()
        animando = false
        if (::binding.isInitialized) {
            pararRespiracion()
            binding.animatedBgMain.pausarAnimador()
            binding.btnPapa.animate().cancel()
            binding.btnRuben.animate().cancel()
            binding.glowPapa.animate().cancel()
            binding.glowRuben.animate().cancel()
            binding.bloqueInfo.animate().cancel()
            binding.contenedorAcciones.animate().cancel()
        }
    }

    private fun launchSelectedProfileIfAllowed(perfil: String, selectionToken: Long) {
        val canLaunch = profileLaunchGate.canLaunch(
            token = selectionToken,
            isResumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
            isFinishing = isFinishing,
            isDestroyed = isDestroyed,
            selectionActive = animando
        )
        if (canLaunch) ejecutarLanzamiento(perfil)
    }

    private fun resolverPerfilPorDefectoAutoLaunch(): String =
        perfilPorDefecto()

    private fun perfilPorDefecto(): String =
        when (prefs.getString(Prefs.Key.PERFIL_POR_DEFECTO, Prefs.Default.PERFIL_POR_DEFECTO)) {
            ProfilePrefsManager.PROFILE_PAPA -> ProfilePrefsManager.PROFILE_PAPA
            ProfilePrefsManager.PROFILE_RUBEN -> ProfilePrefsManager.PROFILE_RUBEN
            else -> ProfilePrefsManager.PROFILE_NONE
        }

    private fun iniciarRespiracion() {
        if (!motionConfig().ambient || !android.animation.ValueAnimator.areAnimatorsEnabled() ||
            !JancarMcuEventMonitor.state.value.powerAwake ||
            ThermalRenderBudget.intervalMs(LauncherEventBus.health.value.thermalLevel) == null) {
            pararRespiracion()
            return
        }
        if (isDestroyed || isFinishing || respirandoActivo) return
        respirandoActivo = true
        val startedAt = android.os.SystemClock.uptimeMillis()
        // Cache the profile group only while its alpha is moving.
        binding.contenedorPerfiles.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        animadorRespiracion = object : Runnable {
            override fun run() {
                if (!respirandoActivo || animadorRespiracion !== this) return
                val interval = ThermalRenderBudget.intervalMs(LauncherEventBus.health.value.thermalLevel)
                if (interval == null || !JancarMcuEventMonitor.state.value.powerAwake ||
                    !android.animation.ValueAnimator.areAnimatorsEnabled() || !binding.contenedorPerfiles.isShown) {
                    pararRespiracion()
                    return
                }
                val phase = (android.os.SystemClock.uptimeMillis() - startedAt) % 8_000L
                val leg = if (phase <= 4_000L) phase else 8_000L - phase
                binding.contenedorPerfiles.alpha = 1f - 0.25f * leg / 4_000f
                breathingHandler.postDelayed(this, interval)
            }
        }.also { breathingHandler.post(it) }
    }

    private fun pararRespiracion() {
        respirandoActivo = false
        animadorRespiracion?.let(breathingHandler::removeCallbacks)
        animadorRespiracion = null
        binding.contenedorPerfiles.setLayerType(View.LAYER_TYPE_NONE, null)
        binding.contenedorPerfiles.alpha = 1f
        binding.contenedorPerfiles.scaleX = 1f
        binding.contenedorPerfiles.scaleY = 1f
    }

    private fun beginProfileSelection(
        selectedView: View,
        hiddenView: View,
        glow: ImageView,
        profile: String
    ) {
        val selectionToken = profileLaunchGate.beginSelection() ?: return
        cancelarAutoLaunchCountdown()
        animarSeleccion(selectedView, hiddenView, glow, profile, selectionToken)
    }

    private fun animarSeleccion(
        vElegida: View,
        vOculta: View,
        glow: ImageView,
        perfil: String,
        selectionToken: Long
    ) {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("profileTap:$perfil") // PerfProbe (temporary diagnostic)
        animando = true
        pararRespiracion()
        if (!motionConfig().transitions || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            // Sin transiciones: fijamos el estado final de forma instantánea (no es
            // movimiento) para que el toque tenga confirmación visual, no solo TTS.
            // El glow es VISIBLE@alpha0 por defecto (layout); solo tocamos alpha,
            // igual que restaurarEstadoVisual() — no se cambia visibility nunca.
            glow.alpha = 0.8f
            vOculta.alpha = 0f
            vElegida.scaleX = PROFILE_SELECTED_SCALE
            vElegida.scaleY = PROFILE_SELECTED_SCALE
            launchSelectedProfileIfAllowed(perfil, selectionToken)
            return
        }
        glow.animate().alpha(0.8f).setDuration(300).setInterpolator(UiMotionInterpolators.automotive).withLayer().start()
        vOculta.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(400).setInterpolator(UiMotionInterpolators.automotive).withLayer().start()
        vElegida.animate().scaleX(PROFILE_SELECTED_SCALE).scaleY(PROFILE_SELECTED_SCALE).setDuration(500).setInterpolator(UiMotionInterpolators.automotive).withLayer().withEndAction {
            launchSelectedProfileIfAllowed(perfil, selectionToken)
        }.start()
    }

    private fun recuperarSelectorTrasError() {
        profileLaunchGate.cancelSelection()
        animando = false
        if (!::binding.isInitialized) inflarUI()
        cancelarAutoLaunchCountdown()
        restaurarEstadoVisual()
        iniciarRespiracion()
    }

    private fun ejecutarLanzamiento(perfil: String) {
        com.ruben.launcherruby.core.diagnostics.performance.PerfProbe.mark("Main.profileLaunch:$perfil")
        cancelarAutoLaunchCountdown()
        profileLaunchController.launchProfile(perfil, activateSession = true)
    }

    private fun cargarDatos() {
        binding.txtNombrePapa.text  = prefs.getString(Prefs.Key.NOMBRE_PAPA,  getString(R.string.nombre_papa_default))
        binding.txtNombreRuben.text = prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(R.string.nombre_ruben_default))
        cargarFotoLocal(
            prefs.getString(Prefs.Key.FOTO_PAPA, null),
            binding.imgPerfilPapa,
            ProfilePhotoSlot.PAPA
        )
        cargarFotoLocal(
            prefs.getString(Prefs.Key.FOTO_RUBEN, null),
            binding.imgPerfilRuben,
            ProfilePhotoSlot.RUBEN
        )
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
    private fun isCurrentProfileImageView(imageView: ImageView, slot: ProfilePhotoSlot): Boolean =
        ::binding.isInitialized &&
            imageView === if (slot == ProfilePhotoSlot.PAPA) {
                binding.imgPerfilPapa
            } else {
                binding.imgPerfilRuben
            }

    private fun cargarFotoLocal(path: String?, imageView: ImageView, slot: ProfilePhotoSlot) {
        // Tamaño real de la vista (avatar 180dp) → decodificar a px de pantalla, no a un fijo
        // que se pixela en densidades altas. Se calcula en Main antes de saltar a IO. Se multiplica
        // por la escala de selección (1.15x) para no perder nitidez cuando el perfil está elegido;
        // decodeForDisplay nunca hace upscaling, así que una foto pequeña no inventa detalle.
        val anchoVista = ImageDecode.anchoObjetivo(imageView, fallbackDp = AVATAR_FALLBACK_DP)
        val reqPx = ceil(anchoVista * PROFILE_SELECTED_SCALE).toInt()
        profilePhotoController.show(
            slot = slot,
            path = path,
            targetPx = reqPx,
            imageView = imageView,
            fallbackRes = R.drawable.ic_sidebar_user,
            targetIsCurrent = {
                !isFinishing &&
                    !isDestroyed &&
                    isCurrentProfileImageView(imageView, slot)
            }
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) window.ocultarBarrasSistema() }

    companion object {
        private const val EXTRA_FORCE_PROFILE_SELECTOR =
            "com.ruben.launcherruby.extra.FORCE_PROFILE_SELECTOR"
        private const val EXTRA_LAUNCH_PROFILE =
            "com.ruben.launcherruby.extra.LAUNCH_PROFILE"
        // Avatares de perfil = 180dp en activity_main.xml. Fallback si la vista aún no está medida.
        private const val AVATAR_FALLBACK_DP = 180
        // El perfil elegido se escala a 1.15x; se decodifica a ese tamaño para que esté nítido a
        // escala máxima (con o sin animación) en vez de dejar que la GPU amplíe el bitmap en reposo.
        private const val PROFILE_SELECTED_SCALE = 1.15f
        private const val AUTO_LAUNCH_SECONDS = 5

        fun profileSelectorIntent(context: android.content.Context): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_FORCE_PROFILE_SELECTOR, true)

        fun launchProfileIntent(context: android.content.Context, profile: String): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_LAUNCH_PROFILE, profile)
    }
}

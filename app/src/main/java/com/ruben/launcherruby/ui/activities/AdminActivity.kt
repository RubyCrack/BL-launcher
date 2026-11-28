package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.core.theme.ScreenBrightnessPolicy
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Outline
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityAdminBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.image.ImageDecode
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.replaceStringsSync
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.main.profile.MainProfilePhotoController
import com.ruben.launcherruby.ui.main.profile.ProfilePhotoSelectionController
import com.ruben.launcherruby.ui.main.profile.ProfilePhotoSlot
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

/**
 * Profile management screen for names, photos, launcher choices, and defaults.
 */
class AdminActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminBinding
    private val prefs: SharedPreferences by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val profilePrefs by lazy { ProfilePrefsManager(this) }

    private var opcionesLauncher: List<Pair<String, String>> = emptyList()
    private var indicePapa = 0
    private var indiceRuben = 0
    private var temaAplicado: String? = null

    private val photoController by lazy { MainProfilePhotoController(lifecycleScope) }
    private val photoSelectionController by lazy {
        ProfilePhotoSelectionController(applicationContext, prefs, lifecycleScope, ::showPhoto,
            onFailure = {
                if (!isFinishing && !isDestroyed) {
                    AlertUtils.show(this, getString(R.string.admin_photo_save_error))
                }
            })
    }

    // ── Selectores de foto ───────────────────────────────────────────────────

    private val pickFotoPapa = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { photoSelectionController.select(ProfilePhotoSlot.PAPA, it) }
    }

    private val pickFotoRuben = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { photoSelectionController.select(ProfilePhotoSlot.RUBEN, it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdminBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        configurarClipPerfil()
        configurarListeners()
        cargarDatos()
        setLauncherFramesEnabled(false)
        lifecycleScope.launch {
            try {
                escanearLaunchersHome()
                cargarLaunchersGuardados()
                setLauncherFramesEnabled(opcionesLauncher.isNotEmpty())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("Admin", "No se pudieron cargar los launchers", error)
                if (!isFinishing && !isDestroyed) {
                    AlertUtils.show(this@AdminActivity, getString(R.string.admin_launcher_load_error))
                }
            }
        }
    }

    private fun configurarClipPerfil() {
        val redondeo = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        binding.imgPapaAdmin.outlineProvider = redondeo
        binding.imgPapaAdmin.clipToOutline = true
        binding.imgRubenAdmin.outlineProvider = redondeo
        binding.imgRubenAdmin.clipToOutline = true
    }

    override fun onResume() {
        super.onResume()
        ScreenBrightnessPolicy.apply(window, profilePrefs)
        window.ocultarBarrasSistema()
        aplicarTema()
    }

    override fun onPause() {
        super.onPause()
        binding.animatedBackground.pausarAnimador()
    }

    override fun onStop() {
        super.onStop()
        binding.animatedBackground.pausarAnimador()
    }

    override fun onDestroy() {
        if (::binding.isInitialized) {
            listOf(
                binding.framePapaAdmin,
                binding.frameRubenAdmin,
                binding.imgPapaAdmin,
                binding.imgRubenAdmin,
                binding.radioPapaDefault,
                binding.radioRubenDefault,
                binding.radioNoneDefault,
                binding.btnSelectorManual,
                binding.btnGuardar,
                binding.btnVolver
            ).forEach { it.setOnClickListener(null) }
        }
        photoSelectionController.release()
        photoController.release()
        super.onDestroy()
    }

    private fun setLauncherFramesEnabled(enabled: Boolean) {
        val alpha = if (enabled) 1f else 0.6f
        binding.framePapaAdmin.isEnabled = enabled
        binding.framePapaAdmin.alpha = alpha
        binding.frameRubenAdmin.isEnabled = enabled
        binding.frameRubenAdmin.alpha = alpha
    }

    private fun aplicarTema() {
        val tema = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        if (tema != temaAplicado) {
            ThemeManager.applyTheme(tema, binding.animatedBackground, binding.backgroundGradient, emptyList())
            temaAplicado = tema
        }
        binding.backgroundGradient.visibility = if (tema == "Light") View.VISIBLE else View.GONE
        if (MotionSettingsManager.config(profilePrefs).ambient) {
            binding.animatedBackground.reanudarAnimador()
        } else {
            binding.animatedBackground.pausarAnimador()
        }
    }

    private fun configurarListeners() {
        binding.framePapaAdmin.setOnClickListener {
            if (opcionesLauncher.size <= 1) {
                if (opcionesLauncher.size == 1) AlertUtils.show(this, getString(R.string.admin_single_launcher_only))
                return@setOnClickListener
            }
            indicePapa = (indicePapa + 1) % opcionesLauncher.size
            renderLauncherSelection(
                binding.framePapaAdmin,
                binding.txtLauncherPapa,
                R.string.admin_papa_launcher_selection,
                indicePapa
            )
        }
        binding.frameRubenAdmin.setOnClickListener {
            if (opcionesLauncher.size <= 1) {
                if (opcionesLauncher.size == 1) AlertUtils.show(this, getString(R.string.admin_single_launcher_only))
                return@setOnClickListener
            }
            indiceRuben = (indiceRuben + 1) % opcionesLauncher.size
            renderLauncherSelection(
                binding.frameRubenAdmin,
                binding.txtLauncherRuben,
                R.string.admin_ruben_launcher_selection,
                indiceRuben
            )
        }

        binding.imgPapaAdmin.setOnClickListener { pickFotoPapa.launch(arrayOf("image/*")) }
        binding.imgRubenAdmin.setOnClickListener { pickFotoRuben.launch(arrayOf("image/*")) }
        binding.radioPapaDefault.setOnClickListener { seleccionarPerfilPorDefecto(ProfilePrefsManager.PROFILE_PAPA) }
        binding.radioRubenDefault.setOnClickListener { seleccionarPerfilPorDefecto(ProfilePrefsManager.PROFILE_RUBEN) }
        binding.radioNoneDefault.setOnClickListener { seleccionarPerfilPorDefecto(ProfilePrefsManager.PROFILE_NONE) }

        binding.btnSelectorManual.setOnClickListener {
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            startActivity(Intent.createChooser(intent, getString(R.string.admin_choose_launcher)))
        }

        binding.btnGuardar.setOnClickListener { guardarCambios() }
        binding.btnVolver.setOnClickListener { finish() }
    }

    private fun seleccionarPerfilPorDefecto(valor: String) {
        val perfil = resolverPerfilPorDefecto(valor)
        binding.radioPapaDefault.isChecked = perfil == ProfilePrefsManager.PROFILE_PAPA
        binding.radioRubenDefault.isChecked = perfil == ProfilePrefsManager.PROFILE_RUBEN
        binding.radioNoneDefault.isChecked = perfil == ProfilePrefsManager.PROFILE_NONE
    }

    /**
     * Optimización v4.7: Corre en hilo de fondo para no bloquear el inicio.
     */
    private suspend fun escanearLaunchersHome() {
        val blackbirdLabel = getString(R.string.admin_launcher_blackbird)
        val tempLista = withContext(DispatcherProvider.telemetry) {
            val intentHome = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            val launchers = packageManager
                .queryIntentActivities(intentHome, PackageManager.MATCH_DEFAULT_ONLY)
                .toList()

            launchers.map { info ->
                val pkg = info.activityInfo.packageName
                val nombre = if (pkg == packageName) {
                    blackbirdLabel
                } else {
                    info.loadLabel(packageManager).toString().uppercase()
                }
                nombre to pkg
            }.sortedWith(compareBy({ it.first != blackbirdLabel }, { it.first }))
        }

        opcionesLauncher = tempLista
    }

    private fun cargarDatos() {
        binding.editNombrePapa.setText(prefs.getString(Prefs.Key.NOMBRE_PAPA, getString(R.string.nombre_papa_default)))
        binding.editNombreRuben.setText(prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(R.string.nombre_ruben_default)))
        seleccionarPerfilPorDefecto(
            prefs.getString(Prefs.Key.PERFIL_POR_DEFECTO, Prefs.Default.PERFIL_POR_DEFECTO)
                ?: Prefs.Default.PERFIL_POR_DEFECTO
        )

        showPhoto(ProfilePhotoSlot.PAPA, prefs.getString(Prefs.Key.FOTO_PAPA, null))
        showPhoto(ProfilePhotoSlot.RUBEN, prefs.getString(Prefs.Key.FOTO_RUBEN, null))
    }

    private fun cargarLaunchersGuardados() {
        if (opcionesLauncher.isNotEmpty()) {
            val pkgP = validarLauncherGuardado(Prefs.Key.PKG_PAPA)
            indicePapa = opcionesLauncher.indexOfFirst { it.second == pkgP }.takeIf { it >= 0 } ?: 0
            renderLauncherSelection(
                binding.framePapaAdmin,
                binding.txtLauncherPapa,
                R.string.admin_papa_launcher_selection,
                indicePapa
            )

            val pkgR = validarLauncherGuardado(Prefs.Key.PKG_RUBEN)
            indiceRuben = opcionesLauncher.indexOfFirst { it.second == pkgR }.takeIf { it >= 0 } ?: 0
            renderLauncherSelection(
                binding.frameRubenAdmin,
                binding.txtLauncherRuben,
                R.string.admin_ruben_launcher_selection,
                indiceRuben
            )
        }
    }

    private fun renderLauncherSelection(
        frame: View,
        labelView: android.widget.TextView,
        contentDescRes: Int,
        index: Int
    ) {
        val label = opcionesLauncher[index].first
        labelView.text = label
        frame.contentDescription = getString(contentDescRes, label)
    }

    private fun validarLauncherGuardado(key: String): String {
        val guardado = prefs.getString(key, packageName) ?: packageName
        if (opcionesLauncher.any { it.second == guardado }) return guardado

        return packageName
    }

    private fun guardarCambios() {
        if (!binding.btnGuardar.isEnabled) return
        val nP = binding.editNombrePapa.text.toString().replace('\n', ' ').trim()
        val nR = binding.editNombreRuben.text.toString().replace('\n', ' ').trim()

        if (nP.isEmpty() || nR.isEmpty()) {
            AlertUtils.show(this, getString(R.string.toast_vacios))
            return
        }

        val defaultProfile = when {
            binding.radioPapaDefault.isChecked -> ProfilePrefsManager.PROFILE_PAPA
            binding.radioRubenDefault.isChecked -> ProfilePrefsManager.PROFILE_RUBEN
            else -> ProfilePrefsManager.PROFILE_NONE
        }
        val values = mutableMapOf(
            Prefs.Key.NOMBRE_PAPA to nP,
            Prefs.Key.NOMBRE_RUBEN to nR,
            Prefs.Key.PERFIL_POR_DEFECTO to defaultProfile
        ).apply {
            if (opcionesLauncher.isNotEmpty()) {
                put(Prefs.Key.PKG_PAPA, opcionesLauncher[indicePapa].second)
                put(Prefs.Key.PKG_RUBEN, opcionesLauncher[indiceRuben].second)
            }
        }
        binding.btnGuardar.isEnabled = false
        lifecycleScope.launch {
            val saved = withContext(DispatcherProvider.storage) {
                try {
                    prefs.replaceStringsSync(values) != null
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    android.util.Log.w("Admin", "No se pudieron guardar los perfiles", error)
                    false
                }
            }
            lifecycle.withResumed {
                if (saved) {
                    AlertUtils.show(applicationContext, getString(R.string.toast_guardados))
                    finish()
                } else {
                    binding.btnGuardar.isEnabled = true
                    AlertUtils.show(this@AdminActivity, getString(R.string.error_guardar_perfil))
                }
            }
        }
    }

    private fun showPhoto(slot: ProfilePhotoSlot, path: String?) {
        val image = if (slot == ProfilePhotoSlot.PAPA) binding.imgPapaAdminPhoto else binding.imgRubenAdminPhoto
        photoController.show(slot, path, ImageDecode.anchoObjetivo(image, AVATAR_FALLBACK_DP),
            image, R.drawable.ic_sidebar_user) { !isFinishing && !isDestroyed }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    private fun resolverPerfilPorDefecto(valor: String?): String =
        ProfilePrefsManager.normalizeDefaultProfile(valor)

    private companion object {
        // Foto de perfil = contenedor de 160dp en activity_admin.xml.
        private const val AVATAR_FALLBACK_DP = 160
    }
}

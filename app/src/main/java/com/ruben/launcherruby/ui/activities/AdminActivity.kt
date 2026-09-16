package com.ruben.launcherruby.ui.activities

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Outline
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityAdminBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.storage.FileUtils
import com.ruben.launcherruby.ui.common.image.ImageDecode
import com.ruben.launcherruby.ui.common.ocultarBarrasSistema
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    private var perfilPorDefectoSeleccionado = Prefs.Default.PERFIL_POR_DEFECTO

    // FIX-PHOTO-CACHE: caché en memoria para los bitmaps de perfil.
    // Solo 2 entradas (papa, ruben). Se invalida si el path registrado en prefs cambia.
    private var cachedBitmapPapa: Pair<String, Bitmap>? = null   // path → bitmap
    private var cachedBitmapRuben: Pair<String, Bitmap>? = null

    // ── Selectores de foto ───────────────────────────────────────────────────

    private val pickFotoPapa = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            lifecycleScope.launch {
                val path = FileUtils.guardarImagenLocal(this@AdminActivity, it, "foto_papa_perfil.jpg")
                if (path != null) {
                    prefs.edit { putString(Prefs.Key.FOTO_PAPA, path) }
                    cachedBitmapPapa = null  // invalidar caché al cambiar foto
                    cargarFotoOptimizado(path, binding.imgPapaAdminPhoto, isPapa = true)
                }
            }
        }
    }

    private val pickFotoRuben = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            lifecycleScope.launch {
                val path = FileUtils.guardarImagenLocal(this@AdminActivity, it, "foto_ruben_perfil.jpg")
                if (path != null) {
                    prefs.edit { putString(Prefs.Key.FOTO_RUBEN, path) }
                    cachedBitmapRuben = null  // invalidar caché al cambiar foto
                    cargarFotoOptimizado(path, binding.imgRubenAdminPhoto, isPapa = false)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdminBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        lifecycleScope.launch {
            escanearLaunchersHome()
            cargarDatos() // Cargar datos después de tener los launchers
        }

        configurarClipPerfil()
        configurarListeners()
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
        window.ocultarBarrasSistema()
        aplicarTema()
    }

    override fun onDestroy() {
        // Liberar bitmaps cacheados para no retener memoria si el proceso sigue vivo.
        cachedBitmapPapa?.second?.takeIf { !it.isRecycled }?.recycle()
        cachedBitmapPapa = null
        cachedBitmapRuben?.second?.takeIf { !it.isRecycled }?.recycle()
        cachedBitmapRuben = null
        super.onDestroy()
    }

    private fun aplicarTema() {
        val tema = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val esTemaClaro = (tema == "Light")
        val colorTexto = if (esTemaClaro) android.graphics.Color.BLACK else android.graphics.Color.WHITE

        binding.txtAdminTitle.setTextColor(colorTexto)
        binding.editNombrePapa.setTextColor(colorTexto)
        binding.editNombreRuben.setTextColor(colorTexto)

        val colorBoton = if (esTemaClaro) android.graphics.Color.DKGRAY else android.graphics.Color.parseColor("#4CAF50")
        binding.btnGuardar.backgroundTintList = android.content.res.ColorStateList.valueOf(colorBoton)

        ThemeManager.applyTheme(tema, binding.animatedBackground, binding.backgroundGradient, emptyList())
    }

    private fun configurarListeners() {
        binding.framePapaAdmin.setOnClickListener {
            if (opcionesLauncher.isNotEmpty()) {
                indicePapa = (indicePapa + 1) % opcionesLauncher.size
                binding.txtLauncherPapa.text = opcionesLauncher[indicePapa].first
            }
        }
        binding.frameRubenAdmin.setOnClickListener {
            if (opcionesLauncher.isNotEmpty()) {
                indiceRuben = (indiceRuben + 1) % opcionesLauncher.size
                binding.txtLauncherRuben.text = opcionesLauncher[indiceRuben].first
            }
        }

        binding.imgPapaAdmin.setOnClickListener { pickFotoPapa.launch(arrayOf("image/*")) }
        binding.imgRubenAdmin.setOnClickListener { pickFotoRuben.launch(arrayOf("image/*")) }
        binding.radioPapaDefault.setOnClickListener { seleccionarPerfilPorDefecto(ProfilePrefsManager.PROFILE_PAPA) }
        binding.radioRubenDefault.setOnClickListener { seleccionarPerfilPorDefecto(ProfilePrefsManager.PROFILE_RUBEN) }
        binding.radioNoneDefault.setOnClickListener { seleccionarPerfilPorDefecto(ProfilePrefsManager.PROFILE_NONE) }

        binding.btnSelectorManual.setOnClickListener {
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            startActivity(Intent.createChooser(intent, "Selecciona Launcher"))
        }

        binding.btnGuardar.setOnClickListener { guardarCambios() }
        binding.btnVolver.setOnClickListener { finish() }
    }

    private fun seleccionarPerfilPorDefecto(valor: String) {
        perfilPorDefectoSeleccionado = resolverPerfilPorDefecto(valor)
        binding.radioPapaDefault.isChecked = perfilPorDefectoSeleccionado == ProfilePrefsManager.PROFILE_PAPA
        binding.radioRubenDefault.isChecked = perfilPorDefectoSeleccionado == ProfilePrefsManager.PROFILE_RUBEN
        binding.radioNoneDefault.isChecked = perfilPorDefectoSeleccionado == ProfilePrefsManager.PROFILE_NONE
    }

    /**
     * Optimización v4.7: Corre en hilo de fondo para no bloquear el inicio.
     */
    private suspend fun escanearLaunchersHome() {
        val tempLista = withContext(DispatcherProvider.io) {
            val intentHome = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            val launchers = packageManager
                .queryIntentActivities(intentHome, PackageManager.MATCH_DEFAULT_ONLY)
                .toList()

            launchers.map { info ->
                val pkg = info.activityInfo.packageName
                val nombre = if (pkg == packageName) {
                    "BLACKBIRD"
                } else {
                    info.loadLabel(packageManager).toString().uppercase()
                }
                nombre to pkg
            }.sortedWith(compareBy({ it.first != "BLACKBIRD" }, { it.first }))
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

        cargarFotoOptimizado(prefs.getString(Prefs.Key.FOTO_PAPA, null),  binding.imgPapaAdminPhoto, isPapa = true)
        cargarFotoOptimizado(prefs.getString(Prefs.Key.FOTO_RUBEN, null), binding.imgRubenAdminPhoto, isPapa = false)

        if (opcionesLauncher.isNotEmpty()) {
            val pkgP = validarLauncherGuardado(Prefs.Key.PKG_PAPA)
            indicePapa = opcionesLauncher.indexOfFirst { it.second == pkgP }.takeIf { it >= 0 } ?: 0
            binding.txtLauncherPapa.text = opcionesLauncher[indicePapa].first

            val pkgR = validarLauncherGuardado(Prefs.Key.PKG_RUBEN)
            indiceRuben = opcionesLauncher.indexOfFirst { it.second == pkgR }.takeIf { it >= 0 } ?: 0
            binding.txtLauncherRuben.text = opcionesLauncher[indiceRuben].first
        }
    }

    private fun validarLauncherGuardado(key: String): String {
        val guardado = prefs.getString(key, packageName) ?: packageName
        if (opcionesLauncher.any { it.second == guardado }) return guardado

        prefs.edit { putString(key, packageName) }
        return packageName
    }

    private fun guardarCambios() {
        val nP = binding.editNombrePapa.text.toString().trim()
        val nR = binding.editNombreRuben.text.toString().trim()

        if (nP.isEmpty() || nR.isEmpty()) {
            AlertUtils.show(this, getString(R.string.toast_vacios))
            return
        }

        prefs.edit {
            putString(Prefs.Key.NOMBRE_PAPA, nP)
            putString(Prefs.Key.NOMBRE_RUBEN, nR)
            putString(Prefs.Key.PERFIL_POR_DEFECTO, perfilPorDefectoSeleccionado)
            if (opcionesLauncher.isNotEmpty()) {
                putString(Prefs.Key.PKG_PAPA, opcionesLauncher[indicePapa].second)
                putString(Prefs.Key.PKG_RUBEN, opcionesLauncher[indiceRuben].second)
            }
        }

        binding.btnGuardar.isEnabled = false
        AlertUtils.show(this, getString(R.string.toast_guardados))
        finish()
    }

    /**
     * FIX-PHOTO-CACHE: antes de decodificar de disco, comprueba si ya tenemos
     * un bitmap cacheado para este path. Solo decodifica si el path cambió o
     * el caché está vacío. Evita el spike de IO en eMMC lento en cada onResume().
     *
     * El bitmap cacheado se recicla en onDestroy() para liberar memoria nativa.
     */
    private fun getCachedBitmap(isPapa: Boolean): Pair<String, Bitmap>? =
        if (isPapa) cachedBitmapPapa else cachedBitmapRuben

    private fun setCachedBitmap(isPapa: Boolean, pair: Pair<String, Bitmap>) {
        if (isPapa) cachedBitmapPapa = pair else cachedBitmapRuben = pair
    }

    private fun recycleOldBitmap(isPapa: Boolean, newBmp: Bitmap) {
        val prev = getCachedBitmap(isPapa)
        prev?.second?.takeIf { !it.isRecycled && it !== newBmp }?.recycle()
    }

    private fun isCurrentProfileImageView(imageView: android.widget.ImageView, isPapa: Boolean): Boolean =
        ::binding.isInitialized &&
                imageView === if (isPapa) binding.imgPapaAdminPhoto else binding.imgRubenAdminPhoto

    private fun currentProfilePhotoPath(isPapa: Boolean): String? =
        prefs.getString(if (isPapa) Prefs.Key.FOTO_PAPA else Prefs.Key.FOTO_RUBEN, null)

    private fun cargarFotoOptimizado(path: String?, imageView: android.widget.ImageView, isPapa: Boolean) {
        if (path == null) return

        val cached = getCachedBitmap(isPapa)
        if (cached != null && cached.first == path && !cached.second.isRecycled) {
            imageView.setImageBitmap(cached.second)
            return
        }

        // Foto de 160dp → decodificar al px real de pantalla (no a un fijo que se pixela en
        // densidades altas). cargarDatos() corre en onCreate, antes del layout, así que la
        // vista aún no está medida y se usa el fallback de 160dp.
        val reqPx = ImageDecode.anchoObjetivo(imageView, fallbackDp = AVATAR_FALLBACK_DP)
        lifecycleScope.launch {
            val bmp = withContext(DispatcherProvider.io) {
                if (File(path).exists()) ImageDecode.decodeForDisplay(path, reqPx) else null
            }
            if (bmp == null) return@launch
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }

    private fun resolverPerfilPorDefecto(valor: String?): String =
        when (valor) {
            ProfilePrefsManager.PROFILE_PAPA -> ProfilePrefsManager.PROFILE_PAPA
            ProfilePrefsManager.PROFILE_RUBEN -> ProfilePrefsManager.PROFILE_RUBEN
            ProfilePrefsManager.PROFILE_NONE -> ProfilePrefsManager.PROFILE_NONE
            else -> ProfilePrefsManager.PROFILE_NONE
        }

    private companion object {
        // Foto de perfil = contenedor de 160dp en activity_admin.xml.
        private const val AVATAR_FALLBACK_DP = 160
    }
}

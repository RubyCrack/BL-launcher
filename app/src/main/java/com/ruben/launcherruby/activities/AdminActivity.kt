package com.ruben.launcherruby.activities

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.ArrayAdapter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityAdminBinding
import com.ruben.launcherruby.utils.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * AdminActivity v4.7 — Gold Master Edition
 * 
 * Mejoras:
 * - Escaneo de launchers asíncrono (Evita ANR).
 * - Cliente OkHttp estandarizado.
 * - Fallback de Geocoding (Resiste fallos de Google Play Services).
 * - Carga de fotos con memoria ultra-limitada (RGB_565 + agresivo sampling).
 */
class AdminActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminBinding
    private val prefs: SharedPreferences by lazy { getSharedPreferences(Prefs.FILE, MODE_PRIVATE) }
    private val profilePrefs by lazy { ProfilePrefsManager(this) }

    private var searchJob: Job? = null
    private var opcionesLauncher: List<Pair<String, String>> = emptyList()
    private var indicePapa = 0
    private var indiceRuben = 0
    private var perfilPorDefectoSeleccionado = Prefs.Default.PERFIL_POR_DEFECTO

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    // ── Selectores de foto ───────────────────────────────────────────────────

    private val pickFotoPapa = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            lifecycleScope.launch {
                val path = FileUtils.guardarImagenLocal(this@AdminActivity, it, "foto_papa_perfil.jpg")
                if (path != null) {
                    prefs.edit { putString(Prefs.Key.FOTO_PAPA, path) }
                    cargarFotoOptimizado(path, binding.imgPapaAdminPhoto)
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
                    cargarFotoOptimizado(path, binding.imgRubenAdminPhoto)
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
            withContext(DispatcherProvider.default) { escanearLaunchersHome() }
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
        searchJob?.cancel()
        okHttpClient.dispatcher.cancelAll()
        okHttpClient.dispatcher.executorService.shutdown()
        okHttpClient.connectionPool.evictAll()
        super.onDestroy()
    }

    private fun aplicarTema() {
        val tema = prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) ?: "Dark"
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
        binding.radioNoneDefault.setOnClickListener { seleccionarPerfilPorDefecto(AUTO_PROFILE_NONE) }

        binding.btnSelectorManual.setOnClickListener {
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            startActivity(Intent.createChooser(intent, "Selecciona Launcher"))
        }

        binding.btnGuardar.setOnClickListener { guardarCambios() }
        binding.btnVolver.setOnClickListener { finish() }

        binding.editUbicacion.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                // No se requiere acción previa a la edición de ubicación.
            }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s.toString().trim()
                if (query.length > 2) ejecutarBusquedaRemota(query)
            }
            override fun afterTextChanged(s: Editable?) {
                // No se requiere acción posterior a la edición de ubicación.
            }
        })
    }

    private fun seleccionarPerfilPorDefecto(valor: String) {
        perfilPorDefectoSeleccionado = resolverPerfilPorDefecto(valor)
        binding.radioPapaDefault.isChecked = perfilPorDefectoSeleccionado == ProfilePrefsManager.PROFILE_PAPA
        binding.radioRubenDefault.isChecked = perfilPorDefectoSeleccionado == ProfilePrefsManager.PROFILE_RUBEN
        binding.radioNoneDefault.isChecked = perfilPorDefectoSeleccionado == AUTO_PROFILE_NONE
    }

    /**
     * Optimización v4.7: Corre en hilo de fondo para no bloquear el inicio.
     */
    private suspend fun escanearLaunchersHome() {
        val intentHome = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
        // FIX S6524: Forzar inmutabilidad inmediata convirtiendo el resultado del sistema (MutableList) a List (Kotlin immutable)
        val launchers = packageManager.queryIntentActivities(intentHome, PackageManager.MATCH_DEFAULT_ONLY).toList()

        val tempLista = launchers.map { info ->
            val pkg = info.activityInfo.packageName
            val nombre = if (pkg == packageName) "BLACKBIRD" else info.loadLabel(packageManager).toString().uppercase()
            nombre to pkg
        }.sortedWith(compareBy({ it.first != "BLACKBIRD" }, { it.first }))
        
        withContext(DispatcherProvider.main) {
            opcionesLauncher = tempLista
        }
    }

    private fun cargarDatos() {
        binding.editUbicacion.setText(prefs.getString(Prefs.Key.UBICACION_NOM, Prefs.Default.UBICACION_NOM))
        binding.editNombrePapa.setText(prefs.getString(Prefs.Key.NOMBRE_PAPA, getString(R.string.nombre_papa_default)))
        binding.editNombreRuben.setText(prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(R.string.nombre_ruben_default)))
        seleccionarPerfilPorDefecto(
            prefs.getString(Prefs.Key.PERFIL_POR_DEFECTO, Prefs.Default.PERFIL_POR_DEFECTO)
                ?: Prefs.Default.PERFIL_POR_DEFECTO
        )

        cargarFotoOptimizado(prefs.getString(Prefs.Key.FOTO_PAPA, null),  binding.imgPapaAdminPhoto)
        cargarFotoOptimizado(prefs.getString(Prefs.Key.FOTO_RUBEN, null), binding.imgRubenAdminPhoto)

        if (opcionesLauncher.isNotEmpty()) {
            val pkgP = prefs.getString(Prefs.Key.PKG_PAPA, packageName)
            indicePapa = opcionesLauncher.indexOfFirst { it.second == pkgP }.takeIf { it >= 0 } ?: 0
            binding.txtLauncherPapa.text = opcionesLauncher[indicePapa].first

            val pkgR = prefs.getString(Prefs.Key.PKG_RUBEN, packageName)
            indiceRuben = opcionesLauncher.indexOfFirst { it.second == pkgR }.takeIf { it >= 0 } ?: 0
            binding.txtLauncherRuben.text = opcionesLauncher[indiceRuben].first
        }
    }

    private fun guardarCambios() {
        val nP = binding.editNombrePapa.text.toString().trim()
        val nR = binding.editNombreRuben.text.toString().trim()
        val ub = binding.editUbicacion.text.toString().trim()

        if (nP.isEmpty() || nR.isEmpty() || ub.isEmpty()) {
            AlertUtils.show(this, getString(R.string.toast_vacios))
            return
        }

        prefs.edit {
            putString(Prefs.Key.NOMBRE_PAPA, nP)
            putString(Prefs.Key.NOMBRE_RUBEN, nR)
            putString(Prefs.Key.UBICACION_NOM, ub)
            putString(Prefs.Key.PERFIL_POR_DEFECTO, perfilPorDefectoSeleccionado)
            if (opcionesLauncher.isNotEmpty()) {
                putString(Prefs.Key.PKG_PAPA, opcionesLauncher[indicePapa].second)
                putString(Prefs.Key.PKG_RUBEN, opcionesLauncher[indiceRuben].second)
            }
        }

        binding.btnGuardar.isEnabled = false
        lifecycleScope.launch {
            resolverYGuardarCoordenadas(ub)
            if (isFinishing || isDestroyed) return@launch
            AlertUtils.show(this@AdminActivity, getString(R.string.toast_guardados))
            finish()
        }
    }

    private suspend fun resolverYGuardarCoordenadas(ubicacion: String) {
        val coords = withContext(DispatcherProvider.io) {
            runCatching { resolverCoordenadas(ubicacion) }
                .onFailure { e ->
                    android.util.Log.e("AdminActivity", "Error crítico Geocoding: ${e.message}")
                }
                .getOrNull()
        }
        coords?.let { guardarLatLon(it.first, it.second) }
    }

    private suspend fun resolverCoordenadas(ubicacion: String): Pair<Double, Double>? {
        obtenerDireccionGeocoder(ubicacion)?.let { address ->
            return address.latitude to address.longitude
        }
        return fallbackCoordenadasNominatim(ubicacion)
    }

    private fun obtenerDireccionGeocoder(ubicacion: String): android.location.Address? {
        return try {
            val geocoder = Geocoder(this@AdminActivity)
            // Requerido por API 28 aunque esté depreciado en versiones superiores.
            // Se mantiene para garantizar compatibilidad con radios Android 9.
            @Suppress("DEPRECATION")
            geocoder.getFromLocationName(ubicacion, 1)?.firstOrNull()
        } catch (e: Exception) {
            android.util.Log.w("AdminActivity", "Geocoder nativo falló, probando fallback...")
            null
        }
    }

    private suspend fun fallbackCoordenadasNominatim(query: String): Pair<Double, Double>? = withContext(DispatcherProvider.io) {
        try {
            val url = "https://nominatim.openstreetmap.org/search?q=${Uri.encode(query)}&format=json&limit=1"
            val request = Request.Builder().url(url).header("User-Agent", "BlackBirdLauncher").build()
            okHttpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val json = response.body?.string() ?: return@withContext null
                    val array = JSONArray(json)
                    if (array.length() > 0) {
                        val obj = array.getJSONObject(0)
                        return@withContext Pair(obj.getDouble("lat"), obj.getDouble("lon"))
                    }
                }
            }
        } catch (_: Exception) {
            // Silenciamos excepción de red en fallback para no interrumpir el flujo.
        }
        null
    }

    private fun guardarLatLon(lat: Double, lon: Double) {
        profilePrefs.putCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, lat)
        profilePrefs.putCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, lon)
    }

    private fun ejecutarBusquedaRemota(query: String) {
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            delay(600) // Debounce más generoso para radios lentas
            val results = buscarSugerenciasUbicacion(query)
            if (!isActive || isFinishing || isDestroyed) return@launch
            if (!isFinishing && results.isNotEmpty()) {
                val adapter = ArrayAdapter(this@AdminActivity, android.R.layout.simple_dropdown_item_1line, results)
                binding.editUbicacion.setAdapter(adapter)
                if (binding.editUbicacion.hasFocus()) binding.editUbicacion.showDropDown()
            }
        }
    }

    private suspend fun buscarSugerenciasUbicacion(query: String): List<String> = withContext(DispatcherProvider.io) {
        try {
            val url = "https://nominatim.openstreetmap.org/search?q=${Uri.encode(query)}&countrycodes=es&format=json&limit=5"
            val request = Request.Builder().url(url).header("User-Agent", "BlackBirdLauncher").build()
            okHttpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val json = response.body?.string() ?: return@withContext emptyList()
                    return@withContext parsearResultadosUbicacion(json)
                }
            }
        } catch (_: Exception) {
            // Silenciamos error de sugerencias para no molestar al usuario mientras escribe.
        }
        emptyList()
    }

    private fun parsearResultadosUbicacion(json: String): List<String> {
        val array = JSONArray(json)
        return (0 until array.length()).map {
            val parts = array.getJSONObject(it).getString("display_name").split(",")
            (if (parts.size > 1) "${parts[0]}, ${parts[1]}" else parts[0]).trim()
        }
    }

    private fun cargarFotoOptimizado(path: String?, imageView: android.widget.ImageView) {
        if (path != null && File(path).exists()) {
            lifecycleScope.launch {
                val bmp = withContext(DispatcherProvider.io) {
                    val opts = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                        BitmapFactory.decodeFile(path, this)
                        // Sampling agresivo: limitamos a ~200px (suficiente para perfil de admin)
                        inSampleSize = maxOf(1, maxOf(outWidth, outHeight) / 200)
                        inJustDecodeBounds = false
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeFile(path, opts)
                }
                if (!isDestroyed) imageView.setImageBitmap(bmp) else bmp?.recycle()
            }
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
            AUTO_PROFILE_NONE -> AUTO_PROFILE_NONE
            else -> AUTO_PROFILE_NONE
        }

    private companion object {
        private const val AUTO_PROFILE_NONE = "NONE"
    }
}

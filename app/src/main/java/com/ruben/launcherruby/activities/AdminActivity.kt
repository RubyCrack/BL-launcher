package com.ruben.launcherruby.activities

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityAdminBinding
import com.ruben.launcherruby.utils.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class AdminActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminBinding
    private lateinit var prefs: SharedPreferences

    private var searchJob: Job? = null
    private var opcionesLauncher = mutableListOf<Pair<String, String>>()
    private var indicePapa = 0
    private var indiceRuben = 0

    // ── Selectores de foto ───────────────────────────────────────────────────

    private val pickFotoPapa = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val path = FileUtils.guardarImagenLocal(this, it, "foto_papa_perfil.jpg") ?: return@let
            prefs.edit().putString(Prefs.Key.FOTO_PAPA, path).apply()
            binding.imgPapaAdmin.setImageURI(Uri.fromFile(File(path)))
        }
    }

    private val pickFotoRuben = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val path = FileUtils.guardarImagenLocal(this, it, "foto_ruben_perfil.jpg") ?: return@let
            prefs.edit().putString(Prefs.Key.FOTO_RUBEN, path).apply()
            binding.imgRubenAdmin.setImageURI(Uri.fromFile(File(path)))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdminBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        escanearAppsLanzables()
        cargarDatos()
        configurarListeners()
    }

    override fun onResume() {
        super.onResume()
        window.ocultarBarrasSistema()
        aplicarTema()
    }

    private fun aplicarTema() {
        val tema = prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val accentViews = listOf(binding.btnGuardar, binding.txtLauncherPapa, binding.txtLauncherRuben)
        ThemeManager.applyTheme(tema, binding.animatedBackground, binding.backgroundGradient, accentViews)
    }

    private fun configurarListeners() {
        binding.txtLauncherPapa.setOnClickListener {
            if (opcionesLauncher.isNotEmpty()) {
                indicePapa = (indicePapa + 1) % opcionesLauncher.size
                binding.txtLauncherPapa.text = opcionesLauncher[indicePapa].first
            }
        }
        binding.txtLauncherRuben.setOnClickListener {
            if (opcionesLauncher.isNotEmpty()) {
                indiceRuben = (indiceRuben + 1) % opcionesLauncher.size
                binding.txtLauncherRuben.text = opcionesLauncher[indiceRuben].first
            }
        }

        binding.btnSelectorManual.setOnClickListener {
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            startActivity(Intent.createChooser(intent, "Selecciona Launcher"))
        }

        binding.framePapaAdmin.setOnClickListener { pickFotoPapa.launch(arrayOf("image/*")) }
        binding.frameRubenAdmin.setOnClickListener { pickFotoRuben.launch(arrayOf("image/*")) }

        binding.btnGuardar.setOnClickListener { guardarCambios() }
        binding.btnVolver.setOnClickListener { finish() }

        binding.editUbicacion.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s.toString().trim()
                if (query.length > 2) ejecutarBusquedaRemota(query)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun escanearAppsLanzables() {
        opcionesLauncher.clear()
        val visto = mutableSetOf<String>()

        // 1. Launchers HOME
        val intentHome = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
        packageManager.queryIntentActivities(intentHome, PackageManager.MATCH_DEFAULT_ONLY).forEach { info ->
            val pkg = info.activityInfo.packageName
            if (visto.add(pkg)) {
                val nombre = if (pkg == packageName) "BLACKBIRD" else info.loadLabel(packageManager).toString().uppercase()
                opcionesLauncher.add(nombre to pkg)
            }
        }

        // 2. Apps lanzables no-sistema
        val intentLauncher = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        packageManager.queryIntentActivities(intentLauncher, 0).forEach { info ->
            val pkg = info.activityInfo.packageName
            if (!pkg.startsWith("com.android") && !pkg.startsWith("com.google.android") && visto.add(pkg)) {
                opcionesLauncher.add(info.loadLabel(packageManager).toString().uppercase() to pkg)
            }
        }
        opcionesLauncher.sortBy { it.first }
    }

    private fun cargarDatos() {
        binding.editUbicacion.setText(prefs.getString(Prefs.Key.UBICACION_NOM, Prefs.Default.UBICACION_NOM))
        binding.editNombrePapa.setText(prefs.getString(Prefs.Key.NOMBRE_PAPA, getString(R.string.nombre_papa_default)))
        binding.editNombreRuben.setText(prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(R.string.nombre_ruben_default)))

        val pathPapa = prefs.getString(Prefs.Key.FOTO_PAPA, null)
        if (pathPapa != null && File(pathPapa).exists()) {
            binding.imgPapaAdmin.setImageURI(Uri.fromFile(File(pathPapa)))
        }

        val pathRuben = prefs.getString(Prefs.Key.FOTO_RUBEN, null)
        if (pathRuben != null && File(pathRuben).exists()) {
            binding.imgRubenAdmin.setImageURI(Uri.fromFile(File(pathRuben)))
        }

        if (opcionesLauncher.isNotEmpty()) {
            val pkgP = prefs.getString(Prefs.Key.PKG_PAPA, null)
            indicePapa = opcionesLauncher.indexOfFirst { it.second == pkgP }.coerceAtLeast(0)
            binding.txtLauncherPapa.text = opcionesLauncher[indicePapa].first

            val pkgR = prefs.getString(Prefs.Key.PKG_RUBEN, null)
            indiceRuben = opcionesLauncher.indexOfFirst { it.second == pkgR }.coerceAtLeast(0)
            binding.txtLauncherRuben.text = opcionesLauncher[indiceRuben].first
        }
    }

    private fun guardarCambios() {
        val nP = binding.editNombrePapa.text.toString().trim()
        val nR = binding.editNombreRuben.text.toString().trim()
        val ubi = binding.editUbicacion.text.toString().trim()

        if (nP.isEmpty() || nR.isEmpty() || ubi.isEmpty()) {
            AlertUtils.show(this, getString(R.string.toast_vacios))
            return
        }

        prefs.edit().apply {
            putString(Prefs.Key.NOMBRE_PAPA, nP)
            putString(Prefs.Key.NOMBRE_RUBEN, nR)
            putString(Prefs.Key.UBICACION_NOM, ubi)
            if (opcionesLauncher.isNotEmpty()) {
                putString(Prefs.Key.PKG_PAPA, opcionesLauncher[indicePapa].second)
                putString(Prefs.Key.PKG_RUBEN, opcionesLauncher[indiceRuben].second)
            }
        }.apply()

        // Geocoding en segundo plano con Corrutinas
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    GeocoderApi33.obtenerUbicacion(this@AdminActivity, ubi) { address ->
                        if (!isDestroyed && address != null) {
                            runOnUiThread { guardarLatLon(address) }
                        }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val geocoder = Geocoder(this@AdminActivity)
                    val address = geocoder.getFromLocationName(ubi, 1)?.firstOrNull()
                    if (!isDestroyed && address != null) {
                        runOnUiThread { guardarLatLon(address) }
                    }
                }
            } catch (e: Exception) { e.printStackTrace() }
        }

        AlertUtils.show(this, getString(R.string.toast_guardados))
        finish()
    }

    /**
     * Clase interna para aislar llamadas a APIs nuevas (Tiramisu+)
     * Esto evita que el Class Verifier de Android 9 (API 28) falle al cargar AdminActivity.
     */
    private object GeocoderApi33 {
        @android.annotation.TargetApi(Build.VERSION_CODES.TIRAMISU)
        fun obtenerUbicacion(context: android.content.Context, query: String, callback: (android.location.Address?) -> Unit) {
            try {
                Geocoder(context).getFromLocationName(query, 1) { addresses ->
                    callback(addresses.firstOrNull())
                }
            } catch (e: Exception) {
                callback(null)
            }
        }
    }

    private fun guardarLatLon(address: android.location.Address) {
        prefs.edit()
            .putFloat(Prefs.Key.LAT_DEFAULT, address.latitude.toFloat())
            .putFloat(Prefs.Key.LON_DEFAULT, address.longitude.toFloat())
            .apply()
    }

    private fun ejecutarBusquedaRemota(query: String) {
        searchJob?.cancel()
        searchJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(500)
            try {
                val url = URL("https://nominatim.openstreetmap.org/search?q=${query.replace(" ", "+")}&countrycodes=es&format=json&limit=5")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "BlackBirdLauncher")
                }
                if (conn.responseCode == 200) {
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    val array = JSONArray(text)
                    val results = (0 until array.length()).map {
                        val parts = array.getJSONObject(it).getString("display_name").split(",")
                        (if (parts.size > 1) "${parts[0]}, ${parts[1]}" else parts[0]).trim()
                    }
                    withContext(Dispatchers.Main) {
                        if (!isFinishing) {
                            val adapter = ArrayAdapter(this@AdminActivity, android.R.layout.simple_dropdown_item_1line, results)
                            binding.editUbicacion.setAdapter(adapter)
                            if (binding.editUbicacion.hasFocus()) binding.editUbicacion.showDropDown()
                        }
                    }
                }
            } catch (e: Exception) { e.printStackTrace() }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }
}
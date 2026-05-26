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
import android.view.WindowManager
import android.widget.ArrayAdapter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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
            lifecycleScope.launch {
                val path = FileUtils.guardarImagenLocal(this@AdminActivity, it, "foto_papa_perfil.jpg")
                if (path != null) {
                    prefs.edit().putString(Prefs.Key.FOTO_PAPA, path).apply()
                    binding.imgPapaAdminPhoto.setImageURI(Uri.fromFile(File(path)))
                }
            }
        }
    }

    private val pickFotoRuben = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            lifecycleScope.launch {
                val path = FileUtils.guardarImagenLocal(this@AdminActivity, it, "foto_ruben_perfil.jpg")
                if (path != null) {
                    prefs.edit().putString(Prefs.Key.FOTO_RUBEN, path).apply()
                    binding.imgRubenAdminPhoto.setImageURI(Uri.fromFile(File(path)))
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdminBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        escanearLaunchersHome()
        cargarDatos()
        configurarListeners()
    }

    override fun onResume() {
        super.onResume()
        window.ocultarBarrasSistema()
        aplicarTema()
    }

    private fun aplicarTema() {
        val tema = prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) ?: "Dark"

        // Lógica de color para textos y botones
        val esTemaClaro = (tema == "Light")
        val colorTexto = if (esTemaClaro) android.graphics.Color.BLACK else android.graphics.Color.WHITE

        binding.txtAdminTitle.setTextColor(colorTexto)
        binding.editNombrePapa.setTextColor(colorTexto)
        binding.editNombreRuben.setTextColor(colorTexto)

        // Botón Guardar (usamos backgroundTint para visibilidad)
        val colorBoton = if (esTemaClaro) android.graphics.Color.DKGRAY else android.graphics.Color.parseColor("#4CAF50")
        binding.btnGuardar.backgroundTintList = android.content.res.ColorStateList.valueOf(colorBoton)

        // Mantener tu llamada al ThemeManager para el fondo
        ThemeManager.applyTheme(tema, binding.animatedBackground, binding.backgroundGradient, emptyList())
    }

    private fun configurarListeners() {
        // Toca el bloque launcher → cicla al siguiente; al llegar al final vuelve al primero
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

        // Toca la foto → elige imagen
        binding.imgPapaAdmin.setOnClickListener { pickFotoPapa.launch(arrayOf("image/*")) }
        binding.imgRubenAdmin.setOnClickListener { pickFotoRuben.launch(arrayOf("image/*")) }

        binding.btnSelectorManual.setOnClickListener {
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            startActivity(Intent.createChooser(intent, "Selecciona Launcher"))
        }

        binding.btnGuardar.setOnClickListener { guardarCambios() }
        binding.btnVolver.setOnClickListener { finish() }

        binding.editUbicacion.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                // No action needed before text changes
            }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s.toString().trim()
                if (query.length > 2) ejecutarBusquedaRemota(query)
            }
            override fun afterTextChanged(s: Editable?) {
                // No action needed after text changes
            }
        })
    }

    /**
     * Solo carga launchers HOME — apps que pueden actuar como launcher del sistema.
     * Evita mezclar apps normales en la lista.
     */
    private fun escanearLaunchersHome() {
        opcionesLauncher.clear()

        val intentHome = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
        val launchers = packageManager.queryIntentActivities(intentHome, PackageManager.MATCH_DEFAULT_ONLY).toList()

        launchers.forEach { info ->
            val pkg = info.activityInfo.packageName
            val nombre = if (pkg == packageName) {
                "BLACKBIRD"
            } else {
                info.loadLabel(packageManager).toString().uppercase()
            }
            opcionesLauncher.add(nombre to pkg)
        }

        // Orden alfabético, excepto BLACKBIRD siempre primero
        opcionesLauncher.sortWith(compareBy({ it.first != "BLACKBIRD" }, { it.first }))
    }

    private fun cargarDatos() {
        binding.editUbicacion.setText(prefs.getString(Prefs.Key.UBICACION_NOM, Prefs.Default.UBICACION_NOM))
        binding.editNombrePapa.setText(prefs.getString(Prefs.Key.NOMBRE_PAPA, getString(R.string.nombre_papa_default)))
        binding.editNombreRuben.setText(prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(R.string.nombre_ruben_default)))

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
        val nombrePapa = binding.editNombrePapa.text.toString().trim()
        val nombreRuben = binding.editNombreRuben.text.toString().trim()
        val ubicacion = binding.editUbicacion.text.toString().trim()

        if (nombrePapa.isEmpty() || nombreRuben.isEmpty() || ubicacion.isEmpty()) {
            AlertUtils.show(this, getString(R.string.toast_vacios))
            return
        }

        actualizarPreferencias(nombrePapa, nombreRuben, ubicacion)
        resolverCoordenadasAsync(ubicacion)

        AlertUtils.show(this, getString(R.string.toast_guardados))
        finish()
    }

    private fun actualizarPreferencias(nombrePapa: String, nombreRuben: String, ubicacion: String) {
        prefs.edit().apply {
            putString(Prefs.Key.NOMBRE_PAPA, nombrePapa)
            putString(Prefs.Key.NOMBRE_RUBEN, nombreRuben)
            putString(Prefs.Key.UBICACION_NOM, ubicacion)
            if (opcionesLauncher.isNotEmpty()) {
                putString(Prefs.Key.PKG_PAPA, opcionesLauncher[indicePapa].second)
                putString(Prefs.Key.PKG_RUBEN, opcionesLauncher[indiceRuben].second)
            }
        }.apply()
    }

    private fun resolverCoordenadasAsync(ubicacion: String) {
        lifecycleScope.launch {
            withContext(DispatcherProvider.io) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        GeocoderApi33.obtenerUbicacion(this@AdminActivity, ubicacion) { address ->
                            if (!isDestroyed && address != null) {
                                runOnUiThread { guardarLatLon(address) }
                            }
                        }
                    } else {
                        obtenerUbicacionLegacy(ubicacion)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("AdminActivity", "Error Geocoder: ${e.message}")
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun obtenerUbicacionLegacy(ubicacion: String) {
        val geocoder = Geocoder(this@AdminActivity)
        val address = geocoder.getFromLocationName(ubicacion, 1)?.firstOrNull()
        if (!isDestroyed && address != null) {
            runOnUiThread { guardarLatLon(address) }
        }
    }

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
        searchJob = lifecycleScope.launch {
            delay(500)
            val results = buscarSugerenciasUbicacion(query)
            if (!isFinishing && results.isNotEmpty()) {
                val adapter = ArrayAdapter(this@AdminActivity, android.R.layout.simple_dropdown_item_1line, results)
                binding.editUbicacion.setAdapter(adapter)
                if (binding.editUbicacion.hasFocus()) binding.editUbicacion.showDropDown()
            }
        }
    }

    private suspend fun buscarSugerenciasUbicacion(query: String): List<String> = withContext(DispatcherProvider.io) {
        try {
            val encodedQuery = query.replace(" ", "+")
            val url = URL("https://nominatim.openstreetmap.org/search?q=$encodedQuery&countrycodes=es&format=json&limit=5")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "BlackBirdLauncher")
            }
            if (conn.responseCode == 200) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                return@withContext parsearResultadosUbicacion(text)
            }
        } catch (e: Exception) {
            android.util.Log.e("AdminActivity", "Error busqueda: ${e.message}")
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
                    val options = android.graphics.BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                        android.graphics.BitmapFactory.decodeFile(path, this)
                        inSampleSize = if (outWidth > 400) outWidth / 256 else 1
                        inJustDecodeBounds = false
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    }
                    android.graphics.BitmapFactory.decodeFile(path, options)
                }
                actualizarImagenSiCorresponde(bmp, imageView)
            }
        }
    }

    private fun actualizarImagenSiCorresponde(bmp: android.graphics.Bitmap?, imageView: android.widget.ImageView) {
        if (!isDestroyed) {
            imageView.setImageBitmap(bmp)
        } else {
            bmp?.recycle()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.ocultarBarrasSistema()
    }
}
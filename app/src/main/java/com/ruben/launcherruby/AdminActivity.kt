package com.ruben.launcherruby

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.databinding.ActivityAdminBinding
import java.io.File
import java.io.FileOutputStream
import android.location.Geocoder

class AdminActivity : AppCompatActivity() {

    companion object {
        const val PREFS             = "perfiles_prefs"
        const val KEY_NOMBRE_PAPA   = "nombre_papa"
        const val KEY_NOMBRE_RUBEN  = "nombre_ruben"
        const val KEY_FOTO_PAPA     = "foto_papa"
        const val KEY_FOTO_RUBEN    = "foto_ruben"
        const val KEY_SESION_ACTIVA = "sesion_activa"
        const val KEY_PKG_PAPA      = "pkg_papa"
        const val KEY_PKG_RUBEN     = "pkg_ruben"
        const val KEY_UBICACION_NOM = "ubicacion_nombre"
        const val KEY_LAT_DEFAULT   = "lat_default"
        const val KEY_LON_DEFAULT   = "lon_default"
    }

    private lateinit var binding: ActivityAdminBinding
    private lateinit var prefs: SharedPreferences

    private var searchJob: Thread? = null // Para cancelar búsquedas viejas si escribes rápido

    private var opcionesLauncher = mutableListOf<Pair<String, String>>()
    private var indicePapa = 0
    private var indiceRuben = 0

    // --- LANZADORES DE PERMISOS Y FOTOS ---
    private val requestPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (!isGranted) Toast.makeText(this, "Aviso: Las fotos podrían no cargar sin permiso", Toast.LENGTH_LONG).show()
    }

    private val pickFotoPapa = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val pathGuardado = guardarImagenLocal(it, "foto_papa_perfil.jpg")
            if (pathGuardado != null) {
                prefs.edit().putString(KEY_FOTO_PAPA, pathGuardado).apply()
                binding.imgPapaAdmin.setImageURI(Uri.fromFile(File(pathGuardado)))
            }
        }
    }

    private val pickFotoRuben = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val pathGuardado = guardarImagenLocal(it, "foto_ruben_perfil.jpg")
            if (pathGuardado != null) {
                prefs.edit().putString(KEY_FOTO_RUBEN, pathGuardado).apply()
                binding.imgRubenAdmin.setImageURI(Uri.fromFile(File(pathGuardado)))
            }
        }
    }

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            binding = ActivityAdminBinding.inflate(layoutInflater)
            setContentView(binding.root)

            prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

            // Pedir permiso de almacenamiento si es necesario
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
            }

            configurarCirculosAdmin()
            escanearLaunchersInstalados()
            cargarDatos()

            // Lógica de selección de Launcher (Cíclica)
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
                val intent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(Intent.createChooser(intent, "Selecciona Launcher"))
            }

            binding.framePapaAdmin.setOnClickListener { pickFotoPapa.launch(arrayOf("image/*")) }
            binding.frameRubenAdmin.setOnClickListener { pickFotoRuben.launch(arrayOf("image/*")) }
            binding.btnGuardar.setOnClickListener { guardarCambios() }
            binding.btnVolver.setOnClickListener {
                finish()
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }

            // --- BUSCADOR INTELIGENTE EN VIVO ---
            binding.editUbicacion.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val query = s.toString().trim()
                    if (query.length > 2) { // Empezar a buscar a partir de 3 letras
                        ejecutarBusquedaRemota(query)
                    }
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })

        }

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        ocultarBarrasSistema()
    }

    private fun ocultarBarrasSistema() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN)
    }

    private fun escanearLaunchersInstalados() {
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
        val resolveInfos = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        opcionesLauncher.clear()

        for (info in resolveInfos) {
            val pkgName = info.activityInfo.packageName

            // 🛡️ ESCUDO 1: Ignoramos los procesos fantasma del sistema Android
            if (pkgName.contains("fallback", ignoreCase = true) ||
                pkgName.contains("setupwizard", ignoreCase = true)) {
                continue
            }

            var appName = info.loadLabel(packageManager).toString().trim().uppercase()

            // 🛡️ ESCUDO 2: Si el launcher no tiene nombre, le ponemos uno para que NUNCA mida 0 píxeles
            if (appName.isEmpty()) {
                appName = "SISTEMA ($pkgName)"
            }

            // Añadimos a la lista si no es nuestro propio Launcher Ruby
            if (pkgName != packageName) {
                opcionesLauncher.add(Pair(appName, pkgName))
            }
        }

        // Salvavidas por si falla todo
        if (opcionesLauncher.isEmpty()) {
            opcionesLauncher.add(Pair("RADIO ORIGINAL", "com.android.launcher3"))
        }
    }

    private fun guardarImagenLocal(uri: Uri, fileName: String): String? {
        return try {
            val inputStream = contentResolver.openInputStream(uri) ?: return null
            val file = File(filesDir, fileName)
            val outputStream = FileOutputStream(file)
            inputStream.copyTo(outputStream)
            inputStream.close()
            outputStream.close()
            file.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun configurarCirculosAdmin() {
        listOf(binding.framePapaAdmin, binding.frameRubenAdmin).forEach { vista ->
            vista.apply {
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
                clipToOutline = true
            }
        }
    }

    private fun cargarDatos() {
        // Cargar ciudad guardada
        binding.editUbicacion.setText(prefs.getString(KEY_UBICACION_NOM, "Salamanca, ES"))

        // Cargar nombres
        binding.editNombrePapa.setText(prefs.getString(KEY_NOMBRE_PAPA, getString(R.string.nombre_papa_default)))
        binding.editNombreRuben.setText(prefs.getString(KEY_NOMBRE_RUBEN, getString(R.string.nombre_ruben_default)))

        // Cargar fotos si existen
        listOf(Pair(KEY_FOTO_PAPA, binding.imgPapaAdmin), Pair(KEY_FOTO_RUBEN, binding.imgRubenAdmin)).forEach { (key, img) ->
            val path = prefs.getString(key, null)
            if (!path.isNullOrEmpty()) {
                val file = File(path)
                if (file.exists()) img.setImageURI(Uri.fromFile(file))
            }
        }

        // Seleccionar en la lista los launchers que ya estaban guardados
        if (opcionesLauncher.isNotEmpty()) {
            val pkgP = prefs.getString(KEY_PKG_PAPA, "com.android.launcher3")
            indicePapa = opcionesLauncher.indexOfFirst { it.second == pkgP }.coerceAtLeast(0)
            binding.txtLauncherPapa.text = opcionesLauncher[indicePapa].first

            val pkgR = prefs.getString(KEY_PKG_RUBEN, "com.telenav.launcher")
            indiceRuben = opcionesLauncher.indexOfFirst { it.second == pkgR }.coerceAtLeast(0)
            binding.txtLauncherRuben.text = opcionesLauncher[indiceRuben].first
        }
    }

    private fun guardarCambios() {
        val nPapa = binding.editNombrePapa.text.toString().trim().uppercase()
        val nRuben = binding.editNombreRuben.text.toString().trim().uppercase()
        val ciudad = binding.editUbicacion.text.toString().trim()

        if (nPapa.isEmpty() || nRuben.isEmpty() || ciudad.isEmpty()) {
            Toast.makeText(this, "Rellena todos los campos", Toast.LENGTH_SHORT).show()
            return
        }

        val editor = prefs.edit()
        editor.putString(KEY_NOMBRE_PAPA, nPapa)
        editor.putString(KEY_NOMBRE_RUBEN, nRuben)
        editor.putString(KEY_UBICACION_NOM, ciudad)

        // 🔥 IMPORTANTE: Guardamos también el PAQUETE del launcher seleccionado
        if (opcionesLauncher.isNotEmpty()) {
            editor.putString(KEY_PKG_PAPA, opcionesLauncher[indicePapa].second)
            editor.putString(KEY_PKG_RUBEN, opcionesLauncher[indiceRuben].second)
        }

        // --- TRADUCIR CIUDAD A COORDENADAS ---
        try {
            val geocoder = Geocoder(this)
            val direcciones = geocoder.getFromLocationName(ciudad, 1)
            if (!direcciones.isNullOrEmpty()) {
                val loc = direcciones[0]
                editor.putFloat(KEY_LAT_DEFAULT, loc.latitude.toFloat())
                editor.putFloat(KEY_LON_DEFAULT, loc.longitude.toFloat())
            } else {
                Toast.makeText(this, "Ciudad no encontrada, usando última válida", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        editor.apply()
        Toast.makeText(this, "Configuración guardada", Toast.LENGTH_SHORT).show()

        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun ejecutarBusquedaRemota(query: String) {
        // 1. Cancelamos la búsqueda anterior inmediatamente
        searchJob?.interrupt()

        searchJob = Thread {
            try {
                // 💡 MEJORA 1: Debounce (Espera 500ms antes de llamar a Internet)
                // Si el usuario escribe otra letra antes de medio segundo, este hilo muere
                // y no gastamos datos ni procesador de la radio innecesariamente.
                Thread.sleep(500)

                val urlString = "https://nominatim.openstreetmap.org/search?q=${query.replace(" ", "+")}&countrycodes=es&format=json&addressdetails=1&limit=5"
                val connection = java.net.URL(urlString).openConnection() as java.net.HttpURLConnection
                connection.setRequestProperty("User-Agent", "BlackBirdLauncher-CarApp")

                if (connection.responseCode == 200) {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    val jsonArray = org.json.JSONArray(response)
                    val resultados = mutableListOf<String>()

                    for (i in 0 until jsonArray.length()) {
                        val obj = jsonArray.getJSONObject(i)
                        val nombreLargo = obj.getString("display_name")
                        val partes = nombreLargo.split(",")
                        // Limpiamos el nombre: "Salamanca, Castilla y León" en vez de toda la dirección postal
                        val nombreCorto = if (partes.size > 2) "${partes[0]}, ${partes[1]}" else partes[0]
                        resultados.add(nombreCorto.trim())
                    }

                    runOnUiThread {
                        // 🎨 MEJORA 2: Usamos tu item_dropdown personalizado
                        val adapter = android.widget.ArrayAdapter(this, R.layout.item_dropdown, resultados)
                        binding.editUbicacion.setAdapter(adapter)

                        // Solo mostramos si el usuario todavía tiene el foco en el buscador
                        if (!isFinishing && binding.editUbicacion.hasFocus()) {
                            binding.editUbicacion.showDropDown()
                        }
                    }
                }
            } catch (e: InterruptedException) {
                // Es normal: el hilo se canceló porque el usuario escribió otra letra
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        searchJob?.start()
    }
}
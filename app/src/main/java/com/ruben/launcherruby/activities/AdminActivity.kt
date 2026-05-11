package com.ruben.launcherruby.activities

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Outline
import android.location.Geocoder
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.databinding.ActivityAdminBinding
import com.ruben.launcherruby.utils.Prefs
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class AdminActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminBinding
    private lateinit var prefs: SharedPreferences

    private var searchJob: Thread? = null

    private var opcionesLauncher = mutableListOf<Pair<String, String>>()
    private var indicePapa  = 0
    private var indiceRuben = 0

    // ── Permisos y selectores de foto ────────────────────────────────────────

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (!isGranted)
                Toast.makeText(this, "Aviso: Las fotos podrían no cargar sin permiso", Toast.LENGTH_LONG).show()
        }

    private val pickFotoPapa =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let {
                val path = guardarImagenLocal(it, "foto_papa_perfil.jpg") ?: return@let
                prefs.edit().putString(Prefs.Key.FOTO_PAPA, path).apply()
                binding.imgPapaAdmin.setImageURI(Uri.fromFile(File(path)))
            }
        }

    private val pickFotoRuben =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let {
                val path = guardarImagenLocal(it, "foto_ruben_perfil.jpg") ?: return@let
                prefs.edit().putString(Prefs.Key.FOTO_RUBEN, path).apply()
                binding.imgRubenAdmin.setImageURI(Uri.fromFile(File(path)))
            }
        }

    // ── Ciclo de vida ────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdminBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        configurarCirculosAdmin()
        escanearAppsLanzables()   // FIX: escanea TODAS las apps, no solo HOME launchers
        cargarDatos()

        // Selección cíclica de launcher para cada perfil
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
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) },
                "Selecciona Launcher"
            ))
        }

        binding.framePapaAdmin.setOnClickListener  { pickFotoPapa.launch(arrayOf("image/*")) }
        binding.frameRubenAdmin.setOnClickListener { pickFotoRuben.launch(arrayOf("image/*")) }
        binding.btnGuardar.setOnClickListener      { guardarCambios() }
        binding.btnVolver.setOnClickListener {
            finish()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }

        binding.editUbicacion.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (s.toString().trim().length > 2) ejecutarBusquedaRemota(s.toString().trim())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        ocultarBarrasSistema()
    }

    // ── Escaneo de apps ──────────────────────────────────────────────────────

    /**
     * FIX PRINCIPAL: antes solo se consultaban apps con CATEGORY_HOME, por lo que
     * el launcher del coche (que no se declara HOME) nunca aparecía en la lista.
     *
     * Ahora se escanean en dos pasadas:
     *   1. Apps con CATEGORY_HOME  →  launchers del sistema (BLACKBIRD, launcher3…)
     *   2. Todas las apps lanzables (CATEGORY_LAUNCHER) que NO sean del sistema
     *      (paquetes android.*, com.android.*, com.google.android.*)
     *      →  apps de coche, navegación, etc.
     *
     * El resultado se une, se deduplicada por paquete y se ordena alfabéticamente.
     */
    private fun escanearAppsLanzables() {
        opcionesLauncher.clear()
        val visto = mutableSetOf<String>()

        // ── Pasada 1: launchers HOME ─────────────────────────────────────────
        val intentHome = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
        packageManager.queryIntentActivities(intentHome, PackageManager.MATCH_DEFAULT_ONLY)
            .forEach { info ->
                val pkg = info.activityInfo.packageName
                if (pkg.contains("fallback",    ignoreCase = true)) return@forEach
                if (pkg.contains("setupwizard", ignoreCase = true)) return@forEach
                if (!visto.add(pkg)) return@forEach

                val nombre = if (pkg == packageName) "BLACKBIRD LAUNCHER"
                else info.loadLabel(packageManager).toString().trim().uppercase()
                    .ifEmpty { "SISTEMA ($pkg)" }
                opcionesLauncher.add(nombre to pkg)
            }

        // ── Pasada 2: apps lanzables no-sistema ──────────────────────────────
        val intentLauncher = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        packageManager.queryIntentActivities(intentLauncher, 0)
            .forEach { info ->
                val pkg = info.activityInfo.packageName
                // Excluir paquetes del sistema Android puro y nuestro propio launcher
                if (pkg == packageName)              return@forEach
                if (pkg.startsWith("android"))       return@forEach
                if (pkg.startsWith("com.android."))  return@forEach
                if (pkg.startsWith("com.google.android.")) return@forEach
                if (!visto.add(pkg))                 return@forEach   // deduplicar

                val nombre = info.loadLabel(packageManager).toString().trim().uppercase()
                    .ifEmpty { pkg.uppercase() }
                opcionesLauncher.add(nombre to pkg)
            }

        // Ordenar alfabéticamente, con BLACKBIRD siempre primero
        opcionesLauncher.sortWith(compareBy(
            { if (it.second == packageName) 0 else 1 },
            { it.first }
        ))

        // Salvavidas
        if (opcionesLauncher.isEmpty()) {
            opcionesLauncher.add("RADIO ORIGINAL" to "com.android.launcher3")
        }
    }

    // ── Datos ────────────────────────────────────────────────────────────────

    private fun cargarDatos() {
        binding.editUbicacion.setText(
            prefs.getString(Prefs.Key.UBICACION_NOM, Prefs.Default.UBICACION_NOM)
        )
        binding.editNombrePapa.setText(
            prefs.getString(Prefs.Key.NOMBRE_PAPA, getString(com.ruben.launcherruby.R.string.nombre_papa_default))
        )
        binding.editNombreRuben.setText(
            prefs.getString(Prefs.Key.NOMBRE_RUBEN, getString(com.ruben.launcherruby.R.string.nombre_ruben_default))
        )

        listOf(Prefs.Key.FOTO_PAPA to binding.imgPapaAdmin,
            Prefs.Key.FOTO_RUBEN to binding.imgRubenAdmin).forEach { (key, img) ->
            val path = prefs.getString(key, null)
            if (!path.isNullOrEmpty()) {
                val f = File(path)
                if (f.exists()) img.setImageURI(Uri.fromFile(f))
            }
        }

        if (opcionesLauncher.isNotEmpty()) {
            // FIX: si el paquete guardado no está en la lista (app desinstalada),
            // quedamos en el índice 0 y mostramos un aviso visual en lugar de
            // silenciosamente seleccionar una app incorrecta.
            val pkgP = prefs.getString(Prefs.Key.PKG_PAPA, null)
            indicePapa = opcionesLauncher.indexOfFirst { it.second == pkgP }
            if (indicePapa < 0) {
                indicePapa = 0
                if (pkgP != null)
                    Toast.makeText(this, "App de Perfil 1 no encontrada, selecciona otra", Toast.LENGTH_LONG).show()
            }
            binding.txtLauncherPapa.text = opcionesLauncher[indicePapa].first

            val pkgR = prefs.getString(Prefs.Key.PKG_RUBEN, null)
            indiceRuben = opcionesLauncher.indexOfFirst { it.second == pkgR }
            if (indiceRuben < 0) {
                indiceRuben = 0
                if (pkgR != null)
                    Toast.makeText(this, "App de Rubén no encontrada, selecciona otra", Toast.LENGTH_LONG).show()
            }
            binding.txtLauncherRuben.text = opcionesLauncher[indiceRuben].first
        }
    }

    private fun guardarCambios() {
        val nPapa  = binding.editNombrePapa.text.toString().trim().uppercase()
        val nRuben = binding.editNombreRuben.text.toString().trim().uppercase()
        val ciudad = binding.editUbicacion.text.toString().trim()

        if (nPapa.isEmpty() || nRuben.isEmpty() || ciudad.isEmpty()) {
            Toast.makeText(this, "Rellena todos los campos", Toast.LENGTH_SHORT).show()
            return
        }

        val editor = prefs.edit()
        editor.putString(Prefs.Key.NOMBRE_PAPA,   nPapa)
        editor.putString(Prefs.Key.NOMBRE_RUBEN,  nRuben)
        editor.putString(Prefs.Key.UBICACION_NOM, ciudad)
        if (opcionesLauncher.isNotEmpty()) {
            editor.putString(Prefs.Key.PKG_PAPA,  opcionesLauncher[indicePapa].second)
            editor.putString(Prefs.Key.PKG_RUBEN, opcionesLauncher[indiceRuben].second)
        }
        editor.apply()

        Toast.makeText(this, "Configuración guardada ✓", Toast.LENGTH_SHORT).show()
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)

        // Geocoding en segundo plano — la Activity ya cerró, usamos applicationContext
        val appContext = applicationContext
        Thread {
            try {
                @Suppress("DEPRECATION")
                val dirs = Geocoder(appContext).getFromLocationName(ciudad, 1)
                if (!dirs.isNullOrEmpty()) {
                    appContext.getSharedPreferences(Prefs.FILE, MODE_PRIVATE).edit()
                        .putFloat(Prefs.Key.LAT_DEFAULT, dirs[0].latitude.toFloat())
                        .putFloat(Prefs.Key.LON_DEFAULT, dirs[0].longitude.toFloat())
                        .apply()
                }
            } catch (e: Exception) { e.printStackTrace() }
        }.start()
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun configurarCirculosAdmin() {
        listOf(binding.framePapaAdmin, binding.frameRubenAdmin).forEach { vista ->
            vista.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            vista.clipToOutline = true
        }
    }

    private fun guardarImagenLocal(uri: Uri, fileName: String): String? = try {
        val input  = contentResolver.openInputStream(uri) ?: return null
        val file   = File(filesDir, fileName)
        FileOutputStream(file).use { input.copyTo(it) }
        input.close()
        file.absolutePath
    } catch (e: Exception) { e.printStackTrace(); null }

    private fun ejecutarBusquedaRemota(query: String) {
        searchJob?.interrupt()
        searchJob = Thread {
            try {
                Thread.sleep(500)
                val url = "https://nominatim.openstreetmap.org/search" +
                        "?q=${query.replace(" ", "+")}&countrycodes=es&format=json&addressdetails=1&limit=5"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "BlackBirdLauncher-CarApp")
                }
                if (conn.responseCode == 200) {
                    val arr  = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    val list = (0 until arr.length()).map {
                        val partes = arr.getJSONObject(it).getString("display_name").split(",")
                        (if (partes.size > 2) "${partes[0]}, ${partes[1]}" else partes[0]).trim()
                    }
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        binding.editUbicacion.setAdapter(
                            ArrayAdapter(this, com.ruben.launcherruby.R.layout.item_dropdown, list)
                        )
                        if (binding.editUbicacion.hasFocus()) binding.editUbicacion.showDropDown()
                    }
                }
            } catch (_: InterruptedException) {
            } catch (e: Exception) { e.printStackTrace() }
        }
        searchJob?.start()
    }

    private fun ocultarBarrasSistema() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                )
    }
}
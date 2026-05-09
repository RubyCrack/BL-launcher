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
    }

    private lateinit var binding: ActivityAdminBinding
    private lateinit var prefs: SharedPreferences

    private var opcionesLauncher = mutableListOf<Pair<String, String>>()
    private var indicePapa = 0
    private var indiceRuben = 0

    private val requestPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (!isGranted) {
            Toast.makeText(this, "Si no das permiso, algunas fotos podrían no cargar", Toast.LENGTH_LONG).show()
        }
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

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        configurarCirculosAdmin()
        escanearLaunchersInstalados()
        cargarDatos()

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
    }

    // --- NUEVO: MODO INMERSIVO ABSOLUTO ---
    override fun onResume() {
        super.onResume()
        ocultarBarrasSistema()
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
    // ----------------------------------------

    private fun escanearLaunchersInstalados() {
        val intent = Intent(Intent.ACTION_MAIN)
        intent.addCategory(Intent.CATEGORY_HOME)

        val resolveInfos = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        opcionesLauncher.clear()

        for (info in resolveInfos) {
            val pkgName = info.activityInfo.packageName
            val appName = info.loadLabel(packageManager).toString().uppercase()
            if (pkgName != packageName) {
                opcionesLauncher.add(Pair(appName, pkgName))
            }
        }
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
            Toast.makeText(this, getString(R.string.error_generic), Toast.LENGTH_SHORT).show()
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
        binding.editNombrePapa.setText(prefs.getString(KEY_NOMBRE_PAPA, getString(R.string.nombre_papa_default)))
        binding.editNombreRuben.setText(prefs.getString(KEY_NOMBRE_RUBEN, getString(R.string.nombre_ruben_default)))

        val pathPapa = prefs.getString(KEY_FOTO_PAPA, null)
        if (!pathPapa.isNullOrEmpty()) {
            val file = File(pathPapa)
            if (file.exists()) binding.imgPapaAdmin.setImageURI(Uri.fromFile(file))
        }

        val pathRuben = prefs.getString(KEY_FOTO_RUBEN, null)
        if (!pathRuben.isNullOrEmpty()) {
            val file = File(pathRuben)
            if (file.exists()) binding.imgRubenAdmin.setImageURI(Uri.fromFile(file))
        }

        if (opcionesLauncher.isNotEmpty()) {
            val pkgPapa = prefs.getString(KEY_PKG_PAPA, "com.android.launcher3")
            indicePapa = opcionesLauncher.indexOfFirst { it.second == pkgPapa }.coerceAtLeast(0)
            binding.txtLauncherPapa.text = opcionesLauncher[indicePapa].first

            val pkgRuben = prefs.getString(KEY_PKG_RUBEN, "com.telenav.launcher")
            indiceRuben = opcionesLauncher.indexOfFirst { it.second == pkgRuben }.coerceAtLeast(0)
            binding.txtLauncherRuben.text = opcionesLauncher[indiceRuben].first
        }
    }

    private fun guardarCambios() {
        val nPapa = binding.editNombrePapa.text.toString().trim().uppercase()
        val nRuben = binding.editNombreRuben.text.toString().trim().uppercase()

        if (nPapa.isEmpty() || nRuben.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_vacios), Toast.LENGTH_SHORT).show()
            return
        }

        val editor = prefs.edit()
            .putString(KEY_NOMBRE_PAPA, nPapa)
            .putString(KEY_NOMBRE_RUBEN, nRuben)
            .remove(KEY_SESION_ACTIVA)

        if (opcionesLauncher.isNotEmpty()) {
            editor.putString(KEY_PKG_PAPA, opcionesLauncher[indicePapa].second)
            editor.putString(KEY_PKG_RUBEN, opcionesLauncher[indiceRuben].second)
        }

        editor.apply()

        Toast.makeText(this, getString(R.string.toast_guardados), Toast.LENGTH_SHORT).show()
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }
}
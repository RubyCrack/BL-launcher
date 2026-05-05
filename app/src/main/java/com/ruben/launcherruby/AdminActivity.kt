package com.ruben.launcherruby

import android.Manifest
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
    }

    private lateinit var binding: ActivityAdminBinding
    private lateinit var prefs: SharedPreferences

    // 1. GESTIÓN DE PERMISOS DINÁMICOS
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
        // 2. MAGIA DE VIEWBINDING (Sustituye al setContentView tradicional)
        binding = ActivityAdminBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

        // Pedir permiso de almacenamiento si no lo tenemos (Android 9 lo requiere)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        configurarCirculosAdmin()
        cargarDatos()

        // 3. USO DE VIEWBINDING (Ya no hay findViewById)
        binding.framePapaAdmin.setOnClickListener { pickFotoPapa.launch(arrayOf("image/*")) }
        binding.frameRubenAdmin.setOnClickListener { pickFotoRuben.launch(arrayOf("image/*")) }
        binding.btnGuardar.setOnClickListener { guardarCambios() }
        binding.btnVolver.setOnClickListener {
            finish()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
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
    }

    private fun guardarCambios() {
        val nPapa = binding.editNombrePapa.text.toString().trim().uppercase()
        val nRuben = binding.editNombreRuben.text.toString().trim().uppercase()

        if (nPapa.isEmpty() || nRuben.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_vacios), Toast.LENGTH_SHORT).show()
            return
        }

        prefs.edit()
            .putString(KEY_NOMBRE_PAPA, nPapa)
            .putString(KEY_NOMBRE_RUBEN, nRuben)
            .remove(KEY_SESION_ACTIVA)
            .apply()

        Toast.makeText(this, getString(R.string.toast_guardados), Toast.LENGTH_SHORT).show()
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }
}
package com.ruben.launcherruby

import android.content.SharedPreferences
import android.graphics.Outline
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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

    private lateinit var prefs: SharedPreferences
    private lateinit var imgPapa: ImageView
    private lateinit var imgRuben: ImageView
    private lateinit var editNombrePapa: EditText
    private lateinit var editNombreRuben: EditText

    // Registrar selección de foto Perfil 1 y guardar COPIA LOCAL
    private val pickFotoPapa = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val pathGuardado = guardarImagenLocal(it, "foto_papa_perfil.jpg")
            if (pathGuardado != null) {
                prefs.edit().putString(KEY_FOTO_PAPA, pathGuardado).apply()
                imgPapa.setImageURI(Uri.fromFile(File(pathGuardado)))
            }
        }
    }

    // Registrar selección de foto Rubén y guardar COPIA LOCAL
    private val pickFotoRuben = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val pathGuardado = guardarImagenLocal(it, "foto_ruben_perfil.jpg")
            if (pathGuardado != null) {
                prefs.edit().putString(KEY_FOTO_RUBEN, pathGuardado).apply()
                imgRuben.setImageURI(Uri.fromFile(File(pathGuardado)))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_admin)

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

        imgPapa = findViewById(R.id.imgPapaAdmin)
        imgRuben = findViewById(R.id.imgRubenAdmin)
        editNombrePapa = findViewById(R.id.editNombrePapa)
        editNombreRuben = findViewById(R.id.editNombreRuben)

        configurarCirculosAdmin()
        cargarDatos()

        findViewById<View>(R.id.framePapaAdmin).setOnClickListener { pickFotoPapa.launch(arrayOf("image/*")) }
        findViewById<View>(R.id.frameRubenAdmin).setOnClickListener { pickFotoRuben.launch(arrayOf("image/*")) }

        findViewById<View>(R.id.btnGuardar).setOnClickListener { guardarCambios() }

        findViewById<View>(R.id.btnVolver).setOnClickListener {
            finish()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    // --- MAGIA: GUARDAR LA FOTO EN LA MEMORIA PRIVADA DE LA APP ---
    private fun guardarImagenLocal(uri: Uri, fileName: String): String? {
        return try {
            val inputStream = contentResolver.openInputStream(uri) ?: return null
            val file = File(filesDir, fileName) // Carpeta blindada de tu app
            val outputStream = FileOutputStream(file)

            inputStream.copyTo(outputStream) // Hacemos un clon de la foto

            inputStream.close()
            outputStream.close()

            file.absolutePath // Devolvemos dónde la hemos escondido
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, getString(R.string.error_generic), Toast.LENGTH_SHORT).show()
            null
        }
    }

    private fun configurarCirculosAdmin() {
        listOf(R.id.framePapaAdmin, R.id.frameRubenAdmin).forEach { id ->
            findViewById<View>(id).apply {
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
        editNombrePapa.setText(prefs.getString(KEY_NOMBRE_PAPA, getString(R.string.nombre_papa_default)))
        editNombreRuben.setText(prefs.getString(KEY_NOMBRE_RUBEN, getString(R.string.nombre_ruben_default)))

        // Cargar desde la ruta local física
        val pathPapa = prefs.getString(KEY_FOTO_PAPA, null)
        if (!pathPapa.isNullOrEmpty()) {
            val file = File(pathPapa)
            if (file.exists()) imgPapa.setImageURI(Uri.fromFile(file))
        }

        val pathRuben = prefs.getString(KEY_FOTO_RUBEN, null)
        if (!pathRuben.isNullOrEmpty()) {
            val file = File(pathRuben)
            if (file.exists()) imgRuben.setImageURI(Uri.fromFile(file))
        }
    }

    private fun guardarCambios() {
        val nPapa = editNombrePapa.text.toString().trim().uppercase()
        val nRuben = editNombreRuben.text.toString().trim().uppercase()

        if (nPapa.isEmpty() || nRuben.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_vacios), Toast.LENGTH_SHORT).show()
            return
        }

        prefs.edit()
            .putString(KEY_NOMBRE_PAPA, nPapa)
            .putString(KEY_NOMBRE_RUBEN, nRuben)
            .remove(KEY_SESION_ACTIVA) // Forzamos a elegir perfil tras cambiar nombres
            .apply()

        Toast.makeText(this, getString(R.string.toast_guardados), Toast.LENGTH_SHORT).show()
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }
}
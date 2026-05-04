package com.ruben.launcherruby

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class AdminActivity : AppCompatActivity() {

    companion object {
        const val PREFS = "perfiles_prefs"
        const val KEY_NOMBRE_PAPA  = "nombre_papa"
        const val KEY_NOMBRE_RUBEN = "nombre_ruben"
        const val KEY_FOTO_PAPA    = "foto_papa"
        const val KEY_FOTO_RUBEN   = "foto_ruben"
        const val KEY_SESION_ACTIVA = "sesion_activa"
        private const val REQ_FOTO_PAPA  = 1
        private const val REQ_FOTO_RUBEN = 2
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var imgPapa: ImageView
    private lateinit var imgRuben: ImageView
    private lateinit var editNombrePapa: EditText
    private lateinit var editNombreRuben: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_admin)

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

        imgPapa         = findViewById(R.id.imgPapa)
        imgRuben        = findViewById(R.id.imgRuben)
        editNombrePapa  = findViewById(R.id.editNombrePapa)
        editNombreRuben = findViewById(R.id.editNombreRuben)

        // Cargar datos guardados
        editNombrePapa.setText(prefs.getString(KEY_NOMBRE_PAPA, "PERFIL 1"))
        editNombreRuben.setText(prefs.getString(KEY_NOMBRE_RUBEN, "PERFIL 2"))
        cargarFoto(prefs.getString(KEY_FOTO_PAPA, null), imgPapa)
        cargarFoto(prefs.getString(KEY_FOTO_RUBEN, null), imgRuben)

        // Botones cambiar foto
        findViewById<TextView>(R.id.btnCambiarFotoPapa).setOnClickListener {
            abrirGaleria(REQ_FOTO_PAPA)
        }
        imgPapa.setOnClickListener { abrirGaleria(REQ_FOTO_PAPA) }

        findViewById<TextView>(R.id.btnCambiarFotoRuben).setOnClickListener {
            abrirGaleria(REQ_FOTO_RUBEN)
        }
        imgRuben.setOnClickListener { abrirGaleria(REQ_FOTO_RUBEN) }

        // Guardar
        findViewById<TextView>(R.id.btnGuardar).setOnClickListener {
            guardarCambios()
        }

        // Volver (CORREGIDO)
        findViewById<TextView>(R.id.btnVolver).setOnClickListener {
            // Borramos la sesión para que al volver nos deje elegir de nuevo
            prefs.edit().remove(KEY_SESION_ACTIVA).apply()

            // Volvemos a la pantalla de perfiles reiniciándola
            val intent = Intent(this, MainActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            finish()
        }
    } // <--- Aquí faltaba cerrar el onCreate

    private fun abrirGaleria(requestCode: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, requestCode)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return

        val uri = data?.data ?: return

        contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
        )

        when (requestCode) {
            REQ_FOTO_PAPA  -> {
                imgPapa.setImageURI(uri)
                prefs.edit().putString(KEY_FOTO_PAPA, uri.toString()).apply()
            }
            REQ_FOTO_RUBEN -> {
                imgRuben.setImageURI(uri)
                prefs.edit().putString(KEY_FOTO_RUBEN, uri.toString()).apply()
            }
        }
    }

    private fun cargarFoto(uriString: String?, imageView: ImageView) {
        if (uriString != null) {
            try {
                imageView.setImageURI(Uri.parse(uriString))
            } catch (e: Exception) { /* Foto no encontrada */ }
        }
    }

    private fun guardarCambios() {
        val nombrePapa  = editNombrePapa.text.toString().trim()
        val nombreRuben = editNombreRuben.text.toString().trim()

        if (nombrePapa.isEmpty() || nombreRuben.isEmpty()) {
            Toast.makeText(this, "Los nombres no pueden estar vacíos", Toast.LENGTH_SHORT).show()
            return
        }

        prefs.edit()
            .putString(KEY_NOMBRE_PAPA, nombrePapa.uppercase())
            .putString(KEY_NOMBRE_RUBEN, nombreRuben.uppercase())
            .remove(KEY_SESION_ACTIVA) // Olvidamos quién entró para poder elegir de nuevo
            .apply()

        Toast.makeText(this, "¡Cambios guardados!", Toast.LENGTH_SHORT).show()

        // Al guardar, volvemos al selector
        val intent = Intent(this, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        finish()
    }
}
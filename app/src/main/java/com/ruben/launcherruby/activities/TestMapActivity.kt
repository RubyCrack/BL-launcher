package com.ruben.launcherruby.test

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.util.Log
import android.view.SurfaceHolder
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.databinding.ActivityTestMapBinding

class TestMapActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTestMapBinding
    private var virtualDisplay: VirtualDisplay? = null

    companion object {
        const val TAG = "TestMap"
        const val PKG_WAZE = "com.waze"
        const val ACT_WAZE = "com.waze.FreeMapAppActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestMapBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnLanzar.setOnClickListener { lanzarWaze() }
        binding.btnLimpiar.setOnClickListener { destruirDisplay() }
        binding.btnInfo.setOnClickListener { mostrarInfo() }

        // Cuando el SurfaceView esté listo, crear el display automáticamente
        binding.surfaceTest.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                Log.d(TAG, "Surface creada: ${binding.surfaceTest.width}x${binding.surfaceTest.height}")
                binding.txtEstado.text = "Surface lista — pulsa Lanzar"
            }
            override fun surfaceChanged(holder: SurfaceHolder, f: Int, w: Int, h: Int) {
                Log.d(TAG, "Surface cambiada: ${w}x${h}")
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                destruirDisplay()
            }
        })
    }

    private fun lanzarWaze() {
        try {
            val surface = binding.surfaceTest.holder.surface
            if (!surface.isValid) {
                binding.txtEstado.text = "Error: Surface no válida"
                return
            }

            val anchura = binding.surfaceTest.width
            val altura  = binding.surfaceTest.height
            val dpi     = resources.displayMetrics.densityDpi

            Log.d(TAG, "Creando VirtualDisplay ${anchura}x${altura} dpi=$dpi")
            binding.txtEstado.text = "Creando display ${anchura}x${altura}..."

            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            virtualDisplay = dm.createVirtualDisplay(
                "WazeDisplay",
                anchura, altura, dpi,
                surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION

            )

            val displayId = virtualDisplay?.display?.displayId ?: -1
            Log.d(TAG, "VirtualDisplay creado — id=$displayId")
            binding.txtEstado.text = "Display creado (id=$displayId) — lanzando Waze..."

            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(PKG_WAZE, ACT_WAZE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }

            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = displayId
            }

            startActivity(intent, options.toBundle())
            binding.txtEstado.text = "Waze lanzado en display $displayId"

        } catch (e: Exception) {
            Log.e(TAG, "Error: ${e.message}", e)
            binding.txtEstado.text = "Error: ${e.message}"
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun destruirDisplay() {
        virtualDisplay?.release()
        virtualDisplay = null
        binding.txtEstado.text = "Display destruido"
        Log.d(TAG, "VirtualDisplay liberado")
    }

    private fun mostrarInfo() {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val info = dm.displays.joinToString("\n") {
            "Display ${it.displayId}: ${it.name} (${it.width}x${it.height})"
        }
        binding.txtEstado.text = info
        Log.d(TAG, "Displays:\n$info")
    }

    override fun onDestroy() {
        super.onDestroy()
        destruirDisplay()
    }
}
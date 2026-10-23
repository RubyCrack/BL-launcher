package com.ruben.launcherruby.features.maps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Process
import android.os.Looper
import android.util.Log
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.MapStyleOptions
import com.ruben.launcherruby.R
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal class MapAssetLoader(
    private val descriptorFactory: (Bitmap) -> BitmapDescriptor = BitmapDescriptorFactory::fromBitmap
) {
    companion object {
        private const val TAG = "MapAssetLoader"
        private const val COCHE_ANCHO_PX = 48
        private const val COCHE_ALTO_PX = 80
    }

    private val gate = MapAssetLoadGate()
    private val released = AtomicBoolean(false)

    // Caché en memoria protegida por el hilo principal
    private var cachedOptions: MapStyleOptions? = null
    private var cachedBitmap: Bitmap? = null
    private var cachedIcon: BitmapDescriptor? = null
    private val pendingCarIconLoads = mutableListOf<(Bitmap, BitmapDescriptor) -> Unit>()

    private val ioExecutor = Executors.newSingleThreadExecutor { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "MapAssetLoader-IO")
    }
    private val uiHandler = Handler(Looper.getMainLooper())

    @androidx.annotation.MainThread
    fun loadStyle(resId: Int, context: Context, onLoaded: (MapStyleOptions) -> Unit) {
        if (released.get()) return
        val gen = gate.beginStyleRequest()

        // 1. Verificamos si ya está cargado y tenemos caché
        if (!gate.shouldLoadStyle(resId)) {
            cachedOptions?.let {
                onLoaded(it)
                return
            }
        }

        ioExecutor.execute {
            if (released.get() || !gate.acceptsStyle(gen)) return@execute
            
            try {
                val options = MapStyleOptions.loadRawResourceStyle(context, resId)
                uiHandler.post {
                    if (released.get() || !gate.acceptsStyle(gen)) return@post
                    
                    gate.markStyleLoaded(resId)
                    cachedOptions = options
                    onLoaded(options)
                }
            } catch (e: Exception) {
                MapDiagnostics.markError("Map style: ${e.message ?: e.javaClass.simpleName}")
                Log.e(TAG, "No se pudo cargar el estilo JSON: $e")
            }
        }
    }

    @androidx.annotation.MainThread
    fun loadCarIcon(context: Context, onLoaded: (Bitmap, BitmapDescriptor) -> Unit) {
        if (released.get()) return

        // 1. Verificamos caché
        val currentBitmap = cachedBitmap
        val currentIcon = cachedIcon
        if (currentBitmap != null && currentIcon != null) {
            onLoaded(currentBitmap, currentIcon)
            return
        }

        pendingCarIconLoads += onLoaded
        if (pendingCarIconLoads.size > 1) return

        val gen = gate.generation
        ioExecutor.execute {
            if (released.get() || !gate.accepts(gen)) return@execute

            var ownedBitmap: Bitmap? = null
            val (scaled, desc) = try {
                val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                val original = BitmapFactory.decodeResource(context.resources, R.drawable.ic_c4, opts)
                ownedBitmap = original
                val bmp = Bitmap.createScaledBitmap(original, COCHE_ANCHO_PX, COCHE_ALTO_PX, true)
                ownedBitmap = bmp
                if (original !== bmp) original.recycle()
                bmp to descriptorFactory(bmp)
            } catch (e: Exception) {
                ownedBitmap?.recycle()
                MapDiagnostics.markError("Map car icon: ${e.message ?: e.javaClass.simpleName}")
                Log.e(TAG, "No se pudo cargar ic_c4.png: $e")
                null to null
            }

            uiHandler.post {
                val callbacks = pendingCarIconLoads.toList()
                pendingCarIconLoads.clear()
                if (released.get() || !gate.accepts(gen) || desc == null || scaled == null) {
                    scaled?.recycle()
                    return@post
                }
                
                cachedBitmap = scaled
                cachedIcon = desc
                for (callback in callbacks) {
                    if (released.get()) break
                    callback(scaled, desc)
                }
            }
        }
    }

    @androidx.annotation.MainThread
    fun release() {
        if (released.getAndSet(true)) return

        gate.close()
        pendingCarIconLoads.clear()
        
        ioExecutor.shutdown()
        // Pending deliveries must run their stale guard to recycle decoded, unpublished bitmaps.

        cachedBitmap?.recycle()
        cachedBitmap = null
        cachedIcon = null
        cachedOptions = null
    }
}

package com.ruben.launcherruby.hardware.apps

import android.content.Context
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import android.util.LruCache
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * Caché de iconos de aplicaciones a nivel de PROCESO.
 *
 * Antes la LruCache vivía dentro de AppsAdapter, que se recrea cada vez que se abre el cajón
     * de apps (y se anula en onDestroy). Resultado: al reabrir el cajón se re-pedía cada icono
 * iconos vía PackageManager (un binder IPC + decode de recurso desde eMMC por icono) → el
 * típico "los iconos aparecen uno a uno". El listado de apps ya se cachea a nivel de proceso
 * en [AppRegistryManager]; esto hace lo mismo con los iconos, así que reabrir es instantáneo.
 *
 * Además carga el icono a DENSIDAD ALTA. `getApplicationIcon(pkg)` devuelve el bucket de
 * densidad que el firmware tenga configurado, y estas HU reportan densidades inconsistentes
 * (la misma causa de las fotos de perfil borrosas) → el icono llegaba submuestreado y se veía
 * blando escalado a 72dp. Pedimos al menos XHIGH para que llegue nítido.
 */
object AppIconCache {

    private const val MAX_CACHE_KB = 8 * 1024

    // 8 MB: sizeOf devuelve KB (ancho*alto*4 bytes ARGB_8888 / 1024). Tope conservador para 1 GB RAM.
    private val cache = object : LruCache<String, Drawable>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Drawable): Int {
            val bitmap = (value as? android.graphics.drawable.BitmapDrawable)?.bitmap
            if (bitmap != null && !bitmap.isRecycled) {
                return ((bitmap.allocationByteCount.toLong() + 1023L) / 1024L)
                    .coerceAtLeast(1L).coerceAtMost(MAX_CACHE_KB + 1L).toInt()
            }
            val w = value.intrinsicWidth.coerceAtLeast(1)
            val h = value.intrinsicHeight.coerceAtLeast(1)
            val pixels = w.toLong() * h
            return ((pixels + 255L) / 256L).coerceAtMost(MAX_CACHE_KB + 1L).toInt()
        }
    }
    private val lock = Any()
    private val missingKeys = HashSet<String>()
    private class DecodeResult(val drawable: Drawable?, val aliasPackage: String? = null)
    private class PendingLoad(decode: (PendingLoad) -> DecodeResult) {
        val task = FutureTask { decode(this) }
        var invalidated = false
        var cacheable = true
        var callers = 0
    }
    private val pendingLoads = mutableMapOf<String, PendingLoad>()
    private val packageAliases = HashSet<String>()

    /** Instancia canónica cacheada (sin copiar). Uso interno: comprobaciones y carga. */
    private fun peek(packageName: String): Drawable? = synchronized(lock) { cache[packageName] }

    /**
     * Copia independiente para entregar a una View. `newDrawable()` comparte el ConstantState
     * (los píxeles del bitmap) → barato, sin re-decode ni re-IPC; `mutate()` le da estado mutable
     * propio (alpha/colorFilter/level/bounds) para que NO sangre entre las distintas ImageView que
     * muestran el mismo paquete (p.ej. el dock pinta imgAppActual y btnMusic, y el AppsAdapter
     * recicla vistas). Sin ConstantState (raro), se devuelve la instancia tal cual.
     */
    private fun copia(drawable: Drawable): Drawable =
        drawable.constantState?.newDrawable()?.mutate() ?: drawable

    /**
     * Icono ya cacheado o null, como copia independiente lista para una View. Síncrono —
     * camino rápido para [onBindViewHolder]. Cada llamada entrega su propia copia.
     */
    operator fun get(packageName: String): Drawable? = peek(packageName)?.let(::copia)

    operator fun get(component: ComponentName): Drawable? {
        val key = component.flattenToString()
        val drawable = synchronized(lock) {
            cache[key] ?: if (key in packageAliases) cache[component.packageName] else null
        }
        return drawable?.let(::copia)
    }

    /**
     * Devuelve el icono de [packageName] (copia independiente), cargándolo y cacheándolo si hace
     * falta. Hace IO (PackageManager + recursos de la otra app), así que llamar desde un dispatcher
     * de IO. La instancia canónica vive en la caché; al caller siempre se le entrega una copia.
     */
    fun load(context: Context, packageName: String): Drawable? {
        val appContext = context.applicationContext
        return loadCached(packageName) { decodeIcon(appContext, packageName) }
    }

    /** Launcher activities and aliases may override their application's icon. */
    fun load(context: Context, component: ComponentName): Drawable? {
        val appContext = context.applicationContext
        val key = component.flattenToString()
        val usePackageAlias = synchronized(lock) {
            key in packageAliases && key !in pendingLoads && cache[key] == null
        }
        if (usePackageAlias) {
            return load(appContext, component.packageName)
        }
        return loadCachedOutcome(key) { activityLoad ->
            val pm = appContext.packageManager
            val targetDensity = maxOf(appContext.resources.displayMetrics.densityDpi, DisplayMetrics.DENSITY_XHIGH)
            var canAliasToPackage = false
            val activityIcon = try {
                val activity = pm.getActivityInfo(component, 0)
                if (activity.icon != 0) {
                    @Suppress("DEPRECATION")
                    val densityIcon = runCatching {
                        pm.getResourcesForApplication(activity.applicationInfo)
                            .getDrawableForDensity(activity.icon, targetDensity, null)
                    }.getOrNull()
                    densityIcon ?: runCatching { pm.getActivityIcon(component) }.getOrNull()
                } else {
                    canAliasToPackage = true
                    null
                }
            } catch (_: PackageManager.NameNotFoundException) {
                canAliasToPackage = true
                null
            } catch (_: Exception) {
                null
            }
            if (activityIcon != null) {
                DecodeResult(downscaleIfOversized(appContext, activityIcon))
            } else {
                val pkgDrawable = if (canAliasToPackage) {
                    loadCachedOutcome(component.packageName, activityLoad) {
                        DecodeResult(decodeIcon(appContext, component.packageName))
                    }
                } else {
                    decodeIcon(appContext, component.packageName)
                }
                DecodeResult(pkgDrawable, aliasPackage = component.packageName.takeIf { canAliasToPackage })
            }
        }
    }

    /** Vaciar bajo presión de memoria (Activity.onTrimMemory). */
    fun trim() = synchronized(lock) {
        pendingLoads.values.forEach { it.cacheable = false }
        packageAliases.clear()
        missingKeys.clear()
        cache.evictAll()
    }

    fun invalidate(packageName: String) = synchronized(lock) {
        fun belongsToPackage(key: String) = key == packageName || key.startsWith("$packageName/")
        pendingLoads.keys.filter(::belongsToPackage).forEach { key ->
            pendingLoads.remove(key)?.invalidated = true
        }
        packageAliases.removeAll(::belongsToPackage)
        missingKeys.removeAll(::belongsToPackage)
        cache.snapshot().keys.filter(::belongsToPackage)
            .forEach(cache::remove)
    }

    internal fun loadCached(key: String, decode: () -> Drawable?): Drawable? =
        loadCachedOutcome(key) { DecodeResult(decode()) }

    private fun loadCachedOutcome(
        key: String,
        parent: PendingLoad? = null,
        decode: (PendingLoad) -> DecodeResult
    ): Drawable? {
        var cachedHit: Drawable? = null
        var knownMissing = false
        val pending = synchronized(lock) {
            // A trim or package replacement can happen while getActivityInfo is in flight.
            if (parent?.invalidated == true) return null
            val cached = cache[key]
            when {
                cached != null -> {
                    cachedHit = cached
                    null
                }
                key in missingKeys -> {
                    knownMissing = true
                    null
                }
                else -> pendingLoads.getOrPut(key) {
                    PendingLoad(decode).also { it.cacheable = parent?.cacheable != false }
                }.also { it.callers++ }
            }
        }
        if (knownMissing) return null
        cachedHit?.let { return copia(it) }
        val activePending = requireNotNull(pending)
        try {
            // FutureTask runs once on a caller's IO thread; other callers share its result.
            activePending.task.run()
            val result = try {
                activePending.task.get()
            } catch (error: ExecutionException) {
                throw (error.cause ?: error)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw error
            }
            val drawable = result?.drawable
            if (drawable == null) {
                synchronized(lock) {
                    if (!activePending.invalidated && activePending.cacheable) missingKeys.add(key)
                }
                return null
            }
            val resolved = synchronized(lock) {
                if (activePending.invalidated) null else {
                    if (activePending.cacheable) {
                        missingKeys.remove(key)
                        val aliasPkg = result.aliasPackage
                        if (aliasPkg != null) {
                            packageAliases.add(key)
                        } else {
                            cache.put(key, drawable)
                        }
                    }
                    drawable
                }
            }
            return resolved?.let(::copia)
        } finally {
            synchronized(lock) {
                activePending.callers--
                if (pendingLoads[key] === activePending && activePending.callers == 0) pendingLoads.remove(key)
            }
        }
    }

    private fun decodeIcon(context: Context, packageName: String): Drawable? {
        val pm = context.packageManager
        // Al menos XHIGH para no recibir un icono de un bucket de densidad bajo mal configurado.
        val targetDensity = maxOf(context.resources.displayMetrics.densityDpi, DisplayMetrics.DENSITY_XHIGH)
        val raw = runCatching {
            val appInfo = pm.getApplicationInfo(packageName, 0)
            val iconRes = appInfo.icon
            if (iconRes != 0) {
                val res = pm.getResourcesForApplication(appInfo)
                @Suppress("DEPRECATION")
                res.getDrawableForDensity(iconRes, targetDensity, null) ?: pm.getApplicationIcon(appInfo)
            } else {
                pm.getApplicationIcon(appInfo)
            }
        }.getOrElse {
            // Apps ocultas/raras (catálogo Jancar) que no resuelven recursos: icono genérico.
            runCatching { pm.getApplicationIcon(packageName) }.getOrNull()
        }
        return downscaleIfOversized(context, raw)
    }

    private fun downscaleIfOversized(context: Context, drawable: Drawable?): Drawable? {
        val bitmapDrawable = drawable as? android.graphics.drawable.BitmapDrawable ?: return drawable
        val bitmap = bitmapDrawable.bitmap ?: return drawable
        val maxPx = maxOf((72f * context.resources.displayMetrics.density).toInt(), 192)
        if (bitmap.width <= maxPx && bitmap.height <= maxPx) return drawable
        val scale = maxPx.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat()
        val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaled = runCatching {
            android.graphics.Bitmap.createScaledBitmap(bitmap, width, height, true)
        }.getOrNull() ?: return drawable
        return android.graphics.drawable.BitmapDrawable(context.resources, scaled)
    }
}

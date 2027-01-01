package com.ruben.launcherruby.testing

import androidx.appcompat.app.AppCompatActivity

/** Debug-only host for map settings and Card surface integration tests. */
class MapSettingsTestActivity : AppCompatActivity() {
    @Volatile var onBackgroundAssetsAccess: (() -> Unit)? = null
    @Volatile var locationPermission: Int? = null

    override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
        if (permission == android.Manifest.permission.ACCESS_FINE_LOCATION ||
            permission == android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) locationPermission?.let { return it }
        return super.checkPermission(permission, pid, uid)
    }

    override fun getAssets(): android.content.res.AssetManager {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) onBackgroundAssetsAccess?.invoke()
        return super.getAssets()
    }

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        overridePendingTransition(0, 0)
    }
}

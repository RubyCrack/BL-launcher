package com.ruben.launcherruby.testing

import androidx.appcompat.app.AppCompatActivity

/** Debug-only host for map settings and Card surface integration tests. */
class MapSettingsTestActivity : AppCompatActivity() {
    @Volatile var onBackgroundAssetsAccess: (() -> Unit)? = null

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

package com.ruben.launcherruby.testing

import androidx.appcompat.app.AppCompatActivity

/** Debug-only host for map settings and Card surface integration tests. */
class MapSettingsTestActivity : AppCompatActivity() {
    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        overridePendingTransition(0, 0)
    }
}

package com.ruben.launcherruby.features.spotify.auth

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.ruben.launcherruby.ui.activities.SettingsActivity

/** Fixed return route: external browser data never enters the authorization transaction. */
class SpotifyReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Reuse the consent owner; CLEAR_TOP through Home would destroy its ViewModel.
        startActivity(Intent(this, SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("settings_section", "functions").putExtra("settings_tab", "music"))
        finish()
    }
}

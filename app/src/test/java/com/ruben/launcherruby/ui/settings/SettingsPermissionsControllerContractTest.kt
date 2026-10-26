package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Test
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertOrdered
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertTokensOnce

class SettingsPermissionsControllerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsPermissionsController.kt"
    ).readText()

    @Test
    fun permissionStatusTagIsAssignedBeforeColorAndDescription() {
        val body = KotlinSourceContract.rawMethodBody(source, "applyPermissionStatus")

        assertTokensOnce(body, "SETTINGS_PERMISSION_GRANTED_TAG")
        assertTokensOnce(body, "SETTINGS_PERMISSION_PENDING_TAG")
        assertTokensOnce(body, "R.string.settings_permission_granted")
        assertTokensOnce(body, "R.string.settings_permission_pending")
        assertOrdered(
            body,
            "val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)",
            "status.tag = if (granted) SETTINGS_PERMISSION_GRANTED_TAG else SETTINGS_PERMISSION_PENDING_TAG",
            "status.text = if (granted) \"✓\" else \"!\"",
            "status.setTextColor(SettingsPalettePolicy.permissionStatusColor(themeName, granted))",
            "status.contentDescription = activity.getString("
        )
    }
}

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
        val permission = KotlinSourceContract.rawMethodBody(source, "applyPermissionStatus")
        assertTokensOnce(permission, "R.string.settings_permission_granted")
        assertTokensOnce(permission, "R.string.settings_permission_pending")
        assertTokensOnce(permission, "applyStatus(status, granted, label)")

        val body = KotlinSourceContract.rawMethodBody(source, "applyStatus")
        assertTokensOnce(body, "SETTINGS_PERMISSION_GRANTED_TAG")
        assertTokensOnce(body, "SETTINGS_PERMISSION_PENDING_TAG")
        assertOrdered(
            body,
            "val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)",
            "status.tag = if (active) SETTINGS_PERMISSION_GRANTED_TAG else SETTINGS_PERMISSION_PENDING_TAG",
            "status.setText(label)",
            "val color = SettingsPalettePolicy.permissionStatusColor(themeName, active)",
            "status.setTextColor(color)",
            "status.contentDescription = activity.getString("
        )
    }
}

package com.ruben.launcherruby.ui.home.dashboard

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings

enum class ClassicSettingsDestination(val action: String) {
    BLUETOOTH(Settings.ACTION_BLUETOOTH_SETTINGS),
    WIFI(Settings.ACTION_WIFI_SETTINGS),
    LOCATION(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
}

data class ClassicSettingsHandler(
    val packageName: String,
    val className: String,
    val isSystem: Boolean
)

object ClassicSettingsHandlerResolver {
    fun select(handlers: List<ClassicSettingsHandler>): ClassicSettingsHandler? {
        val settingsHandlers = handlers.filterNot { handler ->
            handler.packageName == ANDROID_FRAMEWORK_PACKAGE ||
                handler.className.endsWith(RESOLVER_ACTIVITY_SUFFIX)
        }
        return settingsHandlers.firstOrNull { it.packageName == PLATFORM_SETTINGS_PACKAGE }
            ?: settingsHandlers.firstOrNull { it.isSystem }
    }

    private const val PLATFORM_SETTINGS_PACKAGE = "com.android.settings"
    private const val ANDROID_FRAMEWORK_PACKAGE = "android"
    private const val RESOLVER_ACTIVITY_SUFFIX = "ResolverActivity"
}

class ClassicSettingsNavigator(
    private val openAction: (String) -> Boolean
) {
    fun open(destination: ClassicSettingsDestination): Boolean {
        if (openAction(destination.action)) return true
        return openAction(Settings.ACTION_SETTINGS)
    }

    companion object {
        fun from(context: Context): ClassicSettingsNavigator =
            ClassicSettingsNavigator { action ->
                try {
                    val intent = Intent(action)
                    val handlers = context.packageManager
                        .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                        .map { resolveInfo ->
                            val activityInfo = resolveInfo.activityInfo
                            val appFlags = activityInfo.applicationInfo.flags
                            ClassicSettingsHandler(
                                packageName = activityInfo.packageName,
                                className = activityInfo.name,
                                isSystem = appFlags and (ApplicationInfo.FLAG_SYSTEM or
                                    ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                            )
                        }
                    val selected = ClassicSettingsHandlerResolver.select(handlers)
                        ?: return@ClassicSettingsNavigator false
                    intent.setClassName(selected.packageName, selected.className)
                    context.startActivity(intent)
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
    }
}

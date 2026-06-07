package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability

object MapDiagnostics {

    data class State(
        val apiKeyPresent: Boolean,
        val playServicesOk: Boolean,
        val playServicesStatus: String,
        val internetLikelyOk: Boolean,
        val lastMapReadyAgeMs: Long?,
        val lastError: String?
    ) {
        val usable: Boolean
            get() = apiKeyPresent && playServicesOk && internetLikelyOk
    }

    @Volatile private var lastMapReadyAtMs: Long = 0L
    @Volatile private var lastError: String? = null

    fun markMapReady() {
        lastMapReadyAtMs = SystemClock.elapsedRealtime()
        lastError = null
    }

    fun markError(message: String) {
        lastError = message.take(MAX_ERROR_LENGTH)
    }

    fun inspect(context: Context): State {
        val appContext = context.applicationContext
        val playStatusCode = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext)
        val mapReadyAt = lastMapReadyAtMs
        return State(
            apiKeyPresent = hasApiKey(appContext),
            playServicesOk = playStatusCode == ConnectionResult.SUCCESS,
            playServicesStatus = playStatusLabel(playStatusCode),
            internetLikelyOk = hasNetwork(appContext),
            lastMapReadyAgeMs = mapReadyAt.takeIf { it > 0L }?.let {
                (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L)
            },
            lastError = lastError
        )
    }

    fun compactStatus(context: Context): String {
        val state = inspect(context)
        val issues = buildList {
            if (!state.apiKeyPresent) add("KEY")
            if (!state.playServicesOk) add("PLAY")
            if (!state.internetLikelyOk) add("NET")
            state.lastError?.let { add("ERR") }
        }
        return if (issues.isEmpty()) "OK" else issues.joinToString(", ")
    }

    private fun hasApiKey(context: Context): Boolean =
        runCatching {
            val appInfo = context.packageManager.getApplicationInfo(
                context.packageName,
                android.content.pm.PackageManager.GET_META_DATA
            )
            !appInfo.metaData?.getString("com.google.android.geo.API_KEY").isNullOrBlank()
        }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun hasNetwork(context: Context): Boolean =
        runCatching {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            connectivity.activeNetworkInfo?.isConnected == true
        }.getOrDefault(false)

    private fun playStatusLabel(status: Int): String =
        when (status) {
            ConnectionResult.SUCCESS -> "OK"
            ConnectionResult.SERVICE_MISSING -> "SERVICE_MISSING"
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> "UPDATE_REQUIRED"
            ConnectionResult.SERVICE_DISABLED -> "DISABLED"
            ConnectionResult.SERVICE_INVALID -> "INVALID"
            else -> "CODE_$status"
        }

    private const val MAX_ERROR_LENGTH = 140
}

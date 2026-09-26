package com.ruben.launcherruby.features.maps

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
        val lastError: String?,
        val lastErrorFatal: Boolean = false
    ) {
        val usable: Boolean
            get() = apiKeyPresent && playServicesOk && internetLikelyOk
    }

    private data class RuntimeEvidence(
        val lastMapReadyAtMs: Long = 0L,
        val lastError: String? = null,
        val lastErrorFatal: Boolean = false
    )

    private val evidenceLock = Any()
    private var runtimeEvidence = RuntimeEvidence()

    fun markMapReady() {
        synchronized(evidenceLock) {
            runtimeEvidence = RuntimeEvidence(lastMapReadyAtMs = SystemClock.elapsedRealtime())
        }
    }

    fun markError(message: String) {
        synchronized(evidenceLock) {
            if (runtimeEvidence.lastErrorFatal) return
            runtimeEvidence = runtimeEvidence.copy(
                lastError = message.take(MAX_ERROR_LENGTH),
                lastErrorFatal = false
            )
        }
    }

    fun markFatalError(message: String) {
        synchronized(evidenceLock) {
            runtimeEvidence = runtimeEvidence.copy(
                lastError = message.take(MAX_ERROR_LENGTH),
                lastErrorFatal = true
            )
        }
    }

    fun inspect(context: Context): State {
        val appContext = context.applicationContext
        val playStatusCode = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext)
        val evidence = synchronized(evidenceLock) { runtimeEvidence }
        val mapReadyAt = evidence.lastMapReadyAtMs
        return State(
            apiKeyPresent = hasApiKey(appContext),
            playServicesOk = playStatusCode == ConnectionResult.SUCCESS,
            playServicesStatus = playStatusLabel(playStatusCode),
            internetLikelyOk = hasNetwork(appContext),
            lastMapReadyAgeMs = mapReadyAt.takeIf { it > 0L }?.let {
                (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L)
            },
            lastError = evidence.lastError,
            lastErrorFatal = evidence.lastErrorFatal
        )
    }

    fun compactStatus(context: Context): String = compactStatus(inspect(context))

    fun compactStatus(state: State): String {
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

    private fun hasNetwork(context: Context): Boolean =
        runCatching {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val capabilities = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
            if (capabilities != null) {
                // INTERNET describes the network's configured capability, not a successful reachability probe.
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } else {
                // Some OEMs can expose the legacy snapshot even when capabilities are unavailable.
                hasLegacyConnectedNetwork(connectivity)
            }
        }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun hasLegacyConnectedNetwork(connectivity: ConnectivityManager): Boolean =
        connectivity.activeNetworkInfo?.isConnected == true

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

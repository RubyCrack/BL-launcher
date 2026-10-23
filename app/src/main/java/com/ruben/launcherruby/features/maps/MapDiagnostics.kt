package com.ruben.launcherruby.features.maps

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.annotation.WorkerThread
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability

object MapDiagnostics {

    data class Environment(
        val apiKeyPresent: Boolean,
        val playServicesOk: Boolean,
        val playServicesStatus: String,
        val internetLikelyOk: Boolean
    )

    data class State(
        val environment: Environment?,
        /** Age since the GoogleMap SDK finished configuration, not tile rendering. */
        val lastMapReadyAgeMs: Long?,
        val lastError: String?,
        val lastErrorFatal: Boolean = false,
        /** Age since the SDK's OnMapLoaded callback last confirmed a rendered map. */
        val lastMapLoadedAgeMs: Long? = null
    ) {
        val isEnvironmentPending: Boolean get() = environment == null
        val isApiKeyMissing: Boolean get() = environment?.apiKeyPresent == false
        val isPlayServicesUnavailable: Boolean get() = environment?.playServicesOk == false
        val isNetworkReportedUnavailable: Boolean get() = environment?.internetLikelyOk == false
        val playServicesStatus: String get() = environment?.playServicesStatus ?: "UNKNOWN"
        val usable: Boolean
            get() = environment?.let { it.apiKeyPresent && it.playServicesOk && it.internetLikelyOk } == true
    }

    private data class RuntimeEvidence(
        val lastMapReadyAtMs: Long = 0L,
        val lastMapLoadedAtMs: Long = 0L,
        val lastError: String? = null,
        val lastErrorFatal: Boolean = false
    )

    private val evidenceLock = Any()
    private var runtimeEvidence = RuntimeEvidence()

    /** Clears process-static evidence only when Home starts a fresh MapView attempt. */
    fun beginMapAttempt() {
        synchronized(evidenceLock) {
            runtimeEvidence = RuntimeEvidence()
        }
    }

    fun markMapReady() {
        synchronized(evidenceLock) {
            runtimeEvidence = runtimeEvidence.copy(
                lastMapReadyAtMs = SystemClock.elapsedRealtime(),
                lastMapLoadedAtMs = 0L
            )
        }
    }

    fun markMapLoaded() {
        synchronized(evidenceLock) {
            if (runtimeEvidence.lastMapReadyAtMs <= 0L) return
            runtimeEvidence = runtimeEvidence.copy(lastMapLoadedAtMs = SystemClock.elapsedRealtime())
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

    @WorkerThread
    fun inspect(context: Context): State = snapshot(readEnvironment(context))

    @WorkerThread
    fun readEnvironment(context: Context): Environment {
        val appContext = context.applicationContext
        val playStatusCode = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext)
        return Environment(
            apiKeyPresent = hasApiKey(appContext),
            playServicesOk = playStatusCode == ConnectionResult.SUCCESS,
            playServicesStatus = playStatusLabel(playStatusCode),
            internetLikelyOk = hasNetwork(appContext)
        )
    }

    fun snapshot(environment: Environment?): State {
        val evidence = synchronized(evidenceLock) { runtimeEvidence }
        val mapReadyAt = evidence.lastMapReadyAtMs
        return State(
            environment = environment,
            lastMapReadyAgeMs = mapReadyAt.takeIf { it > 0L }?.let {
                (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L)
            },
            lastMapLoadedAgeMs = evidence.lastMapLoadedAtMs.takeIf { it > 0L }?.let {
                (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L)
            },
            lastError = evidence.lastError,
            lastErrorFatal = evidence.lastErrorFatal
        )
    }

    fun compactStatus(state: State): String {
        val issues = buildList {
            if (state.isApiKeyMissing) add("KEY")
            if (state.isPlayServicesUnavailable) add("PLAY")
            if (state.isNetworkReportedUnavailable) add("RED")
            state.lastError?.let { add("ERR") }
            if (state.isEnvironmentPending) add("UNKNOWN")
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

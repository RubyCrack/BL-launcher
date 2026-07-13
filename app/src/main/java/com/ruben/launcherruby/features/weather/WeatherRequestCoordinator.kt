package com.ruben.launcherruby.features.weather

internal class WeatherRequestCoordinator {
    private val lock = Any()
    private var activeToken: Any? = null

    fun tryStart(
        nowMs: Long,
        lastOkMs: Long,
        lastAttemptMs: Long,
        throttleMs: Long,
        ignoreThrottle: Boolean
    ): Lease? {
        if (!WeatherPolicy.puedePedir(nowMs, lastOkMs, lastAttemptMs, throttleMs, ignoreThrottle)) {
            return null
        }
        return synchronized(lock) {
            if (activeToken != null) return@synchronized null
            val token = Any()
            activeToken = token
            Lease(token)
        }
    }

    fun reset() {
        synchronized(lock) { activeToken = null }
    }

    inner class Lease internal constructor(private val token: Any) : AutoCloseable {
        override fun close() {
            synchronized(lock) {
                if (activeToken === token) activeToken = null
            }
        }
    }
}

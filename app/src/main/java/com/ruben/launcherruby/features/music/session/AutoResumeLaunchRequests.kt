package com.ruben.launcherruby.features.music.session

internal class AutoResumeLaunchRequests(private val windowMs: Long) {
    private val requests = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun mark(packageName: String, nowMs: Long) {
        if (packageName.isBlank()) return
        requests[packageName] = nowMs
    }

    fun isPending(packageName: String?, nowMs: Long): Boolean {
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: return false
        val requestedAt = requests[pkg] ?: return false
        val pending = nowMs - requestedAt <= windowMs
        if (!pending) requests.remove(pkg)
        return pending
    }

    fun consume(packageName: String?, nowMs: Long): Boolean {
        if (!isPending(packageName, nowMs)) return false
        requests.remove(packageName)
        return true
    }

    fun clear(packageName: String) {
        requests.remove(packageName)
    }
}

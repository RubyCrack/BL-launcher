package com.ruben.launcherruby.features.music.session

/** Rejects Main-thread callbacks posted by an earlier MediaSession connection. */
internal class MusicSessionCallbackGate {
    private var generation = 0L

    fun start(): Long = ++generation

    fun stop() {
        ++generation
    }

    fun isCurrent(candidate: Long): Boolean = candidate == generation
}

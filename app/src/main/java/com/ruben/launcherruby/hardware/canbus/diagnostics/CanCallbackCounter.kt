package com.ruben.launcherruby.hardware.canbus.diagnostics

/** A callback keeps its counter across a reset, so its completion cannot enter the next session. */
internal class CanCallbackCounter {
    data class Snapshot(val received: Int, val decoded: Int, val nulls: Int, val invalid: Int)
    private var received = 0
    private var decoded = 0
    private var nulls = 0
    private var invalid = 0

    @Synchronized fun receive() { received++ }
    @Synchronized fun decoded() { decoded++ }
    @Synchronized fun absent() { nulls++ }
    @Synchronized fun invalid() { invalid++ }
    @Synchronized fun snapshot() = Snapshot(received, decoded, nulls, invalid)
}

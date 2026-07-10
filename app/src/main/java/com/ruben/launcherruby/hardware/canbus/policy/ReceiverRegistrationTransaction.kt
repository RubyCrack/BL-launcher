package com.ruben.launcherruby.hardware.canbus.policy

/** Conserva únicamente los receptores cuyo registro se completó para poder revertirlo. */
internal class ReceiverRegistrationTransaction<T> {
    private val registered = mutableListOf<T>()

    fun register(item: T, register: () -> Unit) {
        register()
        registered += item
    }

    fun rollback(unregister: (T) -> Unit) {
        registered.asReversed().forEach(unregister)
        registered.clear()
    }
}

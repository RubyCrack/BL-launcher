package com.ruben.launcherruby.ui.adapters

/** IDs de 64 bits para que RecyclerView no confunda paquetes con el mismo String.hashCode(). */
internal object AppSelectionIdPolicy {

    fun stableIdForPackage(packageName: String): Long {
        var hash = FNV_OFFSET_BASIS
        for (char in packageName) {
            hash = hash xor char.code.toLong()
            hash *= FNV_PRIME
        }
        return hash
    }

    private const val FNV_OFFSET_BASIS = -3_750_763_034_362_895_579L
    private const val FNV_PRIME = 1_099_511_628_211L
}

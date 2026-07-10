package com.ruben.launcherruby.features.music.session

internal object SessionTokenChangePolicy {
    fun didChange(previousKey: String?, nextKey: String?): Boolean = previousKey != nextKey
}

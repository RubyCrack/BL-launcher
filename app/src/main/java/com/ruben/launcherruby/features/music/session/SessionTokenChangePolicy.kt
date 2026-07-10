package com.ruben.launcherruby.features.music.session

internal object SessionTokenChangePolicy {
    fun <T> didChange(previousKey: T?, nextKey: T?): Boolean = previousKey != nextKey
}

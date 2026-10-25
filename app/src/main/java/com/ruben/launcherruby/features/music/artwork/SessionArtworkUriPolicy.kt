package com.ruben.launcherruby.features.music.artwork

import java.net.URI
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object SessionArtworkUriPolicy {
    fun candidates(values: List<String?>): List<String> = values.filterNotNull()
        .filter { it.length in 1..8192 && supported(it) }.distinct().take(4)

    private fun supported(value: String): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        if (uri.scheme in setOf("content", "android.resource")) {
            return uri.rawAuthority?.matches(Regex("[A-Za-z0-9._-]+")) == true
        }
        val url = value.toHttpUrlOrNull() ?: return false
        return url.scheme == "https" && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            listOf("scdn.co", "spotifycdn.com", "spotifycdn.net").any { url.host == it || url.host.endsWith(".$it") }
    }
}

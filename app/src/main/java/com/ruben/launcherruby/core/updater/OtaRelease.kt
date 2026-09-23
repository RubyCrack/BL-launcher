package com.ruben.launcherruby.core.updater

import org.json.JSONObject
import java.net.URI

internal data class OtaRelease(
    val versionCode: Long,
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val size: Long,
    val sha256: String
)

internal object OtaReleaseParser {
    const val MAX_APK_BYTES = 250L * 1024L * 1024L
    private val versionCodeLine = Regex("(?im)^versionCode:\\s*([1-9][0-9]*)\\s*$")
    private val sha256 = Regex("^[0-9a-fA-F]{64}$")
    private val stableVersion = Regex("^v?([0-9]+)\\.([0-9]+)\\.([0-9]+)$")

    data class Asset(val name: String, val url: String, val size: Long, val digest: String)

    fun parse(json: String): OtaRelease {
        val release = JSONObject(json)
        val assets = release.getJSONArray("assets")
        return validate(
            draft = release.optBoolean("draft"),
            prerelease = release.optBoolean("prerelease"),
            tag = release.optString("tag_name"),
            notes = release.optString("body").take(4000),
            assets = (0 until assets.length()).map { index ->
                val asset = assets.getJSONObject(index)
                Asset(
                    asset.optString("name"), asset.optString("browser_download_url"),
                    asset.optLong("size"), asset.optString("digest")
                )
            }
        )
    }

    fun validate(
        draft: Boolean,
        prerelease: Boolean,
        tag: String,
        notes: String,
        assets: List<Asset>
    ): OtaRelease {
        require(!draft && !prerelease) { "La release no es estable" }
        val code = versionCodeLine.find(notes)?.groupValues?.get(1)?.toLongOrNull()
            ?: error("Falta versionCode en la descripción de la release")
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        require(apks.size == 1) { "La release debe contener un único APK" }
        val asset = apks.single()
        val size = asset.size
        require(size in 1..MAX_APK_BYTES) { "Tamaño de APK no válido" }
        val digest = asset.digest
        require(digest.startsWith("sha256:") && sha256.matches(digest.removePrefix("sha256:"))) {
            "La release no incluye SHA-256 válido"
        }
        val url = asset.url
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "github.com" &&
            uri.rawPath.startsWith("/RubyCrack/BL-launcher-releases/releases/download/") &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
        ) { "URL de APK no válida" }
        val name = tag.take(80)
        require(name.isNotBlank()) { "Release sin versión" }
        return OtaRelease(code, name, notes, url, size, digest.removePrefix("sha256:").lowercase())
    }

    fun isOlderStableTag(remoteTag: String, installedVersionName: String): Boolean {
        val remote = stableVersion.matchEntire(remoteTag)?.groupValues?.drop(1)
            ?.map { it.toLongOrNull() ?: return false } ?: return false
        val installed = stableVersion.matchEntire(installedVersionName)?.groupValues?.drop(1)
            ?.map { it.toLongOrNull() ?: return false } ?: return false
        return remote.zip(installed).firstOrNull { it.first != it.second }
            ?.let { it.first < it.second } ?: false
    }
}

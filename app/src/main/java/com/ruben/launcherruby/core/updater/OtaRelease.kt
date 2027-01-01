package com.ruben.launcherruby.core.updater

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal enum class OtaChannel(val storedValue: String) {
    STABLE("stable"),
    BETA("beta");

    companion object {
        fun fromStored(value: String?): OtaChannel = entries.firstOrNull { it.storedValue == value } ?: STABLE
    }
}

internal data class OtaRelease(
    val versionCode: Long,
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val size: Long,
    val sha256: String,
    val prerelease: Boolean
)

internal const val OTA_RELEASE_REPOSITORY = "RubyCrack/BL-launcher"

internal fun String.takeOtaNotes(limit: Int): String {
    if (length <= limit) return this
    val end = if (this[limit - 1].isHighSurrogate() && this[limit].isLowSurrogate()) limit - 1 else limit
    return substring(0, end)
}

internal object OtaReleaseParser {
    const val MAX_APK_BYTES = 250L * 1024L * 1024L
    private val versionCodeLine = Regex("(?im)^versionCode:[ \t]*([1-9][0-9]*)[ \t]*$")
    private val releaseOrder = compareBy<OtaRelease> { it.versionCode }.thenBy { !it.prerelease }
    private val sha256 = Regex("^[0-9a-fA-F]{64}$")
    private val stableVersion = Regex("^v?([0-9]+)\\.([0-9]+)\\.([0-9]+)$")

    data class Asset(val name: String, val url: String, val size: Long, val digest: String)

    fun parseStable(json: String, installedVersionName: String): OtaRelease? {
        val release = JSONObject(json)
        val body = (release.opt("body") as? String).orEmpty()
        val tag = (release.opt("tag_name") as? String).orEmpty()
        // Only pre-OTA releases may fall back to their display tag; malformed metadata fails closed.
        if (!body.contains("versionCode", ignoreCase = true) &&
            isOlderStableTag(tag, installedVersionName)) return null
        return parse(release, OtaChannel.STABLE)
    }

    fun selectFromCatalog(releases: JSONArray, channel: OtaChannel): OtaRelease? {
        var best: OtaRelease? = null
        for (index in 0 until releases.length()) {
            val candidate = try {
                parse(releases.getJSONObject(index), channel)
            } catch (_: Exception) {
                continue
            }
            if (best == null || releaseOrder.compare(candidate, best) > 0) best = candidate
        }
        return best
    }

    fun selectBest(releases: List<OtaRelease>): OtaRelease? = releases.maxWithOrNull(releaseOrder)

    private fun parse(release: JSONObject, channel: OtaChannel): OtaRelease {
        val assets = release.getJSONArray("assets")
        return validate(
            draft = release.optBoolean("draft"),
            prerelease = release.optBoolean("prerelease"),
            tag = (release.opt("tag_name") as? String).orEmpty(),
            notes = (release.opt("body") as? String).orEmpty(),
            assets = (0 until assets.length()).map { index ->
                val asset = assets.getJSONObject(index)
                Asset(
                    (asset.opt("name") as? String).orEmpty(),
                    (asset.opt("browser_download_url") as? String).orEmpty(),
                    asset.optLong("size"),
                    (asset.opt("digest") as? String).orEmpty()
                )
            },
            channel = channel
        )
    }

    fun validate(
        draft: Boolean,
        prerelease: Boolean,
        tag: String,
        notes: String,
        assets: List<Asset>,
        channel: OtaChannel = OtaChannel.STABLE,
        explicitVersionCode: Long? = null,
        restoringFromCache: Boolean = false
    ): OtaRelease {
        require(!draft && (!prerelease || channel == OtaChannel.BETA)) {
            "La release no pertenece al canal seleccionado"
        }
        val code = explicitVersionCode?.takeIf { it > 0L }
            ?: versionCodeLine.findAll(notes).singleOrNull()?.groupValues?.get(1)?.toLongOrNull()
            ?: error("La descripción debe incluir una única línea versionCode válida")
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
        val rawPath = uri.rawPath.orEmpty()
        require(uri.scheme == "https" && uri.host == "github.com" && uri.port == -1 &&
            (rawPath.startsWith("/$OTA_RELEASE_REPOSITORY/releases/download/") ||
                restoringFromCache && rawPath.startsWith("/RubyCrack/BL-launcher-releases/releases/download/")) &&
            uri.normalize().rawPath == rawPath &&
            !rawPath.contains("..") && !rawPath.contains("%2e", ignoreCase = true) &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
        ) { "URL de APK no válida" }
        val name = tag.take(80)
        require(name.isNotBlank()) { "Release sin versión" }
        return OtaRelease(code, name, notes.takeOtaNotes(4000), url, size, digest.removePrefix("sha256:").lowercase(), prerelease)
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

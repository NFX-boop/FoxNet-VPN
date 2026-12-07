package com.foxnet.app.update

import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal data class UpdateCandidate(
    val version: String,
    val code: Long,
    val name: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    val abi: String,
    val notes: String = "",
)

internal object ReleaseCatalog {
    const val API = "https://api.github.com/repos/NFX-boop/FoxNet-VPN/releases/latest"
    const val MAX_APK = 180L * 1024 * 1024
    private const val DOWNLOAD = "https://github.com/NFX-boop/FoxNet-VPN/releases/download/"
    private val tagPattern = Regex("v[0-9]+\\.[0-9]+\\.[0-9]+")
    private val apkPattern = Regex("FoxNet-VPN-([0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+)-(arm64-v8a|armeabi-v7a)\\.apk")
    private val shaPattern = Regex("sha256:[0-9a-fA-F]{64}")

    // Mirrors the existing Gradle versionCode formula. Reject component overflow/collisions.
    fun versionCode(version: String): Long? {
        val fields = version.split(".")
        if (fields.size != 4 || fields.any { !it.matches(Regex("0|[1-9][0-9]*")) }) return null
        val v = fields.map { it.toLongOrNull() ?: return null }
        if (v[0] !in 0L..2099L || v[1] !in 0L..9L || v[2] !in 0L..99L || v[3] !in 0L..999L) return null
        return (1000L * (1000L * v[0] + 100L * v[1] + v[2]) + v[3]).takeIf { it in 1L..2100000000L }
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    fun select(json: String, abi: String, installedCode: Long): UpdateCandidate? {
        val root = JsonParser.parseString(json).asJsonObject
        // Explicit stable flags are required; missing/malformed flags are not accepted.
        if (root.get("draft")?.toString() != "false" || root.get("prerelease")?.toString() != "false") return null
        val tag = root.string("tag_name")?.takeIf { tagPattern.matches(it) } ?: return null
        val assets = root.getAsJsonArray("assets") ?: return null
        val candidates = assets.mapNotNull { item ->
            if (!item.isJsonObject) return@mapNotNull null
            val obj = item.asJsonObject
            if (obj.string("state") != "uploaded") return@mapNotNull null
            val name = obj.string("name") ?: return@mapNotNull null
            val match = apkPattern.matchEntire(name) ?: return@mapNotNull null
            val version = match.groupValues[1]
            if ("v" + version.substringBeforeLast('.') != tag) return@mapNotNull null
            val code = versionCode(version) ?: return@mapNotNull null
            val url = obj.string("browser_download_url") ?: return@mapNotNull null
            if (url != DOWNLOAD + tag + "/" + name) return@mapNotNull null
            val bytes = obj.get("size")?.toString()?.toLongOrNull() ?: return@mapNotNull null
            if (bytes !in 1L..MAX_APK) return@mapNotNull null
            val digest = obj.string("digest")?.takeIf { shaPattern.matches(it) } ?: return@mapNotNull null
            UpdateCandidate(version, code, name, url, bytes, digest.substringAfter(':').lowercase(),
                match.groupValues[2], root.string("body").orEmpty().take(6000))
        }
        // Existing CI publishes two independent assets; never advertise an incomplete or
        // mixed-build release. Require a unique matching asset for each supported ABI.
        return candidates.groupBy { it.version }.values
            .filter { group -> group.size == 2 && group.map { it.abi }.toSet() == setOf("arm64-v8a", "armeabi-v7a") }
            .mapNotNull { group -> group.singleOrNull { it.abi == abi && it.code > installedCode } }
            .maxByOrNull { it.code }
    }
}

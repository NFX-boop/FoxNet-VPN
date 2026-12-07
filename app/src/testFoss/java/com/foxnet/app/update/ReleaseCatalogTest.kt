package com.foxnet.app.update

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class ReleaseCatalogTest {
    private val abi = "arm64-v8a"
    private val version = "1.1.3.55"
    private val code = 1103055L

    private fun asset(arch: String, v: String = version): JsonObject = JsonObject().apply {
        val name = "FoxNet-VPN-" + v + "-" + arch + ".apk"
        addProperty("name", name)
        addProperty("state", "uploaded")
        addProperty("size", 44000000)
        addProperty("digest", "sha256:" + "a".repeat(64))
        addProperty("browser_download_url", "https://github.com/NFX-boop/FoxNet-VPN/releases/download/v1.1.3/" + name)
    }
    private fun release(vararg items: JsonObject): JsonObject = JsonObject().apply {
        addProperty("draft", false)
        addProperty("prerelease", false)
        addProperty("tag_name", "v1.1.3")
        add("assets", JsonArray().apply { items.forEach { add(it) } })
    }
    private fun normal() = release(asset(abi), asset("armeabi-v7a"))
    private fun pick(r: JsonObject, installed: Long = 1102052L, arch: String = abi) =
        ReleaseCatalog.select(r.toString(), arch, installed)

    @Test fun versionCodeMatchesGradle() {
        assertEquals(code, ReleaseCatalog.versionCode(version))
        assertNull(ReleaseCatalog.versionCode("1.10.0.1"))
        assertNull(ReleaseCatalog.versionCode("1.1.100.1"))
        assertNull(ReleaseCatalog.versionCode("1.1.3.1000"))
    }
    @Test fun correctAbiAndVersion() {
        assertEquals(abi, pick(normal())?.abi)
        assertEquals("armeabi-v7a", pick(normal(), arch = "armeabi-v7a")?.abi)
        assertNull(pick(normal(), installed = code))
        assertNull(pick(normal(), installed = code + 1))
        assertNull(pick(normal(), arch = "x86"))
    }
    @Test fun incompleteAndMixedBuildsRejected() {
        assertNull(pick(release(asset(abi))))
        assertNull(pick(release(asset(abi), asset("armeabi-v7a", "1.1.3.54"))))
    }
    @Test fun draftPrereleaseAndUntrustedAssetsRejected() {
        assertNull(pick(normal().apply { addProperty("draft", true) }))
        assertNull(pick(normal().apply { addProperty("prerelease", true) }))
        val bad = asset(abi).apply { addProperty("browser_download_url", "https://example.com/a.apk") }
        assertNull(pick(release(bad, asset("armeabi-v7a"))))
        val noHash = asset(abi).apply { remove("digest") }
        assertNull(pick(release(noHash, asset("armeabi-v7a"))))
        val oversized = asset(abi).apply { addProperty("size", ReleaseCatalog.MAX_APK + 1) }
        assertNull(pick(release(oversized, asset("armeabi-v7a"))))
    }
    @Test fun chooseHighestCompletePair() {
        val r = release(asset(abi), asset("armeabi-v7a"),
            asset(abi, "1.1.3.56"), asset("armeabi-v7a", "1.1.3.56"))
        assertEquals("1.1.3.56", pick(r)?.version)
    }
}

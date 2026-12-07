package com.foxnet.app.update

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class UpdateRateLimit(val retryMs: Long) : IOException("GitHub rate limit")

internal object UpdateTransport {
    private val assetHosts = setOf("github.com", "release-assets.githubusercontent.com",
        "objects.githubusercontent.com", "github-releases.githubusercontent.com")

    private fun connect(url: URL, api: Boolean): HttpsURLConnection {
        require(url.protocol == "https" && url.userInfo == null && (url.port == -1 || url.port == 443))
        require(if (api) url.toExternalForm() == ReleaseCatalog.API else url.host in assetHosts)
        return (url.openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 12000
            readTimeout = 15000
            useCaches = false
            setRequestProperty("User-Agent", "FoxNet-VPN-Updater")
            setRequestProperty("Accept", if (api) "application/vnd.github+json" else "application/octet-stream")
            setRequestProperty("Accept-Encoding", "identity")
        }
    }

    private fun checkResponse(connection: HttpsURLConnection, status: Int) {
        if (status == 403 || status == 429) {
            val retry = connection.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(1, 86400)?.times(1000)
            val reset = connection.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()
                ?.let { (it * 1000 - System.currentTimeMillis()).coerceIn(1000, 86400000) }
            throw UpdateRateLimit(maxOf(60000L, retry ?: reset ?: 900000L))
        }
        if (status != 200) throw IOException("HTTP " + status)
    }

    suspend fun latest(): String {
        val connection = connect(URL(ReleaseCatalog.API), true)
        try {
            checkResponse(connection, connection.responseCode)
            return connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16384)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > 1024 * 1024) throw IOException("Metadata too large")
                    out.write(buffer, 0, count)
                }
                out.toString(Charsets.UTF_8.name())
            }
        } finally { connection.disconnect() }
    }

    suspend fun download(candidate: UpdateCandidate, file: File, progress: (Int) -> Unit) {
        var url = URL(candidate.url)
        repeat(6) { hop ->
            currentCoroutineContext().ensureActive()
            val connection = connect(url, false)
            try {
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    if (hop == 5) throw IOException("Too many redirects")
                    val location = connection.getHeaderField("Location") ?: throw IOException("Missing redirect")
                    url = URL(url, location)
                } else {
                    checkResponse(connection, status)
                    val length = connection.contentLengthLong
                    if (length >= 0 && length != candidate.bytes) throw IOException("Unexpected size")
                    connection.inputStream.use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(65536)
                            var total = 0L
                            var last = -1
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > candidate.bytes || total > ReleaseCatalog.MAX_APK) throw IOException("APK too large")
                                output.write(buffer, 0, count)
                                val percent = (total * 100 / candidate.bytes).toInt().coerceAtMost(99)
                                if (last != percent) { last = percent; progress(percent) }
                            }
                            if (total != candidate.bytes) throw IOException("Incomplete APK")
                        }
                    }
                    return
                }
            } finally { connection.disconnect() }
        }
        throw IOException("Download failed")
    }
}

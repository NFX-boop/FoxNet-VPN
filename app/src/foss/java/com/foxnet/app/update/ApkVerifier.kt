package com.foxnet.app.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object ApkVerifier {
    fun abi(): String? {
        val wanted = if (Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
        return wanted.takeIf { it in Build.SUPPORTED_ABIS }
    }

    @Suppress("DEPRECATION")
    private fun flags(): Int =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    fun code(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    fun archive(context: Context, file: File): PackageInfo =
        requireNotNull(context.packageManager.getPackageArchiveInfo(file.absolutePath, flags())) { "Invalid APK" }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { shaBytes(it.toByteArray()) }.toSet()
    }

    private fun shaBytes(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 255) }

    suspend fun digest(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                md.update(buffer, 0, count)
            }
        }
        return md.digest().hex()
    }

    @Suppress("DEPRECATION")
    suspend fun verify(context: Context, file: File, candidate: UpdateCandidate) {
        require(file.isFile && file.length() == candidate.bytes && candidate.bytes in 1L..ReleaseCatalog.MAX_APK)
        require(digest(file) == candidate.sha256) { "SHA-256 mismatch" }
        val installed = context.packageManager.getPackageInfo(context.packageName, flags())
        val incoming = archive(context, file)
        require(incoming.packageName == context.packageName) { "Different application ID" }
        require(code(incoming) == candidate.code && code(incoming) > code(installed)) { "Invalid versionCode" }
        require(incoming.versionName == candidate.version) { "Invalid versionName" }
        val trusted = signers(installed)
        require(trusted.isNotEmpty() && trusted == signers(incoming)) { "Different signing certificate" }
        require(abi() == candidate.abi)
        val nativeAbis = ZipFile(file).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("lib/") && it.name.endsWith(".so") }
                .map { it.name.split('/').getOrNull(1).orEmpty() }.toSet()
        }
        require(nativeAbis == setOf(candidate.abi)) { "Incorrect ABI" }
    }
}

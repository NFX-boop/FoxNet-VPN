import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

plugins {
    id("pvnclient.android.application")
    // Jetpack Compose compiler (Kotlin 2.x). Applied here so the module can build
    // Compose UI; the Kotlin Android plugin itself comes from the convention plugin.
    alias(libs.plugins.kotlin.compose)
    // Google/Firebase plugins are applied conditionally below — only when a `gms`
    // variant is built. This keeps the `foss` APK free of Firebase/Crashlytics and
    // means `foss` builds don't require google-services.json.
    id("com.google.gms.google-services") apply false
    alias(libs.plugins.crashlytics) apply false
}

// Apply the Google/Firebase plugins only when a `gms` variant is being built
// (e.g. `bundleGmsRelease` -> AAB for Google Play). `foss` builds
// (e.g. `assembleFossRelease` -> APK for sideloading) skip them entirely.
val isGmsBuild = gradle.startParameter.taskRequests.any { request ->
    request.args.any { it.contains("Gms", ignoreCase = true) }
}
if (isGmsBuild) {
    apply(plugin = "com.google.gms.google-services")
    apply(plugin = "com.google.firebase.crashlytics")
}

val keystorePropertiesFile: File = rootProject.file("keystore.properties")

// GitHub Actions signing credentials. Blank environment variables are treated as missing.
val ciKeyAlias = System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() }
val ciKeyPassword = System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val ciStorePassword = System.getenv("STORE_PASSWORD")?.takeIf { it.isNotBlank() }
val ciKeystorePath = System.getenv("KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val ciKeystoreFile = ciKeystorePath?.let { project.file(it) }

val hasCiSigning = ciKeyAlias != null &&
    ciKeyPassword != null &&
    ciStorePassword != null &&
    ciKeystoreFile?.isFile == true

// Local signing credentials from the root-level keystore.properties file.
val localKeystoreProperties = Properties().apply {
    if (keystorePropertiesFile.isFile) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

val localKeyAlias = localKeystoreProperties.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
val localKeyPassword = localKeystoreProperties.getProperty("keyPassword")?.takeIf { it.isNotBlank() }
val localStorePassword = localKeystoreProperties.getProperty("storePassword")?.takeIf { it.isNotBlank() }
val localKeystorePath = localKeystoreProperties.getProperty("storeFile")?.takeIf { it.isNotBlank() }
val localKeystoreFile = localKeystorePath?.let { project.file(it) }

val hasLocalSigning = localKeyAlias != null &&
    localKeyPassword != null &&
    localStorePassword != null &&
    localKeystoreFile?.isFile == true

val hasReleaseSigning = hasCiSigning || hasLocalSigning

android {
    namespace = "com.foxnet.app"
    compileSdk = rootProject.extra.get("compileSdkVersion") as Int
    ndkVersion = "28.1.13356709"

    signingConfigs {
        create("release") {
            when {
                hasCiSigning -> {
                    keyAlias = ciKeyAlias!!
                    keyPassword = ciKeyPassword!!
                    storeFile = ciKeystoreFile!!
                    storePassword = ciStorePassword!!
                }

                hasLocalSigning -> {
                    keyAlias = localKeyAlias!!
                    keyPassword = localKeyPassword!!
                    storeFile = localKeystoreFile!!
                    storePassword = localStorePassword!!
                }

                else -> {
                    println(
                        "Warning: Release keystore is not configured or unavailable. " +
                            "The Release APK will be built without release signing.",
                    )
                }
            }
        }
    }

    defaultConfig {
        applicationId = "com.foxnet.app"
        val versionMajor: Int by rootProject.extra
        val versionMinor: Int by rootProject.extra
        val versionPatch: Int by rootProject.extra
        val versionBuild: Int by rootProject.extra
        versionCode =
            1000 * (1000 * versionMajor + 100 * versionMinor + versionPatch) + versionBuild
        versionName = "$versionMajor.$versionMinor.$versionPatch.$versionBuild"

        minSdk = rootProject.extra.get("minSdkVersion") as Int
        targetSdk = rootProject.extra.get("targetSdkVersion") as Int

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        vectorDrawables.useSupportLibrary = true

        externalNativeBuild {
            cmake {
                // Limit native compilation to supported ABIs. The ABI splits below
                // control APK packaging; ndk.abiFilters must not be set alongside splits.
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
                cppFlags("-v")
                arguments("-DCMAKE_TOOLCHAIN_FILE=conan_android_toolchain.cmake")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
            isDebuggable = true
            manifestPlaceholders["appName"] = "FoxNet VPN debug"
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    flavorDimensions += "distribution"
    productFlavors {
        // With Google/Firebase (Analytics + Crashlytics). Build the AAB from this
        // flavor for Google Play: `bundleGmsRelease`.
        create("gms") {
            dimension = "distribution"
        }
        // No Google/Firebase code at all. Build the APK from this flavor for
        // sideloading / non-GMS devices: `assembleFossRelease`.
        create("foss") {
            dimension = "distribution"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        viewBinding = true
        buildConfig = true
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    externalNativeBuild {
        cmake {
            // version = "3.31.6"
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

dependencies {
    // Firebase only in the `gms` flavor (AAB). The `foss` flavor (APK) has none of it.
    "gmsImplementation"(platform(libs.firebase.bom))
    "gmsImplementation"(libs.firebase.analytics)
    "gmsImplementation"(libs.firebase.crashlytics.ndk)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    // Jetpack Compose (single-activity UI). Shared by both `gms` and `foss` flavors.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.runtime.livedata)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.navigation.compose)
    // To use CallbackToFutureAdapter
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.monitor)
    implementation(libs.androidx.room.guava)
    implementation(libs.androidx.room.runtime)
    implementation(libs.decoding)
    implementation(libs.guava)
    implementation(libs.ipaddress)
    implementation(libs.jackson.databind)
    implementation(libs.material)
    implementation(libs.zxing)
    implementation(libs.journeyapps)
    implementation(libs.gson)
    implementation(libs.xlog)

    compileOnly(libs.androidlombock)

    annotationProcessor(libs.androidlombock)
    annotationProcessor(libs.androidx.room.compiler)

    testImplementation(libs.assertj.core)
    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.rules)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.testing)
    androidTestImplementation(libs.assertj.core)
}
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

fun readStreamAsync(
    stream: InputStream,
    label: String,
) = thread {
    stream.bufferedReader().useLines { lines ->
        lines.forEach { println("[$label] $it") }
    }
}

tasks.register("conanInstall") {
    group = "c++"
    doLast {
        val conanBuildDir = layout.buildDirectory.dir("conan").get().asFile.apply { mkdirs() }
        listOf("Debug", "Release", "RelWithDebInfo").forEach { buildType ->
            listOf("armv8", "armv7").forEach { arch ->
                val process = ProcessBuilder(
                    "conan", "install", "$projectDir/src/main/cpp",
                    "--profile", "$rootDir/conan/profiles/android-studio",
                    "-s", "build_type=$buildType",
                    "-s", "arch=$arch",
                    "--build", "missing",
                    "-c", "tools.cmake.cmake_layout:build_folder_vars=['settings.arch']",
                )
                    .directory(conanBuildDir)
                    .redirectErrorStream(true)
                    .start()

                val output = process.inputStream.bufferedReader().use { it.readText() }
                val exitCode = process.waitFor()

                if (output.isNotBlank()) {
                    logger.lifecycle(output)
                }

                if (exitCode != 0) {
                    throw GradleException(
                        "conan install failed [buildType=$buildType, arch=$arch, exitCode=$exitCode]\n$output"
                    )
                }
            }
        }
    }
}
tasks.register("downloadBlocklist") {
    group = "build"
    description = "Downloads StevenBlack unified hosts list and bundles it as a gzipped asset"

    val fallback = file("blocklist/hosts.gz")
    val offline = gradle.startParameter.isOffline
    inputs.file(fallback)
    inputs.property("offline", offline)
    val outputFile = file("src/main/res/raw/blocklist.gz")
    outputs.file(outputFile)
    // A bundled snapshot should not delay the next online refresh by a week.
    outputs.upToDateWhen {
        val maxAgeMs = 7L * 24 * 60 * 60 * 1000
        outputFile.isFile && (System.currentTimeMillis() - outputFile.lastModified()) < maxAgeMs &&
            (offline || Files.mismatch(outputFile.toPath(), fallback.toPath()) != -1L)
    }

    doLast {
        outputFile.parentFile.mkdirs()
        // Keep only the unified list. Combining extra lists increases device memory usage.
        val src = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
        val maxAttempts = 3
        val retryDelayMs = 2_000L
        val connectTimeoutMs = 10_000
        val readTimeoutMs = 30_000

        val contents = if (offline) null else kotlin.run {
            var content: String? = null

            for (attempt in 1..maxAttempts) {
                println("[blocklist] downloading $src (attempt $attempt/$maxAttempts)")

                try {
                    val connection = URL(src).openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = connectTimeoutMs
                        connection.readTimeout = readTimeoutMs
                        connection.instanceFollowRedirects = true
                        connection.requestMethod = "GET"

                        val statusCode = connection.responseCode
                        if (statusCode !in 200..299) {
                            throw IOException("HTTP $statusCode")
                        }

                        val body = connection.inputStream.bufferedReader().use { it.readText() }
                        // A proxy can return an HTML error or a truncated list with HTTP 200.
                        val declared = body.lineSequence()
                            .firstOrNull { it.startsWith("# Number of unique domains:") }
                            ?.substringAfter(':')?.replace(",", "")?.trim()?.toIntOrNull()
                        val rules = body.lineSequence().count { it.startsWith("0.0.0.0 ") && it != "0.0.0.0 0.0.0.0" }
                        if (!body.startsWith("# Title: StevenBlack/hosts") ||
                            declared == null || declared <= 0 || rules < declared) {
                            throw IOException("Invalid or incomplete hosts file")
                        }
                        content = body
                    } finally {
                        connection.disconnect()
                    }

                    break
                } catch (e: Exception) {
                    println("[blocklist] attempt $attempt failed: ${e.message}")
                    if (attempt != maxAttempts) {
                        Thread.sleep(retryDelayMs)
                    }
                }
            }

            content
        }

        val tmpFile = File(outputFile.path + ".tmp")
        try {
            if (contents == null) {
                val snapshot = fallback.readBytes()
                val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(snapshot))
                if (digest != "7fd97fc23e7d4ead82f50ba4f7f530bae1cf8318f80c8a7f660490adc1ea0d15") {
                    throw GradleException("[blocklist] Bundled hosts.gz failed SHA-256 verification")
                }
                logger.warn("[blocklist] Using verified bundled StevenBlack/hosts snapshot (2026-12-18)")
                tmpFile.writeBytes(snapshot)
            } else {
                GZIPOutputStream(tmpFile.outputStream()).bufferedWriter().use { writer ->
                    writer.write(contents)
                    if (!contents.endsWith("\n")) writer.newLine()
                }
            }

            // Replace the previous file only after the new gzip file is fully written.
            Files.move(
                tmpFile.toPath(),
                outputFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
        }

        println("[blocklist] Saved to ${outputFile.path} (${outputFile.length() / 1024} KB)")
    }
}

// Fail fast on resource errors before spending an hour building native dependencies.
tasks.named("conanInstall") { mustRunAfter("downloadBlocklist") }
tasks.named("preBuild") { dependsOn("conanInstall", "downloadBlocklist") }

// Configure matching tasks lazily, including tasks registered later by Android Gradle Plugin.
tasks.configureEach {
    if (
        name.endsWith("Resources") ||
        name.endsWith("SourceSetPaths") ||
        name.endsWith("NavigationResources")
    ) {
        dependsOn("downloadBlocklist")
    }
}

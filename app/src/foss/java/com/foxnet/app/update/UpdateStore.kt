package com.foxnet.app.update

import android.content.Context
import com.foxnet.app.BuildConfig
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data object CheckFailed : UpdateState
    data class Available(val candidate: UpdateCandidate) : UpdateState
    data class Downloading(val candidate: UpdateCandidate, val percent: Int) : UpdateState
    data class Ready(
        val candidate: UpdateCandidate,
        val file: File,
        val installing: Boolean = false,
        val launchFailed: Boolean = false,
        val checkFailed: Boolean = false,
    ) : UpdateState
    data class Failed(val candidate: UpdateCandidate, val reason: UpdateFailure = UpdateFailure.DOWNLOAD) : UpdateState
}

internal enum class UpdateFailure { DOWNLOAD, VERIFICATION }

internal fun UpdateState.offer(): UpdateCandidate? = when (this) {
    is UpdateState.Available -> candidate
    is UpdateState.Downloading -> candidate
    is UpdateState.Ready -> candidate
    is UpdateState.Failed -> candidate
    else -> null
}

/** Process-scoped UI state, not a background service. Only explicit user actions download/install. */
internal object UpdateStore {
    private const val CHECK_INTERVAL = 12L * 60 * 60 * 1000
    private const val MANUAL_INTERVAL = 60000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = mutable.asStateFlow()
    private var work: Job? = null
    private fun prefs(context: Context) = context.getSharedPreferences("foxnet_updates", Context.MODE_PRIVATE)
    private const val SKIPPED = "skipped_update_version_code"
    private val skipped = MutableStateFlow(0L)
    val skippedVersion = skipped.asStateFlow()

    fun loadSkipped(context: Context) {
        skipped.value = prefs(context).getLong(SKIPPED, 0L)
    }

    fun skip(context: Context, candidate: UpdateCandidate) {
        if (mutable.value.offer() != candidate) return
        prefs(context).edit().putLong(SKIPPED, candidate.code).apply()
        skipped.value = candidate.code
    }

    fun unskip(context: Context) {
        prefs(context).edit().remove(SKIPPED).apply()
        skipped.value = 0L
    }

    fun autoEnabled(context: Context): Boolean = prefs(context).getBoolean("auto", true)
    fun setAutoEnabled(context: Context, enabled: Boolean) { prefs(context).edit().putBoolean("auto", enabled).apply() }

    // All entry points are called on main; a single in-flight operation is permitted.
    fun check(context: Context, manual: Boolean = false) {
        loadSkipped(context)
        val ready = mutable.value as? UpdateState.Ready
        if (work?.isActive == true || ready?.installing == true || mutable.value is UpdateState.Downloading) return
        if (!manual && (BuildConfig.DEBUG || !autoEnabled(context))) return
        val app = context.applicationContext
        val preferences = prefs(app)
        val abi = ApkVerifier.abi() ?: return
        val now = System.currentTimeMillis()
        val previous = preferences.getLong("last_attempt", 0)
        val retry = preferences.getLong("retry_until", 0)
        if (now < retry && retry - now <= 86400000L) {
            if (manual) mutable.value = ready?.copy(checkFailed = true) ?: UpdateState.CheckFailed
            return
        }
        val age = now - previous
        if (!manual && age in 0 until CHECK_INTERVAL) {
            if (mutable.value == UpdateState.Idle) {
                val cached = preferences.getString("catalog", null)
                val candidate = runCatching { cached?.let { ReleaseCatalog.select(it, abi, BuildConfig.VERSION_CODE.toLong()) } }.getOrNull()
                if (candidate != null) mutable.value = UpdateState.Available(candidate)
            }
            return
        }
        if (manual && age in 0 until MANUAL_INTERVAL && mutable.value != UpdateState.Idle) return
        mutable.value = UpdateState.Checking
        preferences.edit().putLong("last_attempt", now).apply()
        work = scope.launch {
            try {
                val (json, candidate) = withContext(Dispatchers.IO) {
                    val raw = UpdateTransport.latest()
                    raw to ReleaseCatalog.select(raw, abi, BuildConfig.VERSION_CODE.toLong())
                }
                preferences.edit().putString("catalog", json).remove("retry_until").apply()
                // A verified, skipped download must not mask a later release.
                mutable.value = when {
                    candidate == null -> UpdateState.Current
                    ready != null && ready.candidate.copy(notes = candidate.notes) == candidate ->
                        ready.copy(candidate = candidate, checkFailed = false)
                    else -> UpdateState.Available(candidate)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: UpdateRateLimit) {
                preferences.edit().putLong("retry_until", System.currentTimeMillis() + e.retryMs).apply()
                mutable.value = ready?.copy(checkFailed = true) ?: UpdateState.CheckFailed
            } catch (_: Exception) {
                mutable.value = ready?.copy(checkFailed = true) ?: UpdateState.CheckFailed
            }
        }
    }

    fun download(context: Context, candidate: UpdateCandidate) {
        if (work?.isActive == true) return
        val previous = mutable.value
        if ((previous as? UpdateState.Available)?.candidate != candidate &&
            (previous as? UpdateState.Failed)?.candidate != candidate) return
        val app = context.applicationContext
        mutable.value = UpdateState.Downloading(candidate, 0)
        work = scope.launch {
            var failure = UpdateFailure.DOWNLOAD
            try {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(app.cacheDir, "updates")
                    if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create update cache")
                    // Only files in our dedicated cache directory are removed.
                    dir.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
                    if (dir.usableSpace < candidate.bytes + 16L * 1024 * 1024) throw IOException("No space")
                    val part = File(dir, "download.partial.apk")
                    val target = File(dir, candidate.name)
                    var complete = false
                    try {
                        UpdateTransport.download(candidate, part) { percent ->
                            mutable.value = UpdateState.Downloading(candidate, percent)
                        }
                        failure = UpdateFailure.VERIFICATION
                        ApkVerifier.verify(app, part, candidate)
                        currentCoroutineContext().ensureActive()
                        failure = UpdateFailure.DOWNLOAD
                        if (!part.renameTo(target)) throw IOException("Cannot move verified APK")
                        complete = true
                        target
                    } finally {
                        part.delete()
                        if (!complete) target.delete()
                    }
                }
                mutable.value = UpdateState.Ready(candidate, file)
            } catch (e: CancellationException) {
                mutable.value = UpdateState.Available(candidate)
                throw e
            } catch (_: Exception) { mutable.value = UpdateState.Failed(candidate, failure) }
        }
    }

    fun cancel() {
        if (mutable.value is UpdateState.Downloading) work?.cancel()
    }

    fun install(context: Context) {
        val ready = mutable.value as? UpdateState.Ready ?: return
        if (work?.isActive == true || ready.installing || !ApkInstall.vpnIdle()) return
        val app = context.applicationContext
        mutable.value = ready.copy(installing = true, launchFailed = false)
        work = scope.launch {
            var verified = false
            try {
                withContext(Dispatchers.IO) { ApkVerifier.verify(app, ready.file, ready.candidate) }
                verified = true
                if (ApkInstall.vpnIdle()) ApkInstall.launch(app, ready.file)
                mutable.value = ready.copy(launchFailed = false)
            } catch (e: CancellationException) { mutable.value = ready; throw e }
            catch (_: Exception) {
                if (verified) {
                    mutable.value = ready.copy(launchFailed = true)
                } else {
                    withContext(Dispatchers.IO) { ready.file.delete() }
                    mutable.value = UpdateState.Failed(ready.candidate, UpdateFailure.VERIFICATION)
                }
            }
        }
    }
}

package com.foxnet.app.update

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import com.foxnet.app.R
import com.foxnet.app.ui.theme.Hint
import com.foxnet.app.ui.theme.Secondary
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Local test only, compiled exclusively into fossDebug. No release verifier bypass. */
@Composable
internal fun DebugUpdateControls() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf<Pair<File, UpdateCandidate>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            ready = null
            failed = false
            busy = true
            scope.launch {
                try {
                    ready = withContext(Dispatchers.IO) {
                        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                        val file = File.createTempFile("debug-test-", ".apk", dir)
                        var keep = false
                        try {
                            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                                file.outputStream().use { output ->
                                    val buffer = ByteArray(65536)
                                    var total = 0L
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        total += count
                                        require(total <= ReleaseCatalog.MAX_APK)
                                        output.write(buffer, 0, count)
                                    }
                                }
                            }
                            val info = ApkVerifier.archive(context, file)
                            val candidate = UpdateCandidate(requireNotNull(info.versionName), ApkVerifier.code(info),
                                file.name, "", file.length(), ApkVerifier.digest(file), requireNotNull(ApkVerifier.abi()))
                            ApkVerifier.verify(context, file, candidate)
                            keep = true
                            file to candidate
                        } finally { if (!keep) file.delete() }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                finally { busy = false }
            }
        }
    }
    Text(stringResource(R.string.updater_debug_hint), color = Hint, fontSize = 12.sp)
    TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) {
        Text(stringResource(R.string.updater_debug_pick), color = Secondary)
    }
    if (failed) Text(stringResource(R.string.updater_download_failed), color = Hint, fontSize = 12.sp)
    ready?.let { (file, candidate) ->
        Text(stringResource(R.string.updater_available, candidate.version), color = Hint, fontSize = 12.sp)
        TextButton(onClick = {
            if (!ApkInstall.vpnIdle()) return@TextButton
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { ApkVerifier.verify(context, file, candidate) }
                    ApkInstall.launch(context, file)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                finally { busy = false }
            }
        }, enabled = !busy) { Text(stringResource(R.string.updater_install), color = Secondary) }
    }
}

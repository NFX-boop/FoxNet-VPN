package com.foxnet.app.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foxnet.app.BuildConfig
import com.foxnet.app.R
import com.foxnet.app.enums.ConnectionState
import com.foxnet.app.services.tile.FptnTileService
import com.foxnet.app.ui.common.legacyDrawableBackground
import com.foxnet.app.ui.theme.Hint
import com.foxnet.app.ui.theme.Primary
import com.foxnet.app.ui.theme.Secondary
import com.foxnet.app.ui.theme.White

@Composable
internal fun HomeUpdateBanner(resumed: Boolean, connectionIdle: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by UpdateStore.state.collectAsState()
    val skipped by UpdateStore.skippedVersion.collectAsState()
    LaunchedEffect(resumed) { if (resumed) UpdateStore.check(context) }
    val show = when (val current = state) {
        is UpdateState.Available -> UpdateOfferPolicy.show(current.candidate.code, skipped)
        is UpdateState.Failed -> UpdateOfferPolicy.show(current.candidate.code, skipped)
        is UpdateState.Downloading, is UpdateState.Ready -> true
        else -> false
    }
    Box(modifier) {
        if (show) {
            Column(
                Modifier.fillMaxWidth().background(Color(0xFF242C39), RoundedCornerShape(18.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                UpdateActions(state, connectionIdle)
            }
        }
    }
}

@Composable
internal fun UpdateInfoSection() {
    val context = LocalContext.current
    val state by UpdateStore.state.collectAsState()
    val vpn by FptnTileService.getServiceStateMutableLiveData().observeAsState(ConnectionState.DISCONNECTED)
    var auto by remember { mutableStateOf(UpdateStore.autoEnabled(context)) }
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).background(Color(0xFF242C39), RoundedCornerShape(16.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.updater_title), color = White, fontWeight = FontWeight.Medium, fontSize = 15.sp)
        Text(stringResource(R.string.updater_installed, BuildConfig.VERSION_NAME), color = Hint, fontSize = 12.sp)
        if (!BuildConfig.DEBUG) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.updater_auto), color = White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Switch(checked = auto, onCheckedChange = { auto = it; UpdateStore.setAutoEnabled(context, it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = Secondary, checkedThumbColor = Primary))
            }
        }
        if (state !is UpdateState.Downloading && state !is UpdateState.Ready) {
            TextButton(onClick = { UpdateStore.check(context, manual = true) }, enabled = state != UpdateState.Checking) {
                Text(stringResource(R.string.updater_check), color = if (state == UpdateState.Checking) Hint else Secondary)
            }
        }
        when (state) {
            UpdateState.Idle -> Unit
            UpdateState.Checking -> Text(stringResource(R.string.updater_checking), color = Hint, fontSize = 12.sp)
            UpdateState.Current -> Text(stringResource(R.string.updater_current), color = Hint, fontSize = 12.sp)
            UpdateState.CheckFailed -> Text(stringResource(R.string.updater_check_failed), color = Hint, fontSize = 12.sp)
            else -> UpdateActions(state, vpn == ConnectionState.DISCONNECTED)
        }
        val candidate = when (val current = state) {
            is UpdateState.Available -> current.candidate
            is UpdateState.Failed -> current.candidate
            else -> null
        }
        if (candidate != null && candidate.notes.isNotBlank()) {
            Text(candidate.notes, color = Hint, fontSize = 12.sp)
        }
    }
}

/** Advanced settings only. Skipping never disables checks or manual downloads. */
@Composable
internal fun UpdateManagementSection() {
    val context = LocalContext.current
    val state by UpdateStore.state.collectAsState()
    val skipped by UpdateStore.skippedVersion.collectAsState()
    LaunchedEffect(Unit) { UpdateStore.loadSkipped(context) }
    val candidate = when (val current = state) {
        is UpdateState.Available -> current.candidate
        is UpdateState.Failed -> current.candidate
        else -> null
    }
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp)
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.updater_manage), color = White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        if (candidate != null) {
            val hidden = !UpdateOfferPolicy.show(candidate.code, skipped)
            Text(stringResource(if (hidden) R.string.updater_skipped_hint else R.string.updater_skip_hint),
                color = Hint, fontSize = 12.sp, lineHeight = 17.sp)
            TextButton(onClick = { UpdateStore.setSkipped(context, candidate, !hidden) }) {
                Text(if (hidden) stringResource(R.string.updater_unskip)
                    else stringResource(R.string.updater_skip, candidate.version), color = Secondary)
            }
        } else {
            val message = when (state) {
                UpdateState.Checking -> R.string.updater_checking
                is UpdateState.Downloading, is UpdateState.Ready -> R.string.updater_manage_busy
                UpdateState.CheckFailed -> R.string.updater_check_failed
                else -> R.string.updater_no_skip
            }
            Text(stringResource(message), color = Hint, fontSize = 12.sp, lineHeight = 17.sp)
            if (state !is UpdateState.Checking && state !is UpdateState.Downloading && state !is UpdateState.Ready) {
                TextButton(onClick = { UpdateStore.check(context, manual = true) }) {
                    Text(stringResource(R.string.updater_check), color = Secondary)
                }
            }
        }
    }
}

@Composable
private fun UpdateActions(state: UpdateState, connectionIdle: Boolean) {
    val context = LocalContext.current
    when (state) {
        is UpdateState.Available -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.updater_available, state.candidate.version), color = White,
                    fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { UpdateStore.download(context, state.candidate) }) {
                    Text(stringResource(R.string.updater_download), color = Secondary)
                }
            }
        }
        is UpdateState.Downloading -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.updater_progress, state.percent), color = White,
                    fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = UpdateStore::cancel) { Text(stringResource(R.string.updater_cancel), color = Hint) }
            }
            LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth(),
                color = Secondary, trackColor = Color(0xFF39424E))
        }
        is UpdateState.Ready -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.updater_ready), color = White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { UpdateStore.install(context) }, enabled = connectionIdle && !state.installing) {
                    Text(stringResource(R.string.updater_install), color = if (connectionIdle && !state.installing) Secondary else Hint)
                }
            }
            if (state.launchFailed) Text(stringResource(R.string.updater_install_failed), color = Hint, fontSize = 12.sp)
            if (!connectionIdle) Text(stringResource(R.string.updater_disconnect), color = Hint, fontSize = 12.sp)
            else if (!context.packageManager.canRequestPackageInstalls()) {
                Text(stringResource(R.string.updater_permission), color = Hint, fontSize = 12.sp)
            }
        }
        is UpdateState.Failed -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (state.reason == UpdateFailure.VERIFICATION)
                    R.string.updater_verification_failed else R.string.updater_transfer_failed),
                    color = White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { UpdateStore.download(context, state.candidate) }) {
                    Text(stringResource(R.string.updater_retry), color = Secondary)
                }
            }
        }
        else -> Unit
    }
}

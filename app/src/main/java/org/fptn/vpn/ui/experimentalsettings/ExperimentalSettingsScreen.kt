package com.foxnet.app.ui.experimentalsettings

import com.foxnet.app.ui.theme.LocalSelectPalette
import com.foxnet.app.ui.theme.FoxPalettes
import com.foxnet.app.ui.theme.PalettePicker
import com.foxnet.app.ui.theme.LocalPalette
import androidx.compose.material3.MaterialTheme
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elvishew.xlog.XLog
import com.foxnet.app.R
import com.foxnet.app.Constants
import com.foxnet.app.enums.ConnectionState
import com.foxnet.app.services.tile.FptnTileService
import com.foxnet.app.services.vpn.FptnService
import com.foxnet.app.services.vpn.VpnDns
import com.foxnet.app.ui.common.BottomNavBar
import com.foxnet.app.ui.common.LinkifiedText
import com.foxnet.app.ui.common.MultilineTextInputDialog
import com.foxnet.app.ui.common.ShareDialog
import com.foxnet.app.ui.common.findActivity
import com.foxnet.app.ui.common.legacyDrawableBackground
import com.foxnet.app.ui.theme.Primary
import com.foxnet.app.ui.theme.Secondary
import com.foxnet.app.ui.theme.Hint
import com.foxnet.app.ui.theme.White
import com.foxnet.app.utils.SharedPrefUtils
import com.foxnet.app.update.UpdateManagementSection

private const val TAG = "ExperimentalSettingsScreen"
private val ATTEMPTS_COUNT_VALUES = intArrayOf(5, 15, 35, Int.MAX_VALUE)
private val FALLBACK_THRESHOLD_VALUES = intArrayOf(3, 6, 10, 15)

/**
 * Compose port of the legacy `ExperimentalSettingsActivity` / `experimental_settings_layout.xml`.
 * No ViewModel existed here either — every switch/seekbar reads its initial value from
 * `SharedPrefUtils` once and writes back on change, reproduced the same way with local
 * `remember` state instead of View fields.
 */
@Composable
fun ExperimentalSettingsScreen(
    onNavigateHome: () -> Unit,
    onNavigateSettings: () -> Unit,
) {
    val context = LocalContext.current
    val selectPalette = LocalSelectPalette.current
    var showShareDialog by remember { mutableStateOf(false) }
    var showDomainBlacklistDialog by remember { mutableStateOf(false) }

    var killSwitchEnabled by remember { mutableStateOf(SharedPrefUtils.getKillSwitchEnabled(context)) }
    var customDnsEnabled by remember { mutableStateOf(SharedPrefUtils.getCustomDnsEnabled(context)) }
    var customDnsInput by remember { mutableStateOf(SharedPrefUtils.getCustomDnsIpv4(context)) }
    val customDnsValid = VpnDns.validOverride(customDnsInput)
    fun editDns(value: String) {
        val input = value.trim()
        customDnsInput = input
        // An incomplete draft cannot keep the previously displayed resolver active.
        SharedPrefUtils.saveDnsInput(context, input)
    }
    var showSpeedInNotification by remember { mutableStateOf(SharedPrefUtils.getShowSpeedInNotification(context)) }
    var showTrafficInNotification by remember { mutableStateOf(SharedPrefUtils.getShowTrafficInNotification(context)) }
    var showTrafficChart by remember { mutableStateOf(SharedPrefUtils.getShowTrafficChart(context)) }
    var allowLandscape by remember { mutableStateOf(SharedPrefUtils.getAllowLandscape(context)) }
    var adBlockEnabled by remember { mutableStateOf(SharedPrefUtils.getAdBlockEnabled(context)) }
    var domainBlacklistEnabled by remember { mutableStateOf(SharedPrefUtils.getDomainBlacklistEnabled(context)) }
    var reconnectOnChangeNetworkType by remember { mutableStateOf(SharedPrefUtils.getReconnectOnChangeNetworkTypeEnabled(context)) }
    var reconnectOnChangeIp by remember { mutableStateOf(SharedPrefUtils.getReconnectOnChangeIPEnabled(context)) }
    var attemptsCountProgress by remember { mutableFloatStateOf(initialAttemptsCountProgress(context)) }
    var delayBetweenProgress by remember { mutableFloatStateOf((SharedPrefUtils.getDelayBetweenReconnect(context) - 1).toFloat()) }
    var resetServerAfterDisconnect by remember { mutableStateOf(SharedPrefUtils.getResetSelectedServerEnabled(context)) }
    var resetServerAfterDisconnectOnException by remember { mutableStateOf(SharedPrefUtils.getResetSelectedServerOnExceptionEnabled(context)) }
    var tokenReminderEnabled by remember { mutableStateOf(SharedPrefUtils.getTokenReminderEnabled(context)) }
    var connectFailedHelpEnabled by remember { mutableStateOf(SharedPrefUtils.getConnectFailedHelpEnabled(context)) }
    var autoFallbackEnabled by remember { mutableStateOf(SharedPrefUtils.getAutoFallbackEnabled(context)) }
    var fallbackThresholdProgress by remember { mutableFloatStateOf(initialFallbackThresholdProgress(context)) }
    var tileButtonEnabled by remember { mutableStateOf(true) }
    var tileButtonUsedUp by remember { mutableStateOf(false) }

    fun resetToDefault() {
        selectPalette(FoxPalettes.classic)
        killSwitchEnabled = false
        customDnsEnabled = false
        customDnsInput = ""
        showSpeedInNotification = false
        showTrafficInNotification = false
        showTrafficChart = true
        adBlockEnabled = true
        domainBlacklistEnabled = true
        reconnectOnChangeNetworkType = true
        reconnectOnChangeIp = true
        attemptsCountProgress = 2f
        delayBetweenProgress = 0f
        resetServerAfterDisconnect = true
        resetServerAfterDisconnectOnException = false
        tokenReminderEnabled = true
        connectFailedHelpEnabled = true
        autoFallbackEnabled = true
        fallbackThresholdProgress = 3f

        SharedPrefUtils.saveKillSwitchEnabled(context, false)
        SharedPrefUtils.saveCustomDnsEnabled(context, false)
        SharedPrefUtils.saveCustomDnsIpv4(context, "")
        SharedPrefUtils.saveShowSpeedInNotification(context, false)
        SharedPrefUtils.saveShowTrafficInNotification(context, false)
        SharedPrefUtils.saveShowTrafficChart(context, true)
        SharedPrefUtils.saveAdBlockEnabled(context, true)
        SharedPrefUtils.saveDomainBlacklistEnabled(context, true)
        SharedPrefUtils.saveDomainBlacklistDomains(context, Constants.DOMAIN_BLACKLIST_DEFAULT)
        SharedPrefUtils.saveReconnectOnChangeNetworkTypeEnabled(context, true)
        SharedPrefUtils.saveReconnectOnChangeIPEnabled(context, true)
        SharedPrefUtils.saveReconnectAttemptsCount(context, ATTEMPTS_COUNT_VALUES[2])
        SharedPrefUtils.saveDelayBetweenReconnect(context, 1)
        SharedPrefUtils.saveResetSelectedServerEnabled(context, true)
        SharedPrefUtils.saveResetSelectedServerOnExceptionEnabled(context, false)
        SharedPrefUtils.saveTokenReminderEnabled(context, true)
        SharedPrefUtils.saveConnectFailedHelpEnabled(context, true)
        SharedPrefUtils.saveAutoFallbackEnabled(context, true)
        SharedPrefUtils.saveAutoFallbackThreshold(context, FALLBACK_THRESHOLD_VALUES[3])

        XLog.tag(TAG).i("Experimental settings reset to default")
        Toast.makeText(context, R.string.reset_to_default_success, Toast.LENGTH_SHORT).show()
    }

    fun requestQuickSettingsTile() {
        val statusBarManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(StatusBarManager::class.java) ?: return
        } else {
            TODO("VERSION.SDK_INT < Q")
        }
        tileButtonEnabled = false
        try {
            val componentName = ComponentName(context, FptnTileService::class.java)
            val label = context.getString(R.string.app_name)
            val icon = Icon.createWithResource(context, R.drawable.foxnet_icon_mono)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                statusBarManager.requestAddTileService(
                    componentName,
                    label,
                    icon,
                    context.mainExecutor,
                ) { resultCode ->
                    when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                            XLog.tag(TAG).i("Quick settings tile already present")
                            Toast.makeText(context, R.string.tile_already_added, Toast.LENGTH_SHORT).show()
                            tileButtonUsedUp = true
                        }
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> {
                            XLog.tag(TAG).i("Quick settings tile added successfully")
                            Toast.makeText(context, R.string.tile_added_successfully, Toast.LENGTH_SHORT).show()
                            tileButtonUsedUp = true
                        }
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> {
                            XLog.tag(TAG).w("Quick settings tile request was declined")
                            tileButtonEnabled = true
                        }
                        else -> {
                            XLog.tag(TAG).w("Quick settings tile request returned unexpected result [code=%d]", resultCode)
                            tileButtonEnabled = true
                        }
                    }
                }
            }
        } catch (e: Exception) {
            XLog.tag(TAG).e("Failed to request quick settings tile addition: %s", e.message)
            Toast.makeText(context, R.string.tile_addition_failed, Toast.LENGTH_SHORT).show()
            tileButtonEnabled = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .legacyDrawableBackground(R.drawable.application_background)
            // Excludes the bottom side deliberately: BottomNavBar consumes the navigation-bar
            // inset itself so its background reaches the real screen edge instead of floating
            // above it with the screen background showing through underneath (see
            // BottomNavBar's window insets listener).
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_settings_2_24),
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 30.dp)
                    .size(80.dp),
            )
            Text(
                text = stringResource(R.string.experimental_features_label),
                color = White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 10.dp, bottom = 10.dp),
            )

            ExperimentalCard {
                CardTitle(stringResource(R.string.orientation_settings_title))
                SwitchRow(
                    text = stringResource(R.string.allow_landscape_label),
                    checked = allowLandscape,
                    onCheckedChange = {
                        allowLandscape = it
                        SharedPrefUtils.saveAllowLandscape(context, it)
                        context.findActivity()?.requestedOrientation = if (it) {
                            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        }
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.ad_block_title))
                CardDescription(stringResource(R.string.ad_block_description))
                SwitchRow(
                    text = stringResource(R.string.ad_block_enable),
                    checked = adBlockEnabled,
                    onCheckedChange = {
                        adBlockEnabled = it
                        SharedPrefUtils.saveAdBlockEnabled(context, it)
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.domain_blacklist_title))
                CardDescription(stringResource(R.string.domain_blacklist_description))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LinkifiedText(
                        text = stringResource(R.string.domain_blacklist_enable),
                        linkText = stringResource(R.string.domain_blacklist_enable_link),
                        onLinkClick = { showDomainBlacklistDialog = true },
                        color = White,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = domainBlacklistEnabled,
                        onCheckedChange = {
                            domainBlacklistEnabled = it
                            SharedPrefUtils.saveDomainBlacklistEnabled(context, it)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Primary,
                            uncheckedThumbColor = Primary,
                        ),
                    )
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.custom_dns_title))
                CardDescription(stringResource(R.string.custom_dns_description))
                SwitchRow(
                    text = stringResource(R.string.custom_dns_enable),
                    checked = customDnsEnabled,
                    onCheckedChange = {
                        customDnsEnabled = it
                        SharedPrefUtils.saveCustomDnsEnabled(context, it && customDnsValid)
                    },
                )
                if (customDnsEnabled) {
                    OutlinedTextField(
                        value = customDnsInput,
                        onValueChange = { value -> if (value.length <= 64) editDns(value) },
                        label = { Text(stringResource(R.string.custom_dns_field_label), fontSize = 12.sp) },
                        placeholder = { Text(stringResource(R.string.custom_dns_field_example), fontSize = 14.sp) },
                        isError = customDnsInput.isNotEmpty() && !customDnsValid,
                        supportingText = if (!customDnsValid) {
                            { Text(stringResource(if (customDnsInput.isEmpty()) R.string.custom_dns_empty
                                else R.string.custom_dns_invalid), fontSize = 12.sp) }
                        } else null,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = White,
                            unfocusedTextColor = White,
                            errorTextColor = White,
                            focusedContainerColor = Primary,
                            unfocusedContainerColor = Primary,
                            errorContainerColor = Primary,
                            cursorColor = Secondary,
                            errorCursorColor = if (LocalPalette.current.light) MaterialTheme.colorScheme.error else Color(0xFFE77C7C),
                            focusedBorderColor = Secondary,
                            unfocusedBorderColor = Color(0xFF64748B),
                            errorBorderColor = if (LocalPalette.current.light) MaterialTheme.colorScheme.error else Color(0xFFE77C7C),
                            focusedLabelColor = Secondary,
                            unfocusedLabelColor = Hint,
                            errorLabelColor = if (LocalPalette.current.light) MaterialTheme.colorScheme.error else Color(0xFFE77C7C),
                            focusedPlaceholderColor = Hint,
                            unfocusedPlaceholderColor = Hint,
                            errorPlaceholderColor = Hint,
                            errorSupportingTextColor = if (LocalPalette.current.light) MaterialTheme.colorScheme.error else Color(0xFFE77C7C),
                        ),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.speed_notification_title))
                SwitchRow(
                    text = stringResource(R.string.speed_notification_enable),
                    checked = showSpeedInNotification,
                    onCheckedChange = {
                        showSpeedInNotification = it
                        SharedPrefUtils.saveShowSpeedInNotification(context, it)
                    },
                )
                SwitchRow(
                    text = stringResource(R.string.traffic_notification_enable),
                    checked = showTrafficInNotification,
                    onCheckedChange = {
                        showTrafficInNotification = it
                        SharedPrefUtils.saveShowTrafficInNotification(context, it)
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.home_screen_settings_title))
                SwitchRow(
                    text = stringResource(R.string.show_traffic_chart_label),
                    checked = showTrafficChart,
                    onCheckedChange = {
                        showTrafficChart = it
                        SharedPrefUtils.saveShowTrafficChart(context, it)
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.reminders_settings_title))
                SwitchRow(
                    text = stringResource(R.string.token_reminder_enable),
                    checked = tokenReminderEnabled,
                    onCheckedChange = {
                        tokenReminderEnabled = it
                        SharedPrefUtils.saveTokenReminderEnabled(context, it)
                    },
                )
                ReminderDescription(stringResource(R.string.token_reminder_settings_description))
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = White.copy(alpha = 0.12f),
                )
                SwitchRow(
                    text = stringResource(R.string.connect_failed_help_enable),
                    checked = connectFailedHelpEnabled,
                    onCheckedChange = {
                        connectFailedHelpEnabled = it
                        SharedPrefUtils.saveConnectFailedHelpEnabled(context, it)
                    },
                )
                ReminderDescription(stringResource(R.string.connect_failed_help_settings_description))
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.auto_fallback_title))
                SwitchRow(
                    text = stringResource(R.string.auto_fallback_enable),
                    checked = autoFallbackEnabled,
                    onCheckedChange = {
                        autoFallbackEnabled = it
                        SharedPrefUtils.saveAutoFallbackEnabled(context, it)
                    },
                )
                if (autoFallbackEnabled) {
                    DiscreteSeekBar(
                        label = stringResource(R.string.auto_fallback_threshold_label),
                        valueText = String.format(stringResource(R.string.auto_fallback_threshold_value), FALLBACK_THRESHOLD_VALUES[fallbackThresholdProgress.toInt()]),
                        progress = fallbackThresholdProgress,
                        onProgressChange = {
                            fallbackThresholdProgress = it
                            SharedPrefUtils.saveAutoFallbackThreshold(context, FALLBACK_THRESHOLD_VALUES[it.toInt()])
                        },
                    )
                    ReminderDescription(stringResource(R.string.auto_fallback_explanation))
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.reconnection_on_failure_attempts))
                val attemptsValue = ATTEMPTS_COUNT_VALUES[attemptsCountProgress.toInt()]
                DiscreteSeekBar(
                    label = stringResource(R.string.attempts_count),
                    valueText = if (attemptsValue == Int.MAX_VALUE) {
                        "∞"
                    } else {
                        String.format(stringResource(R.string.reconnect_attempts_text), attemptsValue)
                    },
                    progress = attemptsCountProgress,
                    onProgressChange = {
                        attemptsCountProgress = it
                        val value = ATTEMPTS_COUNT_VALUES[it.toInt()]
                        SharedPrefUtils.saveReconnectAttemptsCount(context, value)
                    },
                )
                DiscreteSeekBar(
                    label = stringResource(R.string.delay_between_attempts),
                    valueText = String.format(stringResource(R.string.delay_between_attempts_seconds), delayBetweenProgress.toInt() + 1),
                    progress = delayBetweenProgress,
                    onProgressChange = {
                        delayBetweenProgress = it
                        SharedPrefUtils.saveDelayBetweenReconnect(context, it.toInt() + 1)
                    },
                )
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.reconnect_on_change))
                SwitchRow(
                    text = stringResource(R.string.reconnect_on_change_network_type),
                    checked = reconnectOnChangeNetworkType,
                    onCheckedChange = {
                        reconnectOnChangeNetworkType = it
                        SharedPrefUtils.saveReconnectOnChangeNetworkTypeEnabled(context, it)
                    },
                )
                SwitchRow(
                    text = stringResource(R.string.reconnect_on_change_ip_address),
                    checked = reconnectOnChangeIp,
                    onCheckedChange = {
                        reconnectOnChangeIp = it
                        SharedPrefUtils.saveReconnectOnChangeIPEnabled(context, it)
                    },
                )
            }

            ExperimentalCard(paddingBottom = 8.dp) {
                CardTitle(stringResource(R.string.kill_switch_title))
                CardDescription(stringResource(R.string.kill_switch_description))
                SwitchRow(
                    text = stringResource(R.string.kill_switch_enable),
                    checked = killSwitchEnabled,
                    onCheckedChange = {
                        killSwitchEnabled = it
                        SharedPrefUtils.saveKillSwitchEnabled(context, it)
                        if (!it && FptnTileService.getServiceStateMutableLiveData().value == ConnectionState.BLOCKED) {
                            FptnService.startToDisconnect(context, FptnService.StopSource.SETTINGS)
                        }
                    },
                )
                Text(
                    text = stringResource(R.string.kill_switch_system_hint),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Text(
                    text = stringResource(R.string.kill_switch_system_button),
                    color = White.copy(alpha = 0.7f),
                    fontSize = 14.sp,
                    textDecoration = TextDecoration.Underline,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                        .padding(vertical = 3.dp),
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ExperimentalCard(paddingBottom = 8.dp) {
                    CardTitle(stringResource(R.string.quick_settings_tile_title))
                    Text(
                        text = stringResource(R.string.quick_settings_tile_description),
                        color = White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                    Text(
                        text = stringResource(R.string.quick_settings_tile_button),
                        color = White.copy(alpha = if (tileButtonUsedUp) 0.5f * 0.7f else 0.7f),
                        fontSize = 14.sp,
                        textDecoration = TextDecoration.Underline,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = tileButtonEnabled) { requestQuickSettingsTile() }
                            .padding(vertical = 3.dp),
                    )
                }
            }

            ExperimentalCard(paddingBottom = 8.dp) {
                CardTitle(stringResource(R.string.settings_reset_server_title))
                SwitchRow(
                    text = stringResource(R.string.settings_reset_server_on_disconnect),
                    checked = resetServerAfterDisconnect,
                    onCheckedChange = {
                        resetServerAfterDisconnect = it
                        SharedPrefUtils.saveResetSelectedServerEnabled(context, it)
                    },
                )
                if (!resetServerAfterDisconnect) {
                    SwitchRow(
                        text = stringResource(R.string.settings_reset_server_on_exception),
                        checked = resetServerAfterDisconnectOnException,
                        onCheckedChange = {
                            resetServerAfterDisconnectOnException = it
                            SharedPrefUtils.saveResetSelectedServerOnExceptionEnabled(context, it)
                        },
                    )
                }
            }

            ExperimentalCard {
                CardTitle(stringResource(R.string.appearance_section))
                PalettePicker()
            }

            Text(
                text = stringResource(R.string.reset_to_default_button),
                color = White.copy(alpha = 0.7f),
                fontSize = 14.sp,
                textDecoration = TextDecoration.Underline,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
                    .clickable { resetToDefault() }
                    .padding(vertical = 3.dp),
            )
            UpdateManagementSection()
        }

        BottomNavBar(
            isHomeScreen = false,
            isSettingsScreen = false,
            onNavigateHome = onNavigateHome,
            onNavigateSettings = onNavigateSettings,
            onShare = { showShareDialog = true },
        )
    }

    if (showDomainBlacklistDialog) {
        MultilineTextInputDialog(
            title = stringResource(R.string.domain_blacklist_title),
            hint = stringResource(R.string.domain_blacklist_hint),
            initialText = remember { SharedPrefUtils.getDomainBlacklistDomains(context) },
            onSave = { SharedPrefUtils.saveDomainBlacklistDomains(context, it) },
            onDismiss = { showDomainBlacklistDialog = false },
        )
    }

    if (showShareDialog) {
        ShareDialog(onDismiss = { showShareDialog = false })
    }
}

@Composable
private fun ExperimentalCard(paddingBottom: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 8.dp, end = 16.dp)
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = paddingBottom),
        content = content,
    )
}

@Composable
private fun CardTitle(text: String) {
    Text(text = text, color = White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun CardDescription(text: String) {
    Text(text = text, color = White.copy(alpha = 0.7f), fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun ReminderDescription(text: String) {
    Text(
        text = text, color = White.copy(alpha = 0.7f),
        fontSize = 12.sp, lineHeight = 17.sp,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(text: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, color = White, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Primary,
                uncheckedThumbColor = Primary,
            ),
        )
    }
}

@Composable
private fun DiscreteSeekBar(label: String, valueText: String, progress: Float, onProgressChange: (Float) -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            Text(text = label, color = White, fontSize = 14.sp)
            Text(text = valueText, color = White, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
        }
        androidx.compose.material3.Slider(
            value = progress,
            onValueChange = onProgressChange,
            valueRange = 0f..3f,
            steps = 2,
        )
    }
}

private fun initialAttemptsCountProgress(context: android.content.Context): Float {
    val saved = SharedPrefUtils.getReconnectAttemptsCount(context)
    for (i in ATTEMPTS_COUNT_VALUES.indices) {
        if (ATTEMPTS_COUNT_VALUES[i] >= saved) return i.toFloat()
    }
    return 2f
}

private fun initialFallbackThresholdProgress(context: android.content.Context): Float {
    val saved = SharedPrefUtils.getAutoFallbackThreshold(context)
    for (i in FALLBACK_THRESHOLD_VALUES.indices) {
        if (FALLBACK_THRESHOLD_VALUES[i] >= saved) return i.toFloat()
    }
    return 1f
}

package com.foxnet.app.ui.perappvpn

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.elvishew.xlog.XLog
import com.foxnet.app.R
import com.foxnet.app.enums.PerAppVpnMode
import com.foxnet.app.ui.common.BottomNavBar
import com.foxnet.app.ui.common.LinkifiedText
import com.foxnet.app.ui.common.MultilineTextInputDialog
import com.foxnet.app.ui.common.ShareDialog
import com.foxnet.app.ui.common.legacyDrawableBackground
import com.foxnet.app.ui.theme.Hint
import com.foxnet.app.ui.theme.Primary
import com.foxnet.app.ui.theme.Secondary
import com.foxnet.app.ui.theme.White
import com.foxnet.app.utils.SharedPrefUtils

private const val TAG = "PerAppVpnModeScreen"

@Composable
fun PerAppVpnModeScreen(
    onNavigateHome: () -> Unit,
    onNavigateSettings: () -> Unit,
    viewModel: PerAppVpnModeViewModel = viewModel(),
) {
    val context = LocalContext.current
    val mode by viewModel.perAppVpnModeMutableLiveData.observeAsState(PerAppVpnMode.OFF)
    val apps by viewModel.appListMutableLiveData.observeAsState(emptyList())
    val loading by viewModel.loading.observeAsState(true)
    val loadFailed by viewModel.loadFailed.observeAsState(false)
    val pendingSaves by viewModel.pendingSaves.observeAsState(0)
    val saveFailed by viewModel.saveFailed.observeAsState(false)
    val saving = pendingSaves > 0
    val appEditingEnabled = !loading && !loadFailed
    BackHandler(enabled = saving) {
        Toast.makeText(context, R.string.per_app_saving, Toast.LENGTH_SHORT).show()
    }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(viewModel.showSystemApps) }
    var splitTunnelEnabled by remember { mutableStateOf(SharedPrefUtils.getSplitTunnelDomainsEnabled(context)) }
    var showSplitTunnelDialog by remember { mutableStateOf(false) }
    var showShareDialog by remember { mutableStateOf(false) }
    val cardColor = colorResource(R.color.better_background)

    LaunchedEffect(Unit) { viewModel.loadInstalledApps(context.packageManager) }

    val displayApps = remember(apps, searchQuery) {
        apps.filter { it.label.contains(searchQuery.trim(), ignoreCase = true) }
            .sortedWith { a, b -> AppLabelOrder.compare(a.label, a.packageName, b.label, b.packageName) }
    }

    fun onToggle(app: AppInfo) { viewModel.toggleApp(app, mode) }

    Column(
        modifier = Modifier.fillMaxSize()
            .legacyDrawableBackground(R.drawable.application_background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        // A single lazy list: headers and app rows share one scroll, bottom navigation stays fixed.
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
            item(key = "page-header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(painterResource(R.drawable.ic_per_app_vpn_mode), null, Modifier.size(36.dp))
                    Text(stringResource(R.string.per_app_vpn_settings_title), color = White, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                }
            }
            item(key = "domains") {
                SettingsCard {
                    Text(stringResource(R.string.split_tunnel_title), color = White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        LinkifiedText(
                            text = stringResource(R.string.split_tunnel_enable),
                            linkText = stringResource(R.string.split_tunnel_enable_link),
                            onLinkClick = { showSplitTunnelDialog = true },
                            color = White, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Switch(
                            checked = splitTunnelEnabled,
                            onCheckedChange = {
                                splitTunnelEnabled = it
                                SharedPrefUtils.saveSplitTunnelDomainsEnabled(context, it)
                            },
                            colors = FoxNetSwitchColors(),
                        )
                    }
                }
            }
            item(key = "modes") {
                SettingsCard {
                    Text(stringResource(R.string.per_app_vpn_mode_title), color = White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                        PerAppVpnModeRadioRow(
                            label = stringResource(R.string.only_allowed_apps_mode_radio_button_label),
                            info = stringResource(R.string.only_allowed_radio_button_label_additional_info),
                            selected = mode == PerAppVpnMode.ONLY_ALLOWED,
                            onSelect = {
                                XLog.tag(TAG).i("Per-app VPN mode changed [mode=ONLY_ALLOWED]")
                                viewModel.setPerAppVpnMode(PerAppVpnMode.ONLY_ALLOWED)
                            },
                        )
                        HorizontalDivider(color = Hint.copy(alpha = 0.18f))
                        PerAppVpnModeRadioRow(
                            label = stringResource(R.string.disallowed_apps_radio_button_label),
                            info = stringResource(R.string.disallowed_apps_radio_button_label_additional_info),
                            selected = mode == PerAppVpnMode.EXCEPT_DISALLOWED,
                            onSelect = {
                                XLog.tag(TAG).i("Per-app VPN mode changed [mode=EXCEPT_DISALLOWED]")
                                viewModel.setPerAppVpnMode(PerAppVpnMode.EXCEPT_DISALLOWED)
                            },
                        )
                    }
                }
            }
            item(key = "apps-header") {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .background(cardColor, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .background(Primary, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_search_24), null, Modifier.size(20.dp), tint = Hint)
                        val searchLabel = stringResource(R.string.search_apps_hint)
                        BasicTextField(
                            value = searchQuery, onValueChange = { searchQuery = it }, singleLine = true,
                            textStyle = TextStyle(color = White, fontSize = 14.sp),
                            cursorBrush = SolidColor(Secondary),
                            modifier = Modifier.weight(1f).padding(start = 10.dp).semantics { contentDescription = searchLabel },
                            decorationBox = { inner ->
                                Box {
                                    if (searchQuery.isEmpty()) Text(searchLabel, color = Hint, fontSize = 14.sp)
                                    inner()
                                }
                            },
                        )
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(painterResource(R.drawable.ic_baseline_close_24), stringResource(R.string.per_app_clear_search), tint = Hint)
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.show_system_apps_label), color = White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = showSystemApps,
                            onCheckedChange = { showSystemApps = it; viewModel.setShowSystemApps(it) },
                            colors = FoxNetSwitchColors(),
                        )
                    }
                    Text(
                        stringResource(R.string.per_app_rules_hint), color = Hint, fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                    if (saving || saveFailed) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(if (saving) R.string.per_app_saving else R.string.per_app_save_failed),
                                color = White, fontSize = 13.sp, modifier = Modifier.weight(1f),
                            )
                            if (!saving && saveFailed) {
                                TextButton(onClick = { viewModel.saveSelectedApps() }) {
                                    Text(stringResource(R.string.per_app_retry), color = Secondary)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = Hint.copy(alpha = 0.18f))
                }
            }
            if (loading) {
                item(key = "loading-apps") {
                    Box(modifier = Modifier.fillMaxWidth().background(cardColor).padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Secondary)
                    }
                }
            } else if (loadFailed) {
                item(key = "load-failed") {
                    Column(modifier = Modifier.fillMaxWidth().background(cardColor).padding(16.dp)) {
                        Text(stringResource(R.string.per_app_load_failed), color = White, fontSize = 14.sp)
                        TextButton(onClick = { viewModel.loadInstalledApps(context.packageManager) }) {
                            Text(stringResource(R.string.per_app_retry), color = Secondary)
                        }
                    }
                }
            } else if (displayApps.isEmpty()) {
                item(key = "empty-apps") {
                    Text(stringResource(if (searchQuery.isNotBlank()) R.string.per_app_no_search_results else R.string.per_app_no_apps), color = Hint, fontSize = 14.sp,
                        modifier = Modifier.fillMaxWidth().background(cardColor).padding(16.dp))
                }
            } else {
                items(displayApps, key = { "app:" + it.packageName }) { app ->
                    AppRow(app, mode, onToggle = { onToggle(app) }, editingEnabled = appEditingEnabled, modifier = Modifier.background(cardColor))
                }
            }
            item(key = "apps-footer") {
                Box(Modifier.fillMaxWidth().height(12.dp)
                    .background(cardColor, RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)))
                Spacer(Modifier.height(12.dp))
            }
        }
        BottomNavBar(
            isHomeScreen = false,
            isSettingsScreen = false,
            onNavigateHome = onNavigateHome,
            onNavigateSettings = onNavigateSettings,
            onShare = { showShareDialog = true },
            homeEnabled = !saving,
            settingsEnabled = !saving,
        )
    }

    if (showSplitTunnelDialog) {
        MultilineTextInputDialog(
            title = stringResource(R.string.split_tunnel_title),
            hint = stringResource(R.string.domain_blacklist_hint),
            initialText = remember { SharedPrefUtils.getSplitTunnelDomains(context) },
            onSave = { SharedPrefUtils.saveSplitTunnelDomains(context, it) },
            onDismiss = { showSplitTunnelDialog = false },
        )
    }
    if (showShareDialog) ShareDialog(onDismiss = { showShareDialog = false })
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            .background(colorResource(R.color.better_background), RoundedCornerShape(20.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
private fun PerAppVpnModeRadioRow(label: String, info: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton).padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null,
            modifier = Modifier.padding(top = 2.dp),
            colors = RadioButtonDefaults.colors(selectedColor = Secondary, unselectedColor = Hint))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(info, color = Hint, fontSize = 13.sp)
        }
    }
}

@Composable
private fun FoxNetSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Primary,
    checkedTrackColor = Secondary,
    checkedBorderColor = Secondary,
    uncheckedThumbColor = Hint,
    uncheckedTrackColor = Color(0xFF303B4A),
    uncheckedBorderColor = Color(0xFF64748B),
    disabledCheckedThumbColor = Color(0xFF71878B),
    disabledCheckedTrackColor = Color(0xFF35464D),
    disabledCheckedBorderColor = Color(0xFF52636D),
    disabledUncheckedThumbColor = Color(0xFF64748B),
    disabledUncheckedTrackColor = Color(0xFF242C39),
    disabledUncheckedBorderColor = Color(0xFF475569),
)

@Composable
private fun AppRow(app: AppInfo, mode: PerAppVpnMode, onToggle: () -> Unit, editingEnabled: Boolean, modifier: Modifier = Modifier) {
    val forcedExcluded = app.isForcedExcluded
    val checked = when {
        forcedExcluded -> mode == PerAppVpnMode.EXCEPT_DISALLOWED
        mode == PerAppVpnMode.ONLY_ALLOWED -> app.isAllowed
        mode == PerAppVpnMode.EXCEPT_DISALLOWED -> app.isDisallowed
        else -> false
    }
    val subtitle = stringResource(when {
        forcedExcluded -> R.string.per_app_forced_rule
        mode == PerAppVpnMode.OFF -> R.string.per_app_rule_unavailable
        (mode == PerAppVpnMode.ONLY_ALLOWED && checked) ||
            (mode == PerAppVpnMode.EXCEPT_DISALLOWED && !checked) -> R.string.per_app_via_vpn
        else -> R.string.per_app_without_vpn
    })
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = remember(app.packageName, app.icon) { app.icon?.toBitmapCompat() }
        if (icon != null) {
            Image(icon.asImageBitmap(), null, Modifier.size(32.dp))
        } else {
            Spacer(Modifier.size(32.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(app.label, color = White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (forcedExcluded) {
                    Icon(painterResource(R.drawable.ic_per_app_rule_lock_16), null, Modifier.size(13.dp), tint = Hint)
                }
                Text(subtitle, color = Hint, fontSize = 12.sp)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            enabled = editingEnabled && !forcedExcluded && mode != PerAppVpnMode.OFF,
            colors = FoxNetSwitchColors(),
            modifier = Modifier.semantics { contentDescription = app.label + ", " + subtitle },
        )
    }
}

private fun Drawable.toBitmapCompat(): Bitmap {
    if (this is BitmapDrawable && bitmap != null) return bitmap
    val width = intrinsicWidth.coerceAtLeast(1)
    val height = intrinsicHeight.coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bitmap
}

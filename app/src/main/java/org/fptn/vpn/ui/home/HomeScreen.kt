package com.foxnet.app.ui.home

import com.foxnet.app.ui.theme.connectionButtonResource
import com.foxnet.app.ui.theme.connectionBackdrop
import com.foxnet.app.ui.theme.LocalPalette
import androidx.compose.ui.text.font.FontWeight
import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.widget.Toast
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.foxnet.app.R
import com.foxnet.app.update.HomeUpdateBanner
import com.foxnet.app.database.entity.ServerEntity
import com.foxnet.app.enums.ConnectionState
import com.foxnet.app.services.snichecker.SniCheckerService
import com.foxnet.app.services.snichecker.SniCheckerServiceState
import com.foxnet.app.services.tile.FptnTileService
import com.foxnet.app.services.vpn.FptnService
import com.foxnet.app.services.vpn.FptnServiceState
import com.foxnet.app.ui.common.BottomNavBar
import com.foxnet.app.ui.common.HomeServerDropdown
import com.foxnet.app.ui.common.ServerNameLabel
import com.foxnet.app.ui.common.ShareDialog
import com.foxnet.app.ui.common.findActivity
import com.foxnet.app.ui.common.legacyDrawableBackground
import com.foxnet.app.ui.theme.Secondary
import com.foxnet.app.ui.theme.White
import com.foxnet.app.utils.FavoriteServer
import com.foxnet.app.utils.PermissionsUtils
import com.foxnet.app.utils.SharedPrefUtils
import com.foxnet.app.exception.ErrorCode
import androidx.core.net.toUri

private const val TOKEN_MAX_AGE_MS = 14L * 24 * 60 * 60 * 1000
private const val CONNECT_FAILURES_BEFORE_HELP = 2
private const val FOXNET_DIAG_TAG = "FoxNetDiag"

// The original FPTN `adjustButtonVerticalBias()` adapts the button's vertical bias to the SCREEN
// height in dp (not the available height): <600dp -> 0.10, 600-699dp -> 0.15, >=700dp -> 0.25.
// The thresholds are reproduced below from the legacy HomeActivity source.
private const val CONNECT_BUTTON_VERTICAL_BIAS_SHORT = 0.10f
private const val CONNECT_BUTTON_VERTICAL_BIAS_MEDIUM = 0.15f
private const val CONNECT_BUTTON_VERTICAL_BIAS_TALL = 0.25f

// In landscape the available height is much smaller, so the same bias would leave no room for
// the status text / server dropdown / traffic card below the button — pin the button near the
// top instead.
private const val CONNECT_BUTTON_VERTICAL_BIAS_LANDSCAPE = 0f

/**
 * Compose port of the legacy `HomeActivity` / `home_layout.xml`. Reuses [HomeActivityViewModel]
 * unchanged. The connect button's vertical position (originally a ConstraintLayout bias against
 * the parent, independent of its siblings) is reproduced with a top spacer sized via
 * [CONNECT_BUTTON_VERTICAL_BIAS_SHORT]/[CONNECT_BUTTON_VERTICAL_BIAS_MEDIUM]/
 * [CONNECT_BUTTON_VERTICAL_BIAS_TALL] against the actually measured available height, rather than
 * pulled in via `constraintlayout-compose`, matching how every other ported screen in this app
 * favors plain Compose layout primitives over new layout dependencies. Because the timer block
 * above the button is always composed (see below), its measured height is subtracted from the
 * spacer so the button itself still lands at the same bias-determined position regardless of
 * connection state, matching the original where the timer's GONE/visible height never affected
 * the button (its constraints ran straight to the parent, not through the timer). Similarly the
 * traffic card no longer stretches to fill the remaining space down to the bottom nav — it just
 * wraps its content, which reads the same in practice since the card was always top-aligned
 * within that space unless the (rarely toggled) speed chart was showing.
 */
@Composable
fun HomeScreen(
    onNavigateSettings: () -> Unit,
    onNavigateUpdateToken: () -> Unit,
    onNavigateBypassMethods: () -> Unit,
    viewModel: HomeActivityViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val serviceState by viewModel.serviceStateMutableLiveData.observeAsState(FptnServiceState.INITIAL)
    val connectionState = serviceState.connectionState
    val tokenError = serviceState.exception?.errorCode?.takeIf { ErrorCode.isNeedToOfferRefreshToken(it) }
    // A disconnect may publish the same error twice (for example after resetting server selection).
    // Remember dismissal across recompositions, configuration changes and navigation.
    var dismissedTokenError by rememberSaveable { mutableStateOf<String?>(null) }
    val serverEntities by viewModel.serverDtoListLiveData.observeAsState(emptyList())
    val timerText by viewModel.timerTextLiveData.observeAsState(stringResource(R.string.zero_time))
    val downloadSpeed by viewModel.downloadSpeedAsStringLiveData.observeAsState(stringResource(R.string.zero_speed))
    val uploadSpeed by viewModel.uploadSpeedAsStringLiveData.observeAsState(stringResource(R.string.zero_speed))
    val statusText by viewModel.statusTextLiveData.observeAsState(stringResource(R.string.disconnected))
    val connectedServerInfo by viewModel.connectedServerInfoLiveData.observeAsState(null)
    val downloadTraffic by viewModel.downloadTrafficLiveData.observeAsState("0 B")
    val uploadTraffic by viewModel.uploadTrafficLiveData.observeAsState("0 B")
    val speedSample by viewModel.speedSampleLiveData.observeAsState(null)

    var selectedServer by remember { mutableStateOf(ServerEntity.AUTO) }
    var explicitAuto by remember { mutableStateOf(false) }
    var favoriteKey by remember { mutableStateOf<String?>(FavoriteServer.read(context)) }
    val directory = remember(serverEntities) { FavoriteServer(serverEntities) }
    val favoriteServer = directory.resolve(favoriteKey)
    var serverSelectionInitialized by remember { mutableStateOf(false) }
    // Sticky "are we showing the connected layout" flag: flips on CONNECTED/DISCONNECTED/BLOCKED,
    // left untouched on transitional states (CONNECTING, RECONNECTING, ...) — mirrors the legacy
    // observer's `switch` with a no-op `default`, so e.g. a silent RECONNECTING episode keeps
    // showing the connected UI instead of flashing back to the server dropdown.
    var showConnectedUi by remember { mutableStateOf(false) }
    var previousConnectionState by remember { mutableStateOf<ConnectionState?>(null) }
    var isResumed by remember { mutableStateOf(false) }

    var notificationsGranted by remember { mutableStateOf(PermissionsUtils.checkNotificationEnabled(context)) }
    var batteryGranted by remember { mutableStateOf(PermissionsUtils.checkBatteryOptimizations(context)) }
    var showTrafficChart by remember { mutableStateOf(SharedPrefUtils.getShowTrafficChart(context)) }
    val isXiaomi = remember { PermissionsUtils.isXiaomi() }
    var visitedPin by remember { mutableStateOf(false) }
    val pinDone = !isXiaomi || visitedPin || SharedPrefUtils.isXiaomiPinDone(context)

    var showBackgroundSetupDialog by rememberSaveable { mutableStateOf(false) }
    // Restore the warning, but never outlive the in-memory selection that authorised a connect.
    var pendingSetupServer by remember { mutableStateOf<ServerEntity?>(null) }
    var pendingPermissionServer by remember { mutableStateOf<ServerEntity?>(null) }
    var batteryReminderHidden by remember { mutableStateOf(SharedPrefUtils.isBatteryReminderHidden(context)) }
    var notificationPermanentlyDenied by remember { mutableStateOf(false) }

    var showTokenReminderDialog by remember { mutableStateOf(false) }
    var showVpnSwitchDialog by remember { mutableStateOf(false) }
    val killSwitchFailure = connectionState == ConnectionState.DISCONNECTED &&
        viewModel.isKillSwitchActivationFailure(serviceState.exception)
    var vpnSetupMessage by remember(killSwitchFailure) {
        mutableStateOf<Int?>(if (killSwitchFailure) R.string.kill_switch_activation_failed else null)
    }
    val showVpnSetupErrorDialog = vpnSetupMessage != null
    var showConnectFailedHelpDialog by remember { mutableStateOf(false) }
    var openServers by remember { mutableStateOf(0) }
    var showShareDialog by remember { mutableStateOf(false) }
    var privacyPrompt by remember { mutableStateOf<AppPrivacyChecker.Prompt?>(null) }

    val needsBackgroundSetup = !notificationsGranted || (!batteryGranted && !batteryReminderHidden)
    val showPermissionWarning = connectionState == ConnectionState.CONNECTED && needsBackgroundSetup
    val activeState = connectionState.isActiveState

    fun vpnIdleForConnect(): Boolean =
        connectionState == ConnectionState.DISCONNECTED &&
            viewModel.serviceStateMutableLiveData.value?.connectionState == ConnectionState.DISCONNECTED &&
            FptnTileService.getServiceStateMutableLiveData().value?.isActiveState != true

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        Log.i(FOXNET_DIAG_TAG, "VPN_PERMISSION_RESULT resultCode=${result.resultCode}")
        val requested = pendingPermissionServer
        pendingPermissionServer = null
        if (result.resultCode == Activity.RESULT_OK) {
            if (requested != null && requested === selectedServer && vpnIdleForConnect()) {
                viewModel.stopCheckingPing()
                FptnService.startToConnect(context, requested)
            }
        } else {
            vpnSetupMessage = R.string.vpn_setup_error_message
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            val activity = context.findActivity()
            if (activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                notificationPermanentlyDenied = true
            }
        }
        notificationsGranted = PermissionsUtils.checkNotificationEnabled(context)
    }

    fun connectVpn() {
        if (!vpnIdleForConnect()) return
        val intent = VpnService.prepare(context)
        Log.i(FOXNET_DIAG_TAG, "VPN_PREPARE returnedIntent=${intent != null} package=${context.packageName}")
        if (intent != null) {
            pendingPermissionServer = selectedServer
            vpnPermissionLauncher.launch(intent)
        } else {
            viewModel.stopCheckingPing()
            viewModel.serviceStateMutableLiveData.postValue(FptnServiceState.FAKE_CONNECTING)
            FptnService.startToConnect(context, selectedServer)
        }
    }

    fun proceedToVpnConnect() {
        if (PermissionsUtils.isAlwaysOnVpnEnabledByAnotherApp(context)) {
            showVpnSwitchDialog = true
            return
        }
        val tokenAge = System.currentTimeMillis() - SharedPrefUtils.getTokenUpdatedDate(context)
        if (SharedPrefUtils.getTokenReminderEnabled(context) && tokenAge >= TOKEN_MAX_AGE_MS) {
            showTokenReminderDialog = true
            return
        }
        connectVpn()
    }

    fun continueManualConnect(afterSetup: Boolean = false) {
        // The quick-settings tile may have started the VPN while a dialog was open.
        if (!vpnIdleForConnect()) return
        if (SniCheckerService.getStaticState() == SniCheckerServiceState.ACTIVE) {
            Toast.makeText(context, R.string.cannot_connect_sni_check_active, Toast.LENGTH_SHORT).show()
            onNavigateBypassMethods()
            return
        }
        if (needsBackgroundSetup && !afterSetup) {
            pendingSetupServer = selectedServer
            visitedPin = false
            showBackgroundSetupDialog = true
            return
        }
        proceedToVpnConnect()
    }

    fun onToggleConnectClick() {
        Log.i(FOXNET_DIAG_TAG, "CONNECT_BUTTON_TAP state=$connectionState")
        if (connectionState == ConnectionState.DISCONNECTED) {
            dismissedTokenError = null
            if (privacyPrompt != null) return
            if (SniCheckerService.getStaticState() == SniCheckerServiceState.ACTIVE) {
                continueManualConnect()
                return
            }
            val prompt = AppPrivacyChecker.check(context)
            if (prompt != null) {
                privacyPrompt = prompt
                return
            }
            continueManualConnect()
        } else if (connectionState.isActiveState) {
            FptnService.startToDisconnect(context, FptnService.StopSource.HOME)
        }
    }

    fun requestNotifications() {
        if (PermissionsUtils.checkNotificationEnabled(context)) {
            notificationsGranted = true
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationPermanentlyDenied) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings(context)
        }
    }

    // Service binding (mirrors onStart/onStop) and ping-check gating (mirrors onResume/onPause;
    // ping checking is only ever active while DISCONNECTED and the screen is in the foreground).
    DisposableEffect(lifecycleOwner) {
        var connection: ServiceConnection? = null
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    connection = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName, service: IBinder) {
                            val localBinder = service as FptnService.LocalBinder
                            viewModel.subscribeService(localBinder.service)
                        }

                        override fun onServiceDisconnected(name: ComponentName?) {
                            viewModel.unsubscribe()
                        }
                    }.also { FptnService.bindService(context, it) }
                }

                Lifecycle.Event.ON_STOP -> {
                    connection?.let {
                        try {
                            context.unbindService(it)
                        } catch (e: Exception) {
                            // Already unbound (e.g. service process gone) — nothing to clean up.
                        }
                    }
                    connection = null
                }

                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    notificationsGranted = PermissionsUtils.checkNotificationEnabled(context)
                    batteryGranted = PermissionsUtils.checkBatteryOptimizations(context)
                    showTrafficChart = SharedPrefUtils.getShowTrafficChart(context)
                }

                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                }

                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            connection?.let {
                try {
                    context.unbindService(it)
                } catch (e: Exception) {
                    // Already unbound — nothing to clean up.
                }
            }
        }
    }

    LaunchedEffect(connectionState, isResumed) {
        // Do not continue a stale manual request after leaving the foreground or starting
        // VPN from Android's tile. A timer can only enable a button; it cannot start VPN.
        if (connectionState != ConnectionState.DISCONNECTED || !isResumed) {
            privacyPrompt = null
        }
        if (connectionState == ConnectionState.DISCONNECTED && isResumed) {
            viewModel.startCheckingPing()
        } else {
            viewModel.stopCheckingPing()
        }
    }

    LaunchedEffect(connectionState) {
        if (connectionState != ConnectionState.DISCONNECTED) {
            pendingSetupServer = null
            pendingPermissionServer = null
        }
        when (connectionState) {
            ConnectionState.CONNECTED -> showConnectedUi = true
            ConnectionState.DISCONNECTED, ConnectionState.BLOCKED -> showConnectedUi = false
            else -> {}
        }
    }

    // Re-pick the default server only on the edge into DISCONNECTED, not on every ping
    // refresh while already disconnected — otherwise a user's manual dropdown pick would
    // keep getting reset every 5 minutes as ping results stream in. Also keyed on
    // serverEntities so the very first load (which lands after INITIAL's DISCONNECTED
    // state is already composed) still applies the saved/AUTO selection once it arrives.
    LaunchedEffect(connectionState, serverEntities) {
        val enteringDisconnected = connectionState == ConnectionState.DISCONNECTED &&
            previousConnectionState != ConnectionState.DISCONNECTED
        val removed = favoriteKey != null && connectionState == ConnectionState.DISCONNECTED &&
            !selectedServer.IsAuto() && serverEntities.none { it.id == selectedServer.id }
        // A returning favorite may replace an automatic placeholder, never a user's Auto pick.
        val restoreFavorite = connectionState == ConnectionState.DISCONNECTED &&
            favoriteServer != null && selectedServer.IsAuto() && !explicitAuto
        // Retry should target the failed manual choice (including explicit Auto), even with a favorite.
        val failedChoice = enteringDisconnected && serverSelectionInitialized &&
            serviceState.exception?.let { ErrorCode.isServerUnreachable(it.errorCode) } == true &&
            serverEntities.any { it.id == selectedServer.id }
        if (!failedChoice && serverEntities.isNotEmpty() && (enteringDisconnected || !serverSelectionInitialized || removed || restoreFavorite)) {
            explicitAuto = false
            selectedServer = favoriteServer ?: if (SharedPrefUtils.getResetSelectedServerEnabled(context)) {
                serverEntities[0]
            } else {
                serverEntities.firstOrNull { it.isSelected } ?: serverEntities[0]
            }
            serverSelectionInitialized = true
        }
        previousConnectionState = connectionState
    }

    LaunchedEffect(serviceState) {
        if (connectionState == ConnectionState.CONNECTING ||
            connectionState == ConnectionState.CONNECTED ||
            connectionState == ConnectionState.RECONNECTING ||
            connectionState == ConnectionState.WAITING_FOR_NETWORK
        ) {
            dismissedTokenError = null
            showConnectFailedHelpDialog = false
        }
        val exception = serviceState.exception ?: return@LaunchedEffect
        when {
            killSwitchFailure -> Unit // Already selected above, including on return from the background.
            exception.errorCode == ErrorCode.VPN_INTERFACE_ERROR -> vpnSetupMessage = R.string.vpn_setup_error_message
            // Token errors are rendered by the independent modal sheet below, not a Snackbar.
            ErrorCode.isNeedToOfferRefreshToken(exception.errorCode) -> Unit

            connectionState == ConnectionState.DISCONNECTED && ErrorCode.isServerUnreachable(exception.errorCode) -> {
                if (SharedPrefUtils.getConnectFailedHelpEnabled(context) &&
                    SharedPrefUtils.getConnectFailuresInRow(context) >= CONNECT_FAILURES_BEFORE_HELP
                ) {
                    SharedPrefUtils.saveConnectFailuresInRow(context, 0)
                    if (!showConnectFailedHelpDialog) {
                        showConnectFailedHelpDialog = true
                    }
                }
            }
        }
    }

    // Request the quick-settings tile once, same as the legacy Activity's onCreate.
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !SharedPrefUtils.isQuickSettingsTileRequested(context)
        ) {
            try {
                val statusBarManager = context.getSystemService(StatusBarManager::class.java)
                statusBarManager?.requestAddTileService(
                    ComponentName(context, FptnTileService::class.java),
                    "FoxNet",
                    Icon.createWithResource(context, R.drawable.foxnet_icon_mono),
                    context.mainExecutor,
                ) { resultCode ->
                    when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            Toast.makeText(context, R.string.tile_already_added, Toast.LENGTH_SHORT).show()

                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            Toast.makeText(context, R.string.tile_added_successfully, Toast.LENGTH_SHORT).show()

                        else -> {}
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(context, R.string.tile_addition_failed, Toast.LENGTH_SHORT).show()
            }
            SharedPrefUtils.saveQuickSettingsTileRequested(context, true)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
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
            if (showPermissionWarning) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            pendingSetupServer = null
                            visitedPin = false
                            showBackgroundSetupDialog = true
                        }
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(R.drawable.warning),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.permission_warning_text),
                        color = White,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(10.dp),
            ) {
                val availableHeight = maxHeight
                val buttonSize = dimensionResource(R.dimen.toggle_button_size)
                val density = LocalDensity.current
                val configuration = LocalConfiguration.current
                val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                // Original FPTN adjustButtonVerticalBias(): based on the screen height in dp.
                val verticalBias = if (isLandscape) {
                    CONNECT_BUTTON_VERTICAL_BIAS_LANDSCAPE
                } else when {
                    configuration.screenHeightDp < 600 -> CONNECT_BUTTON_VERTICAL_BIAS_SHORT
                    configuration.screenHeightDp < 700 -> CONNECT_BUTTON_VERTICAL_BIAS_MEDIUM
                    else -> CONNECT_BUTTON_VERTICAL_BIAS_TALL
                }
                // Always composed (never conditionally removed) so it reserves the same layout
                // space whether shown or not — otherwise the button below would jump down by the
                // timer's height the moment it appears on connect. The legacy ConstraintLayout
                // avoided this because the button's position came from its own bias against the
                // parent, independent of the timer view above it; here the timer's measured
                // height is subtracted from the spacer below instead, so the button still lands
                // at the same bias-determined position either way.
                var timerHeight by remember { mutableStateOf(0.dp) }
                var updateBannerHeight by remember { mutableStateOf(0.dp) }
                // Reserve the same space with the menu open and closed. Only its rows
                // can scroll. Keep the existing separate scroll for connected statistics.
                val viewport = (availableHeight - updateBannerHeight).coerceAtLeast(0.dp)
                val compact = !showConnectedUi && viewport < 320.dp
                val timerSpace = if (compact) 0.dp else timerHeight
                val reserve = (if (compact) 112.dp else 164.dp) + 32.dp * density.fontScale
                val actualButton = if (showConnectedUi) buttonSize else
                    minOf(buttonSize, (viewport - timerSpace - reserve).coerceAtLeast(48.dp))
                val preferred = ((availableHeight - buttonSize) * verticalBias - timerSpace).coerceAtLeast(0.dp)
                val spacerHeight = if (showConnectedUi) preferred else
                    minOf(preferred, (viewport - timerSpace - actualButton - reserve).coerceAtLeast(0.dp))
                val statsScroll = rememberScrollState()
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = updateBannerHeight)
                        .then(if (showConnectedUi) Modifier.verticalScroll(statsScroll) else Modifier),
                ) {
                    Spacer(modifier = Modifier.height(spacerHeight))

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .then(if (compact) Modifier.height(0.dp) else Modifier)
                            .alpha(if (showConnectedUi) 1f else 0f)
                            .then(if (showConnectedUi) Modifier else Modifier.semantics { hideFromAccessibility() })
                            .onSizeChanged { size -> timerHeight = with(density) { size.height.toDp() } },
                    ) {
                        Text(text = stringResource(R.string.connection_time), color = White, fontWeight = FontWeight.Bold)
                        Text(
                            text = timerText,
                            color = LocalPalette.current.timer,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }

                    Image(
                        painter = painterResource(
                            connectionButtonResource(connectionState == ConnectionState.CONNECTED),
                        ),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(actualButton)
                            .connectionBackdrop()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onToggleConnectClick() },
                    )

                    AnimatedConnectionStatus(
                        text = if (tokenError != null && connectionState == ConnectionState.DISCONNECTED) {
                            stringResource(R.string.disconnected)
                        } else statusText,
                        color = if (connectionState == ConnectionState.CONNECTED) Secondary else White,
                        animate = isResumed && connectionState == ConnectionState.CONNECTING &&
                            statusText == stringResource(R.string.connecting),
                        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                    )

                    if (showConnectedUi) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(bottom = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.server_label),
                                color = White,
                                modifier = Modifier.padding(end = 5.dp)
                            )
                            val info = connectedServerInfo.orEmpty()
                            // Use the actually connected node (Auto can choose a different server).
                            // Match the exact existing service display string, including its flag.
                            val actualServer = serverEntities.firstOrNull { !it.IsAuto() && it.getServerInfo() == info }
                            if (actualServer != null) {
                                val flag = com.foxnet.app.utils.CountryFlags.getCountryFlagByCountryCode(actualServer.countryCode)
                                ServerNameLabel(actualServer.name.orEmpty(),
                                    Modifier.weight(1f, fill = false))
                                if (!flag.isNullOrEmpty()) {
                                    Text(flag, color = White, modifier = Modifier.padding(start = 5.dp))
                                }
                            } else {
                                Text(text = info, color = White, maxLines = 2)
                            }
                        }
                    } else {
                        HomeServerDropdown(
                            openRequest = openServers,
                            servers = serverEntities,
                            selected = selectedServer,
                            onSelect = {
                                selectedServer = it
                                explicitAuto = it.IsAuto()
                            },
                            directory = directory,
                            favorite = favoriteServer,
                            onToggleFavorite = { server, key ->
                                favoriteKey = if (key == favoriteKey) null else key
                                FavoriteServer.save(context, favoriteKey)
                                if (favoriteKey != null) selectedServer = server
                            },
                            enabled = !activeState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(top = if (compact) 4.dp else 16.dp),
                        )
                    }

                    if (showConnectedUi) {
                        TrafficCard(
                            downloadSpeed = downloadSpeed,
                            uploadSpeed = uploadSpeed,
                            downloadTraffic = downloadTraffic,
                            uploadTraffic = uploadTraffic,
                            showChart = showTrafficChart,
                            connected = connectionState == ConnectionState.CONNECTED,
                            speedSample = speedSample,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                        )
                    }
                }
                HomeUpdateBanner(
                    resumed = isResumed,
                    connectionIdle = connectionState == ConnectionState.DISCONNECTED,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .onSizeChanged { size -> updateBannerHeight = with(density) { size.height.toDp() } },
                )
            }

            BottomNavBar(
                isHomeScreen = true,
                isSettingsScreen = false,
                onNavigateHome = {},
                onNavigateSettings = onNavigateSettings,
                onShare = { showShareDialog = true },
                settingsEnabled = !activeState,
            )
        }

    }

    vpnSetupMessage?.let { message ->
        VpnSetupErrorDialog(
            messageRes = message,
            onOk = { vpnSetupMessage = null },
            onOpenVpnSettings = {
                vpnSetupMessage = null
                context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
            },
        )
    }
    if (vpnSetupMessage == R.string.kill_switch_activation_failed) return

    // A separate modal layer keeps the home layout (including Auto) in place.
    // Avoid stacking it with existing permission/setup dialogs.
    if (tokenError != null &&
        (connectionState == ConnectionState.DISCONNECTED || connectionState == ConnectionState.BLOCKED) &&
        dismissedTokenError != tokenError.name &&
        !showShareDialog && !showTokenReminderDialog && !showVpnSwitchDialog &&
        !showVpnSetupErrorDialog && !showBackgroundSetupDialog && !showConnectFailedHelpDialog &&
        privacyPrompt == null
    ) {
        TokenErrorSheet(
            emptyServers = tokenError == ErrorCode.SERVER_LIST_NULL_OR_EMPTY,
            allowUpdate = !activeState,
            onOpenChannel = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, context.getString(R.string.telegram_bot_link).toUri()))
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(context, R.string.token_channel_unavailable, Toast.LENGTH_SHORT).show()
                }
            },
            onUpdate = {
                dismissedTokenError = tokenError.name
                onNavigateUpdateToken()
            },
            onDismiss = { dismissedTokenError = tokenError.name },
        )
    }

    privacyPrompt?.let { prompt ->
        if (connectionState == ConnectionState.DISCONNECTED && isResumed &&
            !showShareDialog && !showTokenReminderDialog && !showVpnSwitchDialog &&
            !showVpnSetupErrorDialog && !showBackgroundSetupDialog && !showConnectFailedHelpDialog
        ) {
            PrivacyWarningDialog(
                prompt = prompt,
                onContinue = {
                    privacyPrompt = null
                    if (connectionState == ConnectionState.DISCONNECTED && isResumed &&
                        FptnTileService.getServiceStateMutableLiveData().value?.isActiveState != true
                    ) {
                        AppPrivacyChecker.accept(context)
                        continueManualConnect()
                    }
                },
                onDismiss = { privacyPrompt = null },
            )
        }
    }

    if (showShareDialog) {
        ShareDialog(onDismiss = { showShareDialog = false })
    }

    if (showTokenReminderDialog) {
        TokenReminderDialog(
            onUpdateToken = {
                showTokenReminderDialog = false
                onNavigateUpdateToken()
            },
            onLater = {
                showTokenReminderDialog = false
                connectVpn()
            },
        )
    }

    if (showVpnSwitchDialog) {
        VpnSwitchDialog(
            onSwitch = {
                showVpnSwitchDialog = false
                connectVpn()
            },
            onCancel = { showVpnSwitchDialog = false },
        )
    }

    if (showBackgroundSetupDialog) {
        // Keep this decision for the lifetime of the displayed dialog, including restoration.
        var offerSuppression by rememberSaveable { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(isResumed) {
            if (isResumed && offerSuppression == null) {
                offerSuppression = pendingSetupServer != null && notificationsGranted &&
                    !batteryGranted && !batteryReminderHidden && SharedPrefUtils.recordBatteryReminderShown(context)
            }
        }
        BackgroundSetupDialog(
            notificationsGranted = notificationsGranted,
            batteryGranted = batteryGranted,
            batteryReminderHidden = batteryReminderHidden,
            offerSuppression = offerSuppression == true,
            pinDone = pinDone,
            isXiaomi = isXiaomi,
            onRequestNotifications = { requestNotifications() },
            onRequestBattery = {
                SharedPrefUtils.saveBatteryOptimizationRequested(context, true)
                openBatteryOptimizationSettings(context)
            },
            onOpenPin = {
                visitedPin = true
                SharedPrefUtils.saveXiaomiPinDone(context, true)
                PermissionsUtils.openMiuiSecurityApp(context)
            },
            onDismiss = {
                pendingSetupServer = null
                showBackgroundSetupDialog = false
            },
            onDone = done@{ hide ->
                if (!showBackgroundSetupDialog) return@done
                val requested = pendingSetupServer
                pendingSetupServer = null
                showBackgroundSetupDialog = false
                if (hide && offerSuppression == true && PermissionsUtils.checkNotificationEnabled(context) &&
                    !PermissionsUtils.checkBatteryOptimizations(context)
                ) {
                    SharedPrefUtils.hideBatteryReminder(context)
                    batteryReminderHidden = true
                }
                if (requested != null && requested === selectedServer) continueManualConnect(afterSetup = true)
            },
        )
    }

    if (showConnectFailedHelpDialog && connectionState == ConnectionState.DISCONNECTED) {
        ConnectFailedHelpDialog(
            onRetry = {
                showConnectFailedHelpDialog = false
                if (vpnIdleForConnect()) onToggleConnectClick()
            },
            onChoose = {
                showConnectFailedHelpDialog = false
                if (vpnIdleForConnect()) openServers++
            },
            onDismiss = { showConnectFailedHelpDialog = false },
        )
    }
}

private fun openNotificationSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        context.startActivity(intent)
    } catch (e: Exception) {
        PermissionsUtils.openMiuiBackgroundSettings(context)
    }
}

private fun openBatteryOptimizationSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
        intent.data = Uri.parse("package:" + context.packageName)
        context.startActivity(intent)
    } catch (e: Exception) {
        PermissionsUtils.openMiuiBackgroundSettings(context)
    }
}


package com.foxnet.app.ui.common

import com.foxnet.app.ui.theme.Panel
import com.foxnet.app.ui.theme.PanelDivider
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.foxnet.app.R
import com.foxnet.app.database.entity.ServerEntity
import com.foxnet.app.utils.FavoriteServer

/** Keep the selector anchored below the button and scroll only the bounded rows. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun HomeServerDropdown(
    servers: List<ServerEntity>,
    selected: ServerEntity,
    onSelect: (ServerEntity) -> Unit,
    directory: FavoriteServer,
    favorite: ServerEntity?,
    onToggleFavorite: (ServerEntity, String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    openRequest: Int = 0,
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    var consumedRequest by remember { mutableIntStateOf(openRequest) }
    LaunchedEffect(openRequest) {
        if (enabled && openRequest != consumedRequest) expanded = true
        consumedRequest = openRequest
    }
    BackHandler(enabled = enabled && expanded) { expanded = false }
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth()
                .legacyDrawableBackground(
                    if (expanded) R.drawable.spinner_background_up else R.drawable.spinner_background_down,
                )
                .clickable(enabled = enabled) { expanded = !expanded },
        ) {
            ServerRow(server = servers.firstOrNull { it.id == selected.id } ?: selected)
        }
        if (enabled && expanded) {
            Column(
                // Home reserves the same slot in both states. The header is
                // measured first, only the rows occupy the remaining height.
                Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp)
                    .clip(RoundedCornerShape(20.dp)).background(Panel)
                    .verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
            ) {
                servers.forEachIndexed { index, server ->
                    if (index > 0) {
                        HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = PanelDivider)
                    }
                    val key = if (server.IsAuto()) null else directory.keyFor(server)
                    val isFavorite = key != null && favorite?.id == server.id
                    val label = stringResource(
                        if (isFavorite) R.string.server_unset_favorite else R.string.server_set_favorite,
                    )
                    ServerRow(
                        server = server,
                        inMenu = true,
                        selected = server.id == selected.id,
                        favorite = isFavorite,
                        modifier = Modifier.fillMaxWidth().combinedClickable(
                            onClick = {
                                expanded = false
                                onSelect(server)
                            },
                            onLongClickLabel = if (key == null) null else label,
                            onLongClick = if (key == null) null else { { onToggleFavorite(server, key) } },
                        ).padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}

/**
 * A dropdown of servers rendered with [ServerRow], styled like the legacy `CustomSpinner`.
 * The closed state swaps between `spinner_background_down`/`spinner_background_up` exactly like
 * `CustomSpinner.performClick()`/`performClosedEvent()` did — arrow down at rest, arrow up while
 * the list is showing.
 *
 * The app's [FptnTheme][com.foxnet.app.ui.theme.FptnTheme] forces a dark Material3 color scheme
 * everywhere, so the popup gets an explicit dark [containerColor] matching the FoxNet dark
 * panels — the legacy Spinner's native popup window used the OS's default (light) popup
 * background, never this app's theme.
 * The menu is also explicitly widened to the anchor's own measured width (Material3's default is
 * only as wide as its widest row) and height-capped so a long server list scrolls within the menu
 * — both because a native `Spinner`'s popup always matched the spinner's width, and because an
 * unbounded menu that can't fit below the anchor gets flipped above it by Compose instead.
 */
@Composable
fun ServerDropdown(
    servers: List<ServerEntity>,
    selected: ServerEntity,
    onSelect: (ServerEntity) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { anchorWidthPx = it.size.width }
                .legacyDrawableBackground(
                    if (expanded) R.drawable.spinner_background_up else R.drawable.spinner_background_down,
                )
                .clickable(enabled = enabled) { expanded = true },
        ) {
            ServerRow(server = servers.firstOrNull { it.id == selected.id } ?: selected)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .width(with(density) { anchorWidthPx.toDp() })
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.65f).dp),
            shape = RoundedCornerShape(20.dp),
            containerColor = Panel,
        ) {
            servers.forEachIndexed { index, server ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        color = PanelDivider,
                    )
                }
                DropdownMenuItem(
                    text = { ServerRow(server = server, inMenu = true, selected = server.id == selected.id) },
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    onClick = {
                        onSelect(server)
                        expanded = false
                    },
                )
            }
        }
    }
}

package com.foxnet.app.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foxnet.app.R
import com.foxnet.app.database.entity.ServerEntity
import com.foxnet.app.ui.theme.Hint
import com.foxnet.app.ui.theme.Secondary
import com.foxnet.app.ui.theme.White
import com.foxnet.app.utils.CountryFlags

/** Single-line name and premium badge. Only the name may be ellipsized. */
@Composable
internal fun ServerNameLabel(name: String, modifier: Modifier = Modifier) {
    val display = ServerDisplayName.from(name)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = display.text, color = White, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (display.premium) {
            Text(
                text = stringResource(R.string.server_premium_badge),
                color = Color(0xFFB9C9D8), fontSize = 10.sp, lineHeight = 13.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1, softWrap = false,
                modifier = Modifier
                    .background(Color(0xFF2B3541), RoundedCornerShape(50))
                    .border(0.5.dp, Color(0xFF566473), RoundedCornerShape(50))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
fun ServerRow(
    server: ServerEntity,
    modifier: Modifier = Modifier,
    inMenu: Boolean = false,
    selected: Boolean = false,
    favorite: Boolean? = null,
    onToggleFavorite: (() -> Unit)? = null,
) {
    val auto = server.IsAuto()
    val title: @Composable RowScope.() -> Unit = {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (auto) {
                Image(painterResource(R.drawable.ic_server_language_24), null,
                    colorFilter = ColorFilter.tint(White), modifier = Modifier.size(24.dp))
            } else {
                val flag = CountryFlags.getCountryFlagByCountryCode(server.countryCode)
                if (!flag.isNullOrEmpty()) Text(flag, fontSize = 20.sp, maxLines = 1, softWrap = false)
            }
        }
        ServerNameLabel(server.name.orEmpty(), Modifier.weight(1f))
    }
    val details: @Composable RowScope.() -> Unit = {
        if (server.isCensured) {
            Image(painterResource(R.drawable.ic_logo), null,
                colorFilter = ColorFilter.tint(White), modifier = Modifier.size(20.dp))
        }
        if (inMenu && selected) {
            val description = stringResource(R.string.server_selected)
            Text("✓", color = Secondary, fontSize = 15.sp,
                modifier = Modifier.semantics { contentDescription = description })
        }
        if (!auto && favorite != null) {
            val label = stringResource(R.string.server_favorite, server.name.orEmpty())
            Box(
                Modifier.size(48.dp)
                    .toggleable(value = favorite, enabled = onToggleFavorite != null, role = Role.Checkbox,
                        onValueChange = { onToggleFavorite?.invoke() })
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Image(painterResource(R.drawable.ic_server_crown_20), null,
                    colorFilter = ColorFilter.tint(if (favorite) Secondary else Hint),
                    modifier = Modifier.size(20.dp))
            }
        }
        if (!auto) PingLabel(server.pingMs)
    }
    val row = modifier.fillMaxWidth()
        .heightIn(min = if (inMenu) 48.dp else 44.dp)
        .padding(start = if (inMenu) 0.dp else 16.dp, end = if (inMenu) 0.dp else 34.dp, top = 3.dp, bottom = 3.dp)
    val spacing = Arrangement.spacedBy(8.dp)
    if (favorite == null || auto) {
        Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = spacing) {
            title()
            details()
        }
    } else {
        BoxWithConstraints(row) {
            if (maxWidth < (160 + 180 * LocalDensity.current.fontScale).dp) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = spacing, content = title)
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = spacing, content = details)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = spacing) {
                    title()
                    details()
                }
            }
        }
    }
}

@Composable
private fun PingLabel(ping: Long) {
    val text = if (ping > 0) stringResource(R.string.server_latency_ms, ping) else "—"
    val description = if (ping > 0) text else stringResource(R.string.server_latency_unknown)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        Box(Modifier.size(6.dp).background(pingColor(ping), CircleShape))
        Text(text, color = Hint, fontSize = 12.sp, maxLines = 1, softWrap = false)
    }
}

private fun pingColor(ping: Long): Color = when {
    ping <= 0 -> Color(0xFF64748B)
    ping < 150 -> Color(0xFF84B96B)
    ping < 200 -> Color(0xFFD5C267)
    ping < 300 -> Color(0xFFE4A657)
    else -> Color(0xFFD87575)
}

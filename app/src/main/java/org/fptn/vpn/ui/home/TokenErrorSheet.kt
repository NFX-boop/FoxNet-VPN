package com.foxnet.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.foxnet.app.R
import com.foxnet.app.ui.theme.Hint
import com.foxnet.app.ui.theme.Primary
import com.foxnet.app.ui.theme.Secondary
import com.foxnet.app.ui.theme.White

/** Modal presentation only: never changes the connection, selection or stored token. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TokenErrorSheet(
    emptyServers: Boolean,
    allowUpdate: Boolean,
    onOpenChannel: () -> Unit,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val contentHeight = (LocalConfiguration.current.screenHeightDp * 0.72f).dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colorResource(R.color.better_background),
        contentColor = White,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.28f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = contentHeight)
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(if (emptyServers) R.string.token_error_sheet_empty_title else R.string.token_error_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = White,
            )
            Text(
                text = stringResource(if (emptyServers) R.string.token_error_sheet_empty else R.string.token_error_sheet_auth),
                style = MaterialTheme.typography.bodyMedium,
                color = White,
            )
            Text(
                text = stringResource(R.string.token_error_sheet_help),
                style = MaterialTheme.typography.bodyMedium,
                color = Hint,
            )
            if (!allowUpdate) {
                Text(
                    text = stringResource(R.string.token_error_blocked),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Hint,
                )
            }
            Button(
                onClick = onOpenChannel,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(100),
                colors = ButtonDefaults.buttonColors(containerColor = Secondary, contentColor = Primary),
            ) {
                Text(stringResource(R.string.token_error_open_channel), textAlign = TextAlign.Center)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (allowUpdate) {
                    TextButton(onClick = onUpdate, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.token_error_have_token), color = Secondary, textAlign = TextAlign.Center)
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.token_error_close), color = White, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

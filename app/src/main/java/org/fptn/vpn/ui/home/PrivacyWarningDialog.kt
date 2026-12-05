package com.foxnet.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foxnet.app.R
import com.foxnet.app.ui.theme.Hint
import com.foxnet.app.ui.theme.Primary
import com.foxnet.app.ui.theme.Secondary
import com.foxnet.app.ui.theme.White
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PrivacyWarningDialog(
    prompt: AppPrivacyChecker.Prompt,
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (prompt.mode == PrivacyWarningPolicy.Mode.COMPACT) {
        var ready by remember(prompt) { mutableStateOf(false) }
        LaunchedEffect(prompt) {
            delay(PrivacyWarningPolicy.COMPACT_DELAY_MS)
            ready = true
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(24.dp),
            containerColor = colorResource(R.color.better_background),
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.privacy_title), color = White) },
            text = { Text(stringResource(R.string.privacy_short_body), color = White) },
            confirmButton = {
                Button(
                    onClick = onContinue, enabled = ready,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Secondary, contentColor = Primary,
                        disabledContainerColor = Color(0xFF39424E), disabledContentColor = Hint,
                    ),
                ) { Text(stringResource(R.string.privacy_continue_short)) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.privacy_cancel), color = Hint) }
            },
        )
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = colorResource(R.color.better_background),
            contentColor = White,
            tonalElevation = 0.dp,
            scrimColor = Color.Black.copy(alpha = 0.28f),
        ) {
            // Bound and scroll the complete content, including actions, for landscape,
            // large accessibility fonts or all eight matches.
            Column(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.72f).dp)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.privacy_title), style = MaterialTheme.typography.titleLarge, color = White)
                Text(stringResource(R.string.privacy_detail_body), color = White, style = MaterialTheme.typography.bodyMedium)
                Column(
                    Modifier.fillMaxWidth().background(Primary, RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    prompt.labels.forEach { label ->
                        Text(stringResource(label), color = White, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(stringResource(R.string.privacy_recommendation), color = Hint, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.privacy_local_only), color = Hint, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = onContinue,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(100),
                    colors = ButtonDefaults.buttonColors(containerColor = Secondary, contentColor = Primary),
                ) { Text(stringResource(R.string.privacy_continue)) }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.privacy_cancel), color = Hint)
                }
            }
        }
    }
}

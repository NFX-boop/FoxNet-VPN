package com.foxnet.app.update

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Google Play distribution must not include the sideload updater or its permission.
@Composable
internal fun HomeUpdateBanner(resumed: Boolean, connectionIdle: Boolean, modifier: Modifier = Modifier) {
    Box(modifier)
}

@Composable
internal fun UpdateInfoSection() = Unit

@Composable
internal fun UpdateManagementSection() = Unit

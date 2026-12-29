package com.foxnet.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foxnet.app.R

@Composable
private fun Sample(palette: FoxPalette) {
    Canvas(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))) {
        val w = size.width
        drawRect(palette.background)
        drawLine(palette.panel, Offset(0f, w), Offset(w, w * .3f), w * .9f)
        drawLine(palette.detail, Offset(0f, w * .72f), Offset(w, 0f), w * .13f)
        drawLine(palette.accent, Offset(0f, w * 1.06f), Offset(w, w * .34f), w * .24f)
        drawLine(palette.text, Offset(0f, w * 1.38f), Offset(w, w * .66f), w * .09f)
    }
}

@Composable
internal fun PalettePicker() {
    val active = LocalPalette.current
    val select = LocalSelectPalette.current
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button) { open = true },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sample(active)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.appearance_palette), color = White, fontSize = 14.sp)
            Text(active.code, color = Hint, fontSize = 13.sp)
        }
        Text("›", color = Hint, fontSize = 24.sp)
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        containerColor = active.panel,
        title = { Text(stringResource(R.string.appearance_palette), color = active.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for (palette in FoxPalettes.all) {
                    val checked = active == palette
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
                            .selectable(selected = checked, role = Role.RadioButton) {
                                open = false
                                select(palette)
                            }.padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Sample(palette)
                        Text(palette.code, Modifier.weight(1f), color = active.text,
                            fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium)
                        if (checked) Text("✓", color = active.accent, fontSize = 19.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) {
                Text(stringResource(R.string.close_button_text), color = active.accent)
            }
        },
    )
}

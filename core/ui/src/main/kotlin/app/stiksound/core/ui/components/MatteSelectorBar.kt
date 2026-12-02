package app.stiksound.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.stiksound.core.domain.parseMatteHexRgb
import app.stiksound.core.ui.R
import app.stiksound.core.ui.theme.StikColors

private val PRESET_SWATCHES = listOf(
    "#FFFFFF",
    "#000000",
    "#25D366",
    "#111318",
    "#0EA5E9",
    "#F43F5E",
    "#F59E0B",
    "#8B5CF6",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MatteSelectorBar(
    transparentSelected: Boolean,
    allowTransparent: Boolean,
    matteHex: String,
    hasCutout: Boolean = false,
    hasTransparency: Boolean = true,
    canRemoveBackground: Boolean = false,
    onToggleCutout: () -> Unit = {},
    onSelectTransparent: () -> Unit,
    onSelectMatteHex: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var colorDialogOpen by remember { mutableStateOf(false) }
    val backdropActive = hasTransparency || hasCutout

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = stringResource(R.string.transparency_label),
            color = StikColors.Muted,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterVertically),
        )

        if (canRemoveBackground || hasCutout) {
            MatteChip(
                label = stringResource(if (hasCutout) R.string.restore_bg_btn else R.string.remove_bg_btn),
                selected = hasCutout,
                onClick = onToggleCutout,
            )
        }

        if (allowTransparent) {
            MatteChip(
                label = stringResource(R.string.mode_transparent),
                selected = backdropActive && transparentSelected,
                onClick = onSelectTransparent,
            )
        }

        MatteChip(
            label = stringResource(R.string.mode_white),
            selected = backdropActive && !transparentSelected && matteHex.equals("#FFFFFF", ignoreCase = true),
            onClick = { onSelectMatteHex("#FFFFFF") },
        )

        MatteChip(
            label = stringResource(R.string.mode_black),
            selected = backdropActive && !transparentSelected && matteHex.equals("#000000", ignoreCase = true),
            onClick = { onSelectMatteHex("#000000") },
        )

        val isCustom = backdropActive &&
            !transparentSelected &&
            !matteHex.equals("#FFFFFF", ignoreCase = true) &&
            !matteHex.equals("#000000", ignoreCase = true)

        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(StikColors.Surface)
                .border(
                    width = 1.dp,
                    color = if (isCustom) StikColors.Accent else StikColors.Border,
                    shape = RoundedCornerShape(999.dp),
                )
                .clickable { colorDialogOpen = true }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(Color(parseMatteHexRgb(matteHex)))
                    .border(1.dp, StikColors.Border, CircleShape),
            )
            Text(
                text = stringResource(R.string.mode_custom),
                color = if (isCustom) StikColors.Accent else StikColors.Text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }

    if (colorDialogOpen) {
        MatteColorPickerDialog(
            initialHex = matteHex,
            onDismiss = { colorDialogOpen = false },
            onConfirm = {
                onSelectMatteHex(it)
                colorDialogOpen = false
            },
        )
    }
}

@Composable
private fun MatteChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 36.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(StikColors.Surface)
            .border(
                width = 1.dp,
                color = if (selected) StikColors.Accent else StikColors.Border,
                shape = RoundedCornerShape(999.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) StikColors.Accent else StikColors.Text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun MatteColorPickerDialog(
    initialHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var hexInput by remember { mutableStateOf(initialHex.uppercase()) }
    val validHex = Regex("^#[0-9A-F]{6}$").matches(hexInput.trim())

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StikColors.Surface,
        titleContentColor = StikColors.Text,
        textContentColor = StikColors.Text,
        title = { Text(stringResource(R.string.menu_matte)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    PRESET_SWATCHES.forEach { hex ->
                        val selected = hexInput.equals(hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(parseMatteHexRgb(hex)))
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) StikColors.Accent else StikColors.Border,
                                    shape = CircleShape,
                                )
                                .clickable { hexInput = hex },
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { hexInput = it.uppercase().take(7) },
                    singleLine = true,
                    label = { Text("#RRGGBB") },
                    isError = !validHex,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = validHex,
                onClick = { onConfirm(hexInput.trim()) },
            ) {
                Text(stringResource(R.string.library_save), color = StikColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close), color = StikColors.Muted)
            }
        },
    )
}

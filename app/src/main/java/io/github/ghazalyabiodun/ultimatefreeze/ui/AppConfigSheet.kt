package io.github.ghazalyabiodun.ultimatefreeze.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfigCodec
import io.github.ghazalyabiodun.ultimatefreeze.util.Formats

private const val PREVIEW_COMPONENT_COUNT = 6

/**
 * Per-app configuration sheet. Every change is persisted immediately through the coordinator,
 * except the custom grace dialog which commits on Apply. The sheet is only opened for apps that
 * are currently managed (enabled).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppConfigSheet(
    item: AppListItem,
    config: ManagedAppConfig,
    onDismiss: () -> Unit,
    onGraceChange: (Int) -> Unit,
    onHardLockChange: (Boolean) -> Unit,
    onDisableWakeComponentsChange: (Boolean) -> Unit,
    onKeepComponentsDisabledWhileClosedOnlyChange: (Boolean) -> Unit,
    onLockNow: () -> Unit,
    onTurnOff: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = MaterialTheme.colorScheme
    val app = item.app

    var showCustomDialog by rememberSaveable { mutableStateOf(false) }
    var customInput by rememberSaveable { mutableStateOf("") }
    var customError by rememberSaveable { mutableStateOf(false) }
    var showAllComponents by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.outline) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(
                    packageName = app.packageName,
                    label = app.label,
                    size = 44.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(imageVector = Icons.Default.Close, contentDescription = "Close")
                }
            }

            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AppBadges(item)
            }

            Spacer(Modifier.height(22.dp))
            SectionLabel("Grace period")
            Spacer(Modifier.height(4.dp))
            Text(
                text = "How long to wait after you leave before locking down.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))

            val presetSeconds = Formats.gracePresets.map { it.seconds }
            val customSelected = config.gracePeriodSeconds !in presetSeconds
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Formats.gracePresets.forEach { preset ->
                    GraceChip(
                        label = preset.label,
                        selected = config.gracePeriodSeconds == preset.seconds,
                        onClick = { onGraceChange(preset.seconds) }
                    )
                }
                GraceChip(
                    label = if (customSelected) {
                        "Custom · ${Formats.formatGrace(config.gracePeriodSeconds)}"
                    } else {
                        "Custom…"
                    },
                    selected = customSelected,
                    onClick = {
                        customInput = if (customSelected) {
                            config.gracePeriodSeconds.toString()
                        } else {
                            ""
                        }
                        customError = false
                        showCustomDialog = true
                    }
                )
            }

            Spacer(Modifier.height(24.dp))
            SectionLabel("3-layer stop engine")
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Layer 1 always runs. Choose which extra layers Ultimate Freeze applies on exit. Activities are never touched.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            LayerRow(
                number = "1",
                title = "Force-stop app",
                subtitle = "am force-stop kills the process and clears it from memory on exit.",
                badge = "Always on"
            )
            Spacer(Modifier.height(10.dp))
            LayerSwitchRow(
                number = "2",
                title = "Background lockdown",
                subtitle = "AppOps ignore for background run, wake lock and foreground start, plus the restricted standby bucket.",
                checked = config.hardLockBackground,
                onCheckedChange = onHardLockChange
            )
            Spacer(Modifier.height(10.dp))
            LayerSwitchRow(
                number = "3",
                title = "Disable wake components",
                subtitle = "Disables receivers for boot, package replacement and connectivity, plus Firebase messaging, JobService and exported receivers/services.",
                checked = config.disableWakeComponents,
                onCheckedChange = onDisableWakeComponentsChange
            )
            if (config.disableWakeComponents) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Android blocks component changes from the non-root shell for regular apps. Layer 3 applies when Shizuku runs as root, or to testOnly apps; otherwise Layers 1–2 still run and a warning is shown.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            Spacer(Modifier.height(10.dp))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp),
                shape = RoundedCornerShape(18.dp),
                color = if (config.disableWakeComponents) {
                    colors.surfaceContainerHigh
                } else {
                    colors.surfaceContainerLow.copy(alpha = 0.55f)
                },
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Re-enable while app is open",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (config.disableWakeComponents) {
                                colors.onSurface
                            } else {
                                colors.onSurfaceVariant
                            }
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (config.keepComponentsDisabledWhileClosedOnly) {
                                "Open-window mode: components turn back on when you open the app and are disabled again when you leave."
                            } else {
                                "Permanent mode: components stay disabled until you turn this app off."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.keepComponentsDisabledWhileClosedOnly && config.disableWakeComponents,
                        onCheckedChange = onKeepComponentsDisabledWhileClosedOnlyChange,
                        enabled = config.disableWakeComponents
                    )
                }
            }

            Spacer(Modifier.height(22.dp))
            DisabledComponentsSection(
                config = config,
                showAll = showAllComponents,
                onToggleShowAll = { showAllComponents = !showAllComponents }
            )

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.secondaryContainer.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = colors.onSecondaryContainer,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Launcher icons and all Activities stay enabled. Turning this app off restores every disabled component, AppOps permission and the standby bucket.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSecondaryContainer
                )
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onLockNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(text = "Stop & lock now", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onTurnOff,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, colors.error.copy(alpha = 0.65f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(text = "Turn off & restore", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (showCustomDialog) {
        CustomGraceDialog(
            value = customInput,
            error = customError,
            onValueChange = { raw ->
                customInput = raw.filter { it.isDigit() }.take(6)
                customError = false
            },
            onDismiss = { showCustomDialog = false },
            onConfirm = {
                val seconds = customInput.trim().toIntOrNull()
                if (seconds == null || seconds !in 0..ManagedAppConfigCodec.MAX_GRACE_SECONDS) {
                    customError = true
                } else {
                    onGraceChange(seconds)
                    showCustomDialog = false
                }
            }
        )
    }
}

@Composable
private fun GraceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val leadingIcon: (@Composable () -> Unit)? = if (selected) {
        {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        }
    } else {
        null
    }
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        },
        leadingIcon = leadingIcon,
        shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = colors.primaryContainer,
            selectedLabelColor = colors.onPrimaryContainer,
            selectedLeadingIconColor = colors.onPrimaryContainer
        )
    )
}

@Composable
private fun LayerNumber(number: String, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) colors.primaryContainer else colors.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = number,
            color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun LayerRow(
    number: String,
    title: String,
    subtitle: String,
    badge: String
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LayerNumber(number = number, active = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            InfoBadge(
                text = badge,
                containerColor = colors.secondaryContainer,
                contentColor = colors.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun LayerSwitchRow(
    number: String,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable { onCheckedChange(!checked) },
        shape = shape,
        color = if (checked) colors.surfaceContainerHigh else colors.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (checked) colors.primary.copy(alpha = 0.35f) else colors.outlineVariant.copy(alpha = 0.6f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LayerNumber(number = number, active = checked)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun DisabledComponentsSection(
    config: ManagedAppConfig,
    showAll: Boolean,
    onToggleShowAll: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val components = config.disabledComponents.sorted()

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SectionLabel(text = "Disabled components", modifier = Modifier.weight(1f))
        InfoBadge(
            text = components.size.toString(),
            containerColor = colors.surfaceVariant,
            contentColor = colors.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(8.dp))

    when {
        !config.disableWakeComponents -> {
            Text(
                text = "Layer 3 is off — no components are disabled by Ultimate Freeze.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        components.isEmpty() -> {
            Text(
                text = if (config.keepComponentsDisabledWhileClosedOnly) {
                    "No components are disabled right now. Open-window mode re-enables them while the app is open; they are disabled again when you leave."
                } else {
                    "No components are disabled yet. They are disabled on the next lockdown where the platform allows it (see Layer 3 note above)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        else -> {
            val visible = if (showAll) components else components.take(PREVIEW_COMPONENT_COUNT)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                visible.forEach { component ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surfaceContainerLow,
                        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = Formats.shortComponentName(component),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = component.substringAfter('/'),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (components.size > PREVIEW_COMPONENT_COUNT) {
                    TextButton(
                        onClick = onToggleShowAll,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (showAll) {
                                "Show fewer"
                            } else {
                                "Show all ${components.size} components"
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomGraceDialog(
    value: String,
    error: Boolean,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerHigh,
        title = {
            Text(text = "Custom grace period", fontWeight = FontWeight.ExtraBold)
        },
        text = {
            Column {
                Text(
                    text = "Seconds to wait after leaving the app before locking it down. Max 86,400 (24 hours).",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = error,
                    label = { Text("Seconds") },
                    placeholder = { Text("e.g. 45") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                if (error) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Enter a whole number from 0 to 86400.",
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = "Apply", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

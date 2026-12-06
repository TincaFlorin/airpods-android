package io.github.tincaflorin.airpods.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.tincaflorin.airpods.BuildConfig
import io.github.tincaflorin.airpods.bluetooth.L2capAapClient.ConnectionState
import io.github.tincaflorin.airpods.protocol.AapProtocol
import io.github.tincaflorin.airpods.protocol.AapProtocol.AirPodsModel
import io.github.tincaflorin.airpods.protocol.AapProtocol.BatterySnapshot
import io.github.tincaflorin.airpods.protocol.AapProtocol.ListeningMode
import io.github.tincaflorin.airpods.protocol.AapProtocol.PodEntry
import io.github.tincaflorin.airpods.service.AirPodsUiState
import io.github.tincaflorin.airpods.service.PairedDevice
import io.github.tincaflorin.airpods.ui.theme.AirPodsTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AirPodsScreen(
    state: AirPodsUiState,
    hasRequiredPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onRefreshDevices: () -> Unit,
    onSelectDevice: (String) -> Unit,
    onSelectMode: (ListeningMode) -> Unit,
    onToggleConversationAwareness: (Boolean) -> Unit,
    onToggleAutoPause: (Boolean) -> Unit,
    onToggleLowBatteryAlerts: (Boolean) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var deviceMenuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("AirPods Controller") },
                actions = {
                    IconButton(onClick = onRefreshDevices) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh paired devices")
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!hasRequiredPermissions) {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Bluetooth Permissions Required",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "Grant Nearby Devices & Notifications so the app can read battery levels and switch ANC modes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onRequestPermissions) {
                            Text("Grant Permissions")
                        }
                    }
                }
            }

            // Device Selector & Connection Status Pill
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val selectedName = state.devices
                        .firstOrNull { it.mac.equals(state.selectedMac, ignoreCase = true) }
                        ?.let { "${it.name} (${it.mac})" }
                        ?: state.selectedMac.ifBlank { "No paired Bluetooth devices" }

                    ExposedDropdownMenuBox(
                        expanded = deviceMenuExpanded,
                        onExpandedChange = { deviceMenuExpanded = !deviceMenuExpanded },
                    ) {
                        OutlinedTextField(
                            value = selectedName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("AirPods Device") },
                            leadingIcon = { Icon(Icons.Rounded.Headphones, contentDescription = null) },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = deviceMenuExpanded)
                            },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = deviceMenuExpanded,
                            onDismissRequest = { deviceMenuExpanded = false },
                        ) {
                            state.devices.forEach { dev ->
                                DropdownMenuItem(
                                    text = { Text("${dev.name} (${dev.mac})") },
                                    onClick = {
                                        deviceMenuExpanded = false
                                        onSelectDevice(dev.mac)
                                    },
                                )
                            }
                        }
                    }

                    ConnectionStatusPill(state = state)
                }
            }

            // Battery Cards (Headset vs Left / Right / Case)
            if (state.detectedModel.isHeadset) {
                BatteryCard(
                    title = state.detectedModel.displayName,
                    entry = state.battery?.resolveHeadset(),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BatteryCard(
                        title = "Left",
                        entry = state.battery?.left,
                        modifier = Modifier.weight(1f),
                    )
                    BatteryCard(
                        title = "Right",
                        entry = state.battery?.right,
                        modifier = Modifier.weight(1f),
                    )
                    BatteryCard(
                        title = "Case",
                        entry = state.battery?.casePod,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val isL2capConnected = state.connectionState is ConnectionState.Connected
            val supportedModes = state.detectedModel.supportedModes

            // Listening Mode Segmented Control (hidden on non-ANC AirPods)
            if (state.detectedModel.supportsNoiseControl) {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Noise Control",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val modeSubtitle = when {
                                state.activeMode == null -> "Unknown"
                                state.isModeCached -> "${state.activeMode.label} (Last known)"
                                else -> state.activeMode.label
                            }
                            Text(
                                modeSubtitle,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            supportedModes.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = state.activeMode == mode,
                                    enabled = isL2capConnected,
                                    onClick = { onSelectMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = supportedModes.size,
                                    ),
                                    icon = {},
                                ) {
                                    Text(
                                        mode.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Feature Switches (Pixel Settings Card Style)
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
            ) {
                Column {
                    if (state.detectedModel.supportsConversationAwareness) {
                        SettingSwitchRow(
                            title = "Conversation Awareness",
                            subtitle = "Lowers media volume when you start speaking",
                            checked = state.conversationAwareness,
                            enabled = isL2capConnected,
                            onCheckedChange = onToggleConversationAwareness,
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    SettingSwitchRow(
                        title = "Auto-pause on ear removal",
                        subtitle = "Pauses media when an earbud leaves your ear",
                        checked = state.autoPauseEnabled,
                        onCheckedChange = onToggleAutoPause,
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = "Low battery alerts",
                        subtitle = if (state.detectedModel.isHeadset) {
                            "Notify when Headset reaches 20%"
                        } else {
                            "Notify when Left, Right, or Case reaches 20%"
                        },
                        checked = state.lowBatteryAlertsEnabled,
                        onCheckedChange = onToggleLowBatteryAlerts,
                    )
                }
            }

            Text(
                text = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ConnectionStatusPill(state: AirPodsUiState) {
    val modelSuffix = if (state.detectedModel != AirPodsModel.UNKNOWN) {
        " · ${state.detectedModel.displayName}"
    } else {
        ""
    }
    val (label, containerColor, contentColor) = when (val conn = state.connectionState) {
        ConnectionState.Connected -> Triple(
            if (state.battery?.isBle == true) {
                "Connected · BLE preview$modelSuffix"
            } else {
                "Connected · AAP L2CAP$modelSuffix"
            },
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
        ConnectionState.Connecting -> Triple(
            "Connecting to AirPods…$modelSuffix",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        is ConnectionState.Waiting -> Triple(
            if (state.battery?.isBle == true) "${conn.reason} · BLE active$modelSuffix" else "${conn.reason}$modelSuffix",
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ConnectionState.Disconnected -> Triple(
            "Disconnected$modelSuffix",
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Bluetooth, contentDescription = null)
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun BatteryCard(
    title: String,
    entry: PodEntry?,
    modifier: Modifier = Modifier,
) {
    val disconnected = entry == null || entry.isDisconnected
    val level = if (disconnected) 0 else entry!!.level.coerceIn(0, 100)
    val charging = entry?.isCharging == true
    val indicatorColor = when {
        disconnected -> MaterialTheme.colorScheme.outlineVariant
        charging -> Color(0xFF22C55E)
        level <= 20 -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }

    ElevatedCard(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (charging) {
                    Icon(
                        Icons.Rounded.BatteryChargingFull,
                        contentDescription = "Charging",
                        tint = Color(0xFF22C55E),
                    )
                }
            }
            Text(
                if (disconnected) "—" else "$level%",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            LinearProgressIndicator(
                progress = { level / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = indicatorColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            Switch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange,
            )
        },
    )
}

@Preview(showBackground = true, name = "Connected Light")
@Preview(
    showBackground = true,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES,
    name = "Connected Dark",
)
@Composable
fun AirPodsScreenConnectedPreview() {
    AirPodsTheme {
        AirPodsScreen(
            state = AirPodsUiState(
                devices = listOf(PairedDevice("04:9D:05:F1:33:3E", "Florin's AirPods Pro")),
                selectedMac = "04:9D:05:F1:33:3E",
                detectedModel = AirPodsModel.AIRPODS_PRO_2,
                connectionState = ConnectionState.Connected,
                battery = BatterySnapshot(
                    left = PodEntry(82, AapProtocol.STATUS_DISCHARGING),
                    right = PodEntry(94, AapProtocol.STATUS_CHARGING),
                    casePod = PodEntry(18, AapProtocol.STATUS_DISCHARGING),
                    isBle = false,
                ),
                activeMode = ListeningMode.ANC,
                isModeCached = false,
                conversationAwareness = true,
                autoPauseEnabled = true,
                lowBatteryAlertsEnabled = true,
            ),
            hasRequiredPermissions = true,
            onRequestPermissions = {},
            onRefreshDevices = {},
            onSelectDevice = {},
            onSelectMode = {},
            onToggleConversationAwareness = {},
            onToggleAutoPause = {},
            onToggleLowBatteryAlerts = {},
        )
    }
}

@Preview(showBackground = true, name = "Disconnected / Permissions")
@Composable
fun AirPodsScreenDisconnectedPreview() {
    AirPodsTheme {
        AirPodsScreen(
            state = AirPodsUiState(
                devices = listOf(PairedDevice("04:9D:05:F1:33:3E", "Florin's AirPods Pro")),
                selectedMac = "04:9D:05:F1:33:3E",
                connectionState = ConnectionState.Waiting("Waiting for AirPods (case closed / disconnected)"),
                activeMode = ListeningMode.TRANSPARENCY,
                isModeCached = true,
            ),
            hasRequiredPermissions = false,
            onRequestPermissions = {},
            onRefreshDevices = {},
            onSelectDevice = {},
            onSelectMode = {},
            onToggleConversationAwareness = {},
            onToggleAutoPause = {},
            onToggleLowBatteryAlerts = {},
        )
    }
}

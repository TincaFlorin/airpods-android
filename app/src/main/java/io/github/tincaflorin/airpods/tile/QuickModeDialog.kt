package io.github.tincaflorin.airpods.tile

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.tincaflorin.airpods.bluetooth.L2capAapClient.ConnectionState
import io.github.tincaflorin.airpods.protocol.AapProtocol.ListeningMode
import io.github.tincaflorin.airpods.service.AirPodsRuntime
import io.github.tincaflorin.airpods.service.AirPodsService
import io.github.tincaflorin.airpods.service.AirPodsUiState
import io.github.tincaflorin.airpods.ui.theme.AirPodsTheme

/**
 * Builds a Material 3 mode-switcher [Dialog] suitable for [android.service.quicksettings.TileService.showDialog],
 * allowing it to appear directly over the Quick Settings shade without collapsing it.
 */
fun createQuickModeDialog(
    context: Context,
    hasPermission: Boolean,
    onSelectMode: (ListeningMode) -> Unit,
    onToggleConversationAwareness: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onOpenApp: () -> Unit,
    onDismissed: () -> Unit = {},
): Dialog {
    val dialog = Dialog(context)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    dialog.setCanceledOnTouchOutside(true)

    val lifecycleOwner = DialogLifecycleOwner()
    lifecycleOwner.onCreate()

    dialog.window?.decorView?.let { decor ->
        decor.setViewTreeLifecycleOwner(lifecycleOwner)
        decor.setViewTreeSavedStateRegistryOwner(lifecycleOwner)
    }

    val composeView = ComposeView(context).apply {
        setViewTreeLifecycleOwner(lifecycleOwner)
        setViewTreeSavedStateRegistryOwner(lifecycleOwner)
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            AirPodsTheme {
                val state by AirPodsRuntime.state.collectAsStateWithLifecycle()
                QuickModeCard(
                    state = state,
                    hasPermission = hasPermission && AirPodsService.hasConnectPermission(context),
                    onSelectMode = onSelectMode,
                    onToggleConversationAwareness = onToggleConversationAwareness,
                    onReconnect = onReconnect,
                    onOpenApp = {
                        dialog.dismiss()
                        onOpenApp()
                    },
                    onDismiss = { dialog.dismiss() },
                )
            }
        }
    }

    dialog.setContentView(composeView)
    dialog.setOnShowListener { lifecycleOwner.onStart() }
    dialog.setOnDismissListener {
        lifecycleOwner.onDestroy()
        onDismissed()
    }
    return dialog
}

private class DialogLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    fun onCreate() {
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    fun onStart() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onDestroy() {
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
    }
}

@Composable
private fun QuickModeCard(
    state: AirPodsUiState,
    hasPermission: Boolean,
    onSelectMode: (ListeningMode) -> Unit,
    onToggleConversationAwareness: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onOpenApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isConnected = state.connectionState is ConnectionState.Connected
    val dialogWidth = (LocalConfiguration.current.screenWidthDp * 0.86f).coerceIn(280f, 380f).dp

    Surface(
        modifier = Modifier.width(dialogWidth),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .padding(10.dp)
                            .size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.detectedModel.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = statusSubtitle(state, hasPermission),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            state.battery?.formatSummary(state.detectedModel.isHeadset)?.let { summary ->
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            HorizontalDivider()

            if (!hasPermission) {
                Text(
                    text = "Grant Bluetooth permissions in the app to control listening modes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onOpenApp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open App to Grant Permissions")
                }
            } else if (!state.detectedModel.supportsNoiseControl) {
                Text(
                    text = "${state.detectedModel.displayName} does not support Noise Control modes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.detectedModel.supportedModes.forEach { mode ->
                        ModeOptionRow(
                            label = mode.label,
                            selected = state.activeMode == mode,
                            enabled = isConnected,
                            onClick = { onSelectMode(mode) },
                        )
                    }
                }

                if (!isConnected) {
                    Text(
                        text = "Connect your AirPods via Bluetooth to switch modes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (state.detectedModel.supportsConversationAwareness) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Conversation Awareness",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = state.conversationAwareness,
                            enabled = isConnected,
                            onCheckedChange = onToggleConversationAwareness,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onOpenApp) {
                    Text("Open App")
                }
                if (hasPermission && !isConnected) {
                    TextButton(onClick = onReconnect) {
                        Text("Reconnect")
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = onDismiss) {
                    Text("Done")
                }
            }
        }
    }
}

@Composable
private fun ModeOptionRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = when {
        selected && enabled -> MaterialTheme.colorScheme.primaryContainer
        selected -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val border = if (selected && enabled) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
    } else {
        null
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        contentColor = contentColor,
        border = border,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            Icon(
                imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun statusSubtitle(state: AirPodsUiState, hasPermission: Boolean): String {
    if (!hasPermission) return "Permission required"
    return when (val conn = state.connectionState) {
        ConnectionState.Connected -> if (state.battery?.isBle == true) {
            "Connected · BLE preview"
        } else {
            "Connected · AAP L2CAP"
        }
        ConnectionState.Connecting -> "Connecting…"
        is ConnectionState.Waiting -> conn.reason
        ConnectionState.Disconnected -> "Disconnected"
    }
}

package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.model.PermissionStatus
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldPrimary
import com.example.util.PermissionUtils

@Composable
fun SetupWizardDialog(
    permissions: PermissionStatus,
    onRequestPostNotifications: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val grantedCount = 5 - permissions.missingCount

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Shield,
                        contentDescription = null,
                        tint = CyanSecondary
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "CodesV2 Guided Setup",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "$grantedCount / 5 permissions ready",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldPrimary
                        )
                    }
                }

                LinearProgressIndicator(
                    progress = { grantedCount / 5f },
                    color = EmeraldPrimary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                )

                Text(
                    text = "Grant these once so Accessibility & real-time code capture remain active even when you close CodesV2 from RAM.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                PermissionRowItem(
                    title = "1. Accessibility Service",
                    subtitle = "Persistent scanning, Instant OCR & Zero-JS auto-fill",
                    granted = permissions.accessibilityEnabled,
                    onAction = { PermissionUtils.openAccessibilitySettings(context) }
                )
                PermissionRowItem(
                    title = "2. Notification Listener",
                    subtitle = "Instant WhatsApp & Instagram message capture",
                    granted = permissions.notificationListenerEnabled,
                    onAction = { PermissionUtils.openNotificationListenerSettings(context) }
                )
                PermissionRowItem(
                    title = "3. Display Over Other Apps",
                    subtitle = "Floating orb & multi-window floating browsers",
                    granted = permissions.overlayGranted,
                    onAction = { PermissionUtils.openOverlaySettings(context) }
                )
                PermissionRowItem(
                    title = "4. Battery Unrestricted",
                    subtitle = "Keeps services alive across task swipe",
                    granted = permissions.batteryOptimizationIgnored,
                    onAction = { PermissionUtils.requestIgnoreBatteryOptimizations(context) }
                )
                PermissionRowItem(
                    title = "5. Notifications (Android 13+)",
                    subtitle = "Foreground service indicator",
                    granted = permissions.postNotificationsGranted,
                    onAction = onRequestPostNotifications
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(if (permissions.allCoreGranted) "Done" else "Later")
                    }
                    if (permissions.allCoreGranted) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldPrimary,
                                contentColor = Color(0xFF04140E)
                            )
                        ) {
                            Text("Continue")
                        }
                    }
                }
            }
        }
    }
}

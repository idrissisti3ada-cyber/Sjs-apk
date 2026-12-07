package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.crypto.LicenseKeyEngine
import com.example.model.AppSettingsState
import com.example.model.LicenseState
import com.example.model.PermissionStatus
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.InstagramAmber
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.SignalError
import com.example.util.PermissionUtils

@Composable
fun SettingsScreen(
    licenseState: LicenseState,
    nowMillis: Long,
    settings: AppSettingsState,
    permissions: PermissionStatus,
    onLockApp: () -> Unit,
    onSetAutoRedeem: (Boolean) -> Unit,
    onSetHaptic: (Boolean) -> Unit,
    onSetSound: (Boolean) -> Unit,
    onSetAutoBoot: (Boolean) -> Unit,
    onSetDarkTheme: (Boolean) -> Unit,
    onOpenSetupWizard: () -> Unit,
    onRequestPostNotifications: () -> Unit
) {
    val context = LocalContext.current

    val licenseBadgeText = when {
        licenseState.isAdmin -> "ADMIN • UNLIMITED"
        licenseState.isUnlimited -> "USER • UNLIMITED"
        else -> {
            val remSec = (licenseState.remainingMillis(nowMillis) / 1000L).coerceAtLeast(0L)
            LicenseKeyEngine.formatDurationLabel(remSec)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Access License Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        1.dp,
                        if (licenseState.isAdmin) InstagramAmber.copy(alpha = 0.7f) else EmeraldPrimary.copy(alpha = 0.6f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (licenseState.isAdmin) {
                                        Icons.Filled.AdminPanelSettings
                                    } else {
                                        Icons.Filled.VerifiedUser
                                    },
                                    contentDescription = null,
                                    tint = if (licenseState.isAdmin) InstagramAmber else EmeraldPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Access License",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            StatusPill(
                                label = licenseBadgeText,
                                color = if (licenseState.isAdmin) InstagramAmber else EmeraldPrimary
                            )
                        }

                        if (!licenseState.isAdmin && !licenseState.isUnlimited) {
                            val remSec = (licenseState.remainingMillis(nowMillis) / 1000L).coerceAtLeast(0L)
                            val days = remSec / 86400L
                            val hours = (remSec % 86400L) / 3600L
                            val mins = (remSec % 3600L) / 60L
                            val secs = remSec % 60L
                            Text(
                                text = String.format("Time Remaining: %dd %02dh %02dm %02ds", days, hours, mins, secs),
                                style = MaterialTheme.typography.titleLarge.copy(fontFamily = MonoFontFamily),
                                color = CyanSecondary
                            )
                        } else {
                            Text(
                                text = if (licenseState.isAdmin) {
                                    "Master Admin Session active — unlimited access and key generator enabled."
                                } else {
                                    "Unlimited local license active on this device."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Button(
                            onClick = onLockApp,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalError.copy(alpha = 0.16f),
                                contentColor = SignalError
                            ),
                            border = BorderStroke(1.dp, SignalError.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("lock_app_button")
                        ) {
                            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Lock / Enter Another Key")
                        }
                    }
                }
            }

            // Automation & Feedback Toggles
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Automation & Feedback",
                            style = MaterialTheme.typography.titleMedium
                        )
                        ToggleSettingRow(
                            title = "Auto-Redeem (Zero-JS Native)",
                            subtitle = "Automatically fill & confirm matching tabs/browsers on capture",
                            checked = settings.autoRedeem,
                            testTag = "auto_redeem_switch",
                            onCheckedChange = onSetAutoRedeem
                        )
                        ToggleSettingRow(
                            title = "Haptic Feedback",
                            subtitle = "Short tactile pulse on code capture & bubble tap",
                            checked = settings.hapticFeedback,
                            testTag = "haptic_switch",
                            onCheckedChange = onSetHaptic
                        )
                        ToggleSettingRow(
                            title = "Sound Notification Tone",
                            subtitle = "Play subtle ack tone when a code is captured",
                            checked = settings.soundFeedback,
                            testTag = "sound_switch",
                            onCheckedChange = onSetSound
                        )
                        ToggleSettingRow(
                            title = "Auto-Start on Boot",
                            subtitle = "Resume monitoring after device reboot when unlocked",
                            checked = settings.autoStartOnBoot,
                            testTag = "autoboot_switch",
                            onCheckedChange = onSetAutoBoot
                        )
                        ToggleSettingRow(
                            title = "Obsidian Signal Dark Theme",
                            subtitle = "High-contrast obsidian dark default palette",
                            checked = settings.darkTheme,
                            testTag = "dark_theme_switch",
                            onCheckedChange = onSetDarkTheme
                        )
                    }
                }
            }

            // Permissions & Persistent Accessibility Stability
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.Security,
                                    contentDescription = null,
                                    tint = CyanSecondary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Permissions & Persistence",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            FilledTonalButton(
                                onClick = onOpenSetupWizard,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Wizard")
                            }
                        }

                        PermissionRowItem(
                            title = "Accessibility Service (Always-On)",
                            subtitle = "Persistent binding — survives closing app from RAM",
                            granted = permissions.accessibilityEnabled,
                            onAction = { PermissionUtils.openAccessibilitySettings(context) }
                        )
                        PermissionRowItem(
                            title = "Notification Listener",
                            subtitle = "Instant capture from WhatsApp & Instagram alerts",
                            granted = permissions.notificationListenerEnabled,
                            onAction = { PermissionUtils.openNotificationListenerSettings(context) }
                        )
                        PermissionRowItem(
                            title = "Display Over Other Apps",
                            subtitle = "Floating control bubble & multi-window browsers",
                            granted = permissions.overlayGranted,
                            onAction = { PermissionUtils.openOverlaySettings(context) }
                        )
                        PermissionRowItem(
                            title = "Ignore Battery Optimizations",
                            subtitle = "Prevents OS from killing accessibility & monitor in background",
                            granted = permissions.batteryOptimizationIgnored,
                            onAction = { PermissionUtils.requestIgnoreBatteryOptimizations(context) }
                        )
                        PermissionRowItem(
                            title = "Post Notifications (Android 13+)",
                            subtitle = "Required for persistent foreground monitor status",
                            granted = permissions.postNotificationsGranted,
                            onAction = onRequestPostNotifications
                        )

                        OutlinedButton(
                            onClick = { PermissionUtils.openAppDetailsSettings(context) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SettingsApplications,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("System App Info (Unrestricted Battery / Autostart)")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag(testTag)
            )
        }
    }
}

@Composable
fun PermissionRowItem(
    title: String,
    subtitle: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        border = BorderStroke(
            1.dp,
            if (granted) EmeraldPrimary.copy(alpha = 0.45f) else InstagramAmber.copy(alpha = 0.5f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (granted) {
                StatusPill(label = "ACTIVE", color = EmeraldPrimary)
            } else {
                FilledTonalButton(
                    onClick = onAction,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Enable")
                }
            }
        }
    }
}

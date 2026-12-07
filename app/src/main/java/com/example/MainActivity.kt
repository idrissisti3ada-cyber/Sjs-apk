package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WebAsset
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.model.CodeMode
import com.example.model.NavRoute
import com.example.ui.MainViewModel
import com.example.ui.screens.AdminScreen
import com.example.ui.screens.BrowsersScreen
import com.example.ui.screens.KeyGateScreen
import com.example.ui.screens.ModeDashboardScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SetupWizardDialog
import com.example.ui.theme.CodesV2Theme
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.InstagramAmber

private data class NavDestinationItem(
    val route: NavRoute,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            CodesV2Root(vm = vm)
        }
    }
}

@Composable
private fun CodesV2Root(vm: MainViewModel) {
    val licenseState by vm.licenseState.collectAsStateWithLifecycle()
    val settings by vm.settingsState.collectAsStateWithLifecycle()
    val permissions by vm.permissionStatus.collectAsStateWithLifecycle()
    val signalStatus by vm.signalStatus.collectAsStateWithLifecycle()
    val floatingTabs by vm.floatingTabs.collectAsStateWithLifecycle()
    val generatedKeys by vm.generatedKeys.collectAsStateWithLifecycle()
    val latestKey by vm.latestGeneratedKey.collectAsStateWithLifecycle()
    val installedBrowsers by vm.installedBrowsers.collectAsStateWithLifecycle()
    val nowMillis by vm.nowMillis.collectAsStateWithLifecycle()
    val keyError by vm.keyError.collectAsStateWithLifecycle()
    val wizardDismissed by vm.wizardDismissedThisSession.collectAsStateWithLifecycle()
    val toastMsg by vm.uiToastMessage.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshPermissions()
                vm.refreshInstalledBrowsers()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        vm.refreshPermissions()
    }

    val requestPostNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(toastMsg) {
        val msg = toastMsg
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.clearToast()
        }
    }

    CodesV2Theme(darkTheme = settings.darkTheme) {
        val hasAccess = licenseState.hasValidAccess(nowMillis)
        if (!hasAccess) {
            KeyGateScreen(
                expiredNotice = licenseState.expiredNotice,
                errorText = keyError,
                onPasteFromClipboard = { vm.readClipboardText() },
                onInputChanged = { vm.clearKeyError() },
                onUnlock = { vm.submitAccessKey(it) }
            )
            return@CodesV2Theme
        }

        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route ?: NavRoute.MYCODE_G7F.routeId

        val destinations = remember(licenseState.isAdmin) {
            buildList {
                add(
                    NavDestinationItem(
                        route = NavRoute.MYCODE_G7F,
                        label = "MyCodeG7f",
                        selectedIcon = Icons.Filled.ConfirmationNumber,
                        unselectedIcon = Icons.Outlined.ConfirmationNumber
                    )
                )
                add(
                    NavDestinationItem(
                        route = NavRoute.GARENA_CODE,
                        label = "garenaCode",
                        selectedIcon = Icons.Filled.Bolt,
                        unselectedIcon = Icons.Outlined.Bolt
                    )
                )
                add(
                    NavDestinationItem(
                        route = NavRoute.BROWSERS,
                        label = "Browsers",
                        selectedIcon = Icons.Filled.WebAsset,
                        unselectedIcon = Icons.Outlined.WebAsset
                    )
                )
                add(
                    NavDestinationItem(
                        route = NavRoute.SETTINGS,
                        label = "Settings",
                        selectedIcon = Icons.Filled.Settings,
                        unselectedIcon = Icons.Outlined.Settings
                    )
                )
                if (licenseState.isAdmin) {
                    add(
                        NavDestinationItem(
                            route = NavRoute.ADMIN,
                            label = "Admin",
                            selectedIcon = Icons.Filled.AdminPanelSettings,
                            unselectedIcon = Icons.Outlined.AdminPanelSettings
                        )
                    )
                }
            }
        }

        val navigateTo: (NavRoute) -> Unit = { target ->
            navController.navigate(target.routeId) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }

        if (!permissions.allCoreGranted && !wizardDismissed) {
            SetupWizardDialog(
                permissions = permissions,
                onRequestPostNotifications = requestPostNotifications,
                onDismiss = { vm.dismissWizardForSession() }
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            destinations.forEach { item ->
                                val selected = currentRoute == item.route.routeId
                                val indicatorAccent = when (item.route) {
                                    NavRoute.GARENA_CODE -> CyanSecondary
                                    NavRoute.ADMIN -> InstagramAmber
                                    else -> EmeraldPrimary
                                }
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTo(item.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label
                                        )
                                    },
                                    label = { Text(item.label, maxLines = 1) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = indicatorAccent,
                                        selectedTextColor = indicatorAccent,
                                        indicatorColor = indicatorAccent.copy(alpha = 0.16f)
                                    ),
                                    modifier = Modifier.testTag("nav_${item.route.routeId}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            destinations.forEach { item ->
                                val selected = currentRoute == item.route.routeId
                                val indicatorAccent = when (item.route) {
                                    NavRoute.GARENA_CODE -> CyanSecondary
                                    NavRoute.ADMIN -> InstagramAmber
                                    else -> EmeraldPrimary
                                }
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTo(item.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label
                                        )
                                    },
                                    label = { Text(item.label) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = indicatorAccent,
                                        selectedTextColor = indicatorAccent,
                                        indicatorColor = indicatorAccent.copy(alpha = 0.16f)
                                    ),
                                    modifier = Modifier.testTag("rail_${item.route.routeId}")
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        NavHost(
                            navController = navController,
                            startDestination = NavRoute.MYCODE_G7F.routeId
                        ) {
                            composable(NavRoute.MYCODE_G7F.routeId) {
                                ModeDashboardScreen(
                                    mode = CodeMode.MYCODE_G7F,
                                    settings = settings,
                                    permissions = permissions,
                                    signalStatus = signalStatus,
                                    activeFloatingCount = floatingTabs.size,
                                    onEnsureModeActive = { vm.switchMode(it) },
                                    onToggleMonitoring = { vm.toggleMonitoring() },
                                    onTogglePause = { vm.togglePause() },
                                    onToggleWhatsApp = { vm.setWatchWhatsApp(it) },
                                    onToggleWhatsAppBusiness = { vm.setWatchWhatsAppBusiness(it) },
                                    onToggleInstagram = { vm.setWatchInstagram(it) },
                                    onOpenFloatingBrowser = { vm.openFloatingBrowser(it) },
                                    onLaunchExternalBrowser = { vm.launchExternalBrowser(it) },
                                    onTriggerInstantOcr = { vm.triggerInstantOcrFromApp() },
                                    onOpenSetupWizard = { vm.reopenWizard() }
                                )
                            }
                            composable(NavRoute.GARENA_CODE.routeId) {
                                ModeDashboardScreen(
                                    mode = CodeMode.GARENA_CODE,
                                    settings = settings,
                                    permissions = permissions,
                                    signalStatus = signalStatus,
                                    activeFloatingCount = floatingTabs.size,
                                    onEnsureModeActive = { vm.switchMode(it) },
                                    onToggleMonitoring = { vm.toggleMonitoring() },
                                    onTogglePause = { vm.togglePause() },
                                    onToggleWhatsApp = { vm.setWatchWhatsApp(it) },
                                    onToggleWhatsAppBusiness = { vm.setWatchWhatsAppBusiness(it) },
                                    onToggleInstagram = { vm.setWatchInstagram(it) },
                                    onOpenFloatingBrowser = { vm.openFloatingBrowser(it) },
                                    onLaunchExternalBrowser = { vm.launchExternalBrowser(it) },
                                    onTriggerInstantOcr = { vm.triggerInstantOcrFromApp() },
                                    onOpenSetupWizard = { vm.reopenWizard() }
                                )
                            }
                            composable(NavRoute.BROWSERS.routeId) {
                                BrowsersScreen(
                                    floatingTabs = floatingTabs,
                                    installedBrowsers = installedBrowsers,
                                    preferredBrowserPackage = settings.preferredBrowserPackage,
                                    onOpenFloatingTab = { vm.openFloatingBrowser(it) },
                                    onMinimizeTab = { vm.minimizeFloatingTab(it) },
                                    onRestoreTab = { vm.restoreFloatingTab(it) },
                                    onFillTab = { vm.fillFloatingTab(it) },
                                    onCloseTab = { vm.closeFloatingTab(it) },
                                    onCloseAllTabs = { vm.closeAllFloatingTabs() },
                                    onSelectPreferredBrowser = { vm.setPreferredBrowser(it) },
                                    onLaunchExternalBrowser = { url, pkg -> vm.launchExternalBrowser(url, pkg) }
                                )
                            }
                            composable(NavRoute.SETTINGS.routeId) {
                                SettingsScreen(
                                    licenseState = licenseState,
                                    nowMillis = nowMillis,
                                    settings = settings,
                                    permissions = permissions,
                                    onLockApp = { vm.lockApp(expired = false) },
                                    onSetAutoRedeem = { vm.setAutoRedeem(it) },
                                    onSetHaptic = { vm.setHapticFeedback(it) },
                                    onSetSound = { vm.setSoundFeedback(it) },
                                    onSetAutoBoot = { vm.setAutoStartOnBoot(it) },
                                    onSetDarkTheme = { vm.setDarkTheme(it) },
                                    onOpenSetupWizard = { vm.reopenWizard() },
                                    onRequestPostNotifications = requestPostNotifications
                                )
                            }
                            if (licenseState.isAdmin) {
                                composable(NavRoute.ADMIN.routeId) {
                                    AdminScreen(
                                        latestKey = latestKey,
                                        generatedKeys = generatedKeys,
                                        onGenerateKey = { dur, note -> vm.generateAdminKey(dur, note) },
                                        onCopyKey = {
                                            vm.copyTextToClipboard(it)
                                            vm.postToast("Copied to clipboard")
                                        },
                                        onDeleteKey = { vm.deleteGeneratedKey(it) },
                                        onLockApp = { vm.lockApp(expired = false) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

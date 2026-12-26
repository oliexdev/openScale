/*
 * openScale
 * Copyright (C) 2025 olie.xdev <olie.xdeveloper@googlemail.com>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationItemIconPosition
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.window.core.layout.WindowSizeClass
import com.health.openscale.R
import com.health.openscale.ui.screen.scale.BluetoothViewModel
import com.health.openscale.ui.screen.settings.SettingsViewModel
import com.health.openscale.ui.shared.SharedViewModel
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * The app shell: main navigation (bottom bar, or a rail on wide windows), snackbars and the dialogs
 * that can come up on any page. Every page brings its own header.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation(sharedViewModel: SharedViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val settingsViewModel: SettingsViewModel = hiltViewModel()
    val bluetoothViewModel: BluetoothViewModel = hiltViewModel()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()

    val windowSize = currentWindowAdaptiveInfoV2().windowSizeClass
    val isMediumWidth = windowSize.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    // A bottom bar would take too much of a low window (phone in landscape).
    val useRail = windowSize.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) ||
        isMediumWidth && !windowSize.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    val isMainPage = currentBackStackEntry?.destination?.route in Routes.mainRoutes

    // The main destination whose back stack is showing, also on its sub-pages, so the rail can mark
    // it and a second tap returns to its start page.
    val activeMainRoute = remember(currentBackStackEntry) {
        Routes.mainRoutes.lastOrNull { route ->
            runCatching { navController.getBackStackEntry(route) }.isSuccess
        }
    }
    val navigateToMainRoute: (String) -> Unit = { route ->
        if (route == activeMainRoute) {
            navController.popBackStack(route, inclusive = false)
        } else {
            navController.navigate(route) {
                popUpTo(navController.graph.startDestinationId) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    SnackbarEvents(snackbarHostState, sharedViewModel, settingsViewModel, bluetoothViewModel)

    ScaleEvents(navController, sharedViewModel, bluetoothViewModel)

    Row {
        if (useRail) MainNavigationRail(activeMainRoute, navigateToMainRoute)
        Scaffold(
            modifier = if (useRail) {
                Modifier.consumeWindowInsets(NavigationRailDefaults.windowInsets.only(WindowInsetsSides.Start))
            } else {
                Modifier
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail && isMainPage) {
                    MainNavigationBar(activeMainRoute, iconBesideLabel = isMediumWidth, navigateToMainRoute)
                }
            },
        ) { innerPadding ->
            // The top inset belongs to the header of each page.
            val bottomBarPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding())
            AppNavHost(
                navController = navController,
                sharedViewModel = sharedViewModel,
                settingsViewModel = settingsViewModel,
                bluetoothViewModel = bluetoothViewModel,
                modifier = Modifier.padding(bottomBarPadding).consumeWindowInsets(bottomBarPadding),
            )
        }
    }
}

/** Opens the weighing page when the scale asks something, closes it when it is done, and stands in for it meanwhile. */
@Composable
private fun ScaleEvents(navController: NavHostController, sharedViewModel: SharedViewModel, bluetoothViewModel: BluetoothViewModel) {
    LaunchedEffect(navController, sharedViewModel, bluetoothViewModel) {
        fun isWeighing() = navController.currentDestination?.route == Routes.WEIGHING
        launch {
            bluetoothViewModel.savedMeasurements.filter { it.isNotEmpty() }.collect { ids ->
                if (isWeighing()) navController.popBackStack()
                sharedViewModel.showWeighed(ids) { navController.navigate(Routes.weighed(ids)) }
            }
        }
        launch {
            bluetoothViewModel.pendingUserInteractionEvent.filterNotNull().collect {
                if (!isWeighing() && !navController.popBackStack(Routes.WEIGHING, inclusive = false)) navController.navigate(Routes.WEIGHING)
            }
        }
        // Without the first value, which is an old message after a rotation.
        merge(bluetoothViewModel.deviceMessage.drop(1), bluetoothViewModel.connectionError.drop(1)).filterNotNull().collect { message ->
            if (!isWeighing()) {
                sharedViewModel.showSnackbar(
                    messageResId = R.string.bluetooth_connector_device_message,
                    formatArgs = listOf(bluetoothViewModel.savedDevice.value?.label.orEmpty(), message),
                )
            }
        }
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun SnackbarEvents(
    hostState: SnackbarHostState,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    bluetoothViewModel: BluetoothViewModel,
) {
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(hostState, sharedViewModel, settingsViewModel, bluetoothViewModel) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            merge(
                sharedViewModel.snackbarEvents,
                settingsViewModel.snackbarEvents,
                bluetoothViewModel.snackbarEvents
            ).distinctUntilChanged { a, b ->
                a.messageResId == b.messageResId && a.message == b.message && a.messageFormatArgs == b.messageFormatArgs
            }.debounce(150.milliseconds).collect { event ->
                hostState.currentSnackbarData?.dismiss()
                val result = hostState.showSnackbar(
                    message = event.message ?: resources.getString(
                        requireNotNull(event.messageResId),
                        *event.messageFormatArgs.toTypedArray()
                    ),
                    actionLabel = event.actionLabel ?: event.actionLabelResId?.let { resources.getString(it) },
                    duration = event.duration
                )
                if (result == SnackbarResult.ActionPerformed) event.onAction?.invoke()
            }
        }
    }
}

@Composable
private fun MainNavigationBar(activeRoute: String?, iconBesideLabel: Boolean, onNavigate: (String) -> Unit) {
    ShortNavigationBar {
        Routes.mainRoutes.forEach { route ->
            val selected = route == activeRoute
            ShortNavigationBarItem(
                selected = selected,
                onClick = { onNavigate(route) },
                icon = { Icon(Routes.mainIcon(route, selected), contentDescription = null) },
                label = {
                    Text(
                        text = stringResource(Routes.mainTitle(route)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = LocalTextStyle.current.fontSize),
                    )
                },
                iconPosition = if (iconBesideLabel) NavigationItemIconPosition.Start else NavigationItemIconPosition.Top,
            )
        }
    }
}

@Composable
private fun MainNavigationRail(activeRoute: String?, onNavigate: (String) -> Unit) {
    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Routes.mainRoutes.forEach { route ->
                val selected = route == activeRoute
                NavigationRailItem(
                    selected = selected,
                    onClick = { onNavigate(route) },
                    icon = { Icon(Routes.mainIcon(route, selected), contentDescription = null) },
                    label = {
                        Text(stringResource(Routes.mainTitle(route)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                )
            }
        }
    }
}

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

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.rememberBackAction
import com.health.openscale.ui.screen.history.HistoryScreen
import com.health.openscale.ui.screen.insights.InsightsScreen
import com.health.openscale.ui.screen.insights.ReportScreen
import com.health.openscale.ui.screen.measurement.MeasurementFormScreen
import com.health.openscale.ui.screen.measurement.MeasurementScreen
import com.health.openscale.ui.screen.overview.OverviewScreen
import com.health.openscale.ui.screen.scale.BluetoothViewModel
import com.health.openscale.ui.screen.scale.ScaleSearchScreen
import com.health.openscale.ui.screen.scale.ScaleSettingsScreen
import com.health.openscale.ui.screen.scale.WeighedScreen
import com.health.openscale.ui.screen.scale.WeighingScreen
import com.health.openscale.ui.screen.settings.AboutScreen
import com.health.openscale.ui.screen.settings.AppearanceScreen
import com.health.openscale.ui.screen.settings.DataManagementSettingsScreen
import com.health.openscale.ui.screen.settings.LanguageScreen
import com.health.openscale.ui.screen.settings.MeasurementTypeDetailScreen
import com.health.openscale.ui.screen.settings.MeasurementTypeEvaluationScreen
import com.health.openscale.ui.screen.settings.MeasurementTypeFormulaScreen
import com.health.openscale.ui.screen.settings.MeasurementTypeSettingsScreen
import com.health.openscale.ui.screen.settings.ReminderScreen
import com.health.openscale.ui.screen.settings.SettingsScreen
import com.health.openscale.ui.screen.settings.SettingsViewModel
import com.health.openscale.ui.screen.settings.UserDetailScreen
import com.health.openscale.ui.screen.table.TableScreen
import com.health.openscale.ui.shared.SharedViewModel

/** All destinations of the app. Pages bring their own header; [modifier] only keeps the bottom bar clear. */
@Composable
fun AppNavHost(
    navController: NavHostController,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    bluetoothViewModel: BluetoothViewModel,
    modifier: Modifier = Modifier,
) {
    val onBack: () -> Unit = { navController.popBackStack() }
    NavHost(
        navController = navController,
        startDestination = Routes.OVERVIEW,
        modifier = modifier,
        enterTransition = { if (isSubPage(targetState)) fadeIn(fade) + slideInHorizontally(slide) { it / 12 } else fadeIn(fade) },
        exitTransition = { fadeOut(fade) },
        popEnterTransition = { fadeIn(fade) },
        popExitTransition = { if (isSubPage(initialState)) fadeOut(fade) + slideOutHorizontally(slide) { it / 12 } else fadeOut(fade) },
    ) {
            composable(Routes.OVERVIEW) {
                OverviewScreen(navController, sharedViewModel, settingsViewModel, bluetoothViewModel)
            }
            composable(
                route = Routes.HISTORY,
                arguments = listOf(
                    navArgument("type") { type = NavType.IntType },
                    navArgument("start") { type = NavType.LongType },
                    navArgument("end") { type = NavType.LongType },
                )
            ) { entry ->
                HistoryScreen(
                    navController = navController,
                    sharedViewModel = sharedViewModel,
                    initialTypeId = entry.arguments?.getInt("type"),
                    onBack = onBack,
                    startMillis = entry.arguments?.getLong("start")?.takeIf { it >= 0 },
                    endMillis = entry.arguments?.getLong("end")?.takeIf { it >= 0 },
                )
            }
            composable(Routes.TABLE) {
                TableScreen(
                    navController = navController,
                    sharedViewModel = sharedViewModel,
                    bluetoothViewModel = bluetoothViewModel
                )
            }
            composable(
                route = Routes.TABLE_DRILLDOWN,
                arguments = listOf(
                    navArgument("start") { type = NavType.LongType },
                    navArgument("end")   { type = NavType.LongType }
                )
            ) { backStackEntry ->
                TableScreen(
                    navController = navController,
                    sharedViewModel = sharedViewModel,
                    bluetoothViewModel = bluetoothViewModel,
                    startMillis = backStackEntry.arguments?.getLong("start"),
                    endMillis = backStackEntry.arguments?.getLong("end"),
                    onBack = onBack,
                )
            }
            composable(Routes.INSIGHTS) {
                InsightsScreen(navController, sharedViewModel, bluetoothViewModel)
            }
            composable(Routes.REPORT) { ReportScreen(sharedViewModel, onBack) }
            composable(Routes.SETTINGS) {
                ListDetailRoute(
                    navController = navController,
                    defaultKey = Routes.MEASUREMENT_TYPES,
                    detailRoute = { route -> route },
                    list = { openedRoute, openDetail ->
                        SettingsScreen(navController, sharedViewModel, settingsViewModel, bluetoothViewModel, openedRoute, openDetail)
                    },
                    detail = { route ->
                        SettingsCategoryScreen(route, navController, sharedViewModel, settingsViewModel, bluetoothViewModel, onBack = null)
                    }
                )
            }
            settingsCategoryRoutes.forEach { route ->
                composable(route) {
                    SettingsCategoryScreen(route, navController, sharedViewModel, settingsViewModel, bluetoothViewModel, onBack)
                }
            }
            val idArguments = listOf(navArgument("id") { type = NavType.IntType })
            composable(Routes.USER_DETAIL, idArguments) { entry ->
                UserDetailScreen(entry.idArgument, sharedViewModel, settingsViewModel, onBack)
            }
            composable(
                route = Routes.MEASUREMENT,
                arguments = listOf(navArgument("id") { type = NavType.IntType }),
            ) { entry ->
                MeasurementScreen(entry.idArgument, navController, sharedViewModel, onBack)
            }
            composable(
                route = Routes.MEASUREMENT_FORM,
                arguments = listOf(
                    navArgument("measurementId") { type = NavType.IntType },
                    navArgument("userId") { type = NavType.IntType },
                )
            ) {
                MeasurementFormScreen(
                    sharedViewModel = sharedViewModel,
                    onClose = onBack,
                    onDeleted = { if (!navController.popBackStack(Routes.MEASUREMENT, inclusive = true)) onBack() },
                )
            }
            composable(Routes.MEASUREMENT_TYPE_DETAIL, idArguments) { entry ->
                MeasurementTypeDetailScreen(entry.idArgument, navController, sharedViewModel, settingsViewModel, onBack)
            }
            composable(Routes.MEASUREMENT_TYPE_FORMULA, idArguments) { entry ->
                MeasurementTypeFormulaScreen(entry.idArgument, sharedViewModel, settingsViewModel, onBack)
            }
            composable(Routes.MEASUREMENT_TYPE_EVALUATION, idArguments) { entry ->
                MeasurementTypeEvaluationScreen(entry.idArgument, sharedViewModel, settingsViewModel, onBack)
            }
            composable(Routes.SCALE_SEARCH) {
                ScaleSearchScreen(bluetoothViewModel, onBack, onChosen = {
                    // The settings of the new scale replace the search, also when it was started from those of the old one.
                    navController.popBackStack(Routes.SCALE_SEARCH, inclusive = true)
                    navController.navigate(Routes.SCALE_SETTINGS) { launchSingleTop = true }
                })
            }
            composable(Routes.WEIGHING) {
                WeighingScreen(
                    sharedViewModel = sharedViewModel,
                    bluetoothViewModel = bluetoothViewModel,
                    onClose = { navController.popBackStack(Routes.WEIGHING, inclusive = true) },
                    onOpenSettings = { navController.navigate(Routes.SCALE_SETTINGS) },
                )
            }
            composable(Routes.WEIGHED) { entry ->
                val ids = entry.arguments?.getString("ids").orEmpty().split(",").mapNotNull { it.toIntOrNull() }
                WeighedScreen(ids, sharedViewModel, onBack)
            }
        }
}

/** The "id" argument of a route, -1 for something new. */
private val NavBackStackEntry.idArgument: Int get() = arguments?.getInt("id") ?: -1

@Composable
private fun LegacyPage(sharedViewModel: SharedViewModel, onBack: (() -> Unit)?, content: @Composable () -> Unit) {
    remember { sharedViewModel.setTopBarActions(emptyList()) }
    val title by sharedViewModel.topBarTitle.collectAsState()
    val actions by sharedViewModel.topBarActions.collectAsState()
    val context = LocalContext.current
    AppPage(
        title = (title as? Int)?.let { stringResource(it) } ?: title.toString(),
        onBack = onBack?.let { rememberBackAction() },
        actions = {
            actions.forEach { action ->
                val description = action.contentDescription ?: action.contentDescriptionResId?.let { context.getString(it) }
                HeaderAction(action.icon, description.orEmpty()) { action.onClick() }
            }
        },
    ) { content() }
}

private val fade = tween<Float>(durationMillis = 220)
private val slide = tween<IntOffset>(durationMillis = 220)

private fun isSubPage(entry: NavBackStackEntry) = entry.destination.route !in Routes.mainRoutes

/** Settings categories listed on the settings screen. */
private val settingsCategoryRoutes = listOf(
    Routes.REMINDER_SETTINGS,
    Routes.APPEARANCE_SETTINGS,
    Routes.LANGUAGE_SETTINGS,
    Routes.MEASUREMENT_TYPES,
    Routes.SCALE_SETTINGS,
    Routes.DATA_MANAGEMENT_SETTINGS,
    Routes.ABOUT_SETTINGS,
)

/** @param onBack null when the page stands beside the settings list. */
@Composable
private fun SettingsCategoryScreen(
    route: String,
    navController: NavHostController,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    bluetoothViewModel: BluetoothViewModel,
    onBack: (() -> Unit)?,
) {
    when (route) {
        Routes.REMINDER_SETTINGS -> ReminderScreen(sharedViewModel, settingsViewModel, onBack)
        Routes.APPEARANCE_SETTINGS -> AppearanceScreen(sharedViewModel, onBack)
        Routes.LANGUAGE_SETTINGS -> LanguageScreen(sharedViewModel, onBack)
        Routes.MEASUREMENT_TYPES -> MeasurementTypeSettingsScreen(
            sharedViewModel = sharedViewModel,
            settingsViewModel = settingsViewModel,
            onBack = onBack,
            onOpenType = { navController.navigate(Routes.measurementTypeDetail(it)) },
        )
        Routes.SCALE_SETTINGS -> ScaleSettingsScreen(
            sharedViewModel = sharedViewModel,
            bluetoothViewModel = bluetoothViewModel,
            onBack = onBack,
            onSearch = { navController.navigate(Routes.SCALE_SEARCH) },
            onWeigh = { if (!navController.popBackStack(Routes.WEIGHING, inclusive = false)) navController.navigate(Routes.WEIGHING) },
            onRemoved = { if (!navController.popBackStack(Routes.WEIGHING, inclusive = true)) onBack?.invoke() },
        )
        Routes.DATA_MANAGEMENT_SETTINGS -> LegacyPage(sharedViewModel, onBack) { DataManagementSettingsScreen(settingsViewModel = settingsViewModel) }
        Routes.ABOUT_SETTINGS -> AboutScreen(sharedViewModel, onBack)
    }
}

/**
 * M3 list-detail layout: once the window has room for two panes the item opened in [list] shows
 * beside it, starting with [defaultKey]; on a single pane it opens [detailRoute] full screen.
 * Keys are strings so the selection survives folding and rotation.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun ListDetailRoute(
    navController: NavHostController,
    defaultKey: String,
    detailRoute: (key: String) -> String,
    list: @Composable (openedKey: String?, openDetail: (String) -> Unit) -> Unit,
    detail: @Composable (key: String) -> Unit,
) {
    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2())
    val twoPane = directive.maxHorizontalPartitions > 1
    // Only set once the user opened an item, so folding doesn't jump into the default one.
    var openedKey by rememberSaveable { mutableStateOf<String?>(null) }

    // Shrinking to a single pane (folding, rotating) keeps the opened item on its full-screen route.
    LaunchedEffect(twoPane) {
        val key = openedKey
        if (!twoPane && key != null) {
            openedKey = null
            navController.navigate(detailRoute(key))
        }
    }

    ListDetailPaneScaffold(
        directive = directive,
        value = calculateThreePaneScaffoldValue(
            maxHorizontalPartitions = directive.maxHorizontalPartitions,
            adaptStrategies = ListDetailPaneScaffoldDefaults.adaptStrategies(),
            currentDestination = ThreePaneScaffoldDestinationItem<Nothing>(
                if (twoPane) ListDetailPaneScaffoldRole.Detail else ListDetailPaneScaffoldRole.List
            )
        ),
        listPane = {
            AnimatedPane {
                list(if (twoPane) openedKey ?: defaultKey else null) { key ->
                    if (twoPane) openedKey = key else navController.navigate(detailRoute(key))
                }
            }
        },
        detailPane = {
            AnimatedPane {
                val paneKey = openedKey ?: defaultKey
                key(paneKey) { detail(paneKey) }
            }
        }
    )
}

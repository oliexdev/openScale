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
package com.health.openscale.ui.screen.graph

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.ui.screen.components.ConnectedChoiceRow
import com.health.openscale.ui.screen.settings.BluetoothViewModel
import com.health.openscale.ui.screen.statistics.StatisticsScreen
import com.health.openscale.ui.shared.SharedViewModel

/** How the values develop: the interactive chart, or the statistics of every measurement type. */
@Composable
fun TrendsScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
) {
    var showStatistics by rememberSaveable { mutableStateOf(false) }
    Column {
        ConnectedChoiceRow(
            options = listOf(
                false to stringResource(R.string.route_title_graph),
                true to stringResource(R.string.route_title_statistics),
            ),
            selected = showStatistics,
            onSelect = { showStatistics = it },
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (showStatistics) StatisticsScreen(navController, sharedViewModel, bluetoothViewModel)
        else GraphScreen(navController, sharedViewModel, bluetoothViewModel)
    }
}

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

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.ui.graphics.vector.ImageVector
import com.health.openscale.R

object Routes {
    // Main screens
    const val OVERVIEW = "overview"
    const val TABLE = "table"
    const val INSIGHTS = "insights"
    const val SETTINGS = "settings"

    /** Destinations of the bottom bar and the rail, in that order. */
    val mainRoutes = listOf(OVERVIEW, TABLE, INSIGHTS, SETTINGS)

    const val MEASUREMENT = "measurement/{id}"
    const val MEASUREMENT_FORM = "measurementForm?measurementId={measurementId}&userId={userId}"

    // Sub-pages (Settings Subgraph)
    const val APPEARANCE_SETTINGS = "settings/appearance"
    const val LANGUAGE_SETTINGS = "settings/language"
    const val REMINDER_SETTINGS = "settings/reminder"
    const val USER_DETAIL = "settings/user?id={id}"
    const val MEASUREMENT_TYPES = "settings/types"
    const val MEASUREMENT_TYPE_DETAIL = "settings/type?id={id}"
    const val MEASUREMENT_TYPE_FORMULA = "settings/type/{id}/formula"
    const val MEASUREMENT_TYPE_EVALUATION = "settings/type/{id}/evaluation"
    const val SCALE_SETTINGS = "settings/scale"
    const val DATA_MANAGEMENT_SETTINGS = "settings/dataManagement"
    const val BACKUP_SETTINGS = "settings/backup"
    const val ABOUT_SETTINGS = "settings/about"
    const val TABLE_DRILLDOWN = "table_drilldown?start={start}&end={end}"
    const val REPORT = "report"
    const val SCALE_SEARCH = "scale/search"
    const val WEIGHING = "scale/weighing"
    const val WEIGHED = "scale/weighed/{ids}"
    const val HISTORY = "history?type={type}&start={start}&end={end}"

    // Routes with parameters
    /** @param userId null for a new user. */
    fun userDetail(userId: Int?) = "settings/user?id=${userId ?: -1}"

    /** @param typeId null for a new type. */
    fun measurementTypeDetail(typeId: Int?) = "settings/type?id=${typeId ?: -1}"
    fun measurementTypeFormula(typeId: Int) = "settings/type/$typeId/formula"
    fun measurementTypeEvaluation(typeId: Int) = "settings/type/$typeId/evaluation"

    fun measurement(id: Int) = "measurement/$id"

    /** @param measurementId null for a new measurement. */
    fun measurementForm(measurementId: Int?, userId: Int) =
        "measurementForm?measurementId=${measurementId ?: -1}&userId=$userId"

    /** The measurements a scale has just sent. */
    fun weighed(measurementIds: List<Int>) = "scale/weighed/${measurementIds.joinToString(",")}"

    /** @param startMillis with [endMillis] (both inclusive) a fixed period instead of the saved time range. */
    fun history(typeId: Int, startMillis: Long = -1, endMillis: Long = -1) =
        "history?type=$typeId&start=$startMillis&end=$endMillis"

    /**
     * Returns the navigation route for the table drill-down screen,
     * showing raw measurements for a specific aggregated time period.
     *
     * @param startMillis Start of the period (inclusive), in epoch milliseconds.
     * @param endMillis End of the period (exclusive), in epoch milliseconds.
     */
    fun tableDrillDown(startMillis: Long, endMillis: Long) =
        "table_drilldown?start=$startMillis&end=$endMillis"

    @StringRes
    fun mainTitle(route: String): Int = when (route) {
        OVERVIEW -> R.string.route_title_overview
        TABLE -> R.string.route_title_table
        INSIGHTS -> R.string.route_title_insights
        SETTINGS -> R.string.route_title_settings
        else -> error("Not a main destination: $route")
    }

    fun mainIcon(route: String, selected: Boolean): ImageVector = when (route) {
        OVERVIEW -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
        TABLE -> if (selected) Icons.Filled.TableChart else Icons.Outlined.TableChart
        INSIGHTS -> if (selected) Icons.Filled.Lightbulb else Icons.Outlined.Lightbulb
        SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
        else -> error("Not a main destination: $route")
    }
}

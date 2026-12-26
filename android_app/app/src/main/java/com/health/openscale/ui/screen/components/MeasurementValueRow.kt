/*
 * openScale
 * Copyright (C) 2026 olie.xdev <olie.xdeveloper@googlemail.com>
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
package com.health.openscale.ui.screen.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.model.MeasurementValueWithType
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.MeasurementImageThumbnail
import com.health.openscale.ui.components.RoundMeasurementIcon
import com.health.openscale.ui.screen.dialog.highlightTags
import com.health.openscale.ui.shared.SharedViewModel.ValueCheck
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The round, coloured icon of a type, as it leads every row. */
@Composable
fun TypeIcon(type: MeasurementType, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    RoundMeasurementIcon(
        icon = type.icon.resource,
        size = size - 18.dp,
        backgroundTint = Color(type.color),
        modifier = modifier,
    )
}

/** The value as text; photos have none. */
fun MeasurementValueWithType.displayText(computed: Boolean = false): String {
    number?.let { return LocaleUtils.formatMeasurement(it, type.unit, computed) }
    return when (type.inputType) {
        InputFieldType.TEXT -> value.textValue
        InputFieldType.DATE -> value.dateValue?.let {
            LocaleUtils.toLocalDate(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        }
        InputFieldType.TIME -> value.dateValue?.let(LocaleUtils::formatTime)
        else -> null
    }.orEmpty()
}

/** Longer texts do not fit beside the name of their type and go below it. */
private const val MAX_INLINE_TEXT = 14

/**
 * One value of a measurement as a row of a [RowGroup].
 *
 * @param supporting second line, usually the change; long texts take its place.
 * @param onPhotoClick opens a photo in full size.
 */
@Composable
fun MeasurementValueRow(
    value: MeasurementValueWithType,
    check: ValueCheck?,
    imageFile: (String?) -> File?,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    onClick: (() -> Unit)? = null,
    onPhotoClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val name = value.type.getDisplayName(LocalContext.current)
    val text = value.displayText()
    val isLongText = value.number == null && text.length > MAX_INLINE_TEXT
    val isPhoto = value.type.inputType == InputFieldType.IMAGE
    GroupRow(modifier = modifier, onClick = if (isPhoto) onPhotoClick else onClick) {
        TypeIcon(value.type)
        if (isLongText) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = highlightTags(text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            RowLabel(name, supporting)
        }
        when {
            isPhoto -> MeasurementImageThumbnail(
                file = imageFile(value.value.textValue),
                contentDescription = stringResource(R.string.content_desc_photo, name),
            )
            !isLongText -> ValueWithMark(text, check)
        }
        trailing?.invoke(this)
    }
}

/** A value and the mark for its evaluation behind it; without a mark the space stays, so values line up. */
@Composable
fun ValueWithMark(
    text: String,
    check: ValueCheck?,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
    markSize: Dp = 10.dp,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = style, maxLines = 1)
        ValueMark(check, markSize)
    }
}

@Composable
fun ValueMark(check: ValueCheck?, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        when {
            check == null -> Unit
            check.missedRange == null -> EvaluationDot(check.state, size = size)
            else -> Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = stringResource(R.string.eval_out_of_plausible_range, check.missedRange),
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.requiredSize(size + 4.dp),
            )
        }
    }
}

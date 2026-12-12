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
package com.health.openscale.ui.screen.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.health.openscale.R
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.usecase.MeasurementQueryUseCases
import com.health.openscale.ui.components.RoundMeasurementIcon

@Composable
fun TextInputDialog(
    title: String,
    initialValue: String,
    measurementIcon: MeasurementTypeIcon,
    iconBackgroundColor: Color,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    tagSuggestions: List<Pair<String, Int>> = emptyList(),
) {
    var value by remember { mutableStateOf(TextFieldValue(initialValue, TextRange(initialValue.length))) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onConfirm(value.text)
                onDismiss()
            }) { Text(stringResource(R.string.dialog_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_button)) }
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundMeasurementIcon(
                    icon = measurementIcon.resource,
                    backgroundTint = iconBackgroundColor,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(text = title, style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(stringResource(R.string.dialog_title_input_text)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (tagSuggestions.isNotEmpty()) {
                    val used = MeasurementQueryUseCases.tagsIn(value.text).map { it.lowercase() }.toSet()
                    val countColor = MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                    ) {
                        // Alternating rows keep the most used tags leftmost.
                        for (row in 0..1) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                tagSuggestions.filterIndexed { i, _ -> i % 2 == row }.forEach { (tag, count) ->
                                    FilterChip(
                                        selected = tag.lowercase() in used,
                                        onClick = {
                                            val text = MeasurementQueryUseCases.toggleTag(value.text, tag)
                                            value = TextFieldValue(text, TextRange(text.length))
                                        },
                                        label = {
                                            Text(buildAnnotatedString {
                                                append(tag)
                                                if (count > 0) withStyle(SpanStyle(color = countColor)) { append(" ($count)") }
                                            })
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    )
}

/** [text] with its `#tags` drawn in the primary color. */
@Composable
fun highlightTags(text: String): AnnotatedString {
    val color = MaterialTheme.colorScheme.primary
    return remember(text, color) {
        buildAnnotatedString {
            append(text)
            MeasurementQueryUseCases.TAG_REGEX.findAll(text).forEach {
                addStyle(SpanStyle(color = color), it.range.first, it.range.last + 1)
            }
        }
    }
}

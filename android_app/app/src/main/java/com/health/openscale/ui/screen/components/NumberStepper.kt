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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.dialog.NumberInputDialog
import kotlinx.coroutines.delay

/** Room for the number and its unit between the buttons of a [NumberStepper]. */
val StepperValueWidth = 96.dp

private val UnitWidth = 36.dp

/**
 * Pill with a number to type in, or to change step by step; holding a button keeps it going.
 *
 * @param label what the number is, for screen readers.
 * @param muted for a number that nobody entered yet.
 * @param isLarge for a sheet that is about this number only.
 * @param onUnitClick for a unit that can be switched.
 * @param onTextClick opens another editor instead of the keyboard (stones and pounds).
 */
@Composable
fun NumberStepper(
    text: String,
    unit: String,
    label: String,
    onTextChange: (String) -> Unit,
    onStep: (up: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isInteger: Boolean = false,
    isError: Boolean = false,
    muted: Boolean = false,
    isLarge: Boolean = false,
    onUnitClick: (() -> Unit)? = null,
    unitClickLabel: String? = null,
    onTextClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val widthScale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    val textStyle = (if (isLarge) MaterialTheme.typography.displaySmall else MaterialTheme.typography.bodyLarge).copy(
        color = if (muted) colors.onSurfaceVariant else colors.onSurface,
        fontWeight = if (isLarge) null else FontWeight.Medium,
    )
    Row(
        modifier = if (isLarge) modifier.fillMaxWidth() else modifier
            .clip(CircleShape)
            .background(colors.surface)
            .border(2.dp, if (isError) colors.error else Color.Transparent, CircleShape)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(Icons.Default.Remove, stringResource(R.string.content_desc_decrease_value, label), isLarge) { onStep(false) }
        Row(
            modifier = if (isLarge) Modifier.weight(1f) else Modifier.width(StepperValueWidth * widthScale),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onTextClick != null) {
                Text(
                    text = text,
                    style = textStyle.copy(textAlign = TextAlign.Center),
                    maxLines = 1,
                    modifier = Modifier.weight(1f).clickable(onClick = onTextClick).padding(vertical = 12.dp),
                )
            } else {
                NumberInput(
                    text, label, textStyle.copy(textAlign = if (isLarge) TextAlign.Start else TextAlign.End), isInteger, onTextChange,
                    if (isLarge) Modifier.width(IntrinsicSize.Min).widthIn(min = 32.dp) else Modifier.weight(1f),
                )
                Text(
                    text = unit,
                    style = if (isLarge) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                    color = if (onUnitClick != null) colors.primary else colors.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier
                        .then(if (onUnitClick != null) Modifier.clip(CircleShape).clickable(onClickLabel = unitClickLabel, onClick = onUnitClick) else Modifier)
                        .then(if (isLarge) Modifier else Modifier.width(UnitWidth * widthScale))
                        .padding(start = 4.dp, top = 12.dp, bottom = 12.dp),
                )
            }
        }
        StepButton(Icons.Default.Add, stringResource(R.string.content_desc_increase_value, label), isLarge) { onStep(true) }
    }
}

/** [NumberStepper] for a value of [type]; [text] is as [LocaleUtils.numberInput] writes it. */
@Composable
fun NumberStepper(
    type: MeasurementType,
    text: String,
    onTextChange: (String) -> Unit,
    onStep: (up: Boolean) -> Unit,
    isError: Boolean = false,
    muted: Boolean = false,
    isLarge: Boolean = false,
) {
    val name = type.getDisplayName(LocalContext.current)
    val isStones = type.unit == UnitType.ST
    var isDialogOpen by rememberSaveable { mutableStateOf(false) }
    NumberStepper(
        text = if (isStones) LocaleUtils.parseNumber(text)?.let { LocaleUtils.formatMeasurement(it, type.unit) } ?: "–" else text,
        unit = type.unit.displayName,
        label = name,
        onTextChange = onTextChange,
        onStep = onStep,
        isInteger = type.inputType == InputFieldType.INT,
        isError = isError,
        muted = muted,
        isLarge = isLarge,
        onTextClick = if (isStones) ({ isDialogOpen = true }) else null,
    )
    if (isDialogOpen) {
        NumberInputDialog(
            title = stringResource(R.string.dialog_title_edit_value, name),
            initialValue = LocaleUtils.parseNumber(text)?.toString().orEmpty(),
            inputType = type.inputType,
            unit = type.unit,
            measurementIcon = type.icon,
            iconBackgroundColor = Color(type.color),
            onDismiss = { isDialogOpen = false },
            onConfirm = {
                onTextChange(it)
                isDialogOpen = false
            },
        )
    }
}

@Composable
private fun NumberInput(
    text: String,
    label: String,
    style: TextStyle,
    isInteger: Boolean,
    onTextChange: (String) -> Unit,
    modifier: Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    var field by remember { mutableStateOf(TextFieldValue(text)) }
    if (field.text != text) field = TextFieldValue(text, TextRange(text.length))

    // Typing replaces the number.
    LaunchedEffect(isFocused) { if (isFocused) field = field.copy(selection = TextRange(0, field.text.length)) }

    BasicTextField(
        value = field,
        onValueChange = { new ->
            field = new.copy(text = new.text.filter { it.isDigit() || !isInteger && it in ".,\u066B" })
            if (field.text != text) onTextChange(field.text)
        },
        textStyle = style,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (isInteger) KeyboardType.Number else KeyboardType.Decimal,
            imeAction = ImeAction.Next,
        ),
        interactionSource = interactionSource,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier.semantics { contentDescription = label },
    )
}

@Composable
private fun StepButton(icon: ImageVector, description: String, isLarge: Boolean, onStep: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val currentStep by rememberUpdatedState(onStep)
    var isRepeating by remember { mutableStateOf(false) }
    LaunchedEffect(isPressed) {
        if (!isPressed) return@LaunchedEffect
        isRepeating = false
        delay(450)
        isRepeating = true
        while (true) {
            currentStep()
            delay(70)
        }
    }
    val onClick = { if (!isRepeating) onStep() }
    if (isLarge) {
        FilledTonalIconButton(onClick, Modifier.size(56.dp), interactionSource = interactionSource) { Icon(icon, contentDescription = description) }
    } else {
        IconButton(onClick, interactionSource = interactionSource) {
            Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** The number in [text] one step up or down, as fine as people note the [unit]; never below zero. */
fun steppedNumber(text: String, unit: UnitType, isInteger: Boolean, up: Boolean, decimalStep: Float = 0.1f): String {
    val current = LocaleUtils.parseNumber(text) ?: 0f
    val direction = if (up) 1 else -1
    if (isInteger) return (current.toInt() + direction).coerceAtLeast(0).toString()
    val next = when (unit) {
        UnitType.ST -> {
            val (stones, pounds) = ConverterUtils.decimalStToStLb(current.toDouble())
            ConverterUtils.stLbToStDecimal(stones, pounds + direction).toFloat()
        }
        UnitType.CM -> current + direction * 0.5f
        UnitType.KCAL -> current + direction * 10f
        else -> current + direction * decimalStep
    }
    return LocaleUtils.numberInput(next.coerceAtLeast(0f), unit)
}

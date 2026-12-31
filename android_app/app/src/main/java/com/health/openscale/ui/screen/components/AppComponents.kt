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

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.window.core.layout.WindowSizeClass
import com.health.openscale.BuildConfig
import com.health.openscale.R
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.User
import com.health.openscale.core.data.UserIcon
import com.health.openscale.ui.components.MeasurementIcon
import com.health.openscale.ui.theme.evaluation

/** Side margin of every page. */
val PagePadding = 24.dp

/** Reading width of forms and lists; wider windows centre them. */
val PageMaxWidth = 560.dp

private val GroupRadius = 20.dp
private val RowRadius = 4.dp
private val RowGap = 2.dp
private val RowMinHeight = 64.dp

/** How many pages or columns the window has room for. */
enum class WindowLayout { SINGLE, TWO_COLUMNS, TWO_PANES }

@Composable
fun windowLayout(): WindowLayout {
    val size = currentWindowAdaptiveInfoV2().windowSizeClass
    return when {
        size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> WindowLayout.TWO_PANES
        size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> WindowLayout.TWO_COLUMNS
        else -> WindowLayout.SINGLE
    }
}

/**
 * Frame of a page: its own header above its content. The header belongs to the page and not to the
 * app shell, so two pages can stand side by side on wide windows.
 *
 * @param onTitleClick for a subtitle that can be changed.
 * @param onBack shows the back arrow; leave it null for main destinations and side panes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPage(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    closeInsteadOfBack: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column(
                    Modifier
                        .then(if (onTitleClick != null) Modifier.clip(RoundedCornerShape(RowRadius)).clickable(onClick = onTitleClick) else Modifier)
                        .padding(start = if (onBack == null) PagePadding - 16.dp else 0.dp)
                ) {
                    Text(
                        text = title,
                        fontSize = 20.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    subtitle?.invoke()
                }
            },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        if (closeInsteadOfBack) {
                            Icon(Icons.Default.Close, stringResource(R.string.cancel_button))
                        } else {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.content_desc_back))
                        }
                    }
                }
            },
            actions = {
                actions()
                Spacer(Modifier.size(8.dp))
            },
            expandedHeight = 72.dp,
        )
        Column(Modifier.weight(1f).fillMaxWidth().imePadding(), content = content)
    }
}

/** Back through the dispatcher, so a page can hold it up with a BackHandler (unsaved changes). */
@Composable
fun rememberBackAction(): () -> Unit {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    return { dispatcher?.onBackPressed() }
}

@Composable
fun HeaderSubtitle(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Scrolling page body with the common margins, centred on wide windows. */
@Composable
fun PageColumn(
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = PageMaxWidth)
                .fillMaxWidth()
                .padding(PaddingValues(start = PagePadding, end = PagePadding, top = 8.dp, bottom = 32.dp)),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, style: SectionTitleStyle = SectionTitleStyle.SMALL) {
    Text(
        text = text,
        style = when (style) {
            SectionTitleStyle.SMALL -> MaterialTheme.typography.titleMedium
            SectionTitleStyle.LARGE -> MaterialTheme.typography.titleLarge
            SectionTitleStyle.HEADLINE -> MaterialTheme.typography.headlineMedium
        },
        fontWeight = FontWeight.Medium,
        modifier = modifier.semantics { heading() },
    )
}

enum class SectionTitleStyle { SMALL, LARGE, HEADLINE }

/** Rows that belong together; the group rounds the outer corners, whatever rows it holds. */
@Composable
fun RowGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(GroupRadius)).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(RowGap),
        content = content,
    )
}

/** The same look for rows of a lazy list, which has no common parent to round. */
fun groupedRowShape(index: Int, count: Int): Shape {
    val top = if (index == 0) GroupRadius else RowRadius
    val bottom = if (index == count - 1) GroupRadius else RowRadius
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

val GroupedRowSpacing = Arrangement.spacedBy(RowGap)

/** One row of a [RowGroup] with free content. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupRow(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(RowRadius),
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer
    )
    Surface(shape = shape, color = container, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .then(
                    if (onClick == null) Modifier
                    else Modifier.combinedClickable(
                        onClick = onClick,
                        onClickLabel = onClickLabel,
                        onLongClick = onLongClick,
                    )
                )
                .heightIn(min = RowMinHeight)
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

/** Title with an optional second line; takes the free width of a [GroupRow]. */
@Composable
fun RowScope.RowLabel(
    title: String,
    supporting: String? = null,
    color: Color = Color.Unspecified,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge.copy(hyphens = Hyphens.Auto), color = color)
        if (!supporting.isNullOrEmpty()) {
            Text(supporting, style = MaterialTheme.typography.bodyMedium, color = supportingColor)
        }
    }
}

/** A row to enter something: the control stands beside the label, with large letters below it. */
@Composable
fun ControlRow(
    title: String,
    supporting: String? = null,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    leading: (@Composable () -> Unit)? = null,
    control: @Composable () -> Unit,
) {
    GroupRow(contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp)) {
        leading?.invoke()
        if (LocalDensity.current.fontScale <= MaxFontScaleBesideLabel) {
            RowLabel(title, supporting, supportingColor = supportingColor)
            control()
        } else {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row { RowLabel(title, supporting, supportingColor = supportingColor) }
                Box(Modifier.align(Alignment.End)) { control() }
            }
        }
    }
}

private const val MaxFontScaleBesideLabel = 1.1f

/** The usual settings row: label, current value, tap to change. */
@Composable
fun ValueRow(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    supporting: String? = null,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    destructive: Boolean = false,
    selected: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    GroupRow(modifier = modifier, selected = selected, onClick = onClick) {
        leading?.invoke()
        RowLabel(
            title = title,
            supporting = supporting,
            color = if (destructive) MaterialTheme.colorScheme.error else Color.Unspecified,
            supportingColor = supportingColor,
        )
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp),
            )
        }
        trailing?.invoke()
    }
}

/** One of several alternatives, for lists that stay open while choosing. */
@Composable
fun RadioRow(title: String, selected: Boolean, onClick: () -> Unit, supporting: String? = null, value: String? = null) {
    ValueRow(
        title = title,
        supporting = supporting,
        value = value,
        leading = { RadioButton(selected = selected, onClick = null) },
        onClick = onClick,
        modifier = Modifier.semantics {
            this.selected = selected
            role = Role.RadioButton
        },
    )
}

/** Text field in the shape of the other controls. */
@Composable
fun PillTextField(
    text: String,
    onTextChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Unspecified,
    textAlign: TextAlign = TextAlign.Unspecified,
    isError: Boolean = false,
) {
    BasicTextField(
        value = text,
        onValueChange = onTextChange,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, textAlign = textAlign),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        singleLine = true,
        decorationBox = { field ->
            if (text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            field()
        },
        modifier = modifier
            .semantics { contentDescription = label }
            .height(48.dp)
            .background(containerColor, CircleShape)
            .then(if (isError) Modifier.border(2.dp, MaterialTheme.colorScheme.error, CircleShape) else Modifier)
            .padding(horizontal = 16.dp)
            .wrapContentHeight(),
    )
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    GroupRow(
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        )
    ) {
        leading?.invoke()
        RowLabel(title, supporting, supportingColor = supportingColor)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** A few alternatives side by side, exactly one of them active. */
@Composable
fun <T> SegmentedChoice(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .selectableGroup()
    ) {
        options.forEach { option ->
            val active = option == selected
            val text = label(option)
            val container by animateColorAsState(
                if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
            )
            Box(
                modifier = Modifier
                    // Long words get more room, so that all of them fit into one line.
                    .weight(text.length + 4f)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(container)
                    .selectable(selected = active, role = Role.RadioButton, onClick = { onSelect(option) })
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize),
                    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The one main action of a page or sheet. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(56.dp),
        colors = if (destructive) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ) else ButtonDefaults.buttonColors(),
    ) {
        Text(text, fontSize = 16.sp)
    }
}

/** Buttons that stay at the lower end of a page, below its scrolling content. */
@Composable
fun ColumnScope.PageButtons(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .widthIn(max = PageMaxWidth)
            .padding(horizontal = PagePadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** The second choice next to a [PrimaryButton], or an action that merely belongs to a section. */
@Composable
fun TonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().height(56.dp)) {
        if (icon != null) {
            Icon(icon, contentDescription = null)
            Spacer(Modifier.size(8.dp))
        }
        Text(text, fontSize = 16.sp)
    }
}

/**
 * Bottom sheet with the app's common margins.
 *
 * @param scrollable off for content that brings its own lazy list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(
    title: String?,
    onDismiss: () -> Unit,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(start = PagePadding, end = PagePadding, bottom = 24.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (title != null) SectionTitle(title, style = SectionTitleStyle.LARGE)
            content()
        }
    }
}

/**
 * Edits one text in a sheet.
 *
 * @param error why a text cannot be saved, or null if it can.
 */
@Composable
fun TextSheet(title: String, initialText: String, onDismiss: () -> Unit, onSave: (String) -> Unit, error: @Composable (String) -> String? = { null }) {
    var text by rememberSaveable { mutableStateOf(initialText) }
    val problem = error(text)
    AppSheet(title = title, onDismiss = onDismiss) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
        )
        PrimaryButton(
            text = stringResource(R.string.report_save),
            enabled = text.isNotBlank() && problem == null,
            onClick = {
                onDismiss()
                onSave(text.trim())
            },
        )
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_button)) } },
    )
}

/** Pick one entry of a list; choosing closes the sheet. */
@Composable
fun <T> OptionSheet(
    title: String,
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    label: @Composable (T) -> String,
    supporting: @Composable (T) -> String? = { null },
    leading: (@Composable (T) -> Unit)? = null,
) {
    AppSheet(title = title, onDismiss = onDismiss) {
        RowGroup(Modifier.selectableGroup()) {
            options.forEach { option ->
                val active = option == selected
                ValueRow(
                    title = label(option),
                    supporting = supporting(option),
                    selected = active,
                    leading = leading?.let { { it(option) } },
                    trailing = if (active) { { Icon(Icons.Default.Check, stringResource(R.string.content_desc_selected)) } } else null,
                    onClick = {
                        onDismiss()
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/** Small mark next to a value: inside or outside the normal range. Nothing when there is no range. */
@Composable
fun EvaluationDot(state: EvaluationState, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    val color = MaterialTheme.colorScheme.evaluation(state) ?: return
    val description = stringResource(
        when (state) {
            EvaluationState.LOW -> R.string.evaluation_state_low
            EvaluationState.HIGH -> R.string.evaluation_state_high
            else -> R.string.evaluation_state_normal
        }
    )
    Box(modifier.size(size).clip(CircleShape).background(color).semantics { contentDescription = description })
}

/** The user's picture: the chosen icon, or the first letter of the name as long as none was chosen. */
@Composable
fun UserAvatar(
    name: String,
    icon: UserIcon,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        val initial = name.trim().take(1).uppercase()
        if (icon == UserIcon.IC_DEFAULT && initial.isNotEmpty()) {
            Text(initial, color = contentColor, fontWeight = FontWeight.Medium, fontSize = (size.value * 0.42f).sp)
        } else {
            MeasurementIcon(icon = icon.resource, size = size * 0.6f, tint = contentColor)
        }
    }
}

@Composable
fun UserAvatar(user: User, modifier: Modifier = Modifier, size: Dp = 40.dp) =
    UserAvatar(name = user.name, icon = user.icon, modifier = modifier, size = size)

/** Message in the middle of an otherwise empty page. */
@Composable
fun EmptyMessage(title: String, modifier: Modifier = Modifier, text: String? = null, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (text != null) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) {
            Spacer(Modifier.size(8.dp))
            action()
        }
    }
}

@Composable
fun HeaderAction(icon: ImageVector, description: String, tint: Color = LocalContentColor.current, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, contentDescription = description, tint = tint) }
}

@Composable
fun AppLogo(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(
            when (BuildConfig.BUILD_TYPE) {
                "beta", "oss" -> R.drawable.ic_launcher_beta_foreground
                "debug" -> R.drawable.ic_launcher_dev_foreground
                else -> R.drawable.ic_launcher_foreground
            }
        ),
        contentDescription = stringResource(R.string.app_logo_content_description),
        modifier = modifier,
    )
}

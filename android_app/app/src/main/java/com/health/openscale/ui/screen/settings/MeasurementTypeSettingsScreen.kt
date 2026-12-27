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
package com.health.openscale.ui.screen.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.GroupedRowSpacing
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.PageButtons
import com.health.openscale.ui.screen.components.PageMaxWidth
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.groupedRowShape
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.shared.SharedViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** Where a type shows up: on the overview, only behind "more", or nowhere. */
enum class TypeVisibility(@param:StringRes val labelResId: Int) {
    PINNED(R.string.measurement_type_label_pinned),
    NOT_PINNED(R.string.measurement_type_not_pinned),
    HIDDEN(R.string.measurement_type_hidden),
}

val MeasurementType.visibility: TypeVisibility
    get() = when {
        !isEnabled -> TypeVisibility.HIDDEN
        isPinned -> TypeVisibility.PINNED
        else -> TypeVisibility.NOT_PINNED
    }

fun MeasurementType.with(visibility: TypeVisibility): MeasurementType =
    copy(isEnabled = visibility != TypeVisibility.HIDDEN, isPinned = visibility == TypeVisibility.PINNED)

/** Date, time and user belong to every measurement and have nothing to set up. */
internal val typesWithoutSettings = setOf(MeasurementType.DATE, MeasurementType.TIME, MeasurementType.USER)

/**
 * All types in the order the app shows them. Dragging changes the order, a long press starts
 * selecting several. The weight leads every page, so it stays first and cannot be selected.
 *
 * @param onOpenType opens a type, or an empty form for null.
 */
@Composable
fun MeasurementTypeSettingsScreen(
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: (() -> Unit)?,
    onOpenType: (Int?) -> Unit,
) {
    val types by sharedViewModel.measurementTypes.collectAsStateWithLifecycle()
    // Follows the finger while dragging and is stored when the row is dropped.
    var rows by remember(types) {
        mutableStateOf(
            types.filter { !it.isInternal && it.key !in typesWithoutSettings }
                .sortedWith(compareBy({ !it.isWeight }, { it.displayOrder }))
        )
    }
    var selectedIds by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    val selected = rows.filter { it.id in selectedIds }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        if (!rows[to.index].isWeight) rows = rows.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }

    BackHandler(enabled = selected.isNotEmpty()) { selectedIds = emptyList() }

    AppPage(
        title = if (selected.isEmpty()) stringResource(R.string.measurement_type_settings_title)
        else stringResource(R.string.items_selected_count, selected.size),
        onBack = if (selected.isEmpty()) onBack else ({ selectedIds = emptyList() }),
        closeInsteadOfBack = selected.isNotEmpty(),
        actions = {
            if (selected.isNotEmpty()) SelectionActions(selected, settingsViewModel, onDone = { selectedIds = emptyList() })
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = PagePadding, end = PagePadding, top = 8.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = GroupedRowSpacing,
        ) {
            itemsIndexed(rows, key = { _, type -> type.id }) { index, type ->
                ReorderableItem(reorderState, key = type.id, modifier = Modifier.widthIn(max = PageMaxWidth - PagePadding * 2)) { isDragging ->
                    val toggle = { selectedIds = if (type.id in selectedIds) selectedIds - type.id else selectedIds + type.id }
                    TypeRow(
                        type = type,
                        shape = groupedRowShape(index, rows.size),
                        isSelected = type.id in selectedIds,
                        isDragging = isDragging,
                        onClick = {
                            if (selected.isEmpty()) onOpenType(type.id) else if (!type.isWeight) toggle()
                        },
                        onLongClick = toggle.takeUnless { type.isWeight },
                        handle = {
                            if (!type.isWeight && selected.isEmpty()) {
                                IconButton(
                                    onClick = {},
                                    modifier = Modifier.draggableHandle(
                                        onDragStopped = {
                                            val order = rows.map { it.id }
                                            settingsViewModel.editMeasurementTypes(rows) { it.copy(displayOrder = order.indexOf(it.id)) }
                                        }
                                    ),
                                ) {
                                    Icon(Icons.Default.DragHandle, stringResource(R.string.content_desc_drag_handle_sort))
                                }
                            }
                        },
                    )
                }
            }
        }
        if (selected.isEmpty()) {
            PageButtons { PrimaryButton(stringResource(R.string.measurement_type_detail_title_add), { onOpenType(null) }) }
        }
    }
}

private val MeasurementType.isWeight: Boolean get() = key == MeasurementType.WEIGHT

@Composable
private fun SelectionActions(selected: List<MeasurementType>, settingsViewModel: SettingsViewModel, onDone: () -> Unit) {
    var isDeleteDialogOpen by rememberSaveable { mutableStateOf(false) }

    fun move(to: TypeVisibility) {
        settingsViewModel.editMeasurementTypes(selected) { it.with(to) }
        onDone()
    }

    if (selected.all { it.visibility == TypeVisibility.PINNED }) {
        HeaderAction(Icons.Filled.PushPin, stringResource(R.string.measurement_type_unpin)) { move(TypeVisibility.NOT_PINNED) }
    } else {
        HeaderAction(Icons.Outlined.PushPin, stringResource(R.string.measurement_type_pin)) { move(TypeVisibility.PINNED) }
    }
    if (selected.all { it.visibility == TypeVisibility.HIDDEN }) {
        HeaderAction(Icons.Outlined.Visibility, stringResource(R.string.measurement_type_show)) { move(TypeVisibility.NOT_PINNED) }
    } else {
        HeaderAction(Icons.Outlined.VisibilityOff, stringResource(R.string.measurement_type_hide)) { move(TypeVisibility.HIDDEN) }
    }
    if (selected.none { it.isBuiltIn() }) {
        HeaderAction(Icons.Outlined.Delete, stringResource(R.string.content_desc_delete_type)) { isDeleteDialogOpen = true }
    }
    if (isDeleteDialogOpen) {
        DeleteTypeDialog(selected, onDismiss = { isDeleteDialogOpen = false }) {
            selected.forEach(settingsViewModel::deleteMeasurementType)
            onDone()
        }
    }
}

/** Asks first, as the values of the types are lost with them. */
@Composable
fun DeleteTypeDialog(types: List<MeasurementType>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val context = LocalContext.current
    DeleteConfirmationDialog(
        onDismissRequest = onDismiss,
        onConfirm = onConfirm,
        title = stringResource(R.string.dialog_title_delete_type),
        text = stringResource(R.string.dialog_text_delete_type, types.joinToString { it.getDisplayName(context) }),
    )
}

private const val HIDDEN_ALPHA = 0.45f

@Composable
private fun TypeRow(
    type: MeasurementType,
    shape: Shape,
    isSelected: Boolean,
    isDragging: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    handle: @Composable () -> Unit,
) {
    GroupRow(
        modifier = Modifier.semantics { selected = isSelected },
        shape = shape,
        selected = isSelected || isDragging,
        onClick = onClick,
        onLongClick = onLongClick,
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
    ) {
        if (isSelected) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
            }
        } else {
            TypeIcon(type, Modifier.alpha(if (type.isEnabled) 1f else HIDDEN_ALPHA))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = type.getDisplayName(LocalContext.current),
                style = MaterialTheme.typography.bodyLarge,
                color = if (type.isEnabled) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                if (type.unit.displayName.isNotEmpty()) {
                    Text(type.unit.displayName, style = MaterialTheme.typography.bodyMedium, color = color)
                }
                when (type.visibility) {
                    TypeVisibility.PINNED -> Mark(Icons.Outlined.PushPin, R.string.measurement_type_label_pinned, MaterialTheme.colorScheme.primary)
                    TypeVisibility.HIDDEN -> Mark(Icons.Outlined.VisibilityOff, R.string.measurement_type_hidden, color)
                    TypeVisibility.NOT_PINNED -> Unit
                }
                if (type.isDerived) Mark(Icons.Default.Functions, R.string.measurement_type_calculated, color)
            }
        }
        handle()
    }
}

@Composable
private fun Mark(icon: ImageVector, @StringRes descriptionResId: Int, tint: Color) =
    Icon(icon, stringResource(descriptionResId), Modifier.size(18.dp), tint)

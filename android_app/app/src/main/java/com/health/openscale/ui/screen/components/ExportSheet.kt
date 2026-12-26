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

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.health.openscale.R
import com.health.openscale.core.data.User
import com.health.openscale.ui.shared.SharedViewModel
import kotlinx.coroutines.launch
import java.io.File

private const val MIME_CSV = "text/csv"
private const val MIME_ZIP = "application/zip"

/**
 * Exports measurements as a file to save or to hand to another app.
 *
 * @param measurementIds what to export; null = everything, for a user picked here.
 */
@Composable
fun ExportSheet(
    sharedViewModel: SharedViewModel,
    onDismiss: () -> Unit,
    measurementIds: List<Int>? = null,
    onExported: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val users by sharedViewModel.allUsers.collectAsState()
    val selectedUser by sharedViewModel.selectedUser.collectAsState()
    var pickedUser by remember { mutableStateOf<User?>(null) }
    var isPickingUser by remember { mutableStateOf(false) }
    var includePhotos by remember { mutableStateOf(false) }
    val user = pickedUser ?: selectedUser ?: return

    val count by produceState(measurementIds?.size, user) {
        if (measurementIds == null) value = sharedViewModel.measurementCount(user.id)
    }
    val hasPhotos by produceState(false, user) { value = sharedViewModel.hasPhotos(user.id, measurementIds) }
    val isZip = includePhotos && hasPhotos

    val finish = {
        onDismiss()
        onExported()
    }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(if (isZip) MIME_ZIP else MIME_CSV)
    ) { uri ->
        if (uri != null) {
            sharedViewModel.performCsvExport(user.id, uri, context.contentResolver, measurementIds, isZip)
            finish()
        }
    }

    if (isPickingUser) {
        OptionSheet(
            title = stringResource(R.string.measurement_type_user),
            options = users,
            selected = user,
            onSelect = { pickedUser = it },
            onDismiss = { isPickingUser = false },
            label = { it.name },
            leading = { UserAvatar(it) },
        )
        return
    }

    AppSheet(title = stringResource(R.string.export_title), onDismiss = onDismiss) {
        RowGroup {
            if (measurementIds == null && users.size > 1) {
                ValueRow(stringResource(R.string.measurement_type_user), value = user.name, onClick = { isPickingUser = true })
            }
            ValueRow(
                title = stringResource(R.string.report_label_measurements),
                value = if (measurementIds == null) stringResource(R.string.export_all_measurements, count ?: 0) else "$count",
            )
            if (hasPhotos) {
                SwitchRow(
                    title = stringResource(R.string.export_with_photos),
                    supporting = stringResource(R.string.export_photos_supporting).takeIf { includePhotos },
                    checked = includePhotos,
                    onCheckedChange = { includePhotos = it },
                )
            }
        }
        val isReady = (count ?: 0) > 0
        PrimaryButton(
            text = stringResource(R.string.report_save),
            enabled = isReady,
            onClick = { saveLauncher.launch(sharedViewModel.exportFileName(isZip)) },
        )
        TonalButton(
            text = stringResource(R.string.report_share_action),
            enabled = isReady,
            onClick = {
                scope.launch {
                    sharedViewModel.exportForSharing(user.id, measurementIds, isZip)?.let { file ->
                        context.shareFile(file, if (isZip) MIME_ZIP else MIME_CSV)
                        finish()
                    }
                }
            },
        )
    }
}

/** Hands [file] to another app; it has to lie in a folder named in `file_paths.xml`. */
fun Context.shareFile(file: File, mimeType: String) {
    val uri = FileProvider.getUriForFile(this, "$packageName.file_provider", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(mimeType)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, null))
}

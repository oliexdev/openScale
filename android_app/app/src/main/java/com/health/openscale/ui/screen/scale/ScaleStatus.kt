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
package com.health.openscale.ui.screen.scale

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.ui.screen.components.AppLogo
import com.health.openscale.ui.screen.components.PageMaxWidth
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.theme.evaluation
import com.health.openscale.ui.theme.warning
import kotlinx.coroutines.launch

enum class ScaleBadge { IDLE, SEARCHING, CONNECTED, BLUETOOTH_OFF }

/** What the scale is doing: a picture, one big line and what to do now; [content] follows below. */
@Composable
fun ColumnScope.ScaleStatus(
    badge: ScaleBadge,
    title: String,
    text: String?,
    error: String? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .align(Alignment.CenterHorizontally)
            .widthIn(max = PageMaxWidth)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = PagePadding, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ScalePicture(badge)
        AnimatedContent(title to text, transitionSpec = { fadeIn() togetherWith fadeOut() }) { (title, text) ->
            Column(
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
                if (text != null) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (error != null) {
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        content()
    }
}

/** The buttons below a [ScaleStatus]. */
@Composable
fun ColumnScope.ScaleStatusButtons(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .widthIn(max = PageMaxWidth)
            .padding(horizontal = PagePadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** openScale's logo stands for the scale; waves go out from it while it is being searched. */
@Composable
private fun ScalePicture(badge: ScaleBadge) {
    val colors = MaterialTheme.colorScheme
    val isIdle = badge == ScaleBadge.IDLE || badge == ScaleBadge.BLUETOOTH_OFF
    val logoAlpha by animateFloatAsState(if (isIdle) 0.45f else 1f)
    val badgeColor by animateColorAsState(
        when (badge) {
            ScaleBadge.IDLE -> colors.outline
            ScaleBadge.SEARCHING -> colors.primary
            ScaleBadge.CONNECTED -> colors.evaluation(EvaluationState.NORMAL) ?: colors.primary
            ScaleBadge.BLUETOOTH_OFF -> colors.warning
        }
    )
    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
        if (badge == ScaleBadge.SEARCHING) Waves(colors.primary, Modifier.matchParentSize())
        Box {
            AppLogo(Modifier.size(160.dp).alpha(logoAlpha))
            Box(
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(44.dp).background(badgeColor, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when (badge) {
                        ScaleBadge.IDLE -> Icons.Default.Bluetooth
                        ScaleBadge.SEARCHING -> Icons.AutoMirrored.Filled.BluetoothSearching
                        ScaleBadge.CONNECTED -> Icons.Default.BluetoothConnected
                        ScaleBadge.BLUETOOTH_OFF -> Icons.Default.BluetoothDisabled
                    },
                    contentDescription = null,
                    tint = colors.surface,
                )
            }
        }
    }
}

@Composable
private fun Waves(color: Color, modifier: Modifier) {
    val progress by rememberInfiniteTransition().animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 3600, easing = LinearEasing)),
    )
    Canvas(modifier) {
        repeat(3) { index ->
            val phase = (progress + index / 3f) % 1f
            drawCircle(
                color = color.copy(alpha = (1f - phase) * 0.5f),
                radius = size.minDimension / 2 * (0.6f + 0.4f * phase),
                style = Stroke(2.dp.toPx()),
            )
        }
    }
}

/** What still keeps openScale from using Bluetooth. */
enum class BluetoothAccess { NOT_ALLOWED, OFF, READY }

private val BluetoothPermissions = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

@Composable
fun rememberBluetoothAccess(bluetoothViewModel: BluetoothViewModel): BluetoothAccess {
    val context = LocalContext.current
    val isOn by bluetoothViewModel.isBluetoothOn.collectAsStateWithLifecycle()
    fun isAllowed() = BluetoothPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    var isAllowed by remember { mutableStateOf(isAllowed()) }
    // Also when coming back from the permission dialog or the system settings.
    LifecycleResumeEffect(Unit) {
        isAllowed = isAllowed()
        onPauseOrDispose {}
    }
    return when {
        !isAllowed -> BluetoothAccess.NOT_ALLOWED // Comes first: switching Bluetooth on needs the permission.
        !isOn -> BluetoothAccess.OFF
        else -> BluetoothAccess.READY
    }
}

/** Page content that asks for whatever is missing in [access]. */
@Composable
fun ColumnScope.BluetoothAccessRequest(access: BluetoothAccess) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val switchOn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val requestPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Android no longer asks after repeated denials; then only its settings help.
        val isBlocked = result.values.any { !it } && BluetoothPermissions.none { activity?.shouldShowRequestPermissionRationale(it) == true }
        if (isBlocked) {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            )
        }
    }
    if (access == BluetoothAccess.OFF) {
        ScaleStatus(ScaleBadge.BLUETOOTH_OFF, stringResource(R.string.bluetooth_disabled_title), text = null)
        ScaleStatusButtons {
            PrimaryButton(stringResource(R.string.enable_bluetooth_button), { switchOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) })
        }
    } else {
        ScaleStatus(
            badge = ScaleBadge.IDLE,
            title = stringResource(R.string.permissions_required_title),
            text = stringResource(R.string.permissions_required_message_bluetooth),
        )
        ScaleStatusButtons {
            PrimaryButton(stringResource(R.string.grant_permissions_button), { requestPermissions.launch(BluetoothPermissions) })
        }
    }
}

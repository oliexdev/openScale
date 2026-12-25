package com.health.openscale.ui.components

import android.R.attr.resource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import com.health.openscale.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.Text
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.Icons
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.health.openscale.core.data.IconResource
import com.health.openscale.core.data.MeasurementTypeIcon

/**
 * Displays a [MeasurementTypeIcon] directly.
 * This is the core component for rendering the icon graphic.
 *
 * @param icon The [MeasurementTypeIcon] enum constant to display.
 * @param modifier [Modifier] to be applied to the Icon composable.
 * @param size The size of the icon graphic.
 * @param tint The tint color for the icon graphic.
 */
@Composable
fun MeasurementIcon(
    icon: IconResource,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current
) {
    when (icon) {
        is IconResource.PainterResource -> {
            Icon(
                painter = painterResource(id = icon.id),
                contentDescription = icon.id.toString(),
                modifier = modifier.size(size),
                tint = tint
            )
        }
        is IconResource.VectorResource -> {
            Icon(
                imageVector = icon.imageVector,
                contentDescription = icon.imageVector.name,
                modifier = modifier.size(size),
                tint = tint
            )
        }
    }
}

/**
 * Displays a [MeasurementTypeIcon] centered within a coloured background, circular by default.
 *
 * @param icon The [MeasurementTypeIcon] enum constant to display.
 * @param modifier [Modifier] to be applied to the outer Box that forms the circle.
 * @param size The size of the actual icon graphic itself (e.g., 24.dp).
 * @param backgroundTint The background color of the circle. Defaults to `MaterialTheme.colorScheme.surfaceVariant`.
 * @param iconTint The tint color for the icon graphic. Defaults to Black.
 * @param shape The shape of the background.
 */
@Composable
fun RoundMeasurementIcon(
    icon: IconResource,
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    backgroundTint : Color = MaterialTheme.colorScheme.surfaceVariant,
    iconTint: Color = Color.Black,
    shape: Shape = CircleShape
) {
    Box(
        modifier = modifier
            .size(size + 18.dp)
            .aspectRatio(1f)
            .clip(shape)
            .background(backgroundTint),
        contentAlignment = Alignment.Center
    ) {
        MeasurementIcon(
            icon = icon,
            size = size,
            tint = iconTint
        )
    }
}

/** Marks a value carried over from the previous measurement; a long press explains it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InheritedValueIcon(modifier: Modifier = Modifier) {
    val hint = stringResource(R.string.inherited_value_hint)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(hint, style = MaterialTheme.typography.labelSmall) } },
        state = rememberTooltipState(),
    ) {
        Icon(
            imageVector = Icons.Outlined.History,
            contentDescription = hint,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.size(14.dp),
        )
    }
}


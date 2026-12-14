package com.peaks.tracker.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peaks.tracker.R
import com.peaks.tracker.data.util.GeoUtils
import com.peaks.tracker.ui.i18n.AppStrings

@Composable
fun DriveSpeedometer(
    speedKmh: Double,
    gpsOk: Boolean,
    degraded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ring = when {
        !gpsOk -> Color(0xFFE53935)
        degraded -> Color(0xFFF9A825)
        else -> Color(0xFF43A047)
    }
    val shown = if (gpsOk) speedKmh.coerceAtLeast(0.0) else 0.0
    Box(
        modifier = modifier
            .shadow(12.dp, CircleShape)
            .size(118.dp)
            .clip(CircleShape)
            .background(Color(0xF2141A18))
            .border(5.dp, ring, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = String.format("%.0f", shown),
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 40.sp,
                lineHeight = 42.sp
            )
            Text(
                text = AppStrings.get(R.string.drive_unit_kmh),
                color = Color.White.copy(alpha = 0.72f),
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun DriveInstructionBar(
    turn: NavTurn,
    distanceM: Double,
    etaMinutes: Int?,
    remainingM: Double?,
    destName: String,
    offRoute: Boolean,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (offRoute) Color(0xFFC62828) else Color(0xFF1565C0)
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(10.dp, shape)
            .clip(shape)
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = turn.icon(),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(30.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (offRoute) {
                    AppStrings.get(R.string.drive_off_route)
                } else {
                    turn.label()
                },
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                maxLines = 1
            )
            Text(
                text = buildString {
                    if (!offRoute) {
                        append(AppStrings.get(R.string.drive_in_distance, GeoUtils.formatDistance(distanceM)))
                        append("  ·  ")
                    }
                    remainingM?.let { append(GeoUtils.formatDistance(it)) }
                    etaMinutes?.let {
                        append("  ·  ")
                        append(GeoUtils.formatDurationMinutes(it))
                    }
                    if (destName.isNotBlank()) {
                        append("  ·  ")
                        append(destName.take(18))
                    }
                },
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 12.sp,
                maxLines = 1
            )
        }
        IconButton(onClick = onStop) {
            Icon(Icons.Filled.Close, contentDescription = AppStrings.get(R.string.a11y_close), tint = Color.White)
        }
    }
}

@Composable
fun DriveIdleHint(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xCC1565C0))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(
            AppStrings.get(R.string.drive_idle_hint),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp
        )
    }
}

private fun NavTurn.icon(): ImageVector = when (this) {
    NavTurn.STRAIGHT -> Icons.Filled.Straight
    NavTurn.SLIGHT_LEFT -> Icons.Filled.TurnSlightLeft
    NavTurn.LEFT -> Icons.Filled.TurnLeft
    NavTurn.SHARP_LEFT -> Icons.Filled.TurnSharpLeft
    NavTurn.UTURN -> Icons.AutoMirrored.Filled.Undo
    NavTurn.SLIGHT_RIGHT -> Icons.Filled.TurnSlightRight
    NavTurn.RIGHT -> Icons.Filled.TurnRight
    NavTurn.SHARP_RIGHT -> Icons.Filled.TurnSharpRight
    NavTurn.ARRIVE -> Icons.Filled.Flag
}

private fun NavTurn.label(): String = when (this) {
    NavTurn.STRAIGHT -> AppStrings.get(R.string.drive_straight)
    NavTurn.SLIGHT_LEFT -> AppStrings.get(R.string.drive_slight_left)
    NavTurn.LEFT -> AppStrings.get(R.string.drive_left)
    NavTurn.SHARP_LEFT -> AppStrings.get(R.string.drive_sharp_left)
    NavTurn.UTURN -> AppStrings.get(R.string.drive_uturn)
    NavTurn.SLIGHT_RIGHT -> AppStrings.get(R.string.drive_slight_right)
    NavTurn.RIGHT -> AppStrings.get(R.string.drive_right)
    NavTurn.SHARP_RIGHT -> AppStrings.get(R.string.drive_sharp_right)
    NavTurn.ARRIVE -> AppStrings.get(R.string.drive_arrive)
}

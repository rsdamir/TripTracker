package com.peaks.tracker.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Motorcycle
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peaks.tracker.R
import com.peaks.tracker.data.map.OFFLINE_BASE_INDEX
import com.peaks.tracker.data.model.GeoPoint2

/** Basemap chips: icon + index into MapLibreMapScreen's BASE_LAYER_IDS. */
private val BASEMAP_CHOICES = listOf(
    Icons.Filled.Map to 0,
    Icons.Filled.Terrain to 1,
    Icons.Filled.Explore to 2,
    Icons.Filled.DarkMode to 3
)

/**
 * Map navigation overlays: view-mode control, routing profile selector, route-to-here button,
 * and real-time speed/altitude gauges.
 *
 * All user-facing text is Persian. Controls use Material3 chips/cards with semi-transparent
 * surfaces so the map shows through.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapNavOverlays(
    mapViewModel: MapViewModel,
    gps: MapGpsHudState,
    uiState: MapUiState,
    baseIndex: Int,
    offlineAvailable: Boolean = false,
    onSwitchBasemap: (Int) -> Unit,
    onRouteToHere: (Double, Double) -> Unit,
    onCloseTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Top controls card: basemap + view mode + nav profile (one card, no overlap with other buttons)
        MapTopControls(
            mapViewModel = mapViewModel,
            uiState = uiState,
            baseIndex = baseIndex,
            offlineAvailable = offlineAvailable,
            onSwitchBasemap = onSwitchBasemap,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp)
        )

        // Tapped point card with "Route to here" button
        uiState.tappedPoint?.let { tp ->
            MapTappedPointCard(
                tappedPoint = tp,
                tappedElevation = uiState.tappedElevation,
                isLoadingElev = uiState.isLoadingTappedElev,
                mapViewModel = mapViewModel,
                onRouteToHere = onRouteToHere,
                onClose = onCloseTap,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 72.dp)
            )
        }

        // Speed + Altitude gauges (bottom-start corner, clear of recording strip)
        if (gps.gpsHasFix) {
            MapGaugesHud(
                gps = gps,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = 16.dp)
            )
        }
    }
}

/**
 * Top controls row: View mode (2D / 3D / Follow) + Nav Profile (Car / Moto / Bike / Walk).
 * Uses FilterChips since SegmentedButton is not available in Compose BOM 2024.02.00.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapTopControls(
    mapViewModel: MapViewModel,
    uiState: MapUiState,
    baseIndex: Int,
    offlineAvailable: Boolean,
    onSwitchBasemap: (Int) -> Unit,
    modifier: Modifier
) {
    val context = LocalContext.current
    Card(
        modifier = modifier
            .padding(horizontal = 8.dp)
            .wrapContentSize(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Basemap row (kept in this card so it never overlaps the new controls)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val choices = if (offlineAvailable) {
                    BASEMAP_CHOICES + (Icons.Filled.Download to OFFLINE_BASE_INDEX)
                } else {
                    BASEMAP_CHOICES
                }
                choices.forEach { (icon, idx) ->
                    FilterChip(
                        selected = baseIndex == idx,
                        onClick = { onSwitchBasemap(idx) },
                        label = {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.weight(1f, fill = true),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
                            selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer
                        ),
                        shape = RoundedCornerShape(16.dp)
                    )
                }
            }

            HorizontalDivider()

            // View Mode row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                MapViewMode.values().forEach { mode ->
                    FilterChip(
                        selected = uiState.viewMode == mode,
                        onClick = { mapViewModel.setViewMode(mode) },
                        label = {
                            Icon(
                                imageVector = mode.icon,
                                contentDescription = mode.persianLabel,
                                modifier = Modifier.size(18.dp),
                                tint = if (uiState.viewMode == mode)
                                    MaterialTheme.colorScheme.onPrimary
                                else
                                    MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        },
                        modifier = Modifier.weight(1f, fill = true),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f),
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            labelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(16.dp)
                    )
                }
            }

            HorizontalDivider()

            // Nav Profile row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                NavProfile.values().forEach { profile ->
                    FilterChip(
                        selected = uiState.navProfile == profile,
                        onClick = { mapViewModel.setNavProfile(profile) },
                        label = {
                            Icon(
                                imageVector = profile.icon,
                                contentDescription = profile.persianLabel,
                                modifier = Modifier.size(18.dp),
                                tint = if (uiState.navProfile == profile)
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        modifier = Modifier.weight(1f, fill = true),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.9f),
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ),
                        shape = RoundedCornerShape(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Tapped point elevation card with "Route to here" button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapTappedPointCard(
    tappedPoint: GeoPoint2,
    tappedElevation: Double?,
    isLoadingElev: Boolean,
    mapViewModel: MapViewModel,
    onRouteToHere: (Double, Double) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier
) {
    Card(
        modifier = modifier
            .widthIn(max = 320.dp)
            .wrapContentSize(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("ارتفاع نقطه", style = MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            tappedElevation != null -> "${tappedElevation.toInt()} متر"
                            isLoadingElev -> "در حال محاسبه…"
                            else -> "—"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        String.format(java.util.Locale.US, "%.5f, %.5f", tappedPoint.lat, tappedPoint.lon),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "بستن")
                }
            }

            // Route to here button
            Button(
                onClick = { onRouteToHere(tappedPoint.lat, tappedPoint.lon) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("مسیر به اینجا", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Real-time Speed + Altitude gauges (car cluster / odometer style).
 * Two sibling cards in bottom-start corner.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapGaugesHud(
    gps: MapGpsHudState,
    modifier: Modifier
) {
    val speedKmh = gps.gpsSpeedMps * 3.6f
    val altitudeM = gps.userAltitude
    val provider = gps.locationProvider

    Column(
        modifier = modifier.wrapContentSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Speed card
        Card(
            modifier = Modifier.wrapContentSize(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
            shape = RoundedCornerShape(20.dp)
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .wrapContentSize()
                    .shadow(4.dp, RoundedCornerShape(20.dp))
                    .clip(RoundedCornerShape(20.dp))
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (gps.gpsHasFix) String.format("%.1f", speedKmh) else "—",
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 0.5.sp
                    )
                    Text(
                        "km/h",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Altitude card
        Card(
            modifier = Modifier.wrapContentSize(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
            shape = RoundedCornerShape(20.dp)
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .wrapContentSize()
                    .shadow(4.dp, RoundedCornerShape(20.dp))
                    .clip(RoundedCornerShape(20.dp))
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        altitudeM?.let { "${it.toInt()}" } ?: "—",
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                        letterSpacing = 0.5.sp
                    )
                    Text(
                        "m",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                    if (provider != "none" && provider != "—") {
                        Text(
                            "منبع: $provider",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            fontSize = 9.sp
                        )
                    }
                }
            }
        }
    }
}

// Extension functions for Persian labels and icons
private val MapViewMode.persianLabel: String
    get() = when (this) {
        MapViewMode.MAP_2D -> "نقشه (۲D)"
        MapViewMode.ORBIT_3D -> "سه‌بعدی"
        MapViewMode.FOLLOW_NAV -> "دنبال‌کردن"
    }

private val MapViewMode.icon: androidx.compose.ui.graphics.vector.ImageVector
    get() = when (this) {
        MapViewMode.MAP_2D -> Icons.Filled.GridOn
        MapViewMode.ORBIT_3D -> Icons.Filled.ViewInAr
        MapViewMode.FOLLOW_NAV -> Icons.Filled.Navigation
    }

private val NavProfile.persianLabel: String
    get() = when (this) {
        NavProfile.CAR -> "ماشین"
        NavProfile.MOTORCYCLE -> "موتور"
        NavProfile.BICYCLE -> "دوچرخه"
        NavProfile.WALKING -> "پیاده"
    }

private val NavProfile.icon: androidx.compose.ui.graphics.vector.ImageVector
    get() = when (this) {
        NavProfile.CAR -> Icons.Filled.DirectionsCar
        NavProfile.MOTORCYCLE -> Icons.Filled.Motorcycle
        NavProfile.BICYCLE -> Icons.Filled.DirectionsBike
        NavProfile.WALKING -> Icons.Filled.DirectionsWalk
    }
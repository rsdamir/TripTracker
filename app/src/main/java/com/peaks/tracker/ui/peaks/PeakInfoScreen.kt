package com.peaks.tracker.ui.peaks
import com.peaks.tracker.ui.i18n.AppStrings
import com.peaks.tracker.R
import androidx.compose.ui.res.stringResource

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.peaks.tracker.ui.components.IconBadge
import com.peaks.tracker.ui.components.PeakTopBar
import com.peaks.tracker.ui.components.StatPill
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peaks.tracker.data.model.Peak
import com.peaks.tracker.data.util.GeoUtils
import com.peaks.tracker.data.util.SunCalculator
import java.text.DecimalFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeakInfoScreen(
    peak: Peak,
    onBack: () -> Unit
) {
    val df = remember { DecimalFormat("#.####") }
    val context = LocalContext.current
    val sunTimes = remember(peak.lat, peak.lon) {
        SunCalculator.forDate(peak.lat, peak.lon)
    }

    Scaffold(
        topBar = {
            PeakTopBar(
                title = peak.name ?: AppStrings.get(R.string.t_d00f4d516d76),
                onBack = onBack,
                actions = {
                    IconButton(onClick = {
                        val text = buildString {
                            append(peak.name ?: "Peak")
                            append("\n")
                            peak.elevation?.let { append("Elevation: ${it.toInt()} m\n") }
                            append("${peak.lat}, ${peak.lon}\n")
                            append("https://maps.google.com/?q=${peak.lat},${peak.lon}")
                        }
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                            putExtra(Intent.EXTRA_SUBJECT, peak.name ?: "Peak")
                        }
                        context.startActivity(Intent.createChooser(intent, AppStrings.get(R.string.t_f8ba42393708)))
                    }) {
                        Icon(Icons.Filled.Share, AppStrings.get(R.string.t_2b0e75609877))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
                .padding(16.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    IconBadge(
                        Icons.Filled.Terrain,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        size = 72.dp,
                        iconSize = 36.dp
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = peak.name ?: AppStrings.get(R.string.t_9817d4b7d49a),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (peak.elevation != null) {
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatPill(
                                label = "ASL",
                                value = "${peak.elevation.toInt()} m"
                            )
                            StatPill(
                                label = "ft",
                                value = "${GeoUtils.metersToFeet(peak.elevation).toInt()}"
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        AppStrings.get(R.string.t_5615a8ac034e),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(12.dp))

                    DetailRow(AppStrings.get(R.string.t_09b003f0e5e5), peak.name ?: AppStrings.get(R.string.t_264f61d0e11d))
                    if (peak.elevation != null) {
                        DetailRow(
                            AppStrings.get(R.string.t_22d6c3b68ed4),
                            "${peak.elevation.toInt()} ${AppStrings.get(R.string.unit_m)}"
                        )
                    }
                    DetailRow(AppStrings.get(R.string.t_08d0f791f0f2), df.format(peak.lat))
                    DetailRow(AppStrings.get(R.string.t_9c340ed9c04a), df.format(peak.lon))
                    DetailRow(AppStrings.get(R.string.t_1a299927775c), GeoUtils.toDms(peak.lat, isLat = true))
                    DetailRow(AppStrings.get(R.string.t_378c29af5bae), GeoUtils.toDms(peak.lon, isLat = false))
                    if (peak.type != null) {
                        DetailRow(AppStrings.get(R.string.t_ab0eb5e9a11c), peak.type)
                    }
                    if (peak.wikidata != null) {
                        DetailRow("Wikidata", peak.wikidata)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        AppStrings.get(R.string.t_48d49fa9d148),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))
                    DetailRow(AppStrings.get(R.string.t_0914423571bc), SunCalculator.formatTime(sunTimes.sunriseMs))
                    DetailRow(AppStrings.get(R.string.t_5e58ee453d2c), SunCalculator.formatTime(sunTimes.sunsetMs))
                    sunTimes.dayLengthMinutes?.let {
                        DetailRow(AppStrings.get(R.string.t_ca5221ce8882), GeoUtils.formatDurationMinutes(it))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            if (peak.wikipedia != null || peak.name != null) {
                val wikiUrl = peak.wikipedia?.let { wiki ->
                    if (wiki.contains(":")) {
                        val parts = wiki.split(":", limit = 2)
                        "https://${parts[0]}.wikipedia.org/wiki/${parts[1].replace(" ", "_")}"
                    } else {
                        "https://en.wikipedia.org/wiki/${wiki.replace(" ", "_")}"
                    }
                } ?: "https://en.wikipedia.org/wiki/${peak.name?.replace(" ", "_")}"

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(wikiUrl)))
                            } catch (_: Exception) { }
                        }
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Language, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                AppStrings.get(R.string.t_1f95d75983eb),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = wikiUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            val osmUrl = if (peak.id < 0) {
                "https://www.openstreetmap.org/way/${-peak.id}"
            } else {
                "https://www.openstreetmap.org/node/${peak.id}"
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(osmUrl)))
                        } catch (_: Exception) { }
                    }
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Map, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            AppStrings.get(R.string.t_a7ed8ecc197a),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = osmUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            val mapsUrl = "geo:${peak.lat},${peak.lon}?q=${peak.lat},${peak.lon}(${Uri.encode(peak.name ?: "peak")})"
            Button(
                onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(mapsUrl)))
                    } catch (_: Exception) { }
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Filled.Navigation, null)
                Spacer(Modifier.width(8.dp))
                Text(AppStrings.get(R.string.t_d24089ae98e1))
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp
        )
        Text(
            text = value,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp
        )
    }
    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
}

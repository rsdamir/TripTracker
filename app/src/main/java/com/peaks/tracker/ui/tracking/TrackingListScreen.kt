package com.peaks.tracker.ui.tracking
import com.peaks.tracker.ui.i18n.AppStrings
import com.peaks.tracker.R
import androidx.compose.ui.res.stringResource

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.ImageView
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import coil.compose.AsyncImage
import com.peaks.tracker.ui.components.EmptyState
import com.peaks.tracker.ui.components.IconBadge
import com.peaks.tracker.ui.components.PeakTopBar
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.peaks.tracker.PeaksApplication
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.TrackMedia
import com.peaks.tracker.data.model.TrackMediaType
import com.peaks.tracker.data.util.GeoUtils
import com.peaks.tracker.data.util.GpxExporter
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackingListScreen(
    onBack: () -> Unit,
    /** Tap a track → apply path on map and start live navigation. */
    onApplyTrack: (Track) -> Unit = {},
    viewModel: TrackingViewModel = viewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val communityRepo = remember {
        PeaksApplication.from(context).container.communityRepository
    }

    var importMessage by remember { mutableStateOf<String?>(null) }
    var publishTrack by remember { mutableStateOf<Track?>(null) }
    var publishBusy by remember { mutableStateOf(false) }

    // Accept any file type — many providers don't report application/gpx+xml
    val pickGpxLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val input: InputStream? = context.contentResolver.openInputStream(uri)
            if (input == null) {
                importMessage = AppStrings.get(R.string.t_23233f2d4ad4)
                return@rememberLauncherForActivityResult
            }
            input.use { stream ->
                val bytes = stream.readBytes()
                val gpxString = String(bytes, StandardCharsets.UTF_8)
                val ok = viewModel.importTrackFromGpx(gpxString)
                importMessage = if (ok) {
                    AppStrings.get(R.string.t_55cfde71cceb)
                } else {
                    AppStrings.get(R.string.t_adf07fd1c4b8)
                }
            }
        } catch (e: Exception) {
            importMessage = "Error reading file: ${e.message}"
        }
    }

    Scaffold(
        topBar = {
            PeakTopBar(
                title = AppStrings.get(R.string.t_cc579a6a3173),
                onBack = onBack,
                actions = {
                    IconButton(onClick = { pickGpxLauncher.launch("*/*") }) {
                        Icon(Icons.Filled.FolderOpen, AppStrings.get(R.string.t_b3158f98c809))
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { pickGpxLauncher.launch("*/*") },
                icon = { Icon(Icons.Filled.UploadFile, null) },
                text = { Text(AppStrings.get(R.string.t_f688615de08c)) },
                containerColor = MaterialTheme.colorScheme.primary
            )
        }
    ) { padding ->
        importMessage?.let { msg ->
            LaunchedEffect(msg) {
                // auto-clear after showing snackbar-like card
            }
        }
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (state.tracks.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyState(
                    icon = Icons.Filled.Timeline,
                    title = AppStrings.get(R.string.t_ce33c3b1eed7),
                    body = AppStrings.get(R.string.t_af97532e0374),
                    action = {
                        Button(
                            onClick = { pickGpxLauncher.launch("*/*") },
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Filled.UploadFile, null)
                            Spacer(Modifier.width(8.dp))
                            Text(AppStrings.get(R.string.t_442cdf8a7501))
                        }
                        importMessage?.let {
                            Spacer(Modifier.height(12.dp))
                            Text(it, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    if (importMessage != null) {
                        Text(
                            importMessage!!,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    OutlinedButton(
                        onClick = { pickGpxLauncher.launch("*/*") },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.UploadFile, null)
                        Spacer(Modifier.width(8.dp))
                        Text(AppStrings.get(R.string.t_442cdf8a7501))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                items(state.tracks, key = { it.id }) { track ->
                    TrackCard(
                        track = track,
                        onApply = { onApplyTrack(track) },
                        onDelete = { viewModel.deleteTrack(track.id) },
                        onExportGpx = {
                            viewModel.buildGpxShareIntent(track)?.let { intent ->
                                context.startActivity(
                                    Intent.createChooser(intent, AppStrings.get(R.string.t_a21ad64c26f1))
                                )
                            }
                        },
                        onPublish = { publishTrack = track },
                        recapBusy = state.buildingRecap == track.id,
                        onRecap = {
                            viewModel.buildTrackRecap(track) { uri ->
                                if (uri != null) {
                                    scope.launch {
                                        context.startActivity(
                                            Intent.createChooser(
                                                Intent(Intent.ACTION_SEND).apply {
                                                    type = "video/mp4"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    putExtra(Intent.EXTRA_SUBJECT, track.name)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                },
                                                AppStrings.get(R.string.track_recap_share)
                                            )
                                        )
                                    }
                                } else {
                                    importMessage = AppStrings.get(R.string.track_recap_failed)
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    publishTrack?.let { track ->
        PublishTrailDialog(
            track = track,
            busy = publishBusy,
            loggedIn = communityRepo.isLoggedIn,
            onDismiss = { if (!publishBusy) publishTrack = null },
            onPublish = { title, desc, activity, difficulty, visibility ->
                scope.launch {
                    publishBusy = true
                    val result = communityRepo.publishTrack(
                        track = track,
                        title = title,
                        description = desc,
                        activity = activity,
                        difficulty = difficulty,
                        visibility = visibility
                    )
                    publishBusy = false
                    result.fold(
                        onSuccess = {
                            importMessage = AppStrings.get(R.string.community_publish) + ": ${it.title}"
                            publishTrack = null
                        },
                        onFailure = { e ->
                            importMessage = e.message ?: "Publish failed"
                        }
                    )
                }
            }
        )
    }
}

@Composable
private fun PublishTrailDialog(
    track: Track,
    busy: Boolean,
    loggedIn: Boolean,
    onDismiss: () -> Unit,
    onPublish: (title: String, desc: String, activity: String, difficulty: String, visibility: String) -> Unit
) {
    var title by rememberSaveable(track.id) { mutableStateOf(track.name) }
    var desc by rememberSaveable { mutableStateOf("") }
    var activity by rememberSaveable { mutableStateOf("hiking") }
    var difficulty by rememberSaveable { mutableStateOf("moderate") }
    // Safer default: unlisted, not public (see PublishPrivacy).
    var visibility by rememberSaveable {
        mutableStateOf(com.peaks.tracker.data.util.PublishPrivacy.DEFAULT_VISIBILITY)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.get(R.string.community_publish_title)) },
        text = {
            Column {
                if (!loggedIn) {
                    Text(
                        AppStrings.get(R.string.community_login_register),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(AppStrings.get(R.string.community_publish_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text(AppStrings.get(R.string.community_publish_desc)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(AppStrings.get(R.string.community_activity_hiking) + " / …", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("hiking", "mountaineering", "walking").forEach { a ->
                        FilterChip(
                            selected = activity == a,
                            onClick = { activity = a },
                            label = { Text(a.take(8)) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    AppStrings.get(R.string.community_visibility),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "private" to R.string.community_visibility_private,
                        "unlisted" to R.string.community_visibility_unlisted,
                        "public" to R.string.community_visibility_public
                    ).forEach { (value, labelRes) ->
                        FilterChip(
                            selected = visibility == value,
                            onClick = { visibility = value },
                            label = { Text(AppStrings.get(labelRes)) }
                        )
                    }
                }
                Text(
                    AppStrings.get(R.string.community_visibility_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("easy", "moderate", "difficult", "very_difficult").forEach { d ->
                        FilterChip(
                            selected = difficulty == d,
                            onClick = { difficulty = d },
                            label = { Text(d.take(6)) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = loggedIn && !busy && track.waypoints.size >= 2 && title.isNotBlank(),
                onClick = { onPublish(title, desc, activity, difficulty, visibility) }
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp))
                else Text(AppStrings.get(R.string.community_publish))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(AppStrings.get(R.string.community_close))
            }
        }
    )
}

@Composable
private fun TrackCard(
    track: Track,
    onApply: () -> Unit,
    onDelete: () -> Unit,
    onExportGpx: () -> Unit,
    onPublish: () -> Unit = {},
    onRecap: () -> Unit = {},
    recapBusy: Boolean = false
) {
    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US) }
    val canApply = track.waypoints.size >= 2
    var viewer by remember(track.id) { mutableStateOf<TrackMedia?>(null) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (canApply) Modifier.clickable(onClick = onApply) else Modifier
            ),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(
                    Icons.Filled.Timeline,
                    MaterialTheme.colorScheme.primary,
                    size = 40.dp,
                    iconSize = 20.dp
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = track.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onPublish) {
                    Icon(
                        Icons.Filled.CloudUpload,
                        AppStrings.get(R.string.community_publish),
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                }
                IconButton(onClick = onExportGpx) {
                    Icon(Icons.Filled.Share, AppStrings.get(R.string.t_a21ad64c26f1), tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        AppStrings.get(R.string.t_3b9854e1bb2b),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                StatItem(label = AppStrings.get(R.string.t_addba093d908), value = dateFormat.format(Date(track.startTime)))
            }

            Spacer(Modifier.height(4.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                StatItem(label = AppStrings.get(R.string.t_b19fc85c551d), value = GeoUtils.formatDistance(track.distance))
                Spacer(Modifier.width(16.dp))
                StatItem(label = AppStrings.get(R.string.t_be2f46d75a82), value = "${track.startElevation.toInt()} m")
                Spacer(Modifier.width(16.dp))
                StatItem(label = AppStrings.get(R.string.t_09fd88e78fde), value = "${track.currentElevation.toInt()} m")
            }

            Spacer(Modifier.height(4.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                StatItem(label = AppStrings.get(R.string.t_9f7c70391a34), value = "${track.waypoints.size}")
                Spacer(Modifier.width(16.dp))
                val minutes = (track.duration / 1000 / 60).toInt()
                StatItem(label = AppStrings.get(R.string.t_fee7ec99a813), value = GeoUtils.formatDurationMinutes(minutes))
                Spacer(Modifier.width(16.dp))
                StatItem(label = AppStrings.get(R.string.t_3317adf544e6), value = "${track.elevationGain.toInt()} m")
            }

            GeoUtils.paceMinPerKm(track.distance, track.duration)?.let { pace ->
                Spacer(Modifier.height(4.dp))
                Text(
                    "Pace: ${GeoUtils.formatPace(pace)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (track.media.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                MediaRow(media = track.media, onTap = { viewer = it })
            }

            if (canApply) {
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onApply,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Navigation, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(AppStrings.get(R.string.t_b293057f91a0))
                }
            } else {
                Spacer(Modifier.height(12.dp))
            }

            OutlinedButton(
                onClick = onRecap,
                enabled = !recapBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (recapBusy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(if (recapBusy) AppStrings.get(R.string.track_recap_building) else AppStrings.get(R.string.track_recap))
            }
        }
    }

    viewer?.let { m ->
        MediaViewerDialog(media = m, onDismiss = { viewer = null })
    }
}

@Composable
private fun MediaRow(media: List<TrackMedia>, onTap: (TrackMedia) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(media) { m ->
            Box(
                Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)).clickable { onTap(m) }
            ) {
                if (m.type == TrackMediaType.VIDEO) {
                    AsyncImage(
                        model = File(m.path),
                        contentDescription = m.path,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    Box(
                        Modifier.align(Alignment.Center)
                            .size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.PlayCircle, null, tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                } else {
                    AsyncImage(
                        model = File(m.path),
                        contentDescription = m.path,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaViewerDialog(media: TrackMedia, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
            val file = remember { File(media.path) }
            if (media.type == TrackMediaType.VIDEO) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoPath(file.absolutePath)
                            setOnPreparedListener { it.isLooping = true; it.start() }
                            start()
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                AndroidView(
                    factory = { ctx ->
                        ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setImageURI(Uri.fromFile(file))
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(Icons.Filled.Close, "Close", tint = Color.White)
            }
        }
    }
}

@Composable
private fun StatItem(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}
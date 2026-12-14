package com.peaks.tracker.ui.community

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import com.peaks.tracker.ui.components.EmptyState
import com.peaks.tracker.ui.components.IconBadge
import com.peaks.tracker.ui.components.PeakTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.peaks.tracker.R
import com.peaks.tracker.data.api.CommunityApiFactory
import com.peaks.tracker.data.model.CommunityTrail
import com.peaks.tracker.ui.i18n.AppStrings

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CommunityTrailsScreen(
    onBack: () -> Unit,
    onApplyImportedTrack: (trackId: String) -> Unit = {},
    viewModel: CommunityViewModel = viewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showAuth by remember { mutableStateOf(false) }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }
    LaunchedEffect(state.lastImportedTrackId) {
        state.lastImportedTrackId?.let { id ->
            onApplyImportedTrack(id)
            viewModel.clearMessage()
        }
    }

    Scaffold(
        topBar = {
            PeakTopBar(
                title = AppStrings.get(R.string.community_trails),
                onBack = onBack,
                actions = {
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = AppStrings.get(R.string.a11y_refresh))
                    }
                    if (state.isLoggedIn) {
                        IconButton(onClick = { viewModel.logout() }) {
                            Icon(Icons.Filled.Logout, contentDescription = AppStrings.get(R.string.a11y_logout))
                        }
                    } else {
                        IconButton(onClick = { showAuth = true }) {
                            Icon(Icons.Filled.Login, contentDescription = AppStrings.get(R.string.community_login))
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Search + filters
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                placeholder = { Text(AppStrings.get(R.string.community_search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                singleLine = true,
                trailingIcon = {
                    TextButton(onClick = { viewModel.refresh() }) {
                        Text(AppStrings.get(R.string.search))
                    }
                }
            )

            // Sort: popular / nearby / recent
            FlowRow(
                modifier = Modifier.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "popular" to R.string.community_sort_popular,
                    "nearby" to R.string.community_sort_nearby,
                    "recent" to R.string.community_sort_recent
                ).forEach { (key, res) ->
                    FilterChip(
                        selected = state.sortMode == key,
                        onClick = { viewModel.setSortMode(key) },
                        label = { Text(AppStrings.get(res)) }
                    )
                }
            }

            FlowRow(
                modifier = Modifier.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = state.activityFilter == null,
                    onClick = { viewModel.setActivityFilter(null) },
                    label = { Text(AppStrings.get(R.string.community_filter_all)) }
                )
                listOf(
                    "hiking" to R.string.community_activity_hiking,
                    "mountaineering" to R.string.community_activity_mountaineering,
                    "walking" to R.string.community_activity_walking,
                    "trail_running" to R.string.community_activity_trail_running
                ).forEach { (key, res) ->
                    FilterChip(
                        selected = state.activityFilter == key,
                        onClick = {
                            viewModel.setActivityFilter(
                                if (state.activityFilter == key) null else key
                            )
                        },
                        label = { Text(AppStrings.get(res)) }
                    )
                }
            }

            if (state.isLoggedIn) {
                Text(
                    text = AppStrings.get(
                        R.string.community_signed_in_as,
                        state.displayName ?: state.username.orEmpty()
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            } else {
                TextButton(
                    onClick = { showAuth = true },
                    modifier = Modifier.padding(horizontal = 8.dp)
                ) {
                    Icon(Icons.Filled.Person, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(AppStrings.get(R.string.community_login_register))
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.isLoading && state.trails.isEmpty() -> {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                    state.trails.isEmpty() -> {
                        EmptyState(
                            icon = Icons.Filled.Terrain,
                            title = AppStrings.get(R.string.community_empty),
                            body = AppStrings.get(R.string.community_search_hint),
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    else -> {
                        LazyColumn(
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(state.trails, key = { it.id }) { trail ->
                                TrailCard(trail) { viewModel.openTrail(trail.id) }
                            }
                        }
                    }
                }
                if (state.isLoading && state.trails.isNotEmpty()) {
                    CircularProgressIndicator(
                        Modifier
                            .align(Alignment.TopCenter)
                            .padding(8.dp)
                            .size(28.dp)
                    )
                }
            }
        }
    }

    state.selected?.let { trail ->
        TrailDetailDialog(
            trail = trail,
            comments = state.comments,
            isLoggedIn = state.isLoggedIn,
            onDismiss = { viewModel.closeDetail() },
            onLike = { viewModel.toggleLike() },
            onComment = { viewModel.addComment(it) },
            onReport = { reason -> viewModel.reportTrail(reason) },
            onPhotoBytes = { bytes, name -> viewModel.uploadPhoto(bytes, name) },
            onNavigate = { viewModel.importAndApply(trail.id) }
        )
    }

    if (showAuth) {
        AuthDialog(
            busy = state.authBusy,
            onDismiss = { showAuth = false },
            onLogin = { u, p ->
                viewModel.login(u, p)
                showAuth = false
            },
            onRegister = { u, p, d ->
                viewModel.register(u, p, d)
                showAuth = false
            }
        )
    }
}

@Composable
private fun TrailCard(trail: CommunityTrail, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    Icons.Filled.Terrain,
                    MaterialTheme.colorScheme.primary,
                    size = 40.dp,
                    iconSize = 20.dp
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    trail.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Person,
                    null,
                    Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    trail.author?.display_name ?: trail.author?.username ?: "—",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                trail.peak_name?.let {
                    Text(" · $it", style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowStats(trail)
            if (trail.description.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    trail.description,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowStats(trail: CommunityTrail) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AssistChip(
            onClick = {},
            label = { Text(difficultyLabel(trail.difficulty)) },
            leadingIcon = { Icon(Icons.Filled.Terrain, null, Modifier.size(16.dp)) }
        )
        AssistChip(
            onClick = {},
            label = {
                Text(
                    "${formatKm(trail.distance_m)} · +${trail.elev_gain_m.toInt()} m"
                )
            }
        )
        AssistChip(
            onClick = {},
            label = {
                Text(
                    "${activityLabel(trail.activity)} · ❤ ${trail.likes_count}"
                )
            }
        )
        trail.distance_from_me_m?.let { d ->
            AssistChip(
                onClick = {},
                label = { Text(formatAway(d)) }
            )
        }
    }
}

@Composable
private fun TrailDetailDialog(
    trail: CommunityTrail,
    comments: List<com.peaks.tracker.data.model.CommunityComment>,
    isLoggedIn: Boolean,
    onDismiss: () -> Unit,
    onLike: () -> Unit,
    onComment: (String) -> Unit,
    onReport: (String) -> Unit,
    onPhotoBytes: (ByteArray, String) -> Unit,
    onNavigate: () -> Unit
) {
    var commentText by remember { mutableStateOf("") }
    var showReport by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null && bytes.isNotEmpty()) {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "photo.jpg"
                onPhotoBytes(bytes, if (name.contains('.')) name else "$name.jpg")
            }
        } catch (_: Exception) {
            // ignore pick errors
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = onNavigate) {
                Icon(Icons.Filled.Map, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(AppStrings.get(R.string.community_navigate))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.get(R.string.community_close))
            }
        },
        title = {
            Text(trail.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            ) {
                Text(
                    "${trail.author?.display_name ?: trail.author?.username ?: ""} · " +
                        activityLabel(trail.activity) + " · " + difficultyLabel(trail.difficulty),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "${formatKm(trail.distance_m)}  ·  +${trail.elev_gain_m.toInt()} m  ·  " +
                        "❤ ${trail.likes_count}  ·  💬 ${trail.comments_count}",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (trail.description.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(trail.description, style = MaterialTheme.typography.bodyMedium)
                }
                val photos = trail.photos.orEmpty()
                if (photos.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        AppStrings.get(R.string.community_photos),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(photos, key = { it.id }) { ph ->
                            AsyncImage(
                                model = CommunityApiFactory.absoluteMediaUrl(ph.url),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(120.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onLike, enabled = isLoggedIn) {
                        Icon(
                            if (trail.liked_by_me) Icons.Filled.Favorite
                            else Icons.Filled.FavoriteBorder,
                            null,
                            Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(AppStrings.get(R.string.community_like))
                    }
                    if (isLoggedIn) {
                        OutlinedButton(onClick = { pickPhoto.launch("image/*") }) {
                            Icon(Icons.Filled.AddAPhoto, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.get(R.string.community_add_photo))
                        }
                    }
                    OutlinedButton(onClick = { showReport = true }) {
                        Text(AppStrings.get(R.string.community_report))
                    }
                }
                if (showReport) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        AppStrings.get(R.string.community_report_pick),
                        style = MaterialTheme.typography.labelMedium
                    )
                    listOf(
                        "spam" to R.string.community_report_spam,
                        "unsafe" to R.string.community_report_unsafe,
                        "wrong_location" to R.string.community_report_wrong,
                        "other" to R.string.community_report_other
                    ).forEach { (key, res) ->
                        TextButton(onClick = {
                            onReport(key)
                            showReport = false
                        }) {
                            Text(AppStrings.get(res))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Text(
                    AppStrings.get(R.string.community_comments),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                if (comments.isEmpty()) {
                    Text(
                        AppStrings.get(R.string.community_no_comments),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    comments.forEach { c ->
                        Text(
                            "${c.author?.display_name ?: c.author?.username ?: "?"}: ${c.body}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                }
                if (isLoggedIn) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = commentText,
                        onValueChange = { commentText = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(AppStrings.get(R.string.community_write_comment)) },
                        singleLine = true
                    )
                    TextButton(
                        onClick = {
                            if (commentText.isNotBlank()) {
                                onComment(commentText)
                                commentText = ""
                            }
                        }
                    ) {
                        Text(AppStrings.get(R.string.community_send))
                    }
                }
            }
        }
    )
}

@Composable
private fun AuthDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onLogin: (String, String) -> Unit,
    onRegister: (String, String, String?) -> Unit
) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var display by remember { mutableStateOf("") }
    var isRegister by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Person, null) },
        title = {
            Text(
                if (isRegister) AppStrings.get(R.string.community_register)
                else AppStrings.get(R.string.community_login)
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(AppStrings.get(R.string.community_username)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(AppStrings.get(R.string.community_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (isRegister) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = display,
                        onValueChange = { display = it },
                        label = { Text(AppStrings.get(R.string.community_display_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                TextButton(onClick = { isRegister = !isRegister }) {
                    Text(
                        if (isRegister) AppStrings.get(R.string.community_have_account)
                        else AppStrings.get(R.string.community_need_account)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && username.length >= 3 && password.length >= 6,
                onClick = {
                    if (isRegister) onRegister(username, password, display.ifBlank { null })
                    else onLogin(username, password)
                }
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp))
                else Text(
                    if (isRegister) AppStrings.get(R.string.community_register)
                    else AppStrings.get(R.string.community_login)
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(AppStrings.get(R.string.community_close))
            }
        }
    )
}

private fun formatKm(meters: Double): String {
    return if (meters >= 1000) String.format("%.1f km", meters / 1000.0)
    else "${meters.toInt()} m"
}

private fun formatAway(meters: Double): String {
    return if (meters >= 1000) String.format("%.0f km away", meters / 1000.0)
    else "${meters.toInt()} m away"
}

@Composable
private fun difficultyLabel(key: String): String = when (key.lowercase()) {
    "easy" -> AppStrings.get(R.string.community_diff_easy)
    "moderate" -> AppStrings.get(R.string.community_diff_moderate)
    "difficult" -> AppStrings.get(R.string.community_diff_difficult)
    "very_difficult" -> AppStrings.get(R.string.community_diff_very_difficult)
    else -> key
}

@Composable
private fun activityLabel(key: String): String = when (key.lowercase()) {
    "hiking" -> AppStrings.get(R.string.community_activity_hiking)
    "mountaineering" -> AppStrings.get(R.string.community_activity_mountaineering)
    "walking" -> AppStrings.get(R.string.community_activity_walking)
    "trail_running" -> AppStrings.get(R.string.community_activity_trail_running)
    "cycling" -> AppStrings.get(R.string.community_activity_cycling)
    else -> key
}


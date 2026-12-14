package com.peaks.tracker.ui.tools
import com.peaks.tracker.ui.i18n.AppStrings
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.peaks.tracker.R
import androidx.compose.ui.res.stringResource

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.peaks.tracker.data.lan.FileShareServer
import com.peaks.tracker.data.lan.LanDiscovery
import com.peaks.tracker.data.lan.LanPeer
import com.peaks.tracker.data.lan.LanUtils
import com.peaks.tracker.data.lan.RemoteFile
import com.peaks.tracker.data.lan.WalkieTalkieEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

// ───────────────────────── Walkie Talkie ─────────────────────────

@Composable
fun WalkieTalkiePage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val discovery = rememberStartedLanDiscovery(scope)
    val walkie = rememberStartedWalkieTalkie(scope)

    val peers by discovery.peers.collectAsState()
    val localIp by discovery.localIp.collectAsState()
    val discRunning by discovery.running.collectAsState()
    val talking by walkie.talking.collectAsState()
    val receiving by walkie.receiving.collectAsState()
    val status by walkie.status.collectAsState()
    val active by walkie.active.collectAsState()
    val sessionPin by walkie.sessionPin.collectAsState()

    var selected by remember { mutableStateOf<LanPeer?>(null) }
    var pinDraft by remember { mutableStateOf(sessionPin) }
    var hasMic by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { hasMic = it }

    LaunchedEffect(selected) {
        walkie.setTarget(selected?.ip, selected?.walkiePort ?: LanUtils.WALKIE_PORT)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(AppStrings.get(R.string.t_ac2d4f3adf1b), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            AppStrings.get(R.string.t_4e99dc7632e7),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
        ) {
            Column(modifier.padding(12.dp)) {
                Text(AppStrings.get(R.string.fmt_ip_this_device, localIp ?: "—"), fontWeight = FontWeight.SemiBold)
                Text(AppStrings.get(R.string.t_204d9de74c69, status), style = MaterialTheme.typography.bodySmall)
                Text(
                    when {
                        talking -> AppStrings.get(R.string.t_3e46f8e39454)
                        receiving -> AppStrings.get(R.string.t_a8c7edc29a7a)
                        active -> AppStrings.get(R.string.t_e84c1a75e1ca)
                        else -> AppStrings.get(R.string.t_551b1db85bf7)
                    },
                    color = when {
                        talking -> Color(0xFFC62828)
                        receiving -> Color(0xFF2E7D32)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Channel code (both phones must match) — NOT encrypted: anyone on this Wi-Fi can listen",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = pinDraft,
                        onValueChange = { pinDraft = it.filter { ch -> ch.isDigit() }.take(4) },
                        label = { Text("Channel code") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        walkie.setSessionPin(pinDraft)
                        pinDraft = walkie.sessionPin.value
                    }) {
                        Text("Apply")
                    }
                    OutlinedButton(onClick = {
                        walkie.regeneratePin()
                        pinDraft = walkie.sessionPin.value
                    }) {
                        Text("New")
                    }
                }
                Text(
                    "Current: $sessionPin",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (!hasMic) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                Text(AppStrings.get(R.string.t_7b39d03fe909))
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.People, null)
            Spacer(Modifier.width(8.dp))
            Text(AppStrings.get(R.string.t_c3c35969c138), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = {
                discovery.stop()
                discovery.start()
            }) {
                Icon(Icons.Filled.Refresh, AppStrings.get(R.string.t_e0858017d171))
            }
        }

        if (peers.isEmpty()) {
            Text(
                if (discRunning) AppStrings.get(R.string.t_bbbe8b6f7597)
                else AppStrings.get(R.string.t_9663760befe6),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(peers, key = { it.id }) { peer ->
                FilterChip(
                    selected = selected?.ip == peer.ip,
                    onClick = { selected = peer },
                    label = {
                        Column {
                            Text(peer.name, fontWeight = FontWeight.SemiBold)
                            Text(peer.ip, style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        // PTT button
        val pttColor = when {
            talking -> Color(0xFFC62828)
            selected != null && hasMic -> Color(0xFF1565C0)
            else -> Color.Gray
        }
        val pttLabel = AppStrings.get(R.string.a11y_walkie_ptt)
        val pttState = AppStrings.get(
            if (talking) R.string.a11y_walkie_talking else R.string.a11y_walkie_idle
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(pttColor, RoundedCornerShape(24.dp))
                // TalkBack cannot press-and-hold: expose the PTT as a button
                // whose activation toggles talking on/off.
                .semantics {
                    contentDescription = pttLabel
                    stateDescription = pttState
                    role = Role.Button
                    onClick {
                        if (selected != null && hasMic) {
                            if (talking) walkie.stopTalking() else walkie.startTalking()
                            true
                        } else {
                            false
                        }
                    }
                }
                .pointerInput(selected, hasMic) {
                    detectTapGestures(
                        onPress = {
                            if (selected != null && hasMic) {
                                walkie.startTalking()
                                try {
                                    awaitRelease()
                                } finally {
                                    walkie.stopTalking()
                                }
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.Mic,
                    null,
                    tint = Color.White,
                    modifier = Modifier.size(40.dp)
                )
                Text(
                    if (talking) AppStrings.get(R.string.t_7f9b45088cf8) else AppStrings.get(R.string.t_1c404d70cbf3),
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            AppStrings.get(R.string.t_e161262aab2e),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        )
    }
}

// ───────────────────────── File Transfer ─────────────────────────

@Composable
fun FileTransferPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val discovery = rememberStartedLanDiscovery(scope)
    val server = rememberFileShareServer(scope)

    val peers by discovery.peers.collectAsState()
    val localIp by discovery.localIp.collectAsState()
    val serverRunning by server.running.collectAsState()
    val serverStatus by server.status.collectAsState()
    val serverToken by server.token.collectAsState()
    val localFiles by server.files.collectAsState()

    var selectedPeer by remember { mutableStateOf<LanPeer?>(null) }
    var remoteFiles by remember { mutableStateOf<List<RemoteFile>>(emptyList()) }
    var remoteLoading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var downloadProgress by remember { mutableStateOf<String?>(null) }
    var manualIp by remember { mutableStateOf("") }
    var remoteToken by remember { mutableStateOf("") }

    DisposableEffect(discovery, server) {
        server.refreshFileList()
        onDispose { server.stop() }
    }

    val pickFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = copyUriToShare(context, uri, server.shareDir)
            server.refreshFileList()
            message = if (ok != null) AppStrings.get(R.string.fmt_added, ok.name) else AppStrings.get(R.string.t_d78b8c07a5d4)
            if (serverRunning) {
                // already serving
            }
        }
    }

    fun loadRemote(ip: String) {
        scope.launch {
            remoteLoading = true
            val token = FileShareServer.normalizeToken(remoteToken)
            if (token.length != FileShareServer.TOKEN_LENGTH) {
                remoteFiles = emptyList()
                remoteLoading = false
                message = "Enter the host’s share token (XXXX-XXXX-XXXX-XXXX)"
                return@launch
            }
            remoteFiles = FileShareServer.listRemote(ip, token)
            remoteLoading = false
            message = if (remoteFiles.isEmpty()) {
                AppStrings.get(R.string.t_3853d87b5d56)
            } else {
                AppStrings.get(R.string.fmt_n_files, remoteFiles.size)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(AppStrings.get(R.string.t_50502e661fc1), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            AppStrings.get(R.string.t_420e45be224e),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))

        // Host section
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            )
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Wifi, null)
                    Spacer(Modifier.width(8.dp))
                    Text(AppStrings.get(R.string.t_245a3e4f5ab5), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                }
                Text("IP: ${localIp ?: "—"}", style = MaterialTheme.typography.bodyMedium)
                Text(serverStatus, style = MaterialTheme.typography.bodySmall)
                if (serverToken != null) {
                    Text(
                        "Share token: $serverToken",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Peers need this token to list/download files",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (serverRunning) server.stop() else server.start()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (serverRunning) AppStrings.get(R.string.t_043144fdea76) else AppStrings.get(R.string.t_36d5f61b3614))
                    }
                    OutlinedButton(
                        onClick = {
                            val token = serverToken
                            val text = if (token != null && localIp != null) {
                                "PeaksTracker share\nIP: $localIp\nToken: $token\nhttp://$localIp:${LanUtils.FILE_SHARE_PORT}/?token=${FileShareServer.normalizeToken(token)}"
                            } else {
                                serverStatus
                            }
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("share", text))
                            message = AppStrings.get(R.string.t_16d6c6a3bd5a)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.ContentCopy, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(AppStrings.get(R.string.t_10e0dfefe472))
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { pickFile.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Upload, null)
                    Spacer(Modifier.width(8.dp))
                    Text(AppStrings.get(R.string.t_ba3d2e924a1f))
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(AppStrings.get(R.string.fmt_my_shared_files, localFiles.size), fontWeight = FontWeight.SemiBold)
        if (localFiles.isEmpty()) {
            Text(AppStrings.get(R.string.t_34a242371c0b), style = MaterialTheme.typography.bodySmall)
        } else {
            localFiles.take(8).forEach { f ->
                Text("• ${f.name} (${f.length() / 1024} KB)", style = MaterialTheme.typography.bodySmall)
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(AppStrings.get(R.string.t_c10562a49cac), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = remoteToken,
            onValueChange = { remoteToken = it.uppercase().take(19) },
            label = { Text("Host share token") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))

        if (peers.isNotEmpty()) {
            peers.forEach { peer ->
                FilterChip(
                    selected = selectedPeer?.ip == peer.ip,
                    onClick = {
                        selectedPeer = peer
                        loadRemote(peer.ip)
                    },
                    label = { Text("${peer.name} · ${peer.ip}") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = manualIp,
                onValueChange = { manualIp = it },
                label = { Text(AppStrings.get(R.string.t_7e563010dd28)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                val ip = manualIp.trim()
                if (ip.isNotEmpty()) loadRemote(ip)
            }) {
                Text(AppStrings.get(R.string.t_eecc506df492))
            }
        }

        if (remoteLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(remoteFiles, key = { it.url }) { rf ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            downloadProgress = AppStrings.get(R.string.fmt_downloading_file, rf.name)
                            val dest = File(
                                context.getExternalFilesDir(null),
                                "lan_downloads"
                            )
                            val file = FileShareServer.downloadTo(
                                rf.url, dest, token = remoteToken.trim()
                            ) { bytes ->
                                downloadProgress = "${rf.name}: ${bytes / 1024} KB"
                            }
                            downloadProgress = null
                            message = if (file != null) {
                                AppStrings.get(R.string.fmt_saved_path, file.absolutePath)
                            } else {
                                AppStrings.get(R.string.t_f558ce8e08c6)
                            }
                        }
                    }
                ) {
                    Row(
                        Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Download, null)
                        Spacer(Modifier.width(10.dp))
                        Text(rf.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        downloadProgress?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
        if (message.isNotBlank()) {
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
        Text(
            AppStrings.get(R.string.fmt_share_folder, server.shareDir.absolutePath),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ───────────────────────── LAN hub info ─────────────────────────

@Composable
fun LanHubInfoPage(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val discovery = rememberStartedLanDiscovery(scope)
    val peers by discovery.peers.collectAsState()
    val localIp by discovery.localIp.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Icon(Icons.Filled.Wifi, null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(AppStrings.get(R.string.t_54f6d09c71a4), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            AppStrings.get(R.string.t_42d93b2e9bac),
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(AppStrings.get(R.string.t_81277c1bd579), fontWeight = FontWeight.Bold)
                Text(localIp ?: AppStrings.get(R.string.t_19478688bd6f), style = MaterialTheme.typography.headlineSmall)
                Text(AppStrings.get(R.string.fmt_peers_found, peers.size))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(AppStrings.get(R.string.t_25088d2b7afc), fontWeight = FontWeight.Bold)
        Text(
            AppStrings.get(R.string.t_d9ba9c6006f4) +
                AppStrings.get(R.string.t_738eb128c9a2) +
                AppStrings.get(R.string.t_b343f429aea7) +
                AppStrings.get(R.string.t_5ca589eec4e0) +
                AppStrings.get(R.string.t_63045e2e3940),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun rememberStartedLanDiscovery(scope: CoroutineScope): LanDiscovery {
    val appContext = LocalContext.current.applicationContext
    val discovery = remember(appContext) { LanDiscovery(appContext, scope) }
    DisposableEffect(discovery) {
        discovery.start()
        onDispose { discovery.stop() }
    }
    return discovery
}

@Composable
private fun rememberStartedWalkieTalkie(scope: CoroutineScope): WalkieTalkieEngine {
    val walkie = remember { WalkieTalkieEngine(scope) }
    DisposableEffect(walkie) {
        walkie.start()
        onDispose {
            walkie.stopTalking()
            walkie.stop()
        }
    }
    return walkie
}

@Composable
private fun rememberFileShareServer(scope: CoroutineScope): FileShareServer {
    val appContext = LocalContext.current.applicationContext
    return remember(appContext) { FileShareServer(appContext, scope) }
}

private suspend fun copyUriToShare(context: Context, uri: Uri, shareDir: File): File? =
    withContext(Dispatchers.IO) {
        try {
            shareDir.mkdirs()
            var name = "file_${System.currentTimeMillis()}"
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && idx >= 0) {
                    name = c.getString(idx) ?: name
                }
            }
            name = name.replace(Regex("""[\\/:*?"<>|]"""), "_")
            val dest = File(shareDir, name)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            } ?: return@withContext null
            dest
        } catch (_: Exception) {
            null
        }
    }

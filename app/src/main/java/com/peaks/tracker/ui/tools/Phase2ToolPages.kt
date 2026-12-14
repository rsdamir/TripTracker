package com.peaks.tracker.ui.tools
import com.peaks.tracker.ui.i18n.AppStrings
import com.peaks.tracker.R
import androidx.compose.ui.res.stringResource

import android.Manifest
import android.content.pm.PackageManager
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.peaks.tracker.data.sensors.HeartRateEstimator
import com.peaks.tracker.data.sensors.SoundMeter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

// ───────────────────────── Magnifier ─────────────────────────

@Composable
fun MagnifierPage(modifier: Modifier = Modifier) {
    CameraZoomToolPage(
        modifier = modifier,
        title = AppStrings.get(R.string.t_c6ec80e5881d),
        subtitle = AppStrings.get(R.string.t_921f8dadabdc),
        nightMode = false,
        defaultZoom = 0.35f
    )
}

// ───────────────────────── Night cam ─────────────────────────

@Composable
fun NightCamPage(modifier: Modifier = Modifier) {
    CameraZoomToolPage(
        modifier = modifier,
        title = AppStrings.get(R.string.t_39a342beb641),
        subtitle = AppStrings.get(R.string.t_5fd16febbb2f),
        nightMode = true,
        defaultZoom = 0f
    )
}

@Composable
private fun CameraZoomToolPage(
    modifier: Modifier,
    title: String,
    subtitle: String,
    nightMode: Boolean,
    defaultZoom: Float
) {
    val context = LocalContext.current
    var hasCamPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCamPerm = granted }

    var zoom by remember { mutableFloatStateOf(defaultZoom) }
    var torch by remember { mutableStateOf(nightMode) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(zoom, camera) {
        try {
            camera?.cameraControl?.setLinearZoom(zoom.coerceIn(0f, 1f))
        } catch (_: Exception) {
        }
    }
    LaunchedEffect(torch, camera) {
        try {
            if (camera?.cameraInfo?.hasFlashUnit() == true) {
                camera?.cameraControl?.enableTorch(torch)
            }
        } catch (_: Exception) {
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))

        if (!hasCamPerm) {
            Text(AppStrings.get(R.string.t_2985b99bf232), color = MaterialTheme.colorScheme.error)
            Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                Text(AppStrings.get(R.string.t_cbdb42e08cb0))
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.Black, RoundedCornerShape(12.dp))
            ) {
                CameraPreview(
                    modifier = Modifier.fillMaxSize(),
                    nightMode = nightMode,
                    onCameraReady = { camera = it },
                    onError = { error = it }
                )
                // Crosshair for magnifier
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(48.dp)
                        .background(Color.Transparent)
                ) {
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(40.dp)
                            .background(Color.White.copy(alpha = 0.15f), CircleShape)
                    )
                }
            }

            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.ZoomIn, null)
                Spacer(Modifier.width(8.dp))
                Text(AppStrings.get(R.string.fmt_zoom_pct, (zoom * 100).roundToInt()), modifier = Modifier.weight(1f))
                if (camera?.cameraInfo?.hasFlashUnit() == true) {
                    IconButton(onClick = { torch = !torch }) {
                        Icon(
                            if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                            contentDescription = AppStrings.get(R.string.t_29279a74b90b),
                            tint = if (torch) Color(0xFFFFC107) else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            Slider(
                value = zoom,
                onValueChange = { zoom = it },
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}


// ───────────────────────── Camera preview host ─────────────────────────

@Composable
fun CameraPreview(
    modifier: Modifier = Modifier,
    nightMode: Boolean = false,
    enableAnalysis: Boolean = false,
    onFrameRed: ((Long, Double) -> Unit)? = null,
    onCameraReady: (Camera) -> Unit = {},
    onError: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    // Keep latest callback without rebinding camera
    val frameCb = remember { java.util.concurrent.atomic.AtomicReference(onFrameRed) }
    frameCb.set(onFrameRed)

    DisposableEffect(nightMode, enableAnalysis, lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        val mainExec = ContextCompat.getMainExecutor(context)
        var bound = true
        future.addListener({
            if (!bound) return@addListener
            try {
                val provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val selector = CameraSelector.DEFAULT_BACK_CAMERA
                val useCases = mutableListOf<androidx.camera.core.UseCase>(preview)
                if (enableAnalysis) {
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(analysisExecutor) { image ->
                        try {
                            val cb = frameCb.get()
                            if (cb != null) {
                                val red = averageCenterRed(image)
                                cb(System.currentTimeMillis(), red)
                            }
                        } finally {
                            image.close()
                        }
                    }
                    useCases += analysis
                }
                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    lifecycleOwner,
                    selector,
                    *useCases.toTypedArray()
                )
                if (nightMode) {
                    try {
                        val exp = camera.cameraInfo.exposureState
                        if (exp.isExposureCompensationSupported) {
                            camera.cameraControl.setExposureCompensationIndex(
                                exp.exposureCompensationRange.upper
                            )
                        }
                    } catch (_: Exception) {
                    }
                }
                onCameraReady(camera)
            } catch (e: Exception) {
                onError(e.message ?: AppStrings.get(R.string.t_973035e4c627))
            }
        }, mainExec)

        onDispose {
            bound = false
            val scope = CoroutineScope(Dispatchers.Main.immediate)
            scope.launch {
                try {
                    awaitCameraProvider(context).unbindAll()
                } catch (_: Exception) {
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier
    )
}

/** Mean luminance from Y center crop (proxy for red pulse under torch). */
private fun averageCenterRed(image: ImageProxy): Double {
    val yPlane = image.planes[0]
    val yBuf = yPlane.buffer
    val rowStride = yPlane.rowStride
    val w = image.width
    val h = image.height
    val cx = w / 2
    val cy = h / 2
    val half = (minOf(w, h) * 0.12).toInt().coerceAtLeast(8)
    var sum = 0L
    var count = 0
    val data = ByteArray(yBuf.remaining())
    yBuf.get(data)
    yBuf.rewind()
    for (yy in (cy - half) until (cy + half)) {
        if (yy !in 0 until h) continue
        val row = yy * rowStride
        for (xx in (cx - half) until (cx + half)) {
            if (xx !in 0 until w) continue
            val idx = row + xx
            if (idx in data.indices) {
                sum += (data[idx].toInt() and 0xFF)
                count++
            }
        }
    }
    return if (count == 0) 0.0 else sum.toDouble() / count
}

// ───────────────────────── Sound meter ─────────────────────────

@Composable
fun SoundMeterPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var hasMic by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMic = granted }

    var db by remember { mutableDoubleStateOf(0.0) }
    var peak by remember { mutableDoubleStateOf(0.0) }
    var available by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var maxSession by remember { mutableDoubleStateOf(0.0) }

    LaunchedEffect(hasMic, listening) {
        if (!hasMic || !listening) return@LaunchedEffect
        val meter = SoundMeter(context)
        meter.readings().collect { level ->
            available = level.available
            if (level.available) {
                db = level.db
                peak = level.peakDb
                if (level.db > maxSession) maxSession = level.db
            }
        }
    }

    val progress = ((db - 20.0) / 70.0).coerceIn(0.0, 1.0).toFloat()
    val barColor = when {
        db >= 85 -> Color(0xFFC62828)
        db >= 70 -> Color(0xFFEF6C00)
        db >= 50 -> Color(0xFFF9A825)
        else -> Color(0xFF2E7D32)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Filled.Mic, null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Text(AppStrings.get(R.string.t_cf4db8f1d716), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            AppStrings.get(R.string.t_423d83a9ec17),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        if (!hasMic) {
            Text(AppStrings.get(R.string.t_7f251b5c5208), color = MaterialTheme.colorScheme.error)
            Button(onClick = { permLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                Text(AppStrings.get(R.string.t_6bfb260a2668))
            }
        } else {
        Text(
            String.format("%.0f", db),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Bold,
            color = barColor
        )
        Text(AppStrings.get(R.string.t_9ba52d2c1cbb), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp),
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
        Spacer(Modifier.height(16.dp))
        Phase2Stat(AppStrings.get(R.string.t_02b4790e22fa), String.format("%.0f dB", peak))
        Phase2Stat(AppStrings.get(R.string.t_8449ce5d9517), String.format("%.0f dB", maxSession))
        Phase2Stat(
            AppStrings.get(R.string.t_8bf95f3e210d),
            when {
                db < 40 -> AppStrings.get(R.string.t_a6ae05027d3d)
                db < 60 -> AppStrings.get(R.string.t_49415c458c40)
                db < 75 -> AppStrings.get(R.string.t_d482885663bb)
                db < 90 -> AppStrings.get(R.string.t_9f92cd3d18e0)
                else -> AppStrings.get(R.string.t_052cd208b632)
            }
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { listening = !listening },
                modifier = Modifier.weight(1f)
            ) {
                Text(if (listening) AppStrings.get(R.string.t_6836d22455ee) else AppStrings.get(R.string.t_2e0e9dcca2a7))
            }
            OutlinedButton(
                onClick = { maxSession = 0.0 },
                modifier = Modifier.weight(1f)
            ) {
                Text(AppStrings.get(R.string.t_32fc23d96cfa))
            }
        }
        if (!available && listening) {
            Text(
                AppStrings.get(R.string.t_0714518d6f82),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        }
    }
}

// ───────────────────────── Heart rate ─────────────────────────

@Composable
fun HeartRatePage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var hasCam by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCam = granted }

    var measuring by remember { mutableStateOf(false) }
    var progressSec by remember { mutableIntStateOf(0) }
    var resultBpm by remember { mutableStateOf<Int?>(null) }
    var resultMsg by remember { mutableStateOf(AppStrings.get(R.string.t_4f946c014df2)) }
    var resultConf by remember { mutableFloatStateOf(0f) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val samples = remember { java.util.concurrent.ConcurrentLinkedDeque<Pair<Long, Double>>() }
    val measureDurationSec = 15

    LaunchedEffect(measuring, camera) {
        if (measuring && camera != null) {
            try {
                if (camera?.cameraInfo?.hasFlashUnit() == true) {
                    camera?.cameraControl?.enableTorch(true)
                }
            } catch (_: Exception) {
            }
            progressSec = 0
            samples.clear()
            resultBpm = null
            resultMsg = AppStrings.get(R.string.t_64bf447ef6d1)
            val start = System.currentTimeMillis()
            while (System.currentTimeMillis() - start < measureDurationSec * 1000L) {
                progressSec = ((System.currentTimeMillis() - start) / 1000L).toInt()
                delay(200)
            }
            val list = samples.toList()
            val est = HeartRateEstimator.estimate(list.map { it.first }, list.map { it.second })
            resultBpm = est.bpm
            resultMsg = est.message
            resultConf = est.confidence
            measuring = false
            try {
                camera?.cameraControl?.enableTorch(false)
            } catch (_: Exception) {
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp)
    ) {
        Text(AppStrings.get(R.string.t_0c6642330c19), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            AppStrings.get(R.string.t_57c4617d75db),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))

        if (!hasCam) {
            Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                Text(AppStrings.get(R.string.t_cbdb42e08cb0))
            }
        } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(Color.Black, RoundedCornerShape(12.dp))
        ) {
            if (measuring || resultBpm == null) {
                CameraPreview(
                    modifier = Modifier.fillMaxSize(),
                    nightMode = false,
                    enableAnalysis = measuring,
                    onFrameRed = { t, red ->
                        if (measuring) {
                            val last = samples.peekLast()?.first ?: 0L
                            if (t - last >= 50) {
                                samples.add(t to red)
                            }
                        }
                    },
                    onCameraReady = { camera = it }
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        resultBpm?.let { "$it" } ?: "—",
                        color = Color.White,
                        style = MaterialTheme.typography.displayLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (measuring) {
                LinearProgressIndicator(
                    progress = { progressSec / measureDurationSec.toFloat() },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(8.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            if (resultBpm != null) "${resultBpm} BPM" else resultMsg,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        if (resultBpm != null) {
            Text(
                resultMsg + AppStrings.get(R.string.fmt_confidence, (resultConf * 100).roundToInt()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (measuring) {
            Text(
                AppStrings.get(R.string.t_a1fd7a053e3e, progressSec, measureDurationSec),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                if (!measuring) {
                    resultBpm = null
                    measuring = true
                }
            },
            enabled = !measuring,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (measuring) AppStrings.get(R.string.t_a11331e08b49) else AppStrings.get(R.string.fmt_start_measure, measureDurationSec))
        }
        }
    }
}

// ───────────────────────── Screen torch / color strobe ─────────────────────────

@Composable
fun ScreenTorchPage(modifier: Modifier = Modifier) {
    var colorIndex by remember { mutableIntStateOf(0) }
    var strobe by remember { mutableStateOf(false) }
    var flashOn by remember { mutableStateOf(true) }
    var hz by remember { mutableFloatStateOf(2f) }
    var confirmStrobe by remember { mutableStateOf(false) }
    val keepScreenOn = strobe
    val view = LocalView.current

    val colors = listOf(
        Color.White to AppStrings.get(R.string.t_f62cc23e0153),
        Color(0xFFFFEB3B) to AppStrings.get(R.string.t_3070d7b4a1f6),
        Color(0xFFFF1744) to AppStrings.get(R.string.t_4330449c69ea),
        Color(0xFF00E676) to AppStrings.get(R.string.t_7948ec1e9bb6),
        Color(0xFF2979FF) to AppStrings.get(R.string.t_79f8323e9064)
    )

    DisposableEffect(keepScreenOn) {
        val previous = view.keepScreenOn
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = previous }
    }

    LaunchedEffect(strobe, hz) {
        if (!strobe) {
            flashOn = true
        } else {
            // Capped at 3 Hz for photosensitivity safety (WCAG flash threshold).
            val half = (500.0 / hz.coerceIn(1f, 3f)).toLong().coerceAtLeast(167L)
            while (true) {
                flashOn = true
                delay(half)
                flashOn = false
                delay(half)
            }
        }
    }

    val bg = if (flashOn) colors[colorIndex].first else Color.Black

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(16.dp)
        ) {
            Text(AppStrings.get(R.string.t_7d129218c01b), color = Color.White, fontWeight = FontWeight.Bold)
            Text(
                AppStrings.get(R.string.t_90bc2b4ead43),
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                colors.forEachIndexed { i, pair ->
                    FilterChip(
                        selected = colorIndex == i,
                        onClick = { colorIndex = i },
                        label = { Text(pair.second) }
                    )
                }
            }
            Text(AppStrings.get(R.string.fmt_strobe_hz_int, hz.roundToInt()), color = Color.White)
            Slider(
                value = hz,
                onValueChange = { hz = it },
                valueRange = 1f..3f
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (strobe) {
                            strobe = false
                        } else {
                            confirmStrobe = true
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (strobe) AppStrings.get(R.string.t_33f3513e139e) else AppStrings.get(R.string.t_34cad3f495f6))
                }
                OutlinedButton(
                    onClick = {
                        strobe = false
                        flashOn = true
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(AppStrings.get(R.string.t_b14512e064c8))
                }
            }
        }

        if (confirmStrobe) {
            AlertDialog(
                onDismissRequest = { confirmStrobe = false },
                title = { Text(AppStrings.get(R.string.t_7d129218c01b)) },
                text = {
                    Text(
                        "هشدار حساسیت به نور: نور چشمک‌زن ممکن است در افراد مبتلا به صرع حساس به نور باعث تشنج شود.\n" +
                            "Photosensitivity warning: flashing lights may trigger seizures in people with photosensitive epilepsy."
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmStrobe = false
                            strobe = true
                        }
                    ) {
                        Text(stringResource(R.string.continue_btn))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmStrobe = false }) {
                        Text(stringResource(R.string.download_action_cancel))
                    }
                }
            )
        }
    }
}

@Composable
private fun Phase2Stat(title: String, value: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        )
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

private suspend fun awaitCameraProvider(context: android.content.Context): ProcessCameraProvider {
    val future = ProcessCameraProvider.getInstance(context)
    if (future.isDone) return future.get()
    return suspendCancellableCoroutine { cont ->
        future.addListener(
            {
                try {
                    cont.resume(future.get())
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
        cont.invokeOnCancellation { future.cancel(false) }
    }
}

package com.peaks.tracker.ui.tools
import com.peaks.tracker.ui.i18n.AppStrings

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.peaks.tracker.BuildConfig
import com.peaks.tracker.data.sensors.FlashMode
import com.peaks.tracker.data.util.GeoUtils
import com.peaks.tracker.data.util.PrefsManager
import com.peaks.tracker.data.util.SunCalculator
import com.peaks.tracker.ui.theme.ColorPalette
import com.peaks.tracker.ui.theme.CompassRose
import com.peaks.tracker.ui.theme.EmergencyRed
import com.peaks.tracker.ui.theme.ThemeMode
import com.peaks.tracker.ui.components.IconBadge
import com.peaks.tracker.ui.components.PeakTopBar
import com.peaks.tracker.data.util.AppLanguage
import com.peaks.tracker.R
import androidx.compose.ui.res.stringResource
import kotlin.math.cos
import kotlin.math.sin
import android.content.Context
import java.io.File

enum class ToolPage {
    HUB, COMPASS, FLASHLIGHT, SOS, DISTANCE, ALTIMETER,
    CONVERTER, SUN, CHECKLIST, PACE, SETTINGS, OFFLINE_MAPS,
    // Phase 1 outdoor suite
    SPEEDOMETER, LEVELER, MY_PIN, AIR_PRESSURE, SIGNAL, METAL_DETECTOR, STEPS,
    // Phase 2 — camera / sound / light
    MAGNIFIER, NIGHT_CAM, SOUND_METER, HEART_RATE, SCREEN_TORCH,
    // Phase 3 — LAN (no internet)
    WALKIE_TALKIE, FILE_TRANSFER, LAN_INFO,
    WEATHER
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    onBack: () -> Unit,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    colorPalette: ColorPalette = ColorPalette.FOREST,
    onColorPaletteChange: (ColorPalette) -> Unit = {},
    language: AppLanguage = AppLanguage.ENGLISH,
    onLanguageChange: (AppLanguage) -> Unit = {},
    widgetMyLocation: Boolean = false,
    widgetCompass: Boolean = false,
    widgetAltitude: Boolean = false,
    widgetSpeed: Boolean = false,
    widgetCorner: String = "bottom_end",
    onWidgetMyLocation: (Boolean) -> Unit = {},
    onWidgetCompass: (Boolean) -> Unit = {},
    onWidgetAltitude: (Boolean) -> Unit = {},
    onWidgetSpeed: (Boolean) -> Unit = {},
    onWidgetCorner: (String) -> Unit = {},
    onRestartTour: () -> Unit = {},
    /** Open directly on a sub-page (e.g. offline maps from map hamburger). */
    initialPage: ToolPage = ToolPage.HUB,
    viewModel: ToolsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf(initialPage) }
    // Where OFFLINE_MAPS was opened from (hub or settings) so back is correct.
    var offlineMapsReturnTo by remember {
        mutableStateOf(if (initialPage == ToolPage.OFFLINE_MAPS) ToolPage.HUB else ToolPage.HUB)
    }
    val context = LocalContext.current

    fun openPage(target: ToolPage) {
        if (target == ToolPage.OFFLINE_MAPS) {
            offlineMapsReturnTo = page
        }
        page = target
    }

    fun navigateUp() {
        when (page) {
            ToolPage.HUB -> onBack()
            ToolPage.OFFLINE_MAPS -> {
                // If we were opened directly on offline maps, leave tools entirely.
                if (initialPage == ToolPage.OFFLINE_MAPS && offlineMapsReturnTo == ToolPage.HUB) {
                    onBack()
                } else {
                    page = offlineMapsReturnTo
                }
            }
            else -> page = ToolPage.HUB
        }
    }

    // System back must stay inside Tools (do not pop straight to map from offline page).
    BackHandler(enabled = true) {
        navigateUp()
    }

    Scaffold(
        topBar = {
            PeakTopBar(
                title = when (page) {
                    ToolPage.HUB -> AppStrings.get(R.string.t_e898e1762306)
                    ToolPage.COMPASS -> AppStrings.get(R.string.t_0674b23b4caa)
                    ToolPage.FLASHLIGHT -> AppStrings.get(R.string.t_affcd9e8e03a)
                    ToolPage.SOS -> AppStrings.get(R.string.t_a4b63ccd5ca1)
                    ToolPage.DISTANCE -> AppStrings.get(R.string.t_3256d3f1d2c4)
                    ToolPage.ALTIMETER -> AppStrings.get(R.string.t_8ece16e7b34a)
                    ToolPage.CONVERTER -> AppStrings.get(R.string.t_65e684a8ae47)
                    ToolPage.SUN -> AppStrings.get(R.string.t_a8154349e438)
                    ToolPage.CHECKLIST -> AppStrings.get(R.string.t_fdef6a2cdcbd)
                    ToolPage.PACE -> AppStrings.get(R.string.t_73c9092d8aa8)
                    ToolPage.SETTINGS -> AppStrings.get(R.string.t_b67081a58bbf)
                    ToolPage.OFFLINE_MAPS -> AppStrings.get(R.string.t_186198c3e8b6)
                    ToolPage.SPEEDOMETER -> AppStrings.get(R.string.t_8f9fc45814e6)
                    ToolPage.LEVELER -> AppStrings.get(R.string.t_5f7faed9ebd6)
                    ToolPage.MY_PIN -> AppStrings.get(R.string.t_e2562d3458d6)
                    ToolPage.AIR_PRESSURE -> AppStrings.get(R.string.t_c60e4c9cd653)
                    ToolPage.SIGNAL -> AppStrings.get(R.string.t_1e1fa4e65a02)
                    ToolPage.METAL_DETECTOR -> AppStrings.get(R.string.t_a6509386fdf4)
                    ToolPage.STEPS -> AppStrings.get(R.string.t_ff925f345fdd)
                    ToolPage.MAGNIFIER -> AppStrings.get(R.string.t_c6ec80e5881d)
                    ToolPage.NIGHT_CAM -> AppStrings.get(R.string.t_39a342beb641)
                    ToolPage.SOUND_METER -> AppStrings.get(R.string.t_cf4db8f1d716)
                    ToolPage.HEART_RATE -> AppStrings.get(R.string.t_0c6642330c19)
                    ToolPage.SCREEN_TORCH -> AppStrings.get(R.string.t_339a32ddfb00)
                    ToolPage.WALKIE_TALKIE -> AppStrings.get(R.string.t_ac2d4f3adf1b)
                    ToolPage.FILE_TRANSFER -> AppStrings.get(R.string.t_bf73826db5f8)
                    ToolPage.LAN_INFO -> AppStrings.get(R.string.t_442b0162282f)
                    ToolPage.WEATHER -> AppStrings.get(R.string.weather_title)
                },
                onBack = { navigateUp() },
                emergency = page == ToolPage.SOS
            )
        }
    ) { padding ->
        when (page) {
            ToolPage.HUB -> ToolsHub(
                modifier = Modifier.padding(padding),
                onOpen = { openPage(it) },
                sosActive = state.sosActive
            )
            ToolPage.COMPASS -> CompassPage(
                modifier = Modifier.padding(padding),
                state = state
            )
            ToolPage.FLASHLIGHT -> FlashlightPage(
                modifier = Modifier.padding(padding),
                state = state,
                onMode = viewModel::setFlashMode,
                onStrobeHalfMs = viewModel::setStrobeHalfMs
            )
            ToolPage.SOS -> SosPage(
                modifier = Modifier.padding(padding),
                state = state,
                onActivate = viewModel::activateSos,
                onDeactivate = viewModel::deactivateSos,
                onPhoneChange = viewModel::setEmergencyPhone,
                onMessageChange = viewModel::setEmergencyMessage,
                onShare = {
                    context.startActivity(
                        Intent.createChooser(viewModel.buildShareLocationIntent(), AppStrings.get(R.string.t_544b8cc05f11))
                    )
                },
                onSms = {
                    viewModel.buildSmsIntent()?.let { context.startActivity(it) }
                },
                onCall = {
                    viewModel.buildCallIntent()?.let { context.startActivity(it) }
                },
                onMap = {
                    try {
                        context.startActivity(viewModel.buildGeoIntent())
                    } catch (_: Exception) { }
                }
            )
            ToolPage.DISTANCE -> DistancePage(
                modifier = Modifier.padding(padding),
                state = state,
                onPointA = viewModel::setPointA,
                onPointB = viewModel::setPointB,
                onElevA = viewModel::setElevA,
                onElevB = viewModel::setElevB,
                onMyA = viewModel::useMyLocationAsA,
                onMyB = viewModel::useMyLocationAsB,
                onSpeed = viewModel::setWalkingSpeed
            )
            ToolPage.ALTIMETER -> AltimeterPage(
                modifier = Modifier.padding(padding),
                state = state
            )
            ToolPage.CONVERTER -> ConverterPage(
                modifier = Modifier.padding(padding),
                state = state,
                onConvert = viewModel::convert
            )
            ToolPage.SUN -> SunPage(
                modifier = Modifier.padding(padding),
                state = state
            )
            ToolPage.WEATHER -> WeatherPage(
                modifier = Modifier.padding(padding),
                weather = state.weather,
                loading = state.weatherLoading,
                gpsOk = state.gpsHasFix,
                onRefresh = { viewModel.refreshWeather(force = true) }
            )
            ToolPage.CHECKLIST -> ChecklistPage(
                modifier = Modifier.padding(padding),
                state = state,
                onToggle = viewModel::setChecklistItem,
                onReset = viewModel::resetChecklist
            )
            ToolPage.PACE -> PacePage(
                modifier = Modifier.padding(padding),
                state = state,
                onDistance = viewModel::setPaceDistance,
                onHours = viewModel::setPaceHours,
                onMinutes = viewModel::setPaceMinutes
            )
            ToolPage.SETTINGS -> SettingsPage(
                modifier = Modifier.padding(padding),
                themeMode = themeMode,
                onThemeChange = onThemeChange,
                colorPalette = colorPalette,
                onColorPaletteChange = onColorPaletteChange,
                language = language,
                onLanguageChange = onLanguageChange,
                widgetMyLocation = widgetMyLocation,
                widgetCompass = widgetCompass,
                widgetAltitude = widgetAltitude,
                widgetSpeed = widgetSpeed,
                widgetCorner = widgetCorner,
                onWidgetMyLocation = onWidgetMyLocation,
                onWidgetCompass = onWidgetCompass,
                onWidgetAltitude = onWidgetAltitude,
                onWidgetSpeed = onWidgetSpeed,
                onWidgetCorner = onWidgetCorner,
                walkingSpeed = state.walkingSpeedKmh,
                onSpeed = viewModel::setWalkingSpeed,
                onOpenOfflineMaps = { openPage(ToolPage.OFFLINE_MAPS) },
                onRestartTour = onRestartTour
            )
            ToolPage.OFFLINE_MAPS -> OfflineMapsPage(
                modifier = Modifier.padding(padding),
                userLat = state.userLat,
                userLon = state.userLon
            )
            ToolPage.SPEEDOMETER -> SpeedometerPage(
                modifier = Modifier.padding(padding),
                state = state,
                onResetTrip = viewModel::resetTrip,
                onUnit = viewModel::setSpeedUnit
            )
            ToolPage.LEVELER -> LevelerPage(
                modifier = Modifier.padding(padding),
                state = state
            )
            ToolPage.MY_PIN -> MyPinPage(
                modifier = Modifier.padding(padding),
                state = state,
                onRefreshAddress = viewModel::refreshPinAddress,
                onShare = {
                    context.startActivity(
                        Intent.createChooser(viewModel.buildShareLocationIntent(), AppStrings.get(R.string.t_544b8cc05f11))
                    )
                }
            )
            ToolPage.AIR_PRESSURE -> AirPressurePage(
                modifier = Modifier.padding(padding),
                state = state
            )
            ToolPage.SIGNAL -> SignalStrengthPage(
                modifier = Modifier.padding(padding),
                state = state
            )
            ToolPage.METAL_DETECTOR -> MetalDetectorPage(
                modifier = Modifier.padding(padding),
                state = state,
                onCalibrate = viewModel::calibrateMetalDetector
            )
            ToolPage.STEPS -> StepsPage(
                modifier = Modifier.padding(padding),
                state = state,
                onReset = viewModel::resetStepSession
            )
            ToolPage.MAGNIFIER -> MagnifierPage(modifier = Modifier.padding(padding))
            ToolPage.NIGHT_CAM -> NightCamPage(modifier = Modifier.padding(padding))
            ToolPage.SOUND_METER -> SoundMeterPage(modifier = Modifier.padding(padding))
            ToolPage.HEART_RATE -> HeartRatePage(modifier = Modifier.padding(padding))
            ToolPage.SCREEN_TORCH -> ScreenTorchPage(modifier = Modifier.padding(padding))
            ToolPage.WALKIE_TALKIE -> WalkieTalkiePage(modifier = Modifier.padding(padding))
            ToolPage.FILE_TRANSFER -> FileTransferPage(modifier = Modifier.padding(padding))
            ToolPage.LAN_INFO -> LanHubInfoPage(modifier = Modifier.padding(padding))
        }
    }
}

@Composable
private fun ToolsHub(
    modifier: Modifier = Modifier,
    onOpen: (ToolPage) -> Unit,
    sosActive: Boolean
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            AppStrings.get(R.string.t_72873d2daf4a),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        ToolTile(
            title = AppStrings.get(R.string.t_ac2d4f3adf1b),
            subtitle = AppStrings.get(R.string.t_39532bf807fd),
            icon = Icons.Filled.RecordVoiceOver,
            color = Color(0xFF00695C),
            onClick = { onOpen(ToolPage.WALKIE_TALKIE) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_50502e661fc1),
            subtitle = AppStrings.get(R.string.t_9991b00896c5),
            icon = Icons.Filled.SwapHoriz,
            color = Color(0xFF4527A0),
            onClick = { onOpen(ToolPage.FILE_TRANSFER) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_442b0162282f),
            subtitle = AppStrings.get(R.string.t_3049e80f24a3),
            icon = Icons.Filled.Wifi,
            color = Color(0xFF0277BD),
            onClick = { onOpen(ToolPage.LAN_INFO) }
        )
        Text(
            AppStrings.get(R.string.t_420900d36d92),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
        ToolTile(
            title = AppStrings.get(R.string.t_c6ec80e5881d),
            subtitle = AppStrings.get(R.string.t_8e51a9c0443c),
            icon = Icons.Filled.ZoomIn,
            color = Color(0xFF00838F),
            onClick = { onOpen(ToolPage.MAGNIFIER) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_39a342beb641),
            subtitle = AppStrings.get(R.string.t_52d8dcdc0585),
            icon = Icons.Filled.DarkMode,
            color = Color(0xFF283593),
            onClick = { onOpen(ToolPage.NIGHT_CAM) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_adc7128a20a0),
            subtitle = AppStrings.get(R.string.t_7469303604e4),
            icon = Icons.Filled.Mic,
            color = Color(0xFF6A1B9A),
            onClick = { onOpen(ToolPage.SOUND_METER) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_0c6642330c19),
            subtitle = AppStrings.get(R.string.t_c6d023dc4d84),
            icon = Icons.Filled.Favorite,
            color = Color(0xFFC62828),
            onClick = { onOpen(ToolPage.HEART_RATE) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_7d129218c01b),
            subtitle = AppStrings.get(R.string.t_c063393baf66),
            icon = Icons.Filled.Highlight,
            color = Color(0xFFF9A825),
            onClick = { onOpen(ToolPage.SCREEN_TORCH) }
        )
        Text(
            AppStrings.get(R.string.t_9e10cd3d7b57),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
        ToolTile(
            title = AppStrings.get(R.string.t_e366a11a2d63),
            subtitle = AppStrings.get(R.string.t_4f006284ced8),
            icon = Icons.Filled.Speed,
            color = Color(0xFFD84315),
            onClick = { onOpen(ToolPage.SPEEDOMETER) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_5f7faed9ebd6),
            subtitle = AppStrings.get(R.string.t_77c0606bd9fa),
            icon = Icons.Filled.SquareFoot,
            color = Color(0xFF3949AB),
            onClick = { onOpen(ToolPage.LEVELER) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_f14eef424bed),
            subtitle = AppStrings.get(R.string.t_f9f6eb954b98),
            icon = Icons.Filled.MyLocation,
            color = Color(0xFF00838F),
            onClick = { onOpen(ToolPage.MY_PIN) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_c60e4c9cd653),
            subtitle = AppStrings.get(R.string.t_b39271aad5a1),
            icon = Icons.Filled.Compress,
            color = Color(0xFF5E35B1),
            onClick = { onOpen(ToolPage.AIR_PRESSURE) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_1e1fa4e65a02),
            subtitle = AppStrings.get(R.string.t_c38533cd3a13),
            icon = Icons.Filled.SignalCellularAlt,
            color = Color(0xFF00695C),
            onClick = { onOpen(ToolPage.SIGNAL) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_a6509386fdf4),
            subtitle = AppStrings.get(R.string.t_4e582b1c4841),
            icon = Icons.Filled.Sensors,
            color = Color(0xFF6D4C41),
            onClick = { onOpen(ToolPage.METAL_DETECTOR) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_ff925f345fdd),
            subtitle = AppStrings.get(R.string.t_8b6cafd420ec),
            icon = Icons.Filled.DirectionsWalk,
            color = Color(0xFF2E7D32),
            onClick = { onOpen(ToolPage.STEPS) }
        )
        Text(
            AppStrings.get(R.string.t_92445645bc76),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
        ToolTile(
            title = AppStrings.get(R.string.t_815aaa7a2c42),
            subtitle = AppStrings.get(R.string.t_5e625ac45bb1),
            icon = Icons.Filled.Explore,
            color = Color(0xFF1565C0),
            onClick = { onOpen(ToolPage.COMPASS) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_55870cd8d8ca),
            subtitle = AppStrings.get(R.string.t_87dfee7e522d),
            icon = Icons.Filled.FlashlightOn,
            color = Color(0xFFF9A825),
            onClick = { onOpen(ToolPage.FLASHLIGHT) }
        )
        ToolTile(
            title = if (sosActive) AppStrings.get(R.string.t_3379ea6cf765) else AppStrings.get(R.string.t_6175a68bc0a1),
            subtitle = AppStrings.get(R.string.t_e4e4322f4ef7),
            icon = Icons.Filled.Sos,
            color = EmergencyRed,
            onClick = { onOpen(ToolPage.SOS) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_a9b6772cf761),
            subtitle = AppStrings.get(R.string.t_3594a4f40262),
            icon = Icons.Filled.Straighten,
            color = Color(0xFF00897B),
            onClick = { onOpen(ToolPage.DISTANCE) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_138d96662843),
            subtitle = AppStrings.get(R.string.t_1c685408a1b5),
            icon = Icons.Filled.Terrain,
            color = Color(0xFF6A1B9A),
            onClick = { onOpen(ToolPage.ALTIMETER) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_290193517fac),
            subtitle = AppStrings.get(R.string.t_dd4a6a4556ff),
            icon = Icons.Filled.WbTwilight,
            color = Color(0xFFEF6C00),
            onClick = { onOpen(ToolPage.SUN) }
        )
        ToolTile(
            title = AppStrings.get(R.string.weather_title),
            subtitle = AppStrings.get(R.string.checklist_check_weather),
            icon = Icons.Filled.Cloud,
            color = Color(0xFF0277BD),
            onClick = { onOpen(ToolPage.WEATHER) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_fdef6a2cdcbd),
            subtitle = AppStrings.get(R.string.t_0d65b23de2f3),
            icon = Icons.Filled.Checklist,
            color = Color(0xFF2E7D32),
            onClick = { onOpen(ToolPage.CHECKLIST) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_73c9092d8aa8),
            subtitle = AppStrings.get(R.string.t_f53895a2e4b5),
            icon = Icons.Filled.Speed,
            color = Color(0xFF00838F),
            onClick = { onOpen(ToolPage.PACE) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_65e684a8ae47),
            subtitle = AppStrings.get(R.string.t_926e55e6f522),
            icon = Icons.Filled.SwapHoriz,
            color = Color(0xFF5D4037),
            onClick = { onOpen(ToolPage.CONVERTER) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_0af3f3951830),
            subtitle = AppStrings.get(R.string.t_0e9d8c5f39da),
            icon = Icons.Filled.CloudDownload,
            color = Color(0xFF00897B),
            onClick = { onOpen(ToolPage.OFFLINE_MAPS) }
        )
        ToolTile(
            title = AppStrings.get(R.string.t_418f2d5e7c96),
            subtitle = AppStrings.get(R.string.t_f19dbab2cabd),
            icon = Icons.Filled.Settings,
            color = MaterialTheme.colorScheme.primary,
            onClick = { onOpen(ToolPage.SETTINGS) }
        )
    }
}

@Composable
private fun ToolTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(icon, color, size = 52.dp, iconSize = 26.dp)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Filled.ChevronLeft, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CompassPage(modifier: Modifier = Modifier, state: ToolsUiState) {
    val azimuth = state.compass.azimuthDegrees
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!state.hasCompass && !state.compass.hasSensor) {
            Text(AppStrings.get(R.string.t_abe7dc3d9d06), color = MaterialTheme.colorScheme.error)
        } else {
        Spacer(Modifier.height(16.dp))
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(280.dp)) {
            CompassRoseCanvas(azimuth = azimuth)
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "${azimuth.toInt()}°",
            style = MaterialTheme.typography.displayMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            GeoUtils.cardinalFa(azimuth.toDouble()),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(8.dp))
        val accLabel = when (state.compass.accuracy) {
            3 -> AppStrings.get(R.string.t_6a527187f379)
            2 -> AppStrings.get(R.string.t_39e60118e034)
            1 -> AppStrings.get(R.string.t_cf5a0b36bab7)
            else -> AppStrings.get(R.string.t_12fc3f06a2c8)
        }
        Text(accLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        AssistChip(
            onClick = {},
            label = {
                Text(
                    if (state.gpsHasFix) {
                        val prov = when (state.locationProvider.lowercase()) {
                            "gps" -> AppStrings.get(R.string.loc_provider_gps)
                            "fused" -> AppStrings.get(R.string.loc_provider_fused)
                            "network" -> AppStrings.get(R.string.loc_provider_network)
                            "passive" -> AppStrings.get(R.string.loc_provider_passive)
                            "last" -> AppStrings.get(R.string.loc_provider_last)
                            else -> state.locationProvider
                        }
                        AppStrings.get(
                            R.string.fmt_location_provider_acc,
                            prov,
                            state.gpsAccuracy.toInt()
                        )
                    } else {
                        AppStrings.get(R.string.t_6d6e33eaf894)
                    }
                )
            },
            leadingIcon = {
                Icon(
                    if (state.gpsHasFix) Icons.Filled.GpsFixed else Icons.Filled.GpsNotFixed,
                    null
                )
            }
        )
        Spacer(Modifier.height(8.dp))
        Text(
            AppStrings.get(R.string.t_fac95596d2f6),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        }
    }
}

@Composable
private fun CompassRoseCanvas(azimuth: Float) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cx = size.width / 2
        val cy = size.height / 2
        val r = size.minDimension / 2 * 0.92f

        rotate(degrees = -azimuth, pivot = Offset(cx, cy)) {
            drawCircle(color = surfaceVariant, radius = r, center = Offset(cx, cy))
            drawCircle(
                color = primary,
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 4.dp.toPx())
            )
            for (i in 0 until 36) {
                val angle = Math.toRadians((i * 10).toDouble())
                val outer = r - 4.dp.toPx()
                val inner = if (i % 3 == 0) r - 22.dp.toPx() else r - 12.dp.toPx()
                val sx = cx + cos(angle - Math.PI / 2).toFloat() * inner
                val sy = cy + sin(angle - Math.PI / 2).toFloat() * inner
                val ex = cx + cos(angle - Math.PI / 2).toFloat() * outer
                val ey = cy + sin(angle - Math.PI / 2).toFloat() * outer
                drawLine(
                    color = if (i == 0) CompassRose else onSurface.copy(alpha = 0.5f),
                    start = Offset(sx, sy),
                    end = Offset(ex, ey),
                    strokeWidth = if (i % 3 == 0) 4f else 2f,
                    cap = StrokeCap.Round
                )
            }
            val tipY = cy - r + 28.dp.toPx()
            drawLine(
                color = CompassRose,
                start = Offset(cx, cy + 20.dp.toPx()),
                end = Offset(cx, tipY),
                strokeWidth = 8.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = onSurface.copy(alpha = 0.35f),
                start = Offset(cx, cy - 20.dp.toPx()),
                end = Offset(cx, cy + r - 28.dp.toPx()),
                strokeWidth = 6.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
        drawCircle(color = primary, radius = 10.dp.toPx(), center = Offset(cx, cy))
        drawCircle(color = Color.White, radius = 4.dp.toPx(), center = Offset(cx, cy))
        val triTop = Offset(cx, 8.dp.toPx())
        drawLine(primary, Offset(cx - 10.dp.toPx(), 22.dp.toPx()), triTop, 4.dp.toPx())
        drawLine(primary, Offset(cx + 10.dp.toPx(), 22.dp.toPx()), triTop, 4.dp.toPx())
    }
}

@Composable
private fun FlashlightPage(
    modifier: Modifier = Modifier,
    state: ToolsUiState,
    onMode: (FlashMode) -> Unit,
    onStrobeHalfMs: (Long) -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!state.hasFlash) {
            Text(AppStrings.get(R.string.t_221f0aceef21), color = MaterialTheme.colorScheme.error)
        } else {
        Icon(
            Icons.Filled.FlashlightOn,
            null,
            modifier = Modifier.size(72.dp),
            tint = if (state.flashMode != FlashMode.OFF)
                Color(0xFFFFEB3B) else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            when (state.flashMode) {
                FlashMode.OFF -> AppStrings.get(R.string.t_551b1db85bf7)
                FlashMode.NORMAL -> AppStrings.get(R.string.t_b117dff3c5ee)
                FlashMode.SOS -> AppStrings.get(R.string.t_dc0acf6635c7)
                FlashMode.STROBE -> AppStrings.get(R.string.t_8a5f916a9e61)
                FlashMode.BEACON -> AppStrings.get(R.string.t_0382bd00b199)
            },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        FlashMode.entries.forEach { mode ->
            val label = when (mode) {
                FlashMode.OFF -> AppStrings.get(R.string.t_551b1db85bf7)
                FlashMode.NORMAL -> AppStrings.get(R.string.t_a37fb5d2690c)
                FlashMode.SOS -> "SOS — ··· ——— ···"
                FlashMode.STROBE -> AppStrings.get(R.string.t_90782c761197)
                FlashMode.BEACON -> AppStrings.get(R.string.t_af2db162f8c2)
            }
            FilterChip(
                selected = state.flashMode == mode,
                onClick = { onMode(mode) },
                label = { Text(label) },
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = {
                    if (state.flashMode == mode) Icon(Icons.Filled.Check, null)
                }
            )
        }
        if (state.flashMode == FlashMode.STROBE) {
            val hz = (1000.0 / (2.0 * state.strobeHalfMs)).coerceIn(1.0, 3.0)
            Text(
                AppStrings.get(R.string.fmt_strobe_hz, hz),
                style = MaterialTheme.typography.titleSmall
            )
            Slider(
                value = state.strobeHalfMs.toFloat(),
                onValueChange = { onStrobeHalfMs(it.toLong()) },
                valueRange = 167f..500f,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                AppStrings.get(R.string.t_bc63fe3c0892),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                AppStrings.get(R.string.strobe_photosensitivity_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center
            )
        }
        Text(
            AppStrings.get(R.string.t_a9bce00e11a7),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        }
    }
}

@Composable
private fun SosPage(
    modifier: Modifier = Modifier,
    state: ToolsUiState,
    onActivate: () -> Unit,
    onDeactivate: () -> Unit,
    onPhoneChange: (String) -> Unit,
    onMessageChange: (String) -> Unit,
    onShare: () -> Unit,
    onSms: () -> Unit,
    onCall: () -> Unit,
    onMap: () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            AppStrings.get(R.string.t_47fa0b44ea7b),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Button(
            onClick = { if (state.sosActive) onDeactivate() else onActivate() },
            modifier = Modifier.size(160.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (state.sosActive) Color(0xFFB71C1C) else EmergencyRed
            )
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.Sos, null, modifier = Modifier.size(48.dp))
                Text(
                    if (state.sosActive) AppStrings.get(R.string.t_4a387639886f) else AppStrings.get(R.string.t_a603b29b65ca),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }
        }

        if (state.sosActive) {
            Text(
                AppStrings.get(R.string.t_b763ed0eed5d),
                color = EmergencyRed,
                fontWeight = FontWeight.Bold
            )
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AppStrings.get(R.string.t_c8c2a6952790), fontWeight = FontWeight.Bold)
                Text(
                    if (state.gpsHasFix)
                        String.format("%.5f, %.5f  (±%dm)", state.userLat, state.userLon, state.gpsAccuracy.toInt())
                    else
                        AppStrings.get(R.string.fmt_gps_unavailable, String.format("%.5f, %.5f", state.userLat, state.userLon))
                )
                if (state.dmsLat.isNotBlank()) {
                    Text("${state.dmsLat}  /  ${state.dmsLon}", style = MaterialTheme.typography.bodySmall)
                }
                state.userAltitude?.let {
                    Text(AppStrings.get(R.string.fmt_altitude_m, it.toInt()))
                }
            }
        }

        OutlinedTextField(
            value = state.emergencyPhone,
            onValueChange = onPhoneChange,
            label = { Text(AppStrings.get(R.string.t_37a59ca8421e)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            leadingIcon = { Icon(Icons.Filled.Phone, null) }
        )
        OutlinedTextField(
            value = state.emergencyMessage,
            onValueChange = onMessageChange,
            label = { Text(AppStrings.get(R.string.t_8a3f75e0212e)) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onShare, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Share, null)
                Spacer(Modifier.width(4.dp))
                Text(AppStrings.get(R.string.t_2b0e75609877))
            }
            OutlinedButton(onClick = onSms, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Sms, null)
                Spacer(Modifier.width(4.dp))
                Text(AppStrings.get(R.string.t_02b423285a21))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCall, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Call, null)
                Spacer(Modifier.width(4.dp))
                Text(AppStrings.get(R.string.t_109807380624))
            }
            OutlinedButton(onClick = onMap, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Map, null)
                Spacer(Modifier.width(4.dp))
                Text(AppStrings.get(R.string.t_39ab91bd579d))
            }
        }

        Text(
            AppStrings.get(R.string.t_fb5ba6b78aa2),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DistancePage(
    modifier: Modifier = Modifier,
    state: ToolsUiState,
    onPointA: (String, String) -> Unit,
    onPointB: (String, String) -> Unit,
    onElevA: (String) -> Unit,
    onElevB: (String) -> Unit,
    onMyA: () -> Unit,
    onMyB: () -> Unit,
    onSpeed: (Float) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(AppStrings.get(R.string.t_83144fceb187), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.pointALat,
                onValueChange = { onPointA(it, state.pointALon) },
                label = { Text(AppStrings.get(R.string.t_6e63a5f0afb6)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            OutlinedTextField(
                value = state.pointALon,
                onValueChange = { onPointA(state.pointALat, it) },
                label = { Text(AppStrings.get(R.string.t_db0dc5260f73)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.elevA,
                onValueChange = onElevA,
                label = { Text(AppStrings.get(R.string.t_4c42b69b2e48)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            TextButton(onClick = onMyA) { Text(AppStrings.get(R.string.t_e2562d3458d6)) }
        }

        Text(AppStrings.get(R.string.t_ed6109fa7e0a), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.pointBLat,
                onValueChange = { onPointB(it, state.pointBLon) },
                label = { Text(AppStrings.get(R.string.t_6e63a5f0afb6)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            OutlinedTextField(
                value = state.pointBLon,
                onValueChange = { onPointB(state.pointBLat, it) },
                label = { Text(AppStrings.get(R.string.t_db0dc5260f73)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.elevB,
                onValueChange = onElevB,
                label = { Text(AppStrings.get(R.string.t_e20ea092ac10)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            TextButton(onClick = onMyB) { Text(AppStrings.get(R.string.t_e2562d3458d6)) }
        }

        Text("Walking speed: ${String.format("%.1f", state.walkingSpeedKmh)} km/h", fontWeight = FontWeight.Medium)
        Slider(
            value = state.walkingSpeedKmh,
            onValueChange = onSpeed,
            valueRange = 1f..10f,
            steps = 17
        )

        state.estimatedDistanceM?.let { dist ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(AppStrings.get(R.string.t_21aaacba5888), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("Distance: ${GeoUtils.formatDistance(dist)}")
                    state.estimatedBearing?.let {
                        Text("Bearing: ${it.toInt()}° (${GeoUtils.cardinalFa(it)})")
                    }
                    state.estimatedMinutes?.let {
                        Text("Walking ETA: ${GeoUtils.formatDurationMinutes(it)}")
                    }
                    state.naismithMinutes?.let {
                        Text("Naismith (with climb): ${GeoUtils.formatDurationMinutes(it)}")
                    }
                    state.slopePercent?.let { pct ->
                        Text(
                            AppStrings.get(
                                R.string.fmt_slope,
                                pct,
                                state.slopeDegrees ?: 0.0
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AltimeterPage(modifier: Modifier = Modifier, state: ToolsUiState) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            Icons.Filled.Terrain,
            null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Text(
            state.userAltitude?.let { "${it.toInt()}" } ?: "—",
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(AppStrings.get(R.string.t_1e82c8f9c23b), style = MaterialTheme.typography.titleMedium)
        state.userAltitude?.let {
            Text(AppStrings.get(R.string.fmt_feet, GeoUtils.metersToFeet(it).toInt()), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
        InfoRow(AppStrings.get(R.string.t_278390127bc7), if (state.gpsHasFix) AppStrings.get(R.string.t_25c499f43398) else AppStrings.get(R.string.t_5a3d9bfef3f1))
        InfoRow(AppStrings.get(R.string.t_7845a4d1987c), if (state.gpsHasFix) AppStrings.get(R.string.fmt_gps_acc_short, state.gpsAccuracy.toInt()) else "—")
        InfoRow(AppStrings.get(R.string.t_6e63a5f0afb6), String.format("%.6f", state.userLat))
        InfoRow(AppStrings.get(R.string.t_db0dc5260f73), String.format("%.6f", state.userLon))
        if (state.dmsLat.isNotBlank()) {
            InfoRow(AppStrings.get(R.string.t_1a299927775c), state.dmsLat)
            InfoRow(AppStrings.get(R.string.t_378c29af5bae), state.dmsLon)
        }
        Text(
            AppStrings.get(R.string.t_0b107a5df000),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ConverterPage(
    modifier: Modifier = Modifier,
    state: ToolsUiState,
    onConvert: (String, String) -> Unit
) {
    val units = listOf("m", "ft", "km", "mi")
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = state.convertInput,
            onValueChange = { onConvert(it, state.convertFrom) },
            label = { Text(AppStrings.get(R.string.t_f81f77468579)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )
        Text(AppStrings.get(R.string.t_7531b227d2ed), fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            units.forEach { u ->
                FilterChip(
                    selected = state.convertFrom == u,
                    onClick = { onConvert(state.convertInput, u) },
                    label = { Text(u) }
                )
            }
        }
        if (state.convertResult.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text(
                    state.convertResult,
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun SunPage(modifier: Modifier = Modifier, state: ToolsUiState) {
    val sun = state.sunTimes
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Filled.WbTwilight,
            null,
            modifier = Modifier.size(64.dp),
            tint = Color(0xFFEF6C00)
        )
        Text(
            AppStrings.get(R.string.t_a2cc355a9382),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            String.format("%.4f, %.4f", state.userLat, state.userLon),
            style = MaterialTheme.typography.bodySmall
        )
        if (sun == null) {
            CircularProgressIndicator()
        } else {
        if (sun.isPolarDay) {
            Text(AppStrings.get(R.string.t_9dbf9315f160), color = MaterialTheme.colorScheme.primary)
        } else if (sun.isPolarNight) {
            Text(AppStrings.get(R.string.t_72771d7ea113), color = MaterialTheme.colorScheme.error)
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SunRow(AppStrings.get(R.string.t_0914423571bc), SunCalculator.formatTime(sun.sunriseMs), Icons.Filled.WbSunny)
                SunRow(AppStrings.get(R.string.t_dbd7de09167c), SunCalculator.formatTime(sun.solarNoonMs), Icons.Filled.LightMode)
                SunRow(AppStrings.get(R.string.t_5e58ee453d2c), SunCalculator.formatTime(sun.sunsetMs), Icons.Filled.NightsStay)
                HorizontalDivider()
                SunRow(AppStrings.get(R.string.t_b06f04025dd3), SunCalculator.formatTime(sun.goldenHourMorningMs), Icons.Filled.PhotoCamera)
                SunRow(AppStrings.get(R.string.t_5851a38e3b26), SunCalculator.formatTime(sun.goldenHourEveningMs), Icons.Filled.PhotoCamera)
                sun.dayLengthMinutes?.let {
                    SunRow(AppStrings.get(R.string.t_ca5221ce8882), GeoUtils.formatDurationMinutes(it), Icons.Filled.Schedule)
                }
            }
        }
        Text(
            AppStrings.get(R.string.t_3e06f926e5fb),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        }
    }
}

@Composable
private fun SunRow(label: String, value: String, icon: ImageVector) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, modifier = Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ChecklistPage(
    modifier: Modifier = Modifier,
    state: ToolsUiState,
    onToggle: (String, Boolean) -> Unit,
    onReset: () -> Unit
) {
    val items = state.checklist
    val done = items.count { it.value }
    val total = items.size
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LinearProgressIndicator(
            progress = { if (total == 0) 0f else done.toFloat() / total },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            AppStrings.get(R.string.t_f3111e0830f9, done, total),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        items.forEach { (id, checked) ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle(id, !checked) },
                colors = CardDefaults.cardColors(
                    containerColor = if (checked)
                        MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = checked, onCheckedChange = { onToggle(id, it) })
                    Text(
                        PrefsManager.checklistLabelFa(id),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal
                    )
                }
            }
        }
        TextButton(onClick = onReset, modifier = Modifier.align(Alignment.End)) {
            Text(AppStrings.get(R.string.t_a1e2ce5fd32d))
        }
    }
}

@Composable
private fun PacePage(
    modifier: Modifier = Modifier,
    state: ToolsUiState,
    onDistance: (String) -> Unit,
    onHours: (String) -> Unit,
    onMinutes: (String) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            AppStrings.get(R.string.t_adbaac6bf0bc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = state.paceDistanceKm,
            onValueChange = onDistance,
            label = { Text(AppStrings.get(R.string.t_5dad5502d0ae)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.paceHours,
                onValueChange = onHours,
                label = { Text(AppStrings.get(R.string.t_1120f944ebdd)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            OutlinedTextField(
                value = state.paceMinutes,
                onValueChange = onMinutes,
                label = { Text(AppStrings.get(R.string.t_4fec517158da)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }
        if (state.paceResult.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(AppStrings.get(R.string.t_21aaacba5888), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        state.paceResult,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    modifier: Modifier = Modifier,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    colorPalette: ColorPalette,
    onColorPaletteChange: (ColorPalette) -> Unit,
    language: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    widgetMyLocation: Boolean,
    widgetCompass: Boolean,
    widgetAltitude: Boolean,
    widgetSpeed: Boolean,
    widgetCorner: String,
    onWidgetMyLocation: (Boolean) -> Unit,
    onWidgetCompass: (Boolean) -> Unit,
    onWidgetAltitude: (Boolean) -> Unit,
    onWidgetSpeed: (Boolean) -> Unit,
    onWidgetCorner: (String) -> Unit,
    walkingSpeed: Float,
    onSpeed: (Float) -> Unit,
    onOpenOfflineMaps: () -> Unit = {},
    onRestartTour: () -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        AppLanguage.entries.forEach { lang ->
            FilterChip(
                selected = language == lang,
                onClick = { onLanguageChange(lang) },
                label = {
                    Text(
                        if (lang.partial) {
                            "${lang.nativeName} (${lang.englishName} · " +
                                stringResource(R.string.language_partial) + ")"
                        } else {
                            "${lang.nativeName} (${lang.englishName})"
                        }
                    )
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        HorizontalDivider()
        Text(stringResource(R.string.light_dark), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        ThemeMode.entries.forEach { mode ->
            val label = when (mode) {
                ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                ThemeMode.LIGHT -> stringResource(R.string.theme_light)
                ThemeMode.DARK -> stringResource(R.string.theme_dark)
            }
            FilterChip(
                selected = themeMode == mode,
                onClick = { onThemeChange(mode) },
                label = { Text(label) },
                leadingIcon = {
                    Icon(
                        when (mode) {
                            ThemeMode.SYSTEM -> Icons.Filled.BrightnessAuto
                            ThemeMode.LIGHT -> Icons.Filled.LightMode
                            ThemeMode.DARK -> Icons.Filled.DarkMode
                        },
                        null
                    )
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        HorizontalDivider()
        Text(stringResource(R.string.color_palette), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        ColorPalette.entries.forEach { pal ->
            val name = when (pal) {
                ColorPalette.FOREST -> stringResource(R.string.palette_forest)
                ColorPalette.OCEAN -> stringResource(R.string.palette_ocean)
                ColorPalette.SUNSET -> stringResource(R.string.palette_sunset)
                ColorPalette.ALPINE -> stringResource(R.string.palette_alpine)
                ColorPalette.PURPLE -> stringResource(R.string.palette_purple)
                ColorPalette.CRIMSON -> stringResource(R.string.palette_crimson)
            }
            FilterChip(
                selected = colorPalette == pal,
                onClick = { onColorPaletteChange(pal) },
                label = { Text(name) },
                modifier = Modifier.fillMaxWidth()
            )
        }

        HorizontalDivider()
        Text(stringResource(R.string.map_widgets), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.widgets_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Compass doubles as my-location control (separate location button removed)
        SettingsSwitch(stringResource(R.string.widget_compass), widgetCompass, onWidgetCompass)
        SettingsSwitch(stringResource(R.string.widget_my_location), widgetMyLocation, onWidgetMyLocation)
        SettingsSwitch(stringResource(R.string.widget_altitude), widgetAltitude, onWidgetAltitude)
        SettingsSwitch(stringResource(R.string.widget_speed), widgetSpeed, onWidgetSpeed)

        Text(
            stringResource(R.string.widget_position),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 8.dp)
        )
        listOf(
            "top_start" to R.string.corner_top_start,
            "top_end" to R.string.corner_top_end,
            "bottom_start" to R.string.corner_bottom_start,
            "bottom_end" to R.string.corner_bottom_end
        ).forEach { (key, labelRes) ->
            FilterChip(
                selected = widgetCorner == key,
                onClick = { onWidgetCorner(key) },
                label = { Text(stringResource(labelRes)) },
                modifier = Modifier.fillMaxWidth()
            )
        }

        HorizontalDivider()
        Text(stringResource(R.string.offline_maps), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenOfflineMaps),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = Color(0xFF00897B).copy(alpha = 0.12f)
            )
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color(0xFF00897B).copy(alpha = 0.18f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.CloudDownload,
                        null,
                        tint = Color(0xFF00897B),
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.offline_maps),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        stringResource(R.string.offline_maps_sub),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    Icons.Filled.ChevronLeft,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        OutlinedButton(onClick = onRestartTour, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.restart_tour))
        }

        HorizontalDivider()
        Text(stringResource(R.string.walking_speed), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("${String.format("%.1f", walkingSpeed)} ${stringResource(R.string.kmh)}")
        Slider(value = walkingSpeed, onValueChange = onSpeed, valueRange = 1f..10f, steps = 17)
        HorizontalDivider()
        Text(stringResource(R.string.about), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.about_body, BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            stringResource(R.string.version_code, BuildConfig.VERSION_CODE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                onValueChange = onChange,
                role = Role.Switch
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}



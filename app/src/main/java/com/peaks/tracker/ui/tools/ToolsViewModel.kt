package com.peaks.tracker.ui.tools

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.getSystemService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.peaks.tracker.PeaksApplication
import com.peaks.tracker.data.api.ApiClients
import com.peaks.tracker.data.sensors.CompassReading
import com.peaks.tracker.data.sensors.FlashMode
import com.peaks.tracker.data.sensors.FlashlightController
import com.peaks.tracker.data.sensors.OutdoorSensors
import com.peaks.tracker.data.util.GeoUtils
import com.peaks.tracker.data.util.SunCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SpeedUnit { KMH, MPH, KNOTS }

data class ToolsUiState(
    val compass: CompassReading = CompassReading(0f, 0, false),
    val userLat: Double = 35.7219,
    val userLon: Double = 51.3347,
    val userAltitude: Double? = null,
    val gpsHasFix: Boolean = false,
    val gpsAccuracy: Float = 0f,
    /** Active fix provider: gps / network / fused / passive. */
    val locationProvider: String = "none",
    val locationDegraded: Boolean = false,
    val flashMode: FlashMode = FlashMode.OFF,
    val hasFlash: Boolean = false,
    val hasCompass: Boolean = false,
    val sosActive: Boolean = false,
    val emergencyPhone: String = "",
    val emergencyMessage: String = "",
    // Distance estimator
    val pointALat: String = "",
    val pointALon: String = "",
    val pointBLat: String = "",
    val pointBLon: String = "",
    val estimatedDistanceM: Double? = null,
    val estimatedBearing: Double? = null,
    val estimatedMinutes: Int? = null,
    val naismithMinutes: Int? = null,
    val walkingSpeedKmh: Float = 4.0f,
    // Unit converter
    val convertInput: String = "",
    val convertFrom: String = "m",
    val convertResult: String = "",
    // Slope between A and B elevations
    val elevA: String = "",
    val elevB: String = "",
    val slopePercent: Double? = null,
    val slopeDegrees: Double? = null,
    // Sun times
    val sunTimes: SunCalculator.SunTimes? = null,
    // Checklist
    val checklist: Map<String, Boolean> = emptyMap(),
    // Pace calculator inputs
    val paceDistanceKm: String = "5",
    val paceHours: String = "1",
    val paceMinutes: String = "30",
    val paceResult: String = "",
    // DMS display
    val dmsLat: String = "",
    val dmsLon: String = "",
    // ── Phase 1 outdoor tools ──
    val speedKmh: Double = 0.0,
    val speedMph: Double = 0.0,
    val speedKnots: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val tripDistanceM: Double = 0.0,
    val tripDurationMs: Long = 0L,
    val speedUnit: SpeedUnit = SpeedUnit.KMH,
    val hasLevelSensor: Boolean = false,
    val levelPitch: Float = 0f,
    val levelRoll: Float = 0f,
    val levelTilt: Float = 0f,
    val pinAddress: String = "",
    val pinAddressLoading: Boolean = false,
    val hasPressureSensor: Boolean = false,
    val pressureHpa: Float = 0f,
    val pressureAtm: Float = 0f,
    val pressureAltitudeM: Float = 0f,
    val wifiRssiDbm: Int? = null,
    val wifiLinkMbps: Int? = null,
    val wifiSsid: String? = null,
    val cellDbm: Int? = null,
    val cellLevel: Int? = null,
    val cellNetworkType: String? = null,
    val hasMagnetSensor: Boolean = false,
    val magnetuT: Float = 0f,
    val magnetBaselineuT: Float = 0f,
    val hasStepSensor: Boolean = false,
    val stepsSinceBoot: Long = 0L,
    val sessionSteps: Long = 0L,
    val sessionDistanceKm: Double = 0.0,
    val sessionCalories: Double = 0.0,
    /** Strobe half-period ms (phase 2 flashlight control). */
    val strobeHalfMs: Long = 250L,
    val weather: com.peaks.tracker.data.model.WeatherSnapshot? = null,
    val weatherLoading: Boolean = false
)

class ToolsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = PeaksApplication.from(application).container
    private val compassSensor = container.compassSensor
    private val locationService = container.locationService
    private val prefs = container.prefs
    private val flashlight = FlashlightController(application, viewModelScope)
    private val outdoorSensors = OutdoorSensors(application)

    private val _uiState = MutableStateFlow(ToolsUiState())
    val uiState: StateFlow<ToolsUiState> = _uiState.asStateFlow()

    private var sosVibrateJob: Job? = null
    private var tripStartMs: Long = System.currentTimeMillis()
    private var lastTripLat: Double? = null
    private var lastTripLon: Double? = null
    private var stepBase: Long? = null
    private var magnetBaselineSet = false
    private var weatherJob: Job? = null
    private val weatherRepository = container.weatherRepository

    init {
        _uiState.update {
            it.copy(
                hasCompass = compassSensor.hasCompass,
                hasFlash = flashlight.hasFlash,
                hasLevelSensor = outdoorSensors.hasAccelerometer,
                hasPressureSensor = outdoorSensors.hasPressure,
                hasMagnetSensor = outdoorSensors.hasMagnetometer,
                hasStepSensor = outdoorSensors.hasStepCounter,
                emergencyPhone = prefs.emergencyPhone,
                emergencyMessage = prefs.emergencyMessage,
                walkingSpeedKmh = prefs.walkingSpeedKmh,
                checklist = prefs.getChecklist()
            )
        }
        startCompass()
        startGps()
        startOutdoorSensors()
        startSignalPolling()
        refreshSunTimes()
        recomputePace()
        refreshPinAddress()
    }

    private fun startCompass() {
        viewModelScope.launch {
            compassSensor.readings().collect { reading ->
                _uiState.update { it.copy(compass = reading) }
            }
        }
    }

    private fun startGps() {
        viewModelScope.launch {
            // Shared multi-provider stream; LocationService retries after permission grant.
            locationService.getLocationUpdates(1000).collect { status ->
                val speedMps = status.speedMps.coerceAtLeast(0f)
                val kmh = speedMps * 3.6
                val mph = kmh * 0.621371
                val knots = kmh * 0.539957

                var tripAdd = 0.0
                if (status.hasFix && speedMps > 0.4f) {
                    val prevLat = lastTripLat
                    val prevLon = lastTripLon
                    if (prevLat != null && prevLon != null) {
                        val d = GeoUtils.haversineMeters(prevLat, prevLon, status.lat, status.lon)
                        // Ignore GPS jumps > 80 m between 1s samples
                        if (d in 0.5..80.0) tripAdd = d
                    }
                    lastTripLat = status.lat
                    lastTripLon = status.lon
                }

                _uiState.update { s ->
                    val newTrip = s.tripDistanceM + tripAdd
                    val newMax = maxOf(s.maxSpeedKmh, kmh)
                    // Prefer provider altitude when present (incl. ≤0 MSL); else barometer / previous.
                    val alt = when {
                        status.hasFix && status.hasAltitude -> status.altitude
                        s.pressureAltitudeM != 0f && s.hasPressureSensor ->
                            s.pressureAltitudeM.toDouble()
                        else -> s.userAltitude
                    }
                    s.copy(
                        userLat = status.lat,
                        userLon = status.lon,
                        userAltitude = alt,
                        gpsHasFix = status.hasFix,
                        gpsAccuracy = status.accuracy,
                        locationProvider = if (status.hasFix) status.provider else s.locationProvider,
                        locationDegraded = if (status.hasFix) status.isDegraded else true,
                        dmsLat = GeoUtils.toDms(status.lat, isLat = true),
                        dmsLon = GeoUtils.toDms(status.lon, isLat = false),
                        speedKmh = kmh,
                        speedMph = mph,
                        speedKnots = knots,
                        maxSpeedKmh = newMax,
                        tripDistanceM = newTrip,
                        tripDurationMs = System.currentTimeMillis() - tripStartMs
                    )
                }
                refreshSunTimes()
                if (status.hasFix) refreshWeather(status.lat, status.lon, force = false)
            }
        }
    }

    fun refreshWeather(lat: Double = _uiState.value.userLat, lon: Double = _uiState.value.userLon, force: Boolean = true) {
        if (weatherJob?.isActive == true) return
        val prev = _uiState.value.weather
        if (!force && prev != null) {
            val age = System.currentTimeMillis() - prev.fetchedAtMs
            val moved = GeoUtils.haversineMeters(prev.lat, prev.lon, lat, lon)
            if (age < 8 * 60_000L && moved < 2_500) return
        }
        weatherJob = viewModelScope.launch {
            _uiState.update { it.copy(weatherLoading = true) }
            val snap = weatherRepository.fetch(lat, lon, force)
            _uiState.update { it.copy(weather = snap, weatherLoading = false) }
        }
    }

    private fun startOutdoorSensors() {
        viewModelScope.launch {
            outdoorSensors.levelReadings().collect { r ->
                _uiState.update {
                    it.copy(
                        hasLevelSensor = r.available,
                        levelPitch = r.pitchDeg,
                        levelRoll = r.rollDeg,
                        levelTilt = r.tiltDeg
                    )
                }
            }
        }
        viewModelScope.launch {
            outdoorSensors.pressureReadings().collect { r ->
                _uiState.update {
                    it.copy(
                        hasPressureSensor = r.available,
                        pressureHpa = r.hPa,
                        pressureAtm = r.atm,
                        pressureAltitudeM = r.altitudeM
                    )
                }
            }
        }
        viewModelScope.launch {
            outdoorSensors.magnetReadings().collect { r ->
                if (r.available && !magnetBaselineSet) {
                    magnetBaselineSet = true
                    _uiState.update {
                        it.copy(
                            hasMagnetSensor = true,
                            magnetuT = r.microTesla,
                            magnetBaselineuT = r.microTesla
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            hasMagnetSensor = r.available,
                            magnetuT = r.microTesla
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            outdoorSensors.stepReadings().collect { r ->
                if (!r.available) {
                    _uiState.update { it.copy(hasStepSensor = false) }
                    return@collect
                }
                if (stepBase == null) stepBase = r.totalSinceBoot
                val session = (r.totalSinceBoot - (stepBase ?: r.totalSinceBoot)).coerceAtLeast(0L)
                val distKm = session * 0.75 / 1000.0
                val kcal = session * 0.04
                _uiState.update {
                    it.copy(
                        hasStepSensor = true,
                        stepsSinceBoot = r.totalSinceBoot,
                        sessionSteps = session,
                        sessionDistanceKm = distKm,
                        sessionCalories = kcal
                    )
                }
            }
        }
    }

    private fun startSignalPolling() {
        viewModelScope.launch {
            while (isActive) {
                val sig = outdoorSensors.pollSignal()
                _uiState.update {
                    it.copy(
                        wifiRssiDbm = sig.wifiRssiDbm,
                        wifiLinkMbps = sig.wifiLinkSpeedMbps,
                        wifiSsid = sig.wifiSsid,
                        cellDbm = sig.cellDbm,
                        cellLevel = sig.cellLevel,
                        cellNetworkType = sig.networkType
                    )
                }
                delay(2500)
            }
        }
    }

    fun resetTrip() {
        tripStartMs = System.currentTimeMillis()
        lastTripLat = null
        lastTripLon = null
        _uiState.update {
            it.copy(
                tripDistanceM = 0.0,
                tripDurationMs = 0L,
                maxSpeedKmh = 0.0
            )
        }
    }

    fun setSpeedUnit(unit: SpeedUnit) {
        _uiState.update { it.copy(speedUnit = unit) }
    }

    fun calibrateMetalDetector() {
        val current = _uiState.value.magnetuT
        magnetBaselineSet = true
        _uiState.update { it.copy(magnetBaselineuT = current) }
    }

    fun resetStepSession() {
        stepBase = _uiState.value.stepsSinceBoot
        _uiState.update {
            it.copy(sessionSteps = 0L, sessionDistanceKm = 0.0, sessionCalories = 0.0)
        }
    }

    fun refreshPinAddress() {
        viewModelScope.launch {
            _uiState.update { it.copy(pinAddressLoading = true) }
            val s = _uiState.value
            val address = withContext(Dispatchers.IO) {
                try {
                    val results = ApiClients.nominatimApi.liveSearch(
                        q = "${s.userLat},${s.userLon}",
                        limit = 1,
                        addressdetails = 1
                    )
                    results.firstOrNull()?.displayName ?: ""
                } catch (_: Exception) {
                    ""
                }
            }
            _uiState.update { it.copy(pinAddress = address, pinAddressLoading = false) }
        }
    }

    fun refreshSunTimes() {
        val s = _uiState.value
        val times = SunCalculator.forDate(s.userLat, s.userLon)
        _uiState.update { it.copy(sunTimes = times) }
    }

    fun setFlashMode(mode: FlashMode) {
        flashlight.setMode(mode)
        _uiState.update {
            it.copy(
                flashMode = mode,
                sosActive = if (mode != FlashMode.SOS) false else it.sosActive,
                strobeHalfMs = flashlight.strobeHalfMs
            )
        }
        if (mode != FlashMode.SOS) {
            sosVibrateJob?.cancel()
            sosVibrateJob = null
        }
    }

    fun setStrobeHalfMs(ms: Long) {
        flashlight.setStrobeHalfMs(ms)
        _uiState.update { it.copy(strobeHalfMs = flashlight.strobeHalfMs) }
    }

    fun setEmergencyPhone(phone: String) {
        prefs.emergencyPhone = phone
        _uiState.update { it.copy(emergencyPhone = phone) }
    }

    fun setEmergencyMessage(msg: String) {
        prefs.emergencyMessage = msg
        _uiState.update { it.copy(emergencyMessage = msg) }
    }

    fun setWalkingSpeed(speed: Float) {
        val clamped = speed.coerceIn(1f, 12f)
        prefs.walkingSpeedKmh = clamped
        _uiState.update { it.copy(walkingSpeedKmh = clamped) }
        recomputeDistance()
    }

    fun useMyLocationAsA() {
        val s = _uiState.value
        _uiState.update {
            it.copy(
                pointALat = String.format(java.util.Locale.US, "%.6f", s.userLat),
                pointALon = String.format(java.util.Locale.US, "%.6f", s.userLon),
                elevA = s.userAltitude?.toInt()?.toString() ?: it.elevA
            )
        }
        recomputeDistance()
    }

    fun useMyLocationAsB() {
        val s = _uiState.value
        _uiState.update {
            it.copy(
                pointBLat = String.format(java.util.Locale.US, "%.6f", s.userLat),
                pointBLon = String.format(java.util.Locale.US, "%.6f", s.userLon),
                elevB = s.userAltitude?.toInt()?.toString() ?: it.elevB
            )
        }
        recomputeDistance()
    }

    fun setPointA(lat: String, lon: String) {
        _uiState.update { it.copy(pointALat = lat, pointALon = lon) }
        recomputeDistance()
    }

    fun setPointB(lat: String, lon: String) {
        _uiState.update { it.copy(pointBLat = lat, pointBLon = lon) }
        recomputeDistance()
    }

    fun setElevA(v: String) {
        _uiState.update { it.copy(elevA = v) }
        recomputeSlope()
        recomputeDistance()
    }

    fun setElevB(v: String) {
        _uiState.update { it.copy(elevB = v) }
        recomputeSlope()
        recomputeDistance()
    }

    private fun recomputeDistance() {
        val s = _uiState.value
        val lat1 = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(s.pointALat)
        val lon1 = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(s.pointALon)
        val lat2 = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(s.pointBLat)
        val lon2 = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(s.pointBLon)
        if (lat1 == null || lon1 == null || lat2 == null || lon2 == null) {
            _uiState.update {
                it.copy(
                    estimatedDistanceM = null,
                    estimatedBearing = null,
                    estimatedMinutes = null,
                    naismithMinutes = null
                )
            }
            recomputeSlope()
            return
        }
        val dist = GeoUtils.haversineMeters(lat1, lon1, lat2, lon2)
        val bearing = GeoUtils.bearingDegrees(lat1, lon1, lat2, lon2)
        val mins = GeoUtils.walkingMinutes(dist, s.walkingSpeedKmh.toDouble())
        val e1 = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(s.elevA) ?: 0.0
        val e2 = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(s.elevB) ?: 0.0
        val gain = (e2 - e1).coerceAtLeast(0.0)
        val nais = GeoUtils.naismithMinutes(dist, gain, s.walkingSpeedKmh.toDouble())
        _uiState.update {
            it.copy(
                estimatedDistanceM = dist,
                estimatedBearing = bearing,
                estimatedMinutes = mins,
                naismithMinutes = nais
            )
        }
        recomputeSlope()
    }

    private fun recomputeSlope() {
        val s = _uiState.value
        val e1 = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(s.elevA)
        val e2 = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(s.elevB)
        val dist = s.estimatedDistanceM
        if (e1 == null || e2 == null || dist == null || dist < 1.0) {
            _uiState.update { it.copy(slopePercent = null, slopeDegrees = null) }
            return
        }
        val rise = e2 - e1
        val percent = (rise / dist) * 100.0
        val degrees = Math.toDegrees(kotlin.math.atan(rise / dist))
        _uiState.update { it.copy(slopePercent = percent, slopeDegrees = degrees) }
    }

    fun convert(value: String, from: String) {
        val v = com.peaks.tracker.data.util.NumberParsing.parseDoubleOrNull(value)
        val result = if (v == null) {
            ""
        } else when (from) {
            "m" -> "${String.format("%.1f", GeoUtils.metersToFeet(v))} ft"
            "ft" -> "${String.format("%.1f", GeoUtils.feetToMeters(v))} m"
            "km" -> "${String.format("%.2f", GeoUtils.kmToMiles(v))} mi"
            "mi" -> "${String.format("%.2f", GeoUtils.milesToKm(v))} km"
            else -> ""
        }
        _uiState.update { it.copy(convertInput = value, convertFrom = from, convertResult = result) }
    }

    fun setChecklistItem(id: String, checked: Boolean) {
        prefs.setChecklistItem(id, checked)
        _uiState.update { it.copy(checklist = prefs.getChecklist()) }
    }

    fun resetChecklist() {
        prefs.resetChecklist()
        _uiState.update { it.copy(checklist = prefs.getChecklist()) }
    }

    fun setPaceDistance(km: String) {
        _uiState.update { it.copy(paceDistanceKm = km) }
        recomputePace()
    }

    fun setPaceHours(h: String) {
        _uiState.update { it.copy(paceHours = h) }
        recomputePace()
    }

    fun setPaceMinutes(m: String) {
        _uiState.update { it.copy(paceMinutes = m) }
        recomputePace()
    }

    private fun recomputePace() {
        val s = _uiState.value
        val km = s.paceDistanceKm.toDoubleOrNull()
        val h = s.paceHours.toIntOrNull() ?: 0
        val m = s.paceMinutes.toIntOrNull() ?: 0
        if (km == null || km <= 0 || (h == 0 && m == 0)) {
            _uiState.update { it.copy(paceResult = "") }
            return
        }
        val totalMin = h * 60.0 + m
        val minPerKm = totalMin / km
        val speed = km / (totalMin / 60.0)
        _uiState.update {
            it.copy(
                paceResult = "${GeoUtils.formatPace(minPerKm)}  ·  ${String.format("%.1f", speed)} km/h"
            )
        }
    }

    /**
     * Activates full SOS: flashlight SOS pattern + vibration Morse + optional call/share.
     */
    fun activateSos() {
        flashlight.setMode(FlashMode.SOS)
        _uiState.update { it.copy(sosActive = true, flashMode = FlashMode.SOS) }
        startSosVibrate()
    }

    fun deactivateSos() {
        sosVibrateJob?.cancel()
        sosVibrateJob = null
        flashlight.setMode(FlashMode.OFF)
        _uiState.update { it.copy(sosActive = false, flashMode = FlashMode.OFF) }
    }

    private fun startSosVibrate() {
        sosVibrateJob?.cancel()
        val vibrator = getVibrator() ?: return
        sosVibrateJob = viewModelScope.launch {
            val dit = 200L
            val dah = 600L
            val gap = 200L
            val letter = 600L
            val word = 1400L
            while (isActive) {
                repeat(3) {
                    vibrate(vibrator, dit)
                    delay(dit + gap)
                }
                delay(letter)
                repeat(3) {
                    vibrate(vibrator, dah)
                    delay(dah + gap)
                }
                delay(letter)
                repeat(3) {
                    vibrate(vibrator, dit)
                    delay(dit + gap)
                }
                delay(word)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(vibrator: Vibrator, ms: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            vibrator.vibrate(ms)
        }
    }

    private fun getVibrator(): Vibrator? {
        val ctx = getApplication<Application>()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService<VibratorManager>()?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Vibrator::class.java)
        }
    }

    fun buildShareLocationIntent(): Intent {
        val s = _uiState.value
        val mapsUrl = "https://maps.google.com/?q=${s.userLat},${s.userLon}"
        val body = "${s.emergencyMessage}\n$mapsUrl\n" +
                "Lat: ${s.userLat}, Lon: ${s.userLon}" +
                (s.userAltitude?.let { "\nAlt: ${it.toInt()} m" } ?: "") +
                "\n${s.dmsLat} / ${s.dmsLon}"
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, body)
            putExtra(Intent.EXTRA_SUBJECT, "SOS — PeaksTracker")
        }
    }

    fun buildSmsIntent(): Intent? {
        val s = _uiState.value
        val phone = s.emergencyPhone.ifBlank { return null }
        val mapsUrl = "https://maps.google.com/?q=${s.userLat},${s.userLon}"
        val body = "${s.emergencyMessage}\n$mapsUrl"
        return Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:$phone")
            putExtra("sms_body", body)
        }
    }

    fun buildCallIntent(): Intent? {
        val phone = _uiState.value.emergencyPhone.ifBlank { return null }
        return Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))
    }

    fun buildGeoIntent(): Intent {
        val s = _uiState.value
        return Intent(
            Intent.ACTION_VIEW,
            Uri.parse("geo:${s.userLat},${s.userLon}?q=${s.userLat},${s.userLon}(PeaksTracker)")
        )
    }

    override fun onCleared() {
        super.onCleared()
        sosVibrateJob?.cancel()
        flashlight.release()
    }
}

package com.peaks.tracker.data.sensors

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class FlashMode {
    OFF,
    NORMAL,
    SOS,
    STROBE,
    BEACON
}

/**
 * Multi-mode torch controller using CameraManager.setTorchMode.
 * Patterns:
 *  - NORMAL: steady on
 *  - SOS: Morse ··· ——— ···
 *  - STROBE: rapid 10 Hz blink
 *  - BEACON: slow 1 s on / 2 s off (visibility signal)
 */
class FlashlightController(
    context: Context,
    private val scope: CoroutineScope
) {
    private val cameraManager =
        context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private var cameraId: String? = null
    private var patternJob: Job? = null
    private var torchOn = false

    var currentMode: FlashMode = FlashMode.OFF
        private set

    val hasFlash: Boolean
        get() = resolveCameraId() != null

    private fun resolveCameraId(): String? {
        cameraId?.let { return it }
        return try {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                        chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }?.also { cameraId = it }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Strobe half-period in ms (on or off), capped at 3 Hz for
     * photosensitivity safety (WCAG flash threshold). 250 ms → 2 Hz.
     */
    var strobeHalfMs: Long = 250L
        private set

    fun setStrobeHalfMs(ms: Long) {
        strobeHalfMs = ms.coerceIn(167L, 500L)
        if (currentMode == FlashMode.STROBE) {
            // Restart pattern with new rate
            stopPattern()
            currentMode = FlashMode.OFF
            setMode(FlashMode.STROBE)
        }
    }

    fun setMode(mode: FlashMode) {
        if (mode == currentMode && mode != FlashMode.STROBE) return
        stopPattern()
        currentMode = mode
        when (mode) {
            FlashMode.OFF -> setTorch(false)
            FlashMode.NORMAL -> setTorch(true)
            FlashMode.SOS -> startPattern(sosSequence())
            FlashMode.STROBE -> startPattern(strobeSequence())
            FlashMode.BEACON -> startPattern(beaconSequence())
        }
    }

    fun toggleNormal() {
        setMode(if (currentMode == FlashMode.NORMAL) FlashMode.OFF else FlashMode.NORMAL)
    }

    fun release() {
        setMode(FlashMode.OFF)
    }

    private fun setTorch(on: Boolean) {
        val id = resolveCameraId() ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                cameraManager.setTorchMode(id, on)
                torchOn = on
            }
        } catch (_: Exception) {
            // Camera may be in use by another app.
            torchOn = false
        }
    }

    private fun startPattern(steps: List<Pair<Boolean, Long>>) {
        patternJob = scope.launch {
            while (isActive) {
                for ((on, durationMs) in steps) {
                    if (!isActive) break
                    setTorch(on)
                    delay(durationMs)
                }
            }
        }
    }

    private fun stopPattern() {
        patternJob?.cancel()
        patternJob = null
        setTorch(false)
    }

    /** International Morse SOS: ... --- ... then pause. */
    private fun sosSequence(): List<Pair<Boolean, Long>> {
        val dit = 200L
        val dah = 600L
        val gap = 200L
        val letterGap = 600L
        val wordGap = 1400L
        val seq = mutableListOf<Pair<Boolean, Long>>()
        fun dit() {
            seq += true to dit
            seq += false to gap
        }
        fun dah() {
            seq += true to dah
            seq += false to gap
        }
        // S
        repeat(3) { dit() }
        seq += false to letterGap
        // O
        repeat(3) { dah() }
        seq += false to letterGap
        // S
        repeat(3) { dit() }
        seq += false to wordGap
        return seq
    }

    private fun strobeSequence(): List<Pair<Boolean, Long>> {
        val half = strobeHalfMs
        return listOf(true to half, false to half)
    }

    private fun beaconSequence(): List<Pair<Boolean, Long>> =
        listOf(true to 1000L, false to 2000L)
}

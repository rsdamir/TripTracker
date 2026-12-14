package com.peaks.tracker.data.location

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.peaks.tracker.MainActivity
import com.peaks.tracker.PeaksApplication
import com.peaks.tracker.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Foreground location service while a hike track is being recorded.
 *
 * Owns recording through [TrackRecorder] (held by AppContainer): on every
 * start — including a START_STICKY restart after process death, where the
 * intent is null — it asks the recorder to resume the stored active track,
 * so waypoints keep appending with no UI alive. Notification "Stop"
 * finalizes through the recorder as well.
 */
class TrackingLocationService : Service() {

    private val scope = CoroutineScope(Dispatchers.IO)
    private var locationJob: Job? = null

    private val _isTracking = AtomicBoolean(false)
    private val _trackingId = AtomicReference<String?>(null)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (ACTION_STOP == intent?.action) {
            // Finalize before stopping, so "Stop" in the shade truly ends
            // recording even when no UI is alive. Runs on the service scope,
            // cancelled only in onDestroy after stopSelfSafely().
            scope.launch {
                try {
                    finalizeActiveTrackFromNotification()
                } finally {
                    stopSelfSafely()
                }
            }
            return START_NOT_STICKY
        }
        ensureChannel()
        // Explicit FGS type (required to be declared for targetSdk 34+;
        // passing it here keeps the location type unambiguous on Android 15/16).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                buildNotification("GPS warming up…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIF_ID, buildNotification("GPS warming up…"))
        }
        _isTracking.set(true)
        if (locationJob?.isActive != true) {
            locationJob = scope.launch {
                try {
                    val container = PeaksApplication.from(this@TrackingLocationService).container
                    // Resume (or keep) recording: after process death this
                    // reloads the active track from Room and reattaches the
                    // location collector; with UI alive it is a no-op.
                    val resumed = container.trackRecorder.resumeIfNeeded()
                    _trackingId.set(resumed?.id)
                    if (resumed == null) {
                        // Started with nothing to record (stale restart):
                        // do not hold a foreground notification forever.
                        Log.i(TAG, "no active track to resume; stopping")
                        stopSelfSafely()
                        return@launch
                    }
                    // Keep the shade notification honest about progress.
                    container.trackRecorder.activeTrack.collect { track ->
                        if (track != null) {
                            _trackingId.set(track.id)
                            val km = track.distance / 1000.0
                            val text = String.format(
                                Locale.US, "%.2f km · %d points", km, track.waypoints.size
                            )
                            val nm = getSystemService(NotificationManager::class.java)
                            nm?.notify(NOTIF_ID, buildNotification(text))
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "recording resume failed: ${e.message}")
                }
            }
        }
        return START_STICKY
    }

    /** Complete + clear the active track via the recorder (single writer). */
    private suspend fun finalizeActiveTrackFromNotification() {
        try {
            val container = PeaksApplication.from(this).container
            val completed = container.trackRecorder.stop()
            _isTracking.set(false)
            _trackingId.set(null)
            Log.i(TAG, "notification stop finalized track ${completed?.id}")
            container.notifyTrackingStopped()
        } catch (e: Exception) {
            Log.e(TAG, "finalizeActiveTrack failed", e)
        }
    }

    override fun onDestroy() {
        locationJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun stopSelfSafely() {
        locationJob?.cancel()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.tracking_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.tracking_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, TrackingLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.tracking_notif_title))
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.tracking_action_stop), stop)
            .build()
    }

    companion object {
        private const val TAG = "TrackingLocationSvc"
        private const val CHANNEL_ID = "peaks_tracking"
        /** Foreground notification id — public so instrumented tests can assert it. */
        const val NOTIF_ID = 4202
        const val ACTION_STOP = "com.peaks.tracker.tracking.STOP"

        fun start(context: Context) {
            val intent = Intent(context, TrackingLocationService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "start failed", e)
            }
        }

        /**
         * Stop FGS after the caller already finalized the track (recorder stop via UI).
         * Does **not** re-finalize — use notification [ACTION_STOP] for shade "Stop".
         */
        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, TrackingLocationService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "stop failed", e)
            }
        }
    }
}
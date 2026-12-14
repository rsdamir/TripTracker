package com.peaks.tracker.data.map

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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service so country/area offline packs keep downloading when the app is
 * backgrounded or the screen is off. Progress is mirrored into a persistent notification.
 */
class OfflineMapDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    // Android 15+ caps dataSync foreground services (~6h/day). Stop cleanly
    // when the system calls time instead of being killed mid-download;
    // downloads are resumable, so the user can restart them from the UI.
    override fun onTimeout(startId: Int) {
        Log.w(TAG, "dataSync FGS timeout reached; stopping download service")
        stopSelfSafely()
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                try {
                    PeaksApplication.from(this).container.offlineMapManager.pauseDownload()
                } catch (e: Exception) {
                    Log.w(TAG, "pause on stop failed", e)
                }
                stopSelfSafely()
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                try {
                    PeaksApplication.from(this).container.offlineMapManager.cancel()
                } catch (e: Exception) {
                    Log.w(TAG, "cancel failed", e)
                }
                stopSelfSafely()
                return START_NOT_STICKY
            }
        }

        val notification = buildNotification(
            title = getString(R.string.download_notif_title),
            text = getString(R.string.download_notif_starting),
            progress = null,
            indeterminate = true
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            // Still try classic startForeground without type
            try {
                startForeground(NOTIF_ID, notification)
            } catch (e2: Exception) {
                Log.e(TAG, "startForeground fallback failed", e2)
            }
        }

        observeProgress()
        return START_STICKY
    }

    private fun observeProgress() {
        observeJob?.cancel()
        observeJob = scope.launch {
            val manager = try {
                PeaksApplication.from(this@OfflineMapDownloadService).container.offlineMapManager
            } catch (e: Exception) {
                Log.e(TAG, "no OfflineMapManager", e)
                stopSelfSafely()
                return@launch
            }

            manager.state.collectLatest { state ->
                when (state) {
                    is DownloadState.Starting -> {
                        updateNotification(
                            getString(R.string.download_notif_title),
                            getString(R.string.download_notif_starting),
                            progress = null,
                            indeterminate = true
                        )
                    }
                    is DownloadState.Progress -> {
                        val label = state.label.ifBlank {
                            getString(R.string.download_notif_progress, state.percent)
                        }
                        updateNotification(
                            getString(R.string.download_notif_title),
                            "$label · ${state.percent}%",
                            progress = state.percent,
                            indeterminate = state.percent <= 0
                        )
                    }
                    is DownloadState.Paused -> {
                        updateNotification(
                            getString(R.string.download_notif_paused_title),
                            getString(R.string.download_notif_paused_body, state.percent),
                            progress = state.percent,
                            indeterminate = false,
                            paused = true
                        )
                        // Stay in FGS briefly so user can resume from notification; then stop.
                        stopSelfSafely()
                    }
                    is DownloadState.Done -> {
                        updateNotification(
                            getString(R.string.download_notif_done_title),
                            state.message.ifBlank { getString(R.string.download_notif_done_body) },
                            progress = 100,
                            indeterminate = false,
                            ongoing = false
                        )
                        stopSelfSafely()
                    }
                    is DownloadState.Failed -> {
                        updateNotification(
                            getString(R.string.download_notif_failed_title),
                            state.reason,
                            progress = null,
                            indeterminate = false,
                            ongoing = false
                        )
                        stopSelfSafely()
                    }
                    is DownloadState.Idle -> {
                        stopSelfSafely()
                    }
                }
            }
        }
    }

    private fun updateNotification(
        title: String,
        text: String,
        progress: Int?,
        indeterminate: Boolean,
        ongoing: Boolean = true,
        paused: Boolean = false
    ) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(
            NOTIF_ID,
            buildNotification(title, text, progress, indeterminate, ongoing, paused)
        )
    }

    private fun buildNotification(
        title: String,
        text: String,
        progress: Int?,
        indeterminate: Boolean,
        ongoing: Boolean = true,
        paused: Boolean = false
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_OFFLINE_MAPS, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OfflineMapDownloadService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, OfflineMapDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (progress != null) {
            builder.setProgress(100, progress.coerceIn(0, 100), indeterminate)
        } else if (indeterminate) {
            builder.setProgress(100, 0, true)
        }

        if (ongoing && !paused) {
            builder.addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.download_action_pause),
                pauseIntent
            )
        }
        if (ongoing || paused) {
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.download_action_cancel),
                cancelIntent
            )
        }

        return builder.build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.download_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.download_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun stopSelfSafely() {
        try {
            stopForeground(STOP_FOREGROUND_DETACH)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        observeJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OfflineMapDlService"
        private const val CHANNEL_ID = "offline_map_download"
        private const val NOTIF_ID = 7101

        const val ACTION_START = "com.peaks.tracker.action.START_OFFLINE_DL"
        const val ACTION_STOP = "com.peaks.tracker.action.PAUSE_OFFLINE_DL"
        const val ACTION_CANCEL = "com.peaks.tracker.action.CANCEL_OFFLINE_DL"
        const val EXTRA_OPEN_OFFLINE_MAPS = "open_offline_maps"

        fun start(context: Context) {
            val intent = Intent(context, OfflineMapDownloadService::class.java)
                .setAction(ACTION_START)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "start service failed", e)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, OfflineMapDownloadService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}

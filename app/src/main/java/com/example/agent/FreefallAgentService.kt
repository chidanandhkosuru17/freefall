package com.example.agent

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

class FreefallAgentService : Service() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val orchestrator = FreefallRuntime.orchestrator(applicationContext)
        when (intent?.action) {
            ACTION_EMERGENCY_STOP -> {
                orchestrator.emergencyStop("Notification Emergency Stop")
                if (orchestrator.shouldStayAliveInBackground()) {
                    startTypedForeground("Active in background • Tap logo for voice", includeMediaProjection = false)
                } else {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_TRIGGER_VOICE -> {
                startTypedForeground("Listening for voice command...", includeMediaProjection = false)
                orchestrator.handleFloatingLogoTap()
            }
            ACTION_PAUSE_WAKE -> {
                orchestrator.setWakeWordEnabled(false)
                if (!orchestrator.shouldStayAliveInBackground()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startTypedForeground("Active in background • Tap logo for voice", includeMediaProjection = false)
            }
            ACTION_STOP_WAKE_LISTENER -> {
                if (!orchestrator.shouldStayAliveInBackground()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startTypedForeground("Active in background • Tap logo for voice", includeMediaProjection = false)
            }
            ACTION_START_WAKE_LISTENER -> {
                val phrase = intent.getStringExtra(EXTRA_WAKE_PHRASE) ?: "JARVIS"
                startTypedForeground("Wake word active: '$phrase'", includeMediaProjection = false, includePauseWake = true)
            }
            ACTION_ATTACH_MEDIA_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                startTypedForeground("Screen observation active", includeMediaProjection = true)
                if (resultData != null) {
                    FreefallRuntime.screenCaptureManager(applicationContext)
                        .startWithToken(resultCode, resultData)
                }
            }
            ACTION_STOP_SERVICE -> {
                FreefallRuntime.screenCaptureManager(applicationContext).stopCapture()
                orchestrator.onBackgroundServiceStoppedFromNotification()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val statusMsg = intent?.getStringExtra(EXTRA_STATUS_TEXT)
                    ?: "Active in background • Tap logo for voice"
                startTypedForeground(statusMsg, includeMediaProjection = false)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startTypedForeground(
        contentText: String,
        includeMediaProjection: Boolean,
        includePauseWake: Boolean = false
    ) {
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var mask = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (includeMediaProjection || FreefallRuntime.screenCaptureManager(applicationContext).isReady.value) {
                mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            mask
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(contentText, includePauseWake),
            fgType
        )
    }

    private fun buildNotification(contentText: String, includePauseWake: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val listenIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, FreefallAgentService::class.java).apply { action = ACTION_TRIGGER_VOICE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FreefallAgentService::class.java).apply { action = ACTION_EMERGENCY_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notification_agent_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Voice", listenIntent)
            .addAction(0, getString(R.string.notification_stop_action), stopIntent)

        if (includePauseWake) {
            val pauseWakeIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, FreefallAgentService::class.java).apply { action = ACTION_PAUSE_WAKE },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, "Pause Wake", pauseWakeIntent)
        } else {
            val stopBgIntent = PendingIntent.getService(
                this,
                4,
                Intent(this, FreefallAgentService::class.java).apply { action = ACTION_STOP_SERVICE },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, "Exit BG", stopBgIntent)
        }
        return builder.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_agent),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_agent_desc)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "freefall_agent_channel"
        const val NOTIFICATION_ID = 4107
        const val ACTION_START_BASE = "com.example.action.START_BASE"
        const val ACTION_START_WAKE_LISTENER = "com.example.action.START_WAKE"
        const val ACTION_STOP_WAKE_LISTENER = "com.example.action.STOP_WAKE"
        const val ACTION_PAUSE_WAKE = "com.example.action.PAUSE_WAKE"
        const val ACTION_TRIGGER_VOICE = "com.example.action.TRIGGER_VOICE"
        const val ACTION_ATTACH_MEDIA_PROJECTION = "com.example.action.ATTACH_PROJECTION"
        const val ACTION_EMERGENCY_STOP = "com.example.action.EMERGENCY_STOP"
        const val ACTION_STOP_SERVICE = "com.example.action.STOP_SERVICE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_STATUS_TEXT = "status_text"
        const val EXTRA_WAKE_PHRASE = "wake_phrase"
    }
}

package com.tuhinislam.mouselink.core.service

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tuhinislam.mouselink.MainActivity
import com.tuhinislam.mouselink.MouseLinkApplication
import com.tuhinislam.mouselink.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MouseLinkForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    private val engine: MouseLinkEngine
        get() = (application as MouseLinkApplication).engine

    override fun onCreate() {
        super.onCreate()
        createChannels()
        runCatching { startInForeground("Starting encrypted local discovery...") }
        engine.ensureStartedAsync()
        observeEngineStatus()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RESET_CONNECTIONS -> engine.resetConnections()
            ACTION_STOP_SERVICE -> {
                engine.stopAll()
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
                return START_NOT_STICKY
            }
            else -> engine.ensureStartedAsync()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        observerJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeEngineStatus() {
        observerJob?.cancel()
        observerJob = scope.launch {
            engine.isReady.first { it }
            combine(
                engine.deviceRegistry.peers,
                engine.fileTransfer.activeTransfers,
                engine.discoveryEngine.activeInterfaces
            ) { peers, transfers, ifaces ->
                val connected = peers.count { it.isOnline && it.entity.isTrusted }
                val activeTx = transfers.values.count {
                    it.status == "transferring" || it.status == "waiting approval"
                }
                val transport = ifaces.firstOrNull()?.let {
                    if (it.linkType == "wired") "Wired LAN (${it.ip})" else "Wi-Fi (${it.ip})"
                } ?: "Waiting for local network"

                buildString {
                    append("$connected PC(s) connected • $transport")
                    if (activeTx > 0) append(" • $activeTx transfer(s) active")
                }
            }.collect { summary ->
                runCatching {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(summary))
                }
            }
        }
    }

    private fun startInForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val resetIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, MouseLinkForegroundService::class.java).apply {
                action = ACTION_RESET_CONNECTIONS
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, MouseLinkForegroundService::class.java).apply {
                action = ACTION_STOP_SERVICE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_SERVICE_ID)
            .setSmallIcon(R.drawable.ic_stat_mouselink)
            .setContentTitle("Mouse Link Active")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Reset Connection", resetIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun createChannels() {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val svcChannel = NotificationChannel(
                CHANNEL_SERVICE_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val alertChannel = NotificationChannel(
                CHANNEL_ALERTS_ID,
                getString(R.string.transfer_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(svcChannel)
            nm.createNotificationChannel(alertChannel)
        }
    }

    companion object {
        const val CHANNEL_SERVICE_ID = "mouselink_service_channel"
        const val CHANNEL_ALERTS_ID = "mouselink_alerts_channel"
        const val NOTIFICATION_ID = 45355
        const val ACTION_START = "com.tuhinislam.mouselink.action.START"
        const val ACTION_RESET_CONNECTIONS = "com.tuhinislam.mouselink.action.RESET"
        const val ACTION_STOP_SERVICE = "com.tuhinislam.mouselink.action.STOP"

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, MouseLinkForegroundService::class.java).apply {
                    action = ACTION_START
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }
}

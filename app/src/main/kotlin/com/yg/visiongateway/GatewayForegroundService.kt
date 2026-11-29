package com.yg.visiongateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.yg.visiongateway.gateway.VisionGatewayServer

class GatewayForegroundService : Service() {

    private var gateway: VisionGatewayServer? = null
    private var lastModel: String = ""

    override fun onCreate() {
        super.onCreate()
        createChannel()
        gateway = VisionGatewayServer(
            onStateChange = { state ->
                if (state.model != lastModel) {
                    lastModel = state.model
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.notify(NOTIFICATION_ID, buildNotification(state))
                }
            }
        )
        gateway?.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification(VisionGatewayServer.GatewayState("minicpm-v4.6", "…", emptyList())))
        return START_STICKY
    }

    override fun onDestroy() {
        gateway?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "视觉网关", NotificationManager.IMPORTANCE_LOW)
            ch.description = "视觉网关运行状态"
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(state: VisionGatewayServer.GatewayState): Notification {
        val text = if (state.models.isEmpty()) "网关运行中"
        else "模型: ${state.model} | Ollama: ${state.ollama}"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("视觉网关")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "vision_gateway"
        private const val NOTIFICATION_ID = 1001
    }
}
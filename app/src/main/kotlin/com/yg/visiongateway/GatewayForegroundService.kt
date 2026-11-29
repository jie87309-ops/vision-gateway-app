package com.yg.visiongateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.yg.visiongateway.gateway.VisionGatewayServer

class GatewayForegroundService : Service() {
    private var gateway: VisionGatewayServer? = null
    private val CHANNEL_ID = "vision_gateway_channel"
    private val NOTIFICATION_ID = 1001

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        gateway = VisionGatewayServer(onStateChange = { state ->
            updateNotification(state)
            sendBroadcast(Intent(ACTION_STATE_CHANGED).apply { putExtra("state", state) })
        })
        gateway?.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification("视觉网关运行中", "MiniCPM-V 4.6 就绪")
        startForeground(NOTIFICATION_ID, notification)
        return START_STICKY
    }

    override fun onDestroy() {
        gateway?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "视觉网关",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "视觉网关运行状态"
                enableLights(false)
                enableVibration(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, content: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(state: com.yg.visiongateway.gateway.VisionGatewayServer.GatewayState) {
        val title = "视觉网关：${state.model}"
        val content = "Ollama: ${state.ollama} | 内存: ${getMemoryInfo()}"
        val notification = buildNotification(title, content)
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun getMemoryInfo(): String {
        return try {
            val runtime = Runtime.getRuntime()
            val free = runtime.freeMemory() / (1024 * 1024)
            val total = runtime.totalMemory() / (1024 * 1024)
            "${free}MB / ${total}MB"
        } catch (e: Exception) {
            "未知"
        }
    }

    companion object {
        const val ACTION_STATE_CHANGED = "com.yg.visiongateway.STATE_CHANGED"
    }
}
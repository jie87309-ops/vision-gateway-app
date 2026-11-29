package com.yg.visiongateway

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.yg.visiongateway.gateway.VisionGatewayServer

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            context.startForegroundService(Intent(context, GatewayForegroundService::class.java))
            context.startService(Intent(context, FloatingWindowService::class.java))
            Log.i("VisionGateway", "Boot completed, services started")
        }
    }
}
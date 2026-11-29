package com.yg.visiongateway

import android.app.Application

class VisionGatewayApp : Application() {
    companion object {
        var instance: VisionGatewayApp? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }
}
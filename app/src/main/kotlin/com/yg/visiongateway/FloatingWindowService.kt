package com.yg.visiongateway

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.yg.visiongateway.gateway.VisionGatewayServer

class FloatingWindowService : Service() {
    private var windowManager: WindowManager? = null
    private var floatingView: View? = null
    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var gateway: VisionGatewayServer? = null
    private var stateObserver: ((com.yg.visiongateway.gateway.VisionGatewayServer.GatewayState) -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        gateway = VisionGatewayServer(onStateChange = { updateFloatingView(it) })
        gateway?.start()

        stateObserver = { state ->
            floatingView?.post { updateFloatingView(state) }
        }
        gateway?.onStateChange = { state ->
            updateFloatingView(state)
            sendBroadcast(android.content.Intent(FloatingWindowService.ACTION_STATE_CHANGED).apply { putExtra("state", state) })
        }

        createFloatingView()
    }

    override fun onDestroy() {
        gateway?.stop()
        removeFloatingView()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createFloatingView() {
        floatingView = LayoutInflater.from(this).inflate(R.layout.floating_window, null)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.END
        params.x = 0
        params.y = 200

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager?.addView(floatingView, params)

        floatingView?.setOnTouchListener(View.OnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (initialTouchX - event.rawX).toInt()
                    params.y = initialY + (initialTouchY - event.rawY).toInt()
                    windowManager?.updateViewLayout(floatingView!!, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    // 点击事件：展开/折叠
                    if (Math.abs(event.rawX - initialTouchX) < 10 && Math.abs(event.rawY - initialTouchY) < 10) {
                        toggleExpanded()
                    }
                    true
                }
                else -> false
            })
    }

    private var isExpanded = false

    private fun toggleExpanded() {
        isExpanded = !isExpanded
        floatingView?.findViewById<TextView>(R.id.tvStatus)?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        floatingView?.findViewById<TextView>(R.id.tvModel)?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        floatingView?.findViewById<TextView>(R.id.tvMemory)?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        floatingView?.findViewById<TextView>(R.id.tvOllama)?.visibility = if (isExpanded) View.VISIBLE else View.GONE
    }

    private fun updateFloatingView(state: com.yg.visiongateway.gateway.VisionGatewayServer.GatewayState) {
        floatingView?.post {
            floatingView?.findViewById<ImageView>(R.id.ivStatus)?.setColorFilter(
                if (state.ollama == "up") ContextCompat.getColor(this, R.color.green) else ContextCompat.getColor(this, R.color.red)
            )
            floatingView?.findViewById<TextView>(R.id.tvModel)?.text = "模型: ${state.model}"
            floatingView?.findViewById<TextView>(R.id.tvMemory)?.text = "内存: ${getMemoryInfo()}"
            floatingView?.findViewById<TextView>(R.id.tvOllama)?.text = "Ollama: ${state.ollama}"
        }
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

    private fun removeFloatingView() {
        if (floatingView != null && windowManager != null) {
            windowManager?.removeView(floatingView!!)
            floatingView = null
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STATE_CHANGED = "com.yg.visiongateway.FLOATING_STATE_CHANGED"
    }
}
package com.yg.visiongateway

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class FloatingWindowService : Service() {

    private var windowManager: WindowManager? = null
    private var floatingView: View? = null
    private var expanded = false
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var polling = false

    override fun onCreate() {
        super.onCreate()
        createView()
        startPolling()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        polling = false
        io.shutdown()
        removeView()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createView() {
        val view = LayoutInflater.from(this).inflate(R.layout.floating_window, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.END
        params.x = 16
        params.y = 200

        var downX = 0f; var downY = 0f
        view.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; true }
                MotionEvent.ACTION_UP -> {
                    if (Math.abs(ev.rawX - downX) < 8 && Math.abs(ev.rawY - downY) < 8) {
                        expanded = !expanded
                        listOf(R.id.tvModel, R.id.tvOllama, R.id.tvMemory).forEach {
                            v.findViewById<TextView>(it).visibility =
                                if (expanded) View.VISIBLE else View.GONE
                        }
                    }
                    true
                }
                else -> false
            }
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager?.addView(view, params)
        floatingView = view
    }

    private fun startPolling() {
        polling = true
        val task = object : Runnable {
            override fun run() {
                io.execute {
                    val json = fetchStatus()
                    main.post { render(json) }
                    if (polling) main.postDelayed(this, 5000)
                }
            }
        }
        main.post(task)
    }

    private fun fetchStatus(): String {
        return try {
            val conn = URL("http://127.0.0.1:9090/status").openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            text
        } catch (e: Exception) { "{\"ollama\":\"down\"}" }
    }

    private fun render(json: String) {
        val view = floatingView ?: return
        fun field(key: String): String {
            val m = Regex("\"$key\"\\s*:\\s*\"([^\"]+)\"").find(json) ?: return "?"
            return m.groupValues[1]
        }
        val ok = field("ollama") == "up"
        view.findViewById<ImageView>(R.id.ivStatus).setColorFilter(
            ContextCompat.getColor(this, if (ok) R.color.green else R.color.red)
        )
        view.findViewById<TextView>(R.id.tvModel).text = getString(R.string.f_model, field("model"))
        view.findViewById<TextView>(R.id.tvOllama).text = getString(R.string.f_ollama, field("ollama"))
        view.findViewById<TextView>(R.id.tvMemory).text = getString(R.string.f_mem, memFree())
    }

    private fun memFree(): String {
        return try {
            val line = java.io.File("/proc/meminfo").readText()
                .lineSequence().firstOrNull { it.startsWith("MemAvailable") }
            val kb = line?.split(Regex("\\s+"))?.getOrNull(1)?.toLong() ?: 0L
            "${kb / 1024 / 1024}GB"
        } catch (_: Exception) { "?" }
    }

    private fun removeView() {
        try { floatingView?.let { windowManager?.removeView(it) } } catch (_: Exception) {}
        floatingView = null
    }
}
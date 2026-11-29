package com.yg.visiongateway

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var pollRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // 启动前台网关服务
        val svc = Intent(this, GatewayForegroundService::class.java)
        ContextCompat.startForegroundService(this, svc)

        findViewById<Button>(R.id.btnSwitch).setOnClickListener { doSwitch() }
        findViewById<Button>(R.id.btnWarm).setOnClickListener { doWarm() }
        findViewById<Button>(R.id.btnTest).setOnClickListener { doTest() }
        findViewById<Button>(R.id.btnFloating).setOnClickListener { openFloating() }

        startPolling()
    }

    private fun startPolling() {
        if (pollRunning) return
        pollRunning = true
        val task = object : Runnable {
            override fun run() {
                io.execute {
                    val state = fetchStatus()
                    main.post { render(state) }
                    if (pollRunning) main.postDelayed(this, 5000)
                }
            }
        }
        main.post(task)
    }

    override fun onDestroy() {
        pollRunning = false
        io.shutdown()
        super.onDestroy()
    }

    private fun fetchStatus(): String {
        return try {
            val conn = URL("http://127.0.0.1:9090/status").openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            text
        } catch (e: Exception) {
            "{\"error\":\"${e.message?.take(60) ?: "offline"}\"}"
        }
    }

    private fun render(json: String) {
        fun field(key: String): String {
            val m = Regex("\"$key\"\\s*:\\s*\"([^\"]+)\"").find(json) ?: return "?"
            return m.groupValues[1]
        }
        val model = field("model")
        val ollama = field("ollama")
        val ok = ollama == "up"

        findViewById<TextView>(R.id.tvModel).text = getString(R.string.current_model, model)
        findViewById<TextView>(R.id.tvOllama).text = getString(R.string.ollama_state, ollama)
        findViewById<TextView>(R.id.tvMemory).text = getString(R.string.mem_free, memFree())
        findViewById<TextView>(R.id.tvStatus).text =
            if (ok) getString(R.string.state_ready) else getString(R.string.state_offline)
        findViewById<ImageView>(R.id.ivStatus).setColorFilter(
            ContextCompat.getColor(this, if (ok) R.color.green else R.color.red)
        )
    }

    private fun memFree(): String {
        return try {
            val mi = android.os.Process
            val out = java.io.File("/proc/meminfo").readText().lineSequence().firstOrNull { it.startsWith("MemAvailable") }
            val kb = out?.split(Regex("\\s+"))?.getOrNull(1)?.toLong() ?: 0L
            "${kb / 1024 / 1024}GB"
        } catch (_: Exception) { "?" }
    }

    private fun postJson(urlText: String, body: String, headers: Map<String, String> = emptyMap()): String {
        val conn = URL(urlText).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10000
        conn.readTimeout = 120000
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        return "HTTP $code\n$text"
    }

    private fun doSwitch() {
        val target = if (currentModelText().contains("minicpm")) "qwen2.5vl:3b" else "minicpm-v4.6"
        val btn = findViewById<Button>(R.id.btnSwitch)
        btn.isEnabled = false
        io.execute {
            val result = try {
                postJson("http://127.0.0.1:9090/switch", "{\"model\":\"$target\"}")
            } catch (e: Exception) { e.message ?: "error" }
            main.post {
                btn.isEnabled = true
                findViewById<TextView>(R.id.tvResult).text = result
            }
        }
    }

    private fun currentModelText(): String =
        findViewById<TextView>(R.id.tvModel).text.toString()

    private fun doWarm() {
        val btn = findViewById<Button>(R.id.btnWarm)
        btn.isEnabled = false
        io.execute {
            val result = try {
                postJson(
                    "http://127.0.0.1:11434/api/generate",
                    "{\"model\":\"minicpm-v4.6\",\"prompt\":\"hi\",\"keep_alive\":\"30m\",\"stream\":false,\"options\":{\"num_predict\":1}}"
                ).take(120)
            } catch (e: Exception) { e.message ?: "error" }
            main.post {
                btn.isEnabled = true
                findViewById<TextView>(R.id.tvResult).text = "预热: $result"
            }
        }
    }

    private fun doTest() {
        val btn = findViewById<Button>(R.id.btnTest)
        btn.isEnabled = false
        findViewById<TextView>(R.id.tvResult).text = getString(R.string.testing)
        io.execute {
            val result = try {
                postJson(
                    "http://127.0.0.1:9090/v1/chat/completions",
                    "{\"model\":\"vision\",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"回复：OK\"}]}],\"max_tokens\":20,\"reasoning_effort\":\"none\"}",
                    mapOf("Authorization" to "Bearer sk-local-vision-9f4k2m")
                ).take(300)
            } catch (e: Exception) { e.message ?: "error" }
            main.post {
                btn.isEnabled = true
                findViewById<TextView>(R.id.tvResult).text = "测试: $result"
            }
        }
    }

    private fun openFloating() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        try {
            startService(Intent(this, FloatingWindowService::class.java))
        } catch (e: Exception) {
            findViewById<TextView>(R.id.tvResult).text = "悬浮窗启动失败: ${e.message}"
        }
    }
}
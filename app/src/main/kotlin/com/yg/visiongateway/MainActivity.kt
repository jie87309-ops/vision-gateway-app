package com.yg.visiongateway

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.yg.visiongateway.gateway.VisionGatewayServer
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private var gateway: VisionGatewayServer? = null
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            if (intent.action == GatewayForegroundService.ACTION_STATE_CHANGED
                || intent.action == FloatingWindowService.ACTION_STATE_CHANGED) {
                val state = intent.getParcelableExtra<com.yg.visiongateway.gateway.VisionGatewayServer.GatewayState>("state")
                state?.let { runOnUiThread { updateUI(it) } }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initGateway()
        setupUI()
        registerReceiver(stateReceiver, IntentFilter().apply {
            addAction(GatewayForegroundService.ACTION_STATE_CHANGED)
            addAction(FloatingWindowService.ACTION_STATE_CHANGED)
        })
    }

    private fun initGateway() {
        gateway = VisionGatewayServer(onStateChange = { state ->
            runOnUiThread { updateUI(state) }
        })
        gateway?.start()
    }

    private fun setupUI() {
        val tvModel = findViewById<TextView>(R.id.tvModel)
        val tvOllama = findViewById<TextView>(R.id.tvOllama)
        val tvMemory = findViewById<TextView>(R.id.tvMemory)
        val tvStatus = findViewById<TextView>(R.id.tvStatus)
        val btnSwitch = findViewById<Button>(R.id.btnSwitch)
        val btnWarm = findViewById<Button>(R.id.btnWarm)
        val btnTest = findViewById<Button>(R.id.btnTest)
        val btnFloating = findViewById<Button>(R.id.btnFloating)
        val ivStatus = findViewById<android.widget.ImageView>(R.id.ivStatus)

        val models = listOf("minicpm-v4.6", "qwen2.5vl:3b")
        var currentIndex = 0

        btnSwitch.setOnClickListener {
            currentIndex = (currentIndex + 1) % models.size
            val target = models[currentIndex]
            switchModel(target)
        }

        btnWarm.setOnClickListener {
            warmModel()
        }

        btnTest.setOnClickListener {
            testRecognition()
        }

        btnFloating.setOnClickListener {
            val intent = Intent(this, FloatingWindowService::class.java)
            if (Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }

        updateUI(com.yg.visiongateway.gateway.VisionGatewayServer.GatewayState(
            model = "minicpm-v4.6",
            ollama = "checking...",
            models = listOf("minicpm-v4.6", "qwen2.5vl:3b")
        ))
    }

    private fun switchModel(target: String) {
        val btnSwitch = findViewById<Button>(R.id.btnSwitch)
        btnSwitch.isEnabled = false
        btnSwitch.text = "切换中..."

        lifecycleScope.launch {
            try {
                val url = java.net.URL("http://127.0.0.1:9090/switch")
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val body = "{\"model\":\"$target\"}"
                conn.outputStream.use { it.write(body.toByteArray()) }
                val responseCode = conn.responseCode
                runOnUiThread {
                    btnSwitch.isEnabled = true
                    btnSwitch.text = "切换模型"
                    if (responseCode == 200) {
                        Log.i("MainActivity", "Switched to $target")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    btnSwitch.isEnabled = true
                    btnSwitch.text = "切换模型"
                }
            }
        }
    }

    private fun warmModel() {
        val btnWarm = findViewById<Button>(R.id.btnWarm)
        btnWarm.isEnabled = false
        btnWarm.text = "预热中..."

        lifecycleScope.launch {
            try {
                val url = java.net.URL("http://127.0.0.1:11434/api/generate")
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val body = "{\"model\":\"minicpm-v4.6\",\"prompt\":\"hi\",\"keep_alive\":\"30m\",\"stream\":false,\"options\":{\"num_predict\":1}}"
                conn.outputStream.use { it.write(body.toByteArray()) }
                val responseCode = conn.responseCode
                runOnUiThread {
                    btnWarm.isEnabled = true
                    btnWarm.text = "预热模型"
                    if (responseCode == 200) {
                        Log.i("MainActivity", "Model warmed")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    btnWarm.isEnabled = true
                    btnWarm.text = "预热模型"
                }
            }
        }
    }

    private fun testRecognition() {
        val btnTest = findViewById<Button>(R.id.btnTest)
        val tvResult = findViewById<TextView>(R.id.tvResult)
        btnTest.isEnabled = false
        btnTest.text = "识别中..."
        tvResult.text = "识别中..."

        lifecycleScope.launch {
            // 这里应该读取一张测试图片，简化版只测试连接
            try {
                val url = java.net.URL("http://127.0.0.1:9090/v1/chat/completions")
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer sk-local-vision-9f4k2m")
                val body = "{\"model\":\"vision\",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"测试\"}]}],\"max_tokens\":20,\"reasoning_effort\":\"none\"}"
                conn.outputStream.use { it.write(body.toByteArray()) }
                val responseCode = conn.responseCode
                if (responseCode == 200) {
                    val response = conn.inputStream.bufferedReader().use { it.readText() }
                    runOnUiThread {
                        tvResult.text = "测试成功: $responseCode"
                    }
                } else {
                    runOnUiThread {
                        tvResult.text = "测试失败: $responseCode"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvResult.text = "测试异常: ${e.message}"
                }
            } finally {
                runOnUiThread {
                    btnTest.isEnabled = true
                    btnTest.text = "测试识别"
                }
            }
        }
    }

    private fun updateUI(state: com.yg.visiongateway.gateway.VisionGatewayServer.GatewayState) {
        val tvModel = findViewById<TextView>(R.id.tvModel)
        val tvOllama = findViewById<TextView>(R.id.tvOllama)
        val tvMemory = findViewById<TextView>(R.id.tvMemory)
        val tvStatus = findViewById<TextView>(R.id.tvStatus)
        val ivStatus = findViewById<android.widget.ImageView>(R.id.ivStatus)

        tvModel.text = "当前模型: ${state.model}"
        tvOllama.text = "Ollama: ${state.ollama}"
        tvMemory.text = "可用内存: ${getMemoryInfo()}"
        tvStatus.text = if (state.ollama == "up") "状态: 就绪" else "状态: 离线"
        ivStatus.setColorFilter(
            if (state.ollama == "up") ContextCompat.getColor(this, R.color.green) else ContextCompat.getColor(this, R.color.red)
        )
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

    override fun onDestroy() {
        unregisterReceiver(stateReceiver)
        gateway?.stop()
        super.onDestroy()
    }
}
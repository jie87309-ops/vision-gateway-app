package com.yg.visiongateway.gateway

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class VisionGatewayServer(
    private val port: Int = 9090,
    private val apiKey: String = "sk-local-vision-9f4k2m",
    private val ollamaBase: String = "http://127.0.0.1:11434",
    private val onStateChange: ((GatewayState) -> Unit)? = null
) {
    private val serverSocket = ServerSocket()
    private val executor = Executors.newCachedThreadPool()
    private val running = AtomicBoolean(false)
    private val currentModel = AtomicReference<String>("minicpm-v4.6")
    private val ollamaHealthy = AtomicBoolean(false)
    private val models = listOf("minicpm-v4.6", "qwen2.5vl:3b")

    data class GatewayState(
        val gateway: String = "ok",
        val model: String,
        val ollama: String,
        val models: List<String>
    )

    private val gson = Gson()

    fun start() {
        if (running.getAndSet(true)) return
        try {
            serverSocket.bind(InetSocketAddress(port))
            serverSocket.reuseAddress = true
            executor.execute(this::acceptLoop)
            executor.execute(this::healthCheckLoop)
            notifyState()
            Log.i("VisionGateway", "Gateway started on port $port")
        } catch (e: Exception) {
            running.set(false)
            Log.e("VisionGateway", "Failed to start", e)
        }
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket.close()
        } catch (e: Exception) {
            Log.e("VisionGateway", "Error closing server", e)
        }
        executor.shutdown()
    }

    private fun acceptLoop() {
        while (running.get()) {
            try {
                val clientSocket = serverSocket.accept()
                executor.execute { handleClient(clientSocket) }
            } catch (e: Exception) {
                if (running.get()) Log.e("VisionGateway", "Accept error", e)
            }
        }
    }

    private fun healthCheckLoop() {
        while (running.get()) {
            try {
                Thread.sleep(30000)
                checkOllamaHealth()
            } catch (e: Exception) {
                Log.e("VisionGateway", "Health check error", e)
            }
        }
    }

    private fun checkOllamaHealth() {
        try {
            val url = URL("$ollamaBase/api/version")
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            conn.requestMethod = "GET"
            val healthy = conn.responseCode == 200
            ollamaHealthy.set(healthy)
            if (healthy != ollamaHealthy.get()) notifyState()
        } catch (e: Exception) {
            if (ollamaHealthy.getAndSet(false)) notifyState()
        }
    }

    private fun handleClient(clientSocket: java.net.Socket) {
        clientSocket.use { socket ->
            socket.soTimeout = 600000
            val input = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
            val output = socket.getOutputStream()

            try {
                val requestLine = input.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 3) return
                val method = parts[0]
                val path = parts[1]

                val headers = mutableMapOf<String, String>()
                var line: String?
                while (input.readLine().also { line = it } != null && line.isNotBlank()) {
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).lowercase()] = line.substring(idx + 1).trim()
                    }
                }

                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                val body = if (contentLength > 0) {
                    val buffer = ByteArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = socket.getInputStream().read(buffer, read, contentLength - read)
                        if (n <= 0) break
                        read += n
                    }
                    String(buffer, StandardCharsets.UTF_8)
                } else ""

                when {
                    method == "GET" && path == "/status" -> handleStatus(output)
                    method == "POST" && path == "/switch" -> handleSwitch(output, body)
                    method == "POST" && (path == "/v1/chat/completions" || path == "/chat/completions") ->
                        handleChatCompletion(output, body, headers["authorization"])
                    else -> sendJson(output, 404, mapOf("error" to "not found"))
                }
            } catch (e: Exception) {
                Log.e("VisionGateway", "Handle client error", e)
            }
        }
    }

    private fun handleStatus(output: OutputStream) {
        val state = GatewayState(
            model = currentModel.get(),
            ollama = if (ollamaHealthy.get()) "up" else "down",
            models = models
        )
        sendJson(output, 200, state)
    }

    private fun handleSwitch(output: OutputStream, body: String) {
        try {
            val json = JsonParser.parseString(body).asJsonObject
            val target = json.get("model")?.asString ?: ""
            if (target !in models) {
                sendJson(output, 400, mapOf("error" to "unknown model, pick from $models"))
                return
            }
            currentModel.set(target)
            notifyState()
            sendJson(output, 200, mapOf("switched" to target))
        } catch (e: Exception) {
            sendJson(output, 400, mapOf("error" to e.message))
        }
    }

    private fun handleChatCompletion(output: OutputStream, body: String, authHeader: String?) {
        if (authHeader != "Bearer sk-local-vision-9f4k2m") {
            sendJson(output, 401, mapOf("error" to "invalid api key"))
            return
        }
        try {
            val json = JsonParser.parseString(body).asJsonObject
            val payload = JsonObject()
            payload.addProperty("model", currentModel.get())
            if (json.has("messages")) payload.add("messages", json.get("messages"))
            if (json.has("max_tokens")) payload.add("max_tokens", json.get("max_tokens"))
            if (json.has("reasoning_effort")) payload.add("reasoning_effort", json.get("reasoning_effort"))
            if (json.has("temperature")) payload.add("temperature", json.get("temperature"))
            if (json.has("top_p")) payload.add("top_p", json.get("top_p"))

            val url = URL("$ollamaBase/v1/chat/completions")
            val conn = URL("$ollamaBase/v1/chat/completions").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 10000
            conn.readTimeout = 600000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true

            val jsonStr = com.google.gson.Gson().toJson(payload)
            conn.outputStream.use { it.write(jsonStr.toByteArray(StandardCharsets.UTF_8)) }

            val responseCode = conn.responseCode
            if (responseCode == 200) {
                val response = conn.inputStream.bufferedReader().use { it.readText() }
                output.write(("HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Connection: close\r\n\r\n" + response).toByteArray(StandardCharsets.UTF_8))
            } else {
                val error = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "Unknown error"
                sendJson(output, responseCode, mapOf("error" to error))
            }
        } catch (e: Exception) {
            Log.e("VisionGateway", "Chat completion error", e)
            sendJson(output, 502, mapOf("error" to e.message))
        }
    }

    private fun sendJson(output: OutputStream, code: Int, obj: Any) {
        val json = gson.toJson(obj)
        val response = "HTTP/1.1 $code OK\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${json.length}\r\n" +
            "Connection: close\r\n\r\n$json"
        output.write(response.toByteArray(StandardCharsets.UTF_8))
        output.flush()
    }

    private fun notifyState() {
        onStateChange?.let {
            it(GatewayState(
                model = currentModel.get(),
                ollama = if (ollamaHealthy.get()) "up" else "down",
                models = models
            ))
        }
    }
}
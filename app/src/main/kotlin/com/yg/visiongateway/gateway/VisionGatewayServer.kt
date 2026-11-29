package com.yg.visiongateway.gateway

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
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
    data class GatewayState(
        val model: String,
        val ollama: String,
        val models: List<String>
    )

    private val serverSocket = ServerSocket()
    private val executor = Executors.newCachedThreadPool()
    private val running = AtomicBoolean(false)
    private val currentModel = AtomicReference("minicpm-v4.6")
    private val ollamaHealthy = AtomicBoolean(false)
    private val models = listOf("minicpm-v4.6", "qwen2.5vl:3b")
    private val gson = Gson()

    fun start() {
        if (running.getAndSet(true)) return
        try {
            serverSocket.reuseAddress = true
            serverSocket.bind(InetSocketAddress("127.0.0.1", port))
            executor.execute { acceptLoop() }
            executor.execute {
                while (running.get()) {
                    checkOllamaHealth()
                    try { Thread.sleep(30000) } catch (_: InterruptedException) { return@execute }
                }
            }
            checkOllamaHealth()
            notifyState()
            Log.i(TAG, "gateway started on $port")
        } catch (e: Exception) {
            running.set(false)
            Log.e(TAG, "start failed", e)
        }
    }

    fun stop() {
        running.set(false)
        try { serverSocket.close() } catch (_: Exception) {}
        executor.shutdownNow()
    }

    private fun acceptLoop() {
        while (running.get()) {
            try {
                val socket = serverSocket.accept()
                executor.execute { handleClient(socket) }
            } catch (e: Exception) {
                if (running.get()) Log.e(TAG, "accept error", e)
            }
        }
    }

    private fun checkOllamaHealth() {
        var healthy = false
        try {
            val conn = URL("$ollamaBase/api/version").openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            healthy = conn.responseCode == 200
            conn.disconnect()
        } catch (_: Exception) {}
        if (healthy != ollamaHealthy.getAndSet(healthy)) notifyState()
    }

    private data class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    /** Read one HTTP request (headers + body) from the raw stream. */
    private fun readRequest(input: InputStream): Request? {
        val sb = StringBuilder()
        var prev = 0
        var c = input.read()
        while (c != -1) {
            sb.append(c.toChar())
            if (prev == '\r'.code && c == '\n'.code && sb.endsWith("\r\n\r\n")) break
            prev = c
            c = input.read()
        }
        val head = sb.toString()
        if (head.isEmpty()) return null
        val lines = head.split("\r\n")
        val parts = lines[0].split(" ")
        if (parts.size < 2) return null
        val headers = mutableMapOf<String, String>()
        for (line in lines.drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).lowercase().trim()] = line.substring(idx + 1).trim()
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (contentLength > 0) {
            val buf = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = input.read(buf, read, contentLength - read)
                if (n <= 0) break
                read += n
            }
            String(buf, StandardCharsets.UTF_8)
        } else ""
        return Request(parts[0], parts[1], headers, body)
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 600000
            socket.getInputStream().use { input ->
                socket.getOutputStream().use { output ->
                    val req = readRequest(input) ?: return
                    when {
                        req.method == "GET" && req.path == "/status" -> sendJson(output, 200, statusJson())
                        req.method == "POST" && req.path == "/switch" -> handleSwitch(output, req.body)
                        req.method == "POST" &&
                            (req.path == "/v1/chat/completions" || req.path == "/chat/completions") ->
                            handleChat(output, req.body, req.headers["authorization"])
                        else -> sendJson(output, 404, mapOf("error" to "not found"))
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "handle error", e)
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun statusJson(): Map<String, Any> = mapOf(
        "gateway" to "ok",
        "model" to currentModel.get(),
        "ollama" to if (ollamaHealthy.get()) "up" else "down",
        "models" to models
    )

    private fun handleSwitch(output: OutputStream, body: String) {
        try {
            val target = JsonParser.parseString(body).asJsonObject.get("model")?.asString ?: ""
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

    private fun handleChat(output: OutputStream, body: String, auth: String?) {
        if (auth != "Bearer $apiKey") {
            sendJson(output, 401, mapOf("error" to "invalid api key"))
            return
        }
        try {
            val src = JsonParser.parseString(body).asJsonObject
            val payload = JsonObject()
            payload.addProperty("model", currentModel.get())
            listOf("messages", "max_tokens", "reasoning_effort", "temperature", "top_p", "stream")
                .forEach { key -> if (src.has(key)) payload.add(key, src.get(key)) }

            val conn = URL("$ollamaBase/v1/chat/completions").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 600000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.outputStream.use { it.write(payload.toString().toByteArray(StandardCharsets.UTF_8)) }

            val code = conn.responseCode
            val text = (if (code == 200) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: "{}"
            sendRaw(output, code, text)
        } catch (e: Exception) {
            Log.e(TAG, "chat error", e)
            sendJson(output, 502, mapOf("error" to (e.message ?: "unknown")))
        }
    }

    private fun sendJson(output: OutputStream, code: Int, obj: Any) {
        sendRaw(output, code, gson.toJson(obj))
    }

    private fun sendRaw(output: OutputStream, code: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val head = "HTTP/1.1 $code OK\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(head.toByteArray(StandardCharsets.UTF_8) + bytes)
        output.flush()
    }

    private fun notifyState() {
        onStateChange?.invoke(GatewayState(currentModel.get(), if (ollamaHealthy.get()) "up" else "down", models))
    }

    companion object { private const val TAG = "VisionGateway" }
}
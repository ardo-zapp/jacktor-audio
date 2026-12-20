package com.jacktor.audiobridge.server

import android.content.Context
import com.jacktor.audiobridge.usb.UsbSerialManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Embedded HTTP/1.1 + Server-Sent Events server implementing the Jacktor API contract
 * on an unprivileged port (default 8080) without requiring root or `su`.
 */
class JacktorBridgeServer(
    private val context: Context,
    private val usb: UsbSerialManager,
    private val onLog: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val sseClients = CopyOnWriteArraySet<BufferedOutputStream>()

    @Volatile var port: Int = 8080
    @Volatile var authToken: String = UUID.randomUUID().toString().replace("-", "")
    @Volatile var isRunning: Boolean = false
        private set

    fun start(listenPort: Int = 8080) {
        if (isRunning) stop()
        port = listenPort
        isRunning = true
        acceptJob = scope.launch {
            try {
                val ss = ServerSocket(listenPort)
                serverSocket = ss
                onLog("Bridge HTTP/SSE server listening on port $listenPort")
                while (isActive && !ss.isClosed) {
                    val client = ss.accept()
                    launch { handleClient(client) }
                }
            } catch (e: Exception) {
                if (isRunning) onLog("HTTP server error: ${e.message}")
            } finally {
                isRunning = false
            }
        }
    }

    fun stop() {
        isRunning = false
        sseClients.forEach { try { it.close() } catch (_: Exception) {} }
        sseClients.clear()
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
    }

    fun broadcastTelemetryLine(line: String) {
        if (sseClients.isEmpty()) return
        val bytes = "data: $line\n\n".toByteArray(Charsets.UTF_8)
        for (out in sseClients) {
            try {
                out.write(bytes)
                out.flush()
            } catch (_: Exception) {
                sseClients.remove(out)
                try { out.close() } catch (_: Exception) {}
            }
        }
    }

    private fun handleClient(socket: Socket) {
        var keepOpenForSse = false
        try {
            socket.soTimeout = 15000
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val fullPath = parts[1]

            val headers = mutableMapOf<String, String>()
            while (true) {
                val h = readLineAscii(input) ?: break
                if (h.isEmpty()) break
                val idx = h.indexOf(':')
                if (idx > 0) headers[h.substring(0, idx).trim().lowercase()] = h.substring(idx + 1).trim()
            }

            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = if (contentLen > 0) {
                val buf = ByteArray(contentLen)
                var readTotal = 0
                while (readTotal < contentLen) {
                    val n = input.read(buf, readTotal, contentLen - readTotal)
                    if (n <= 0) break
                    readTotal += n
                }
                buf.copyOf(readTotal)
            } else ByteArray(0)

            val path = fullPath.substringBefore('?')
            val query = parseQuery(fullPath.substringAfter('?', ""))

            if (path == "/cgi-bin/jacktor-api") {
                keepOpenForSse = handleApi(query["action"] ?: "status", method, headers, bodyBytes, output, socket)
            } else {
                serveAsset(if (path == "/" || path.isEmpty()) "/index.html" else path, output)
            }
        } catch (_: Exception) {
        } finally {
            try {
                if (!keepOpenForSse && !socket.isClosed) socket.close()
            } catch (_: Exception) {}
        }
    }

    private fun handleApi(
        action: String,
        @Suppress("UNUSED_PARAMETER") method: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray,
        output: BufferedOutputStream,
        socket: Socket
    ): Boolean {
        val providedToken = headers["x-jacktor-token"]
        when (action) {
            "login" -> {
                sendJson(output, """{"success":true,"token":"$authToken","mode":"bridge"}""")
                return false
            }
            "languages" -> {
                sendJson(output, """{"success":true,"languages":[{"code":"id","name":"Bahasa Indonesia","flag":"ID","file":"id.json"},{"code":"en","name":"English","flag":"EN","file":"en.json"}]}""")
                return false
            }
            "status" -> {
                val u = usb.state.value
                val json = """{"success":true,"mode":"bridge","serial_bridge":{"running":${if (u.connected) 1 else 0},"pid":0,"enabled":1,"hw_port":"usb-host","hw_exists":${if (u.connected) 1 else 0},"baud":"${u.baudRate}"},"flash_progress":{"active":false,"phase":"idle","percent":0,"detail":"","logs":[]}}"""
                sendJson(output, json)
                return false
            }
            "flash_status" -> {
                sendJson(output, """{"success":true,"flash_progress":{"active":false,"phase":"idle","percent":0,"detail":"","logs":[]}}""")
                return false
            }
            "flash_firmware" -> {
                val stage = File(context.cacheDir, "esp32_upload.bin")
                if (!stage.exists()) {
                    sendJson(output, """{"success":false,"error":"No staged firmware binary found. Call action=upload_file first."}""", 400)
                } else {
                    sendJson(output, """{"success":true,"status":"staged","bytes":${stage.length()},"hint":"Use Esp32Flasher DTR/RTS sync from Bridge UI"}""")
                }
                return false
            }
            "stream" -> {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\nAccess-Control-Allow-Origin: *\r\n\r\n"
                output.write(hdr.toByteArray(Charsets.UTF_8))
                output.flush()
                socket.soTimeout = 0
                sseClients.add(output)
                return true
            }
            "send_cmd" -> {
                if (providedToken != null && providedToken != authToken) {
                    sendJson(output, """{"success":false,"error":"Invalid X-Jacktor-Token"}""", 401)
                } else {
                    val payload = if (bodyBytes.isNotEmpty()) bodyBytes + '\n'.code.toByte() else ByteArray(0)
                    val written = if (payload.isNotEmpty()) usb.write(payload) else 0
                    sendJson(output, """{"success":${written >= 0},"bytes":$written}""")
                }
                return false
            }
            "upload_file" -> {
                val stage = File(context.cacheDir, "esp32_upload.bin")
                stage.writeBytes(bodyBytes)
                sendJson(output, """{"success":true,"bytes":${bodyBytes.size}}""")
                return false
            }
            else -> {
                sendJson(output, """{"success":false,"error":"Unsupported action on non-root bridge: $action"}""", 404)
                return false
            }
        }
    }

    private fun serveAsset(path: String, output: BufferedOutputStream) {
        val clean = path.trimStart('/').replace("..", "")
        try {
            val bytes = context.assets.open("webroot/$clean").use { it.readBytes() }
            val mime = when {
                clean.endsWith(".html") -> "text/html; charset=utf-8"
                clean.endsWith(".js") -> "application/javascript; charset=utf-8"
                clean.endsWith(".css") -> "text/css; charset=utf-8"
                clean.endsWith(".json") -> "application/json; charset=utf-8"
                clean.endsWith(".ttf") -> "font/ttf"
                clean.endsWith(".woff2") -> "font/woff2"
                else -> "application/octet-stream"
            }
            val hdr = "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            output.write(hdr.toByteArray(Charsets.UTF_8))
            output.write(bytes)
            output.flush()
        } catch (_: Exception) {
            sendJson(output, """{"error":"Not found"}""", 404)
        }
    }

    private fun sendJson(output: BufferedOutputStream, body: String, code: Int = 200) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val hdr = "HTTP/1.1 $code OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun parseQuery(q: String): Map<String, String> {
        if (q.isBlank()) return emptyMap()
        return q.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()
    }

    private fun readLineAscii(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("ISO-8859-1")
    }
}

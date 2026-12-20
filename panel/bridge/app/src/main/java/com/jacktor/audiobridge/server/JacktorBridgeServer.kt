package com.jacktor.audiobridge.server

import android.content.Context
import com.jacktor.audiobridge.usb.UsbSerialManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import com.jacktor.audiobridge.flash.Esp32Flasher
import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import android.util.Base64
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.Channel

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
    private val sseClients = ConcurrentHashMap<Socket, Channel<ByteArray>>()

    @Volatile var port: Int = 8080
    private val prefs = context.getSharedPreferences("bridge_auth", Context.MODE_PRIVATE)
    private val flashing = AtomicBoolean()
    private val staged = mutableMapOf<String, ByteArray>()
    private var transaction = ""
    private var expiresAt = 0L
    private var expiry: Job? = null
    private var resetProgress: Job? = null
    @Volatile private var progress = """{"active":false,"phase":"idle","percent":0,"logs":[]}"""
    @Volatile private var authToken: String = UUID.randomUUID().toString().replace("-", "")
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
        synchronized(staged) { staged.clear(); expiry?.cancel() }
        closeStreams()
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
    }

    fun broadcastTelemetryLine(line: String) {
        if (sseClients.isEmpty()) return
        val bytes = "data: $line\n\n".toByteArray(Charsets.UTF_8)
        for ((socket, queue) in sseClients) {
            // Disconnect a slow consumer instead of stalling the USB reader.
            if (queue.trySend(bytes).isFailure) {
                queue.close()
                runCatching { socket.close() }
            }
        }
    }

    private fun closeStreams() {
        for ((socket, queue) in sseClients) {
            queue.close()
            runCatching { socket.close() }
        }
        sseClients.clear()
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
            if (contentLen !in 0..0x3f0000) {
                sendJson(output, """{"success":false,"error":"Invalid request size"}""", 413)
                return
            }
            val bodyBytes = if (contentLen > 0) {
                val buf = ByteArray(contentLen)
                var readTotal = 0
                while (readTotal < contentLen) {
                    val n = input.read(buf, readTotal, contentLen - readTotal)
                    if (n <= 0) return
                    readTotal += n
                }
                buf
            } else ByteArray(0)

            val path = fullPath.substringBefore('?')
            val query = parseQuery(fullPath.substringAfter('?', "")) +
                if (headers["content-type"]?.startsWith("application/x-www-form-urlencoded") == true)
                    parseQuery(bodyBytes.toString(Charsets.UTF_8)) else emptyMap()

            if (path == "/cgi-bin/jacktor-api") {
                keepOpenForSse = handleApi(query, method, headers, bodyBytes, output, socket)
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

    private fun hashPassword(password: String, salt: String): String {
        val spec = PBEKeySpec(password.toCharArray(), salt.toByteArray(), 600000, 256)
        return try {
            Base64.encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, Base64.NO_WRAP)
        } finally { spec.clearPassword() }
    }

    private fun matches(password: String): Boolean {
        val salt = prefs.getString("salt", null) ?: return password == "furry2026"
        val expected = prefs.getString("hash", null) ?: return false
        return MessageDigest.isEqual(hashPassword(password, salt).toByteArray(), expected.toByteArray())
    }

    private fun rotateToken() {
        authToken = UUID.randomUUID().toString().replace("-", "")
        closeStreams()
        synchronized(staged) { staged.clear() }
    }

    private fun handleApi(
        query: Map<String, String>,
        method: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray,
        output: BufferedOutputStream,
        socket: Socket
    ): Boolean {
        val action = query["action"] ?: "status"
        val authenticated = (headers["x-jacktor-token"] ?: query["token"]) == authToken
        fun reject(message: String, status: Int = 400): Boolean {
            sendJson(output, """{"success":false,"error":${JSONObject.quote(message)}}""", status)
            return false
        }
        if (action !in setOf("auth_login", "login", "auth_check", "languages") && !authenticated)
            return reject("Authentication required", 401)
        when (action) {
            "auth_login", "login" -> {
                if (method != "POST" || (query["user"] ?: query["username"]) != "root" ||
                    !matches(query["pass"] ?: query["password"].orEmpty())) return reject("Invalid credentials", 401)
                sendJson(output, """{"success":true,"authenticated":true,"token":"$authToken","mode":"bridge"}""")
                return false
            }
            "auth_check" -> {
                sendJson(output, """{"success":true,"authenticated":$authenticated,"mode":"bridge"}""")
                return false
            }
            "auth_logout" -> {
                rotateToken()
                sendJson(output, """{"success":true}""")
                return false
            }
            "auth_change_password" -> {
                val password = query["new_pass"].orEmpty()
                if (method != "POST" || password.isBlank() || !matches(query["pass"].orEmpty()))
                    return reject("Password change rejected")
                val salt = UUID.randomUUID().toString()
                if (!prefs.edit().putString("salt", salt).putString("hash", hashPassword(password, salt)).commit())
                    return reject("Could not save credentials", 500)
                rotateToken()
                sendJson(output, """{"success":true,"token":"$authToken"}""")
                return false
            }
            "languages" -> {
                sendJson(output, """{"success":true,"languages":[{"code":"id","name":"Bahasa Indonesia","flag":"ID","file":"id.json"},{"code":"en","name":"English","flag":"EN","file":"en.json"}]}""")
                return false
            }
            "status" -> {
                val u = usb.state.value
                val json = """{"success":true,"mode":"bridge","serial_bridge":{"running":${if (u.connected) 1 else 0},"pid":0,"enabled":1,"hw_port":"usb-host","hw_exists":${if (u.connected) 1 else 0},"baud":"${u.baudRate}"},"flash_progress":$progress}"""
                sendJson(output, json)
                return false
            }
            "flash_status" -> {
                sendJson(output, """{"success":true,"flash_progress":$progress}""")
                return false
            }
            "flash_firmware", "upload_file" -> {
                val tx = query["transaction"].orEmpty()
                if (!tx.matches(Regex("[a-f0-9]{32}"))) return reject("Invalid transaction")
                val images = synchronized(staged) {
                    if (flashing.get()) return reject("USB busy", 409)
                    if (System.nanoTime() >= expiresAt) staged.clear()
                    if (action == "upload_file") {
                        val name = query["filename"].orEmpty()
                        if (method != "POST" || name !in Esp32Flasher.layout) return reject("Invalid upload")
                        if (staged.isNotEmpty() && transaction != tx) return reject("Another upload is active", 409)
                        try { Esp32Flasher.validate(name, bodyBytes) }
                        catch (e: IllegalArgumentException) { return reject(e.message ?: "Invalid image") }
                        transaction = tx
                        staged[name] = bodyBytes
                        expiresAt = System.nanoTime() + 120_000_000_000L
                        expiry?.cancel()
                        expiry = scope.launch {
                            delay(120000)
                            synchronized(staged) { if (System.nanoTime() >= expiresAt) staged.clear() }
                        }
                        sendJson(output, """{"success":true,"bytes":${bodyBytes.size}}""")
                        return false
                    }
                    if (tx != transaction || staged.keys != Esp32Flasher.layout.keys)
                        return reject("Incomplete firmware transaction")
                    if (!usb.state.value.connected || !flashing.compareAndSet(false, true))
                        return reject("USB unavailable", 409)
                    staged.toMap().also { staged.clear() }
                }
                try {
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nConnection: close\r\n\r\n".toByteArray())
                    output.flush()
                    runFlash(images) { line ->
                        // A disconnected monitor must not interrupt an erase/write.
                        runCatching { output.write((line + "\n").toByteArray()); output.flush() }
                    }
                } finally { flashing.set(false) }
                return false
            }
            "stream" -> {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\n\r\n"
                output.write(hdr.toByteArray(Charsets.UTF_8))
                output.flush()
                socket.soTimeout = 0
                val queue = Channel<ByteArray>(64)
                sseClients[socket] = queue
                scope.launch {
                    try {
                        for (bytes in queue) {
                            output.write(bytes)
                            output.flush()
                        }
                    } catch (_: java.io.IOException) {
                        // Client disconnected.
                    } finally {
                        sseClients.remove(socket)
                        queue.close()
                        runCatching { socket.close() }
                    }
                }
                return true
            }
            "amp_cmd", "amp_command", "send_cmd" -> {
                val command = if (action == "send_cmd") bodyBytes.toString(Charsets.UTF_8).trim()
                    else query["cmd"].orEmpty()
                if (command.isBlank() || command.any { it == '\n' || it == '\r' }) return reject("Invalid command")
                val payload = (command + "\n").toByteArray()
                if (flashing.get()) return reject("USB busy", 409)
                val written = synchronized(usb) {
                    if (flashing.get()) return reject("USB busy", 409)
                    usb.write(payload)
                }
                if (written != payload.size) return reject("Incomplete serial write", 503)
                sendJson(output, """{"success":true,"bytes":$written}""")
                return false
            }
            else -> return reject("Unsupported action", 404)
        }
    }

    fun readTelemetry(buf: ByteArray): Int {
        if (flashing.get()) return 0
        return synchronized(usb) { if (flashing.get()) 0 else usb.read(buf, 200) }
    }

    fun testSync() {
        if (!usb.state.value.connected || !flashing.compareAndSet(false, true)) return
        try { runFlash(emptyMap(), onLog) } finally { flashing.set(false) }
    }

    private fun runFlash(images: Map<String, ByteArray>, report: (String) -> Unit) {
        fun update(phase: String, percent: Int, detail: String) {
            progress = JSONObject().put("active", phase == "writing").put("phase", phase)
                .put("percent", percent).put("detail", detail).put("logs", org.json.JSONArray().put(detail)).toString()
        }
        resetProgress?.cancel()
        update("writing", 0, "Entering ROM")
        try {
            synchronized(usb) {
                Esp32Flasher(usb).run(images) { percent, detail ->
                    update("writing", percent, detail)
                    report("$detail ($percent%)")
                }
            }
            update("done", 100, "Complete")
            report(if (images.isEmpty()) "ROM sync passed" else "[JACKTOR-FLASH-SUCCESS]")
        } catch (e: Exception) {
            val detail = e.message ?: "Flash failed"
            update("error", 0, detail)
            report("[ERROR] $detail")
        } finally {
            resetProgress = scope.launch {
                delay(5000)
                update("idle", 0, "")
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
        val hdr = "HTTP/1.1 $code OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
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
            if (out.size() >= 8192) error("Header too long")
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("ISO-8859-1")
    }
}

package com.jacktor.audiopanel.service

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

internal object PanelSession {
    private const val CONFIG = "/data/adb/modules/jacktor-audio-framework/config"
    @Volatile private var token = ""

    fun invalidate() { token = "" }

    suspend fun authorize(connection: HttpURLConnection) {
        if (token.isEmpty()) {
            val saved = SerialBridgeShell.runRootCommand("cat $CONFIG/session_token")
            token = saved.takeIf { it.matches(Regex("[a-f0-9]{64}")) } ?: login()
        }
        check(token.isNotEmpty()) { "Panel session unavailable" }
        connection.setRequestProperty("X-Jacktor-Token", token)
    }

    private suspend fun login(): String {
        val config = SerialBridgeShell.runRootCommand("cat $CONFIG/auth.conf")
        val password = config.lineSequence().firstOrNull { it.startsWith("password=") }
            ?.substringAfter('=') ?: return ""
        val url = URL("http://localhost/cgi-bin/jacktor-api?action=auth_login")
        val conn = url.openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 2000
            conn.readTimeout = 2000
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.doOutput = true
            val body = "user=root&pass=" + URLEncoder.encode(password, "UTF-8")
            conn.outputStream.use { it.write(body.toByteArray()) }
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optString("token")
        } finally {
            conn.disconnect()
        }
    }
}

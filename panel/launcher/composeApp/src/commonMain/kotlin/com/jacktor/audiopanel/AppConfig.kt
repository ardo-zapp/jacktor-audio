package com.jacktor.audiopanel

/**
 * Centralized default configuration for the Jacktor Audio Panel KMP launcher.
 * Supports root modules (port 80) and non-root bridge (port 8080) or LAN hosts.
 */
object AppConfig {
    const val DEFAULT_USERNAME = "root"
    const val DEFAULT_PASSWORD = "furry2026"
    const val DEFAULT_HTTP_PORT = 80
    const val DEFAULT_BRIDGE_HTTP_PORT = 8080
    const val DEFAULT_API_BASE_URL = "http://127.0.0.1:80"
    const val DEFAULT_BRIDGE_BASE_URL = "http://127.0.0.1:8080"
    const val DEFAULT_SERIAL_BRIDGE_HOST = "127.0.0.1"
    const val DEFAULT_SERIAL_BRIDGE_PORT = 7777
    const val DEFAULT_UART_BAUD = 921600
    const val DEFAULT_TTY_PORT = "/dev/ttyUSB0"
    const val DEFAULT_PTY_LINK = "/dev/ttyESP"
    const val DEFAULT_UNIX_SOCKET = "/data/local/tmp/jacktor_telemetry.sock"
    const val MODULE_DIR = "/data/adb/modules/jacktor-audio-framework"
    const val AUTH_CONF_PATH = "$MODULE_DIR/config/auth.conf"
    const val SSH_AUTH_CONF_PATH = "/data/adb/ssh/auth.conf"
    const val TOKEN_AUTH_PATH = "$MODULE_DIR/config/token.auth"
}

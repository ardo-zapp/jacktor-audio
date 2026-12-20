#ifndef JACKTOR_DEFAULTS_H
#define JACKTOR_DEFAULTS_H

/*
 * Centralized compile-time defaults for Jacktor Audio native ARM64 binaries.
 * Edit these values in one place before running `python3 tools/build.py --bin-only`.
 */
#define JACKTOR_DEFAULT_USER         "root"
#define JACKTOR_DEFAULT_PASSWORD     "furry2026"
#define JACKTOR_DEFAULT_HTTP_PORT    80
#define JACKTOR_DEFAULT_BRIDGE_HOST  "127.0.0.1"
#define JACKTOR_DEFAULT_BRIDGE_PORT  7777
#define JACKTOR_DEFAULT_TTY_PORT     "/dev/ttyUSB0"
#define JACKTOR_DEFAULT_PTY_LINK     "/dev/ttyESP"
#define JACKTOR_DEFAULT_BAUD         921600
#define JACKTOR_DEFAULT_UNIX_SOCK    "/data/local/tmp/jacktor_telemetry.sock"
#define JACKTOR_MODULE_DIR           "/data/adb/modules/jacktor-audio-framework-universal"
#define JACKTOR_CONF_DIR             JACKTOR_MODULE_DIR "/config"
#define JACKTOR_AUTH_CONF            JACKTOR_CONF_DIR "/auth.conf"
#define JACKTOR_SSH_AUTH_CONF        "/data/adb/ssh/auth.conf"

#endif /* JACKTOR_DEFAULTS_H */
